package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.fields;

/** Read-only views over entered ledger splits and carried items. */
final class Registers
{
    private final Schedules source;
    private final LocalDate cutoff;

    /**
     * Captures the period without requiring bank statements or annual plans.
     * @param source symbolic register inputs
     */
    Registers(Schedules source)
    {
        this.source = source;
        cutoff = YearMonth.of(source.year, source.quarter * 3).atEndOfMonth();
    }

    /**
     * Tab-separated view and its independently accessible numeric results.
     * @param lines header and printable rows
     * @param amounts named totals or payment amounts
     * @param warnings review messages for conflicting references
     */
    record Result(List<String> lines, Map<String, BigDecimal> amounts, List<String> warnings)
    {
    }

    /**
     * Keeps each record on one line even when the notes contain tabs or line breaks.
     * @param values ordered columns
     * @return printable tab-separated row
     */
    static String row(Object... values)
    {
        var columns = new StringJoiner("\t");
        for (var value : values)
            columns.add(Objects.toString(value, "").replaceAll("[\\t\\r\\n]+", " "));
        return columns.toString();
    }

    /**
     * Reads an indexed field by its business purpose.
     * @param field symbolic range
     * @param i zero-based entry
     * @return text or an empty string
     */
    private String text(String field, int i)
    {
        return source.text(fields(field).get(i));
    }

    /**
     * Applies the ledger sign convention to a split.
     * @param part split prefix
     * @param i zero-based transaction
     * @return signed amount
     */
    private BigDecimal signed(String part, int i)
    {
        var value = source.number(fields(part + "Amount").get(i));
        return text(part + "Expense", i).isEmpty() ? value : value.negate();
    }

    /**
     * Determines whether this transaction affects the bank now.
     * @param i zero-based transaction
     * @return true for current bank timing without a net bad-debt posting
     */
    private boolean bankNow(int i)
    {
        return source.matches(fields("LedgerBankTiming").get(i), "CurrentTiming") && badDebt(i).signum() == 0;
    }

    /**
     * Totals signed bad-debt splits independently of transaction timing.
     * @param i zero-based ledger index
     * @return signed write-off
     */
    private BigDecimal badDebt(int i)
    {
        var debt = ZERO;
        for (int n = 1; n <= 4; n++)
            if (source.matches(fields("Split" + n + "Expense").get(i), "ExpenseLabelBadDebt"))
                debt = debt.add(signed("Split" + n, i));
        return debt;
    }

    /**
     * Matches an optional case-insensitive selection.
     * @param filter filter suffix
     * @param value candidate text
     * @return true for a blank selection or a match
     */
    private boolean accepts(String filter, String value)
    {
        String selected = source.text("Filter" + filter);
        return selected.isBlank() || selected.equalsIgnoreCase(value);
    }

    /**
     * Identifies the timing entries for one split. Positive and negative legs
     * can coincide when both bank and recognition timing differ from current.
     * @param i zero-based ledger index
     * @param part split prefix
     * @param receipt true for a net receipt
     * @param reversed true for an unmatched reversed receipt
     * @param linked true for settlement of an opening obligation
     * @return signed movements by balance type
     */
    private Map<String, BigDecimal> timing(int i, String part, boolean receipt, boolean reversed, boolean linked)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        var value = signed(part, i);
        String expense = fields(part + "Expense").get(i);
        String revenue = fields(part + "Revenue").get(i);
        boolean special = source.matches(expense, "ExpenseLabelAdvance")
                || source.matches(expense, "ExpenseLabelSecurityDeposit")
                || source.matches(expense, "ExpenseLabelTaxRemitted")
                || source.matches(revenue, "RevenueLabelAdvanceReturned")
                || source.matches(revenue, "RevenueLabelDepositReturned")
                || source.matches(revenue, "RevenueLabelTaxCollected");
        String bank = fields("LedgerBankTiming").get(i);
        String budget = fields("LedgerRecognitionTiming").get(i);
        if (reversed)
            result.put("Receivable", value);
        if (special)
            return result;
        if (!reversed)
        {
            if (source.matches(bank, "FutureTiming") && (receipt || text("LedgerCardMerchant", i).isEmpty()))
                result.put(receipt ? "Receivable" : "Payable", receipt ? value : value.negate());
            else if (source.matches(budget, "PreviousTiming"))
                result.put(receipt ? "Receivable" : "Payable", receipt ? value.negate() : value);
        }
        if (linked)
            result.remove("Payable");
        if (source.matches(bank, "PreviousTiming"))
            result.put(receipt ? "Deferred" : "Prepaid", receipt ? value.negate() : value);
        else if (source.matches(budget, "FutureTiming"))
            result.put(receipt ? "Deferred" : "Prepaid", receipt ? value : value.negate());
        return result;
    }

    /**
     * Sums the full transaction before any register filter is applied.
     * @param i zero-based ledger index
     * @return signed transaction value
     */
    private BigDecimal net(int i)
    {
        var total = ZERO;
        for (int n = 1; n <= 4; n++)
            total = total.add(signed("Split" + n, i));
        return total;
    }

    /**
     * Checks for a matching bad-debt entry through the reporting quarter.
     * @param i zero-based receipt index
     * @return true when the reversal creates a receivable
     */
    private boolean unmatched(int i)
    {
        for (int j = 0; j < fields("LedgerIssueDate").size(); j++)
        {
            if (!text("LedgerParty", i).equalsIgnoreCase(text("LedgerParty", j))
                    || !text("LedgerReference", i).equalsIgnoreCase(text("LedgerReference", j)))
                continue;
            var date = source.checkedDate(fields("LedgerIssueDate").get(j));
            if (date == null || date.getYear() != source.year || date.isAfter(cutoff))
                continue;
            if (badDebt(j).signum() != 0 && net(j).add(net(i)).signum() == 0)
                return false;
        }
        return true;
    }

    /**
     * Lists each qualifying split once, retaining independent bank and budget timing.
     * @return selected splits and signed totals
     * @throws IllegalArgumentException for an unsupported period
     */
    Result transactions()
    {
        String period = source.text("FilterPeriod").toUpperCase(Locale.ROOT);
        if (!period.matches("|ALL|YTD|Q[1-4]"))
            throw new IllegalArgumentException("Use ALL, YTD or Q1 through Q4 for FilterPeriod");
        var lines = new ArrayList<String>();
        lines.add(row("Quarter", "Source", "Issued", "Reference", "Payee", "Notes", "Category",
                "Budget", "Fund", "Function", "Amount", "BankNow", "BudgetNow", "Balance", "BalanceType", "Merchant"));
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var settlements = new HashSet<Integer>();
        for (String key : fields("OtherLiabilitySettlement"))
            settlements.add(source.number(key).intValueExact());
        var total = ZERO;
        var bank = ZERO;
        var budget = ZERO;
        for (int i = 0; i < fields("LedgerIssueDate").size(); i++)
        {
            var issued = source.checkedDate(fields("LedgerIssueDate").get(i));
            if (issued == null || issued.getYear() != source.year)
                continue;
            String quarter = "Q" + ((issued.getMonthValue() + 2) / 3);
            String item = text("LedgerBudgetItem", i);
            String fund = text("LedgerFund", i);
            String merchant = text("LedgerCardMerchant", i);
            if ((period.startsWith("Q") && !period.equals(quarter))
                    || (period.equals("YTD") && issued.isAfter(cutoff))
                    || !accepts("Budget", item) || !accepts("Fund", fund)
                    || !accepts("Merchant", merchant))
                continue;
            boolean receipt = net(i).signum() > 0;
            boolean reversed = receipt && !issued.isAfter(cutoff)
                    && !text("LedgerReversalDate", i).isBlank() && unmatched(i);
            var movements = new ArrayList<Map<String, BigDecimal>>();
            var totals = new HashMap<String, BigDecimal>();
            for (int n = 1; n <= 4; n++)
            {
                var movement = timing(i, "Split" + n, receipt, reversed, settlements.contains(i + 1));
                movements.add(movement);
                movement.forEach((key, value) -> totals.merge(key, value, BigDecimal::add));
            }
            String type = "";
            for (String key : List.of("Receivable", "Deferred", "Prepaid", "Payable"))
            {
                if (totals.getOrDefault(key, ZERO).signum() != 0)
                {
                    type = source.text("BalanceType" + key);
                    if (type.isBlank())
                        type = key;
                    break;
                }
            }
            if (!accepts("BalanceType", type))
                continue;
            boolean now = bankNow(i);
            boolean recognized = source.matches(fields("LedgerRecognitionTiming").get(i), "CurrentTiming");
            for (int n = 1; n <= 4; n++)
            {
                String part = "Split" + n;
                var amount = signed(part, i);
                String expense = text(part + "Expense", i);
                String revenue = text(part + "Revenue", i);
                String function = text(part + "Function", i);
                if (amount.signum() == 0 || (expense.isEmpty() ? !accepts("Revenue", revenue)
                        : !accepts("Expense", expense) || !accepts("Function", function)))
                    continue;
                var cash = now ? amount : ZERO;
                var income = recognized ? amount : ZERO;
                total = total.add(amount);
                bank = bank.add(cash);
                budget = budget.add(income);
                var balance = movements.get(n - 1).values().stream().reduce(ZERO, BigDecimal::add);
                amounts.put("TransactionAmount_" + lines.size(), amount);
                amounts.put("TransactionBank_" + lines.size(), cash);
                amounts.put("TransactionBudget_" + lines.size(), income);
                amounts.put("TransactionBalance_" + lines.size(), balance);
                lines.add(row(quarter, fields(part + "Amount").get(i), issued, text("LedgerReference", i),
                        text("LedgerPayee", i), text("LedgerNotes", i), revenue + expense,
                        item, fund, function, amount, cash, income, balance, type, merchant));
            }
        }
        lines.add(row("Total", "", "", "", "", "", "", "", "", "", total, bank, budget, "", "", ""));
        amounts.put("TransactionTotal", total);
        amounts.put("TransactionBankTotal", bank);
        amounts.put("TransactionBudgetTotal", budget);
        return new Result(List.copyOf(lines), Map.copyOf(amounts), List.of());
    }

    /**
     * Groups referenced payments in first-occurrence order. Opening items are
     * independent of ledger references, even when a number has been reused.
     * @param outstandingOnly omit cleared and reversed groups when true
     * @return unresolved carryovers and current bank payments through the cutoff
     */
    Result payments(boolean outstandingOnly)
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var warnings = new ArrayList<String>();
        lines.add(row("Source", "Account", "Reference", "Issued", "Cleared", "Payee", "Notes", "Amount", "Status"));
        for (int i = 0; i < fields("CarryAmount").size(); i++)
        {
            var amount = source.number(fields("CarryAmount").get(i));
            if (amount.signum() == 0)
                continue;
            var reversed = source.checkedDate(fields("CarryReversalDate").get(i));
            var cleared = source.checkedDate(fields("CarryClearingDate").get(i));
            var resolved = reversed != null ? reversed : cleared;
            if (resolved != null && !resolved.isAfter(cutoff))
                continue;
            amounts.put("PaymentAmount_" + lines.size(), amount);
            lines.add(row(fields("CarryAmount").get(i), text("CarryAccount", i), text("CarryReference", i),
                    source.checkedDate(fields("CarryIssueDate").get(i)), cleared, text("CarryPayee", i),
                    text("CarryNotes", i), amount, "Outstanding"));
        }
        var groups = new LinkedHashMap<String, List<Integer>>();
        for (int i = 0; i < fields("LedgerIssueDate").size(); i++)
        {
            String reference = text("LedgerReference", i);
            if (reference.isBlank() || !bankNow(i))
                continue;
            var issued = source.checkedDate(fields("LedgerIssueDate").get(i));
            if (issued == null || issued.getYear() != source.year || issued.isAfter(cutoff))
                continue;
            if (net(i).signum() < 0)
                groups.computeIfAbsent(reference.toUpperCase(Locale.ROOT), ignored -> new ArrayList<>()).add(i);
        }
        int group = 0;
        for (var entries : groups.values())
        {
            int first = entries.getFirst();
            var notes = new LinkedHashSet<String>();
            var keys = new StringJoiner(",");
            var amount = ZERO;
            for (int i : entries)
            {
                keys.add(fields("LedgerReference").get(i));
                if (!text("LedgerNotes", i).isBlank())
                    notes.add(text("LedgerNotes", i));
                for (String field : List.of("LedgerAccount", "LedgerPayee", "LedgerIssueDate",
                                            "LedgerClearingDate", "LedgerReversalDate"))
                {
                    boolean same = field.endsWith("Date")
                            ? Objects.equals(source.checkedDate(fields(field).get(first)),
                                             source.checkedDate(fields(field).get(i)))
                            : text(field, first).strip().equalsIgnoreCase(text(field, i).strip());
                    if (!same)
                        warnings.add("Conflicting " + fields(field).get(first) + " and " + fields(field).get(i));
                }
                for (int n = 1; n <= 4; n++)
                    amount = amount.add(signed("Split" + n, i));
            }
            var cleared = source.checkedDate(fields("LedgerClearingDate").get(first));
            var reversed = source.checkedDate(fields("LedgerReversalDate").get(first));
            String status = reversed != null && !reversed.isAfter(cutoff) ? "Reversed"
                    : cleared != null && !cleared.isAfter(cutoff) ? "Cleared" : "Outstanding";
            if (outstandingOnly && !status.equals("Outstanding"))
                continue;
            if (outstandingOnly)
                amounts.put("PaymentAmount_" + lines.size(), amount);
            else
                amounts.put("GroupedPayment_" + (++group), amount);
            lines.add(row(keys, text("LedgerAccount", first), text("LedgerReference", first),
                    source.checkedDate(fields("LedgerIssueDate").get(first)), cleared,
                    text("LedgerPayee", first), String.join(", ", notes), amount, status));
        }
        return new Result(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
    }

    /**
     * Prints the nonfinancial custody list. A blank count or value leaves unit
     * value blank, while an explicit zero count produces a numeric zero.
     * @return entered supply records and calculated unit values
     */
    Result supplies()
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var columns = List.of("Acquired", "Description", "Count", "Value", "UnitValue",
                "Guardian", "Email", "Phone", "CustodyDate", "Confirmed", "Returned",
                "Notes", "RemovalApprover", "RemovalReason", "Removed", "AdditionalNotes");
        lines.add("Item\t" + String.join("\t", columns));
        for (int i = 0; i < fields("SupplyCount").size(); i++)
        {
            var values = new ArrayList<Object>();
            values.add(i + 1);
            boolean entered = false;
            for (String column : columns)
            {
                String key = fields("Supply" + column).get(i);
                if (column.equals("UnitValue"))
                {
                    var price = unitValue(i);
                    if (price != null)
                        amounts.put(key, price);
                    values.add(price);
                }
                else
                {
                    String value = source.text(key);
                    entered |= !value.isBlank();
                    values.add(value);
                }
            }
            if (entered)
                lines.add(row(values.toArray()));
        }
        return new Result(List.copyOf(lines), Map.copyOf(amounts), List.of());
    }

    /**
     * Divides approximate lot value by the recorded count before any removal.
     * @param i zero-based supply position
     * @return rounded unit value or null when an operand is absent
     */
    private BigDecimal unitValue(int i)
    {
        String count = fields("SupplyCount").get(i);
        String value = fields("SupplyValue").get(i);
        if (source.text(count).isBlank() || source.text(value).isBlank())
            return null;
        var units = source.number(count);
        return units.signum() == 0 ? ZERO : source.number(value).divide(units, 2, java.math.RoundingMode.HALF_UP);
    }

}
