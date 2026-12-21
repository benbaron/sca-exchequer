package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Read-only views over entered ledger splits and carried items. */
final class AccountingRegisters
{
    private final AccountingSchedules source;
    private final LocalDate cutoff;

    /**
     * Captures the period without requiring bank statements or annual plans.
     * @param source symbolic register inputs
     */
    AccountingRegisters(AccountingSchedules source)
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
    record RegisterOutput(List<String> lines, Map<String, BigDecimal> amounts, List<String> warnings)
    {
    }

    /**
     * Keeps each record on one line even when the notes contain tabs or line breaks.
     * @param values ordered columns
     * @return printable tab-separated row
     */
    static String formatRow(Object... values)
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
    private String readText(String field, int i)
    {
        return source.readText(getFields(field).get(i));
    }

    /**
     * Applies the ledger sign convention to a split.
     * @param part split prefix
     * @param i zero-based transaction
     * @return signed amount
     */
    private BigDecimal calculateSignedAmount(String part, int i)
    {
        var value = source.readNumber(getFields(part + "Amount").get(i));
        return readText(part + "Expense", i).isEmpty() ? value : value.negate();
    }

    /**
     * Determines whether this transaction affects the bank now.
     * @param i zero-based transaction
     * @return true for current bank timing without a net bad-debt posting
     */
    private boolean affectsCurrentBank(int i)
    {
        return source.matchesSetting(getFields("LedgerBankTiming").get(i), "CurrentTiming") &&
                calculateBadDebt(i).signum() == 0;
    }

    /**
     * Totals signed bad-debt splits independently of transaction timing.
     * @param i zero-based ledger index
     * @return signed write-off
     */
    private BigDecimal calculateBadDebt(int i)
    {
        var debt = ZERO;
        for (int n = 1; n <= 4; n++)
            if (source.matchesSetting(getFields("Split" + n + "Expense").get(i), "ExpenseLabelBadDebt"))
                debt = debt.add(calculateSignedAmount("Split" + n, i));
        return debt;
    }

    /**
     * Matches an optional case-insensitive selection.
     * @param filter filter suffix
     * @param value candidate text
     * @return true for a blank selection or a match
     */
    private boolean matchesFilter(String filter, String value)
    {
        String selected = source.readText("Filter" + filter);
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
    private Map<String, BigDecimal> calculateTimingAmounts(int i, String part, boolean receipt,
                                                           boolean reversed, boolean linked)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        var value = calculateSignedAmount(part, i);
        String expense = getFields(part + "Expense").get(i);
        String revenue = getFields(part + "Revenue").get(i);
        boolean special = source.matchesSetting(expense, "ExpenseLabelAdvance")
                || source.matchesSetting(expense, "ExpenseLabelSecurityDeposit")
                || source.matchesSetting(expense, "ExpenseLabelTaxRemitted")
                || source.matchesSetting(revenue, "RevenueLabelAdvanceReturned")
                || source.matchesSetting(revenue, "RevenueLabelDepositReturned")
                || source.matchesSetting(revenue, "RevenueLabelTaxCollected");
        String bank = getFields("LedgerBankTiming").get(i);
        String budget = getFields("LedgerRecognitionTiming").get(i);
        if (reversed)
            result.put("Receivable", value);
        if (special)
            return result;
        if (!reversed)
        {
            if (source.matchesSetting(bank, "FutureTiming") &&
                (receipt || readText("LedgerCardMerchant", i).isEmpty()))
                result.put(receipt ? "Receivable" : "Payable", receipt ? value : value.negate());
            else if (source.matchesSetting(budget, "PreviousTiming"))
                result.put(receipt ? "Receivable" : "Payable", receipt ? value.negate() : value);
        }
        if (linked)
            result.remove("Payable");
        if (source.matchesSetting(bank, "PreviousTiming"))
            result.put(receipt ? "Deferred" : "Prepaid", receipt ? value.negate() : value);
        else if (source.matchesSetting(budget, "FutureTiming"))
            result.put(receipt ? "Deferred" : "Prepaid", receipt ? value : value.negate());
        return result;
    }

    /**
     * Sums the full transaction before any register filter is applied.
     * @param i zero-based ledger index
     * @return signed transaction value
     */
    private BigDecimal calculateNetAmount(int i)
    {
        var total = ZERO;
        for (int n = 1; n <= 4; n++)
            total = total.add(calculateSignedAmount("Split" + n, i));
        return total;
    }

    /**
     * Checks for a matching bad-debt entry through the reporting quarter.
     * @param i zero-based receipt index
     * @return true when the reversal creates a receivable
     */
    private boolean isUnmatched(int i)
    {
        for (int j = 0; j < getFields("LedgerIssueDate").size(); j++)
        {
            if (!readText("LedgerParty", i).equalsIgnoreCase(readText("LedgerParty", j))
                    || !readText("LedgerReference", i).equalsIgnoreCase(readText("LedgerReference", j)))
                continue;
            var date = source.readDate(getFields("LedgerIssueDate").get(j));
            if (date == null || date.getYear() != source.year || date.isAfter(cutoff))
                continue;
            if (calculateBadDebt(j).signum() != 0 &&
                calculateNetAmount(j).add(calculateNetAmount(i)).signum() == 0)
                return false;
        }
        return true;
    }

    /**
     * Lists each qualifying split once, retaining independent bank and budget timing.
     * @return selected splits and signed totals
     * @throws IllegalArgumentException for an unsupported period
     */
    RegisterOutput buildTransactionRegister()
    {
        String period = source.readText("FilterPeriod").toUpperCase(Locale.ROOT);
        if (!period.matches("|ALL|YTD|Q[1-4]"))
            throw new IllegalArgumentException("Use ALL, YTD or Q1 through Q4 for FilterPeriod");
        var lines = new ArrayList<String>();
        lines.add(formatRow("Quarter", "Source", "Issued", "Reference", "Payee", "Notes", "Category",
                            "Budget", "Fund", "Function", "Amount", "BankNow", "BudgetNow", "Balance",
                            "BalanceType", "Merchant"));
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var settlements = new HashSet<Integer>();
        for (String key : getFields("OtherLiabilitySettlement"))
            settlements.add(source.readNumber(key).intValueExact());
        var total = ZERO;
        var bank = ZERO;
        var budget = ZERO;
        for (int i = 0; i < getFields("LedgerIssueDate").size(); i++)
        {
            var issued = source.readDate(getFields("LedgerIssueDate").get(i));
            if (issued == null || issued.getYear() != source.year)
                continue;
            String quarter = "Q" + ((issued.getMonthValue() + 2) / 3);
            String item = readText("LedgerBudgetItem", i);
            String fund = readText("LedgerFund", i);
            String merchant = readText("LedgerCardMerchant", i);
            if ((period.startsWith("Q") && !period.equals(quarter))
                    || (period.equals("YTD") && issued.isAfter(cutoff))
                    || !matchesFilter("Budget", item) || !matchesFilter("Fund", fund)
                    || !matchesFilter("Merchant", merchant))
                continue;
            boolean receipt = calculateNetAmount(i).signum() > 0;
            boolean reversed = receipt && !issued.isAfter(cutoff)
                    && !readText("LedgerReversalDate", i).isBlank() && isUnmatched(i);
            var movements = new ArrayList<Map<String, BigDecimal>>();
            var totals = new HashMap<String, BigDecimal>();
            for (int n = 1; n <= 4; n++)
            {
                var movement = calculateTimingAmounts(i, "Split" + n, receipt, reversed,
                                                      settlements.contains(i + 1));
                movements.add(movement);
                movement.forEach((key, value) -> totals.merge(key, value, BigDecimal::add));
            }
            String type = "";
            for (String key : List.of("Receivable", "Deferred", "Prepaid", "Payable"))
            {
                if (totals.getOrDefault(key, ZERO).signum() != 0)
                {
                    type = source.readText("BalanceType" + key);
                    if (type.isBlank())
                        type = key;
                    break;
                }
            }
            if (!matchesFilter("BalanceType", type))
                continue;
            boolean now = affectsCurrentBank(i);
            boolean recognized =
                    source.matchesSetting(getFields("LedgerRecognitionTiming").get(i), "CurrentTiming");
            for (int n = 1; n <= 4; n++)
            {
                String part = "Split" + n;
                var amount = calculateSignedAmount(part, i);
                String expense = readText(part + "Expense", i);
                String revenue = readText(part + "Revenue", i);
                String function = readText(part + "Function", i);
                if (amount.signum() == 0 || (expense.isEmpty() ? !matchesFilter("Revenue", revenue)
                        : !matchesFilter("Expense", expense) || !matchesFilter("Function", function)))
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
                lines.add(formatRow(quarter, getFields(part + "Amount").get(i), issued,
                                    readText("LedgerReference", i), readText("LedgerPayee", i),
                                    readText("LedgerNotes", i), revenue + expense, item, fund, function,
                                    amount, cash, income, balance, type, merchant));
            }
        }
        lines.add(formatRow("Total", "", "", "", "", "", "", "", "", "", total, bank, budget, "", "", ""));
        amounts.put("TransactionTotal", total);
        amounts.put("TransactionBankTotal", bank);
        amounts.put("TransactionBudgetTotal", budget);
        return new RegisterOutput(List.copyOf(lines), Map.copyOf(amounts), List.of());
    }

    /**
     * Groups referenced payments in first-occurrence order. Opening items are
     * independent of ledger references, even when a number has been reused.
     * @param outstandingOnly omit cleared and reversed groups when true
     * @return unresolved carryovers and current bank payments through the cutoff
     */
    RegisterOutput buildPaymentRegister(boolean outstandingOnly)
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var warnings = new ArrayList<String>();
        lines.add(formatRow("Source", "Account", "Reference", "Issued", "Cleared", "Payee", "Notes", "Amount",
                            "Status"));
        for (int i = 0; i < getFields("CarryAmount").size(); i++)
        {
            var amount = source.readNumber(getFields("CarryAmount").get(i));
            if (amount.signum() == 0)
                continue;
            var reversed = source.readDate(getFields("CarryReversalDate").get(i));
            var cleared = source.readDate(getFields("CarryClearingDate").get(i));
            var resolved = reversed != null ? reversed : cleared;
            if (resolved != null && !resolved.isAfter(cutoff))
                continue;
            amounts.put("PaymentAmount_" + lines.size(), amount);
            lines.add(formatRow(getFields("CarryAmount").get(i), readText("CarryAccount", i),
                                readText("CarryReference", i),
                                source.readDate(getFields("CarryIssueDate").get(i)), cleared,
                                readText("CarryPayee", i), readText("CarryNotes", i), amount, "Outstanding"));
        }
        var groups = new LinkedHashMap<String, List<Integer>>();
        for (int i = 0; i < getFields("LedgerIssueDate").size(); i++)
        {
            String reference = readText("LedgerReference", i);
            if (reference.isBlank() || !affectsCurrentBank(i))
                continue;
            var issued = source.readDate(getFields("LedgerIssueDate").get(i));
            if (issued == null || issued.getYear() != source.year || issued.isAfter(cutoff))
                continue;
            if (calculateNetAmount(i).signum() < 0)
                groups.computeIfAbsent(reference.toUpperCase(Locale.ROOT), ignored -> new ArrayList<>())
                        .add(i);
        }
        int group = 0;
        for (var entries : groups.values())
        {
            int first = entries.get(0);
            var notes = new LinkedHashSet<String>();
            var keys = new StringJoiner(",");
            var amount = ZERO;
            for (int i : entries)
            {
                keys.add(getFields("LedgerReference").get(i));
                if (!readText("LedgerNotes", i).isBlank())
                    notes.add(readText("LedgerNotes", i));
                for (String field : List.of("LedgerAccount", "LedgerPayee", "LedgerIssueDate",
                                            "LedgerClearingDate", "LedgerReversalDate"))
                {
                    boolean same = field.endsWith("Date")
                            ? Objects.equals(source.readDate(getFields(field).get(first)),
                                             source.readDate(getFields(field).get(i)))
                            : readText(field, first).strip().equalsIgnoreCase(readText(field, i).strip());
                    if (!same)
                        warnings.add("Conflicting " + getFields(field).get(first) + " and " +
                                     getFields(field).get(i));
                }
                for (int n = 1; n <= 4; n++)
                    amount = amount.add(calculateSignedAmount("Split" + n, i));
            }
            var cleared = source.readDate(getFields("LedgerClearingDate").get(first));
            var reversed = source.readDate(getFields("LedgerReversalDate").get(first));
            String status = reversed != null && !reversed.isAfter(cutoff) ? "Reversed"
                    : cleared != null && !cleared.isAfter(cutoff) ? "Cleared" : "Outstanding";
            if (outstandingOnly && !status.equals("Outstanding"))
                continue;
            if (outstandingOnly)
                amounts.put("PaymentAmount_" + lines.size(), amount);
            else
                amounts.put("GroupedPayment_" + (++group), amount);
            lines.add(formatRow(keys, readText("LedgerAccount", first), readText("LedgerReference", first),
                    source.readDate(getFields("LedgerIssueDate").get(first)), cleared,
                    readText("LedgerPayee", first), String.join(", ", notes), amount, status));
        }
        return new RegisterOutput(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
    }

    /**
     * Prints the nonfinancial custody list. A blank count or value leaves unit
     * value blank, while an explicit zero count produces a numeric zero.
     * @return entered supply records and calculated unit values
     */
    RegisterOutput buildSupplyRegister()
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var columns = List.of("Acquired", "Description", "Count", "Value", "UnitValue",
                "Guardian", "Email", "Phone", "CustodyDate", "Confirmed", "Returned",
                "Notes", "RemovalApprover", "RemovalReason", "Removed", "AdditionalNotes");
        lines.add("Item\t" + String.join("\t", columns));
        for (int i = 0; i < getFields("SupplyCount").size(); i++)
        {
            var values = new ArrayList<Object>();
            values.add(i + 1);
            boolean entered = false;
            for (String column : columns)
            {
                String key = getFields("Supply" + column).get(i);
                if (column.equals("UnitValue"))
                {
                    var price = calculateUnitValue(i);
                    if (price != null)
                        amounts.put(key, price);
                    values.add(price);
                }
                else
                {
                    String value = source.readText(key);
                    entered |= !value.isBlank();
                    values.add(value);
                }
            }
            if (entered)
                lines.add(formatRow(values.toArray()));
        }
        return new RegisterOutput(List.copyOf(lines), Map.copyOf(amounts), List.of());
    }

    /**
     * Divides approximate lot value by the recorded count before any removal.
     * @param i zero-based supply position
     * @return rounded unit value or null when an operand is absent
     */
    private BigDecimal calculateUnitValue(int i)
    {
        String count = getFields("SupplyCount").get(i);
        String value = getFields("SupplyValue").get(i);
        if (source.readText(count).isBlank() || source.readText(value).isBlank())
            return null;
        var units = source.readNumber(count);
        return units.signum() == 0
                ? ZERO
                : source.readNumber(value).divide(units, 2, java.math.RoundingMode.HALF_UP);
    }

}
