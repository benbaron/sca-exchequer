package org.sca.exchequer;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Annual plans compared with recognized year-to-date ledger activity. */
final class BudgetReport
{
    private static final List<String> REVENUE = List.of("Restricted", "Event", "General");
    private static final List<String> EXPENSE = List.of("Officer", "Administration", "Equipment",
                                                        "Marketing", "Overhead");

    /** Prevents construction of this calculation utility. */
    private BudgetReport()
    {
    }

    /**
     * Allocates signed splits by budget name. A name used on both sides separates
     * receipts from spending. A single listing absorbs both signs.
     *
     * @param source annual plans and ledger classifications
     * @param out calculated ledger and statement amounts, extended with budget results
     * @param warnings items needing review before closing
     */
    static void calculateBudget(AccountingSchedules source, Map<String, BigDecimal> out,
                                List<String> warnings)
    {
        var income = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var costs = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var sections = new ArrayList<>(REVENUE);
        sections.addAll(EXPENSE);
        boolean enabled = false;
        for (String section : sections)
        {
            var names = REVENUE.contains(section) ? income : costs;
            String prefix = "Budget" + section;
            for (String key : getFields(prefix + "Name"))
            {
                String name = source.readText(key);
                if (!name.isBlank() && !names.add(name))
                    throw new IllegalArgumentException("Duplicate budget item at " + key);
            }
            for (String key : getFields(prefix + "PlanLine"))
                enabled |= !source.readText(key).isEmpty();
        }
        var receipts = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        var spending = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < getFields("LedgerBudgetItem").size(); i++)
        {
            if (out.get(getFields("LedgerInPeriod").get(i)).signum() == 0
                    || out.get(getFields("LedgerCurrentRecognition").get(i)).signum() == 0)
                continue;
            String key = getFields("LedgerBudgetItem").get(i);
            String name = source.readText(key);
            if (!name.isEmpty() && !income.contains(name) && !costs.contains(name))
                warnings.add("Unknown " + key);
            enabled |= !name.isEmpty();
            boolean active = out.get(getFields("LedgerActive").get(i)).signum() != 0;
            for (int part = 1; part <= 4; part++)
            {
                var amount = out.get(getFields("Split" + part + "Signed").get(i));
                if (amount.signum() > 0)
                    receipts.merge(name, amount, BigDecimal::add);
                else if (active)
                    spending.merge(name, amount.negate(), BigDecimal::add);
            }
        }
        if (!enabled && income.isEmpty() && costs.isEmpty())
            return;
        for (String section : sections)
        {
            boolean revenue = REVENUE.contains(section);
            String prefix = "Budget" + section;
            var plan = ZERO;
            var actual = ZERO;
            for (int i = 0; i < getFields(prefix + "Name").size(); i++)
            {
                String key = getFields(prefix + "Name").get(i);
                String name = source.readText(key);
                var target = source.readNumber(getFields(prefix + "PlanLine").get(i));
                var value = ZERO;
                if (!name.isBlank())
                {
                    value = (revenue ? receipts : spending).getOrDefault(name, ZERO);
                    if (!(revenue ? costs : income).contains(name))
                        value = value.subtract((revenue ? spending : receipts).getOrDefault(name, ZERO));
                }
                else if (target.signum() != 0)
                    warnings.add("Missing " + key);
                plan = plan.add(target);
                actual = actual.add(value);
                compareWithPlan(out, prefix, "Line_" + (i + 1), target, value, revenue);
            }
            compareWithPlan(out, prefix, "", plan, actual, revenue);
        }
        for (String metric : List.of("Plan", "Actual", "Variance"))
        {
            var unrestricted = out.get("BudgetEvent" + metric).add(out.get("BudgetGeneral" + metric));
            var revenue = unrestricted.add(out.get("BudgetRestricted" + metric));
            var expense = EXPENSE.stream().map(s -> out.get("Budget" + s + metric))
                    .reduce(ZERO, BigDecimal::add);
            out.put("BudgetUnrestricted" + metric, unrestricted);
            out.put("BudgetRevenue" + metric, revenue);
            out.put("BudgetExpense" + metric, expense);
            out.put("BudgetNet" + metric, revenue.subtract(expense));
        }
        for (String group : List.of("Unrestricted", "Revenue", "Expense", "Net"))
            calculateRate(out, "Budget" + group, "");
        out.put("BudgetNetActualLessPlan", out.get("BudgetNetActual").subtract(out.get("BudgetNetPlan")));
        groupEventTransactions(source, out, warnings);
        var unassigned = receipts.getOrDefault("", ZERO).subtract(spending.getOrDefault("", ZERO));
        out.put("BudgetUnassigned", unassigned);
        reconcileBudget(out, warnings);
    }

    /**
     * Measures revenue above plan or spending below plan.
     * @param out destination for the comparison
     * @param prefix named section
     * @param suffix line identifier or empty for a subtotal
     * @param plan annual target
     * @param actual recognized amount
     * @param revenue true for a revenue section
     */
    private static void compareWithPlan(Map<String, BigDecimal> out, String prefix, String suffix,
                                BigDecimal plan, BigDecimal actual, boolean revenue)
    {
        out.put(prefix + "Plan" + suffix, plan);
        out.put(prefix + "Actual" + suffix, actual);
        out.put(prefix + "Variance" + suffix, revenue ? actual.subtract(plan) : plan.subtract(actual));
        calculateRate(out, prefix, suffix);
    }

    /**
     * Calculates a fractional variance with the workbook's zero denominator fallback.
     * @param out named amounts and destination for the fraction
     * @param prefix budget group
     * @param suffix line identifier or empty for a subtotal
     */
    private static void calculateRate(Map<String, BigDecimal> out, String prefix, String suffix)
    {
        var plan = out.get(prefix + "Plan" + suffix);
        var variance = out.get(prefix + "Variance" + suffix);
        out.put(prefix + "Rate" + suffix,
                plan.signum() == 0 ? ZERO : variance.divide(plan, MathContext.DECIMAL64));
    }

    /**
     * Bridges signed budget activity to the change in net worth using statement adjustments.
     * @param out statement and budget results
     * @param warnings destination for unexplained differences
     */
    private static void reconcileBudget(Map<String, BigDecimal> out, List<String> warnings)
    {
        var before = out.get("BudgetNetActual").add(out.get("BudgetUnassigned"));
        var adjustment = out.get("IncomeOtherIncome");
        for (String item : List.of("Advance", "SecurityDeposit", "TaxRemitted", "Equipment", "Inventory"))
            adjustment = adjustment.add(out.get("CategoryTotal" + item));
        for (String item : List.of("RevenueAdvanceReturned", "RevenueDepositReturned", "RevenueTaxCollected",
                "IncomeInventorySalesCost", "IncomeOtherSalesCost", "ReceiptReversal",
                "ExpenseDepreciation", "ExpenseAssetDisposals"))
            adjustment = adjustment.subtract(out.get(item));
        var adjusted = before.add(adjustment);
        var difference = StatementCalculations.roundToCents(adjusted).subtract(
                StatementCalculations.roundToCents(out.get("ChangeNetWorth")));
        out.put("BudgetBeforeAdjustments", before);
        out.put("BudgetAdjustments", adjustment);
        out.put("BudgetAdjustedNet", adjusted);
        out.put("BudgetDifference", difference);
        if (difference.signum() != 0)
            warnings.add("BudgetDifference " + difference);
    }

    /**
     * Groups event receipts, fees and refunds by event and payment channel.
     * The event register checks recognition timing only for receipts and does
     * not apply the budget's quarter or reversal filters to these amounts.
     *
     * @param source ledger labels and event names
     * @param out signed splits and destination for event totals
     * @param warnings unresolved payment channels
     * @return contributing split names by event and channel net
     */
    static Map<String, StringJoiner>
    groupEventTransactions(AccountingSchedules source, Map<String, BigDecimal> out, List<String> warnings)
    {
        var sources = new LinkedHashMap<String, StringJoiner>();
        var events = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        var merchants = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        merchants.put("", 0);
        for (int i = 0; i < getFields("BudgetEventName").size(); i++)
        {
            String name = source.readText(getFields("BudgetEventName").get(i));
            if (!name.isBlank() && events.putIfAbsent(name, i + 1) != null)
                throw new IllegalArgumentException("Duplicate budget event at " +
                                                   getFields("BudgetEventName").get(i));
        }
        for (int i = 0; i < getFields("EventMerchant").size(); i++)
        {
            String key = getFields("EventMerchant").get(i);
            String name = source.readText(key);
            if (!name.isBlank() && merchants.putIfAbsent(name, i + 1) != null)
                throw new IllegalArgumentException("Duplicate " + key);
        }
        for (int i = 0; i < getFields("LedgerBudgetItem").size(); i++)
        {
            Integer event = events.get(source.readText(getFields("LedgerBudgetItem").get(i)));
            if (event == null)
                continue;
            String key = getFields("LedgerCardMerchant").get(i);
            Integer merchant = merchants.get(source.readText(key));
            if (merchant == null)
                warnings.add("Unknown " + key);
            String channel = merchant == null ? "Unassigned" : "Channel" + merchant;
            boolean current = out.get(getFields("LedgerCurrentRecognition").get(i)).signum() != 0;
            for (int part = 1; part <= 4; part++)
            {
                String split = "Split" + part;
                var amount = out.get(getFields(split + "Signed").get(i));
                if (amount.signum() == 0)
                    continue;
                String expense = getFields(split + "Expense").get(i);
                String metric;
                if (current &&
                    source.matchesSetting(getFields(split + "Revenue").get(i), "RevenueLabelEvents"))
                    metric = "Receipts";
                else if (source.matchesSetting(expense, "ExpenseLabelMerchantFees"))
                    metric = "Fees";
                else if (source.matchesSetting(expense, "ExpenseLabelEventRefunds"))
                    metric = "Refunds";
                else
                    continue;
                sources.computeIfAbsent("Event" + channel + "Net_" + event, ignored -> new StringJoiner(", "))
                        .add(getFields(split + "Amount").get(i));
                for (String prefix : List.of("Event", "Event" + channel))
                {
                    out.merge(prefix + metric + "_" + event, amount, BigDecimal::add);
                    out.merge(prefix + "Net_" + event, amount, BigDecimal::add);
                }
            }
        }
        return sources;
    }
}
