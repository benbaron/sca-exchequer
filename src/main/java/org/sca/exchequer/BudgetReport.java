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
     * @param calculatedAmounts calculated ledger and statement amounts, extended with budget results
     * @param warnings items needing review before closing
     */
    static void calculateBudget(AccountingSchedules source, Map<String, BigDecimal> calculatedAmounts,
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
            for (String fieldName : getFields(prefix + "Name"))
            {
                String name = source.readText(fieldName);
                if (!name.isBlank() && !names.add(name))
                    throw new IllegalArgumentException("Duplicate budget item at " + fieldName);
            }
            for (String fieldName : getFields(prefix + "PlanLine"))
                enabled |= !source.readText(fieldName).isEmpty();
        }
        var receipts = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        var spending = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerBudgetItem").size();
             transactionIndex++)
        {
            if (calculatedAmounts.get(getFields("LedgerInPeriod").get(transactionIndex)).signum() == 0 ||
                calculatedAmounts.get(getFields("LedgerCurrentRecognition").get(transactionIndex)).signum() ==
                        0)
                continue;
            String budgetItemField = getFields("LedgerBudgetItem").get(transactionIndex);
            String name = source.readText(budgetItemField);
            if (!name.isEmpty() && !income.contains(name) && !costs.contains(name))
                warnings.add("Unknown " + budgetItemField);
            enabled |= !name.isEmpty();
            boolean active =
                    calculatedAmounts.get(getFields("LedgerActive").get(transactionIndex)).signum() != 0;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                var amount = calculatedAmounts.get(
                        getFields("Split" + splitNumber + "Signed").get(transactionIndex));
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
            for (int budgetLineIndex = 0; budgetLineIndex < getFields(prefix + "Name").size();
                 budgetLineIndex++)
            {
                String fieldName = getFields(prefix + "Name").get(budgetLineIndex);
                String name = source.readText(fieldName);
                var target = source.readNumber(getFields(prefix + "PlanLine").get(budgetLineIndex));
                var value = ZERO;
                if (!name.isBlank())
                {
                    value = (revenue ? receipts : spending).getOrDefault(name, ZERO);
                    if (!(revenue ? costs : income).contains(name))
                        value = value.subtract((revenue ? spending : receipts).getOrDefault(name, ZERO));
                }
                else if (target.signum() != 0)
                    warnings.add("Missing " + fieldName);
                plan = plan.add(target);
                actual = actual.add(value);
                compareWithPlan(calculatedAmounts, prefix, "Line_" + (budgetLineIndex + 1), target, value,
                                revenue);
            }
            compareWithPlan(calculatedAmounts, prefix, "", plan, actual, revenue);
        }
        for (String metric : List.of("Plan", "Actual", "Variance"))
        {
            var unrestricted = calculatedAmounts.get("BudgetEvent" + metric)
                                       .add(calculatedAmounts.get("BudgetGeneral" + metric));
            var revenue = unrestricted.add(calculatedAmounts.get("BudgetRestricted" + metric));
            var expense =
                    EXPENSE.stream()
                            .map(expenseSection -> calculatedAmounts.get("Budget" + expenseSection + metric))
                            .reduce(ZERO, BigDecimal::add);
            calculatedAmounts.put("BudgetUnrestricted" + metric, unrestricted);
            calculatedAmounts.put("BudgetRevenue" + metric, revenue);
            calculatedAmounts.put("BudgetExpense" + metric, expense);
            calculatedAmounts.put("BudgetNet" + metric, revenue.subtract(expense));
        }
        for (String group : List.of("Unrestricted", "Revenue", "Expense", "Net"))
            calculateRate(calculatedAmounts, "Budget" + group, "");
        calculatedAmounts.put(
                "BudgetNetActualLessPlan",
                calculatedAmounts.get("BudgetNetActual").subtract(calculatedAmounts.get("BudgetNetPlan")));
        var eventActivity = groupEventTransactions(source, calculatedAmounts);
        calculatedAmounts.putAll(eventActivity.amounts());
        warnings.addAll(eventActivity.warnings());
        var unassigned = receipts.getOrDefault("", ZERO).subtract(spending.getOrDefault("", ZERO));
        calculatedAmounts.put("BudgetUnassigned", unassigned);
        reconcileBudget(calculatedAmounts, warnings);
    }

    /**
     * Measures revenue above plan or spending below plan.
     * @param calculatedAmounts destination for the comparison
     * @param prefix named section
     * @param suffix line identifier or empty for a subtotal
     * @param plan annual target
     * @param actual recognized amount
     * @param revenue true for a revenue section
     */
    private static void compareWithPlan(Map<String, BigDecimal> calculatedAmounts, String prefix,
                                        String suffix, BigDecimal plan, BigDecimal actual, boolean revenue)
    {
        calculatedAmounts.put(prefix + "Plan" + suffix, plan);
        calculatedAmounts.put(prefix + "Actual" + suffix, actual);
        calculatedAmounts.put(prefix + "Variance" + suffix,
                              revenue ? actual.subtract(plan) : plan.subtract(actual));
        calculateRate(calculatedAmounts, prefix, suffix);
    }

    /**
     * Calculates a fractional variance with the workbook's zero denominator fallback.
     * @param calculatedAmounts named amounts and destination for the fraction
     * @param prefix budget group
     * @param suffix line identifier or empty for a subtotal
     */
    private static void calculateRate(Map<String, BigDecimal> calculatedAmounts, String prefix, String suffix)
    {
        var plan = calculatedAmounts.get(prefix + "Plan" + suffix);
        var variance = calculatedAmounts.get(prefix + "Variance" + suffix);
        calculatedAmounts.put(prefix + "Rate" + suffix,
                              plan.signum() == 0 ? ZERO : variance.divide(plan, MathContext.DECIMAL64));
    }

    /**
     * Bridges signed budget activity to the change in net worth using statement adjustments.
     * @param calculatedAmounts statement and budget results
     * @param warnings destination for unexplained differences
     */
    private static void reconcileBudget(Map<String, BigDecimal> calculatedAmounts, List<String> warnings)
    {
        var netBeforeAdjustments =
                calculatedAmounts.get("BudgetNetActual").add(calculatedAmounts.get("BudgetUnassigned"));
        var adjustment = calculatedAmounts.get("IncomeOtherIncome");
        for (String item : List.of("Advance", "SecurityDeposit", "TaxRemitted", "Equipment", "Inventory"))
            adjustment = adjustment.add(calculatedAmounts.get("CategoryTotal" + item));
        for (String item : List.of("RevenueAdvanceReturned", "RevenueDepositReturned", "RevenueTaxCollected",
                "IncomeInventorySalesCost", "IncomeOtherSalesCost", "ReceiptReversal",
                "ExpenseDepreciation", "ExpenseAssetDisposals"))
            adjustment = adjustment.subtract(calculatedAmounts.get(item));
        var adjusted = netBeforeAdjustments.add(adjustment);
        var difference = StatementCalculations.roundToCents(adjusted).subtract(
                StatementCalculations.roundToCents(calculatedAmounts.get("ChangeNetWorth")));
        calculatedAmounts.put("BudgetBeforeAdjustments", netBeforeAdjustments);
        calculatedAmounts.put("BudgetAdjustments", adjustment);
        calculatedAmounts.put("BudgetAdjustedNet", adjusted);
        calculatedAmounts.put("BudgetDifference", difference);
        if (difference.signum() != 0)
            warnings.add("BudgetDifference " + difference);
    }

    /**
     * Event results shared by the budget and event schedules.
     * @param amounts totals by event, channel and metric
     * @param sources contributing split names by channel net
     * @param warnings unresolved merchants in ledger order
     */
    record EventActivity(Map<String, BigDecimal> amounts, Map<String, String> sources, List<String> warnings)
    {
    }

    /**
     * Groups event receipts, fees and refunds by event and payment channel.
     * The event register checks recognition timing only for receipts and does
     * not apply the budget's quarter or reversal filters to these amounts.
     *
     * @param source ledger labels and event names
     * @param ledger signed splits and recognition flags
     * @return event activity calculated independently of the input ledger
     */
    static EventActivity groupEventTransactions(AccountingSchedules source, Map<String, BigDecimal> ledger)
    {
        var eventAmounts = new LinkedHashMap<String, BigDecimal>();
        var warnings = new ArrayList<String>();
        var sources = new LinkedHashMap<String, StringJoiner>();
        var events = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        var merchants = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        merchants.put("", 0);
        for (int eventIndex = 0; eventIndex < getFields("BudgetEventName").size(); eventIndex++)
        {
            String name = source.readText(getFields("BudgetEventName").get(eventIndex));
            if (!name.isBlank() && events.putIfAbsent(name, eventIndex + 1) != null)
                throw new IllegalArgumentException("Duplicate budget event at " +
                                                   getFields("BudgetEventName").get(eventIndex));
        }
        for (int merchantIndex = 0; merchantIndex < getFields("EventMerchant").size(); merchantIndex++)
        {
            String merchantField = getFields("EventMerchant").get(merchantIndex);
            String name = source.readText(merchantField);
            if (!name.isBlank() && merchants.putIfAbsent(name, merchantIndex + 1) != null)
                throw new IllegalArgumentException("Duplicate " + merchantField);
        }
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerBudgetItem").size();
             transactionIndex++)
        {
            Integer event = events.get(source.readText(getFields("LedgerBudgetItem").get(transactionIndex)));
            if (event == null)
                continue;
            String cardMerchantField = getFields("LedgerCardMerchant").get(transactionIndex);
            Integer merchant = merchants.get(source.readText(cardMerchantField));
            if (merchant == null)
                warnings.add("Unknown " + cardMerchantField);
            String channel = merchant == null ? "Unassigned" : "Channel" + merchant;
            boolean recognizedNow =
                    ledger.get(getFields("LedgerCurrentRecognition").get(transactionIndex))
                            .signum() != 0;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String split = "Split" + splitNumber;
                var amount = ledger.get(getFields(split + "Signed").get(transactionIndex));
                if (amount.signum() == 0)
                    continue;
                String expense = getFields(split + "Expense").get(transactionIndex);
                String metric;
                if (recognizedNow &&
                    source.matchesSetting(getFields(split + "Revenue").get(transactionIndex),
                                          "RevenueLabelEvents"))
                    metric = "Receipts";
                else if (source.matchesSetting(expense, "ExpenseLabelMerchantFees"))
                    metric = "Fees";
                else if (source.matchesSetting(expense, "ExpenseLabelEventRefunds"))
                    metric = "Refunds";
                else
                    continue;
                String channelNet = "Event" + channel + "Net_" + event;
                var contributingSplits = sources.computeIfAbsent(channelNet, ignored -> new StringJoiner(", "));
                contributingSplits.add(getFields(split + "Amount").get(transactionIndex));
                for (String prefix : List.of("Event", "Event" + channel))
                {
                    eventAmounts.merge(prefix + metric + "_" + event, amount, BigDecimal::add);
                    eventAmounts.merge(prefix + "Net_" + event, amount, BigDecimal::add);
                }
            }
        }
        var sourceNames = new LinkedHashMap<String, String>();
        sources.forEach((channelNet, splits) -> sourceNames.put(channelNet, splits.toString()));
        return new EventActivity(Collections.unmodifiableMap(eventAmounts), Map.copyOf(sourceNames),
                                 List.copyOf(warnings));
    }
}
