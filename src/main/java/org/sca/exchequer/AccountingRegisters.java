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
        cutoff = YearMonth.of(source.reportingYear, source.reportingQuarter * 3).atEndOfMonth();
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
     * @param rowIndex zero-based entry
     * @return text or an empty string
     */
    private String readText(String field, int rowIndex)
    {
        return source.readText(getFields(field).get(rowIndex));
    }

    /**
     * Applies the ledger sign convention to a split.
     * @param splitPrefix split prefix
     * @param transactionIndex zero-based transaction
     * @return signed amount
     */
    private BigDecimal calculateSignedAmount(String splitPrefix, int transactionIndex)
    {
        var splitAmount = source.readNumber(getFields(splitPrefix + "Amount").get(transactionIndex));
        return readText(splitPrefix + "Expense", transactionIndex).isEmpty() ? splitAmount
                                                                               : splitAmount.negate();
    }

    /**
     * Determines whether this transaction affects the bank now.
     * @param transactionIndex zero-based transaction
     * @return true for current bank timing without a net bad-debt posting
     */
    private boolean affectsCurrentBank(int transactionIndex)
    {
        return source.matchesSetting(getFields("LedgerBankTiming").get(transactionIndex), "CurrentTiming") &&
                calculateBadDebt(transactionIndex).signum() == 0;
    }

    /**
     * Totals signed bad-debt splits independently of transaction timing.
     * @param transactionIndex zero-based ledger index
     * @return signed write-off
     */
    private BigDecimal calculateBadDebt(int transactionIndex)
    {
        var badDebtAmount = ZERO;
        for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            if (source.matchesSetting(getFields("Split" + splitNumber + "Expense").get(transactionIndex),
                                      "ExpenseLabelBadDebt"))
                badDebtAmount =
                        badDebtAmount.add(calculateSignedAmount("Split" + splitNumber, transactionIndex));
        return badDebtAmount;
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
     * @param transactionIndex zero-based ledger index
     * @param splitPrefix split prefix
     * @param receipt true for a net receipt
     * @param reversed true for an unmatched reversed receipt
     * @param linked true for settlement of an opening obligation
     * @return signed movements by balance type
     */
    private Map<String, BigDecimal> calculateTimingAmounts(int transactionIndex, String splitPrefix,
                                                           boolean receipt, boolean reversed, boolean linked)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        var signedAmount = calculateSignedAmount(splitPrefix, transactionIndex);
        String expense = getFields(splitPrefix + "Expense").get(transactionIndex);
        String revenue = getFields(splitPrefix + "Revenue").get(transactionIndex);
        boolean special = source.matchesSetting(expense, "ExpenseLabelAdvance")
                || source.matchesSetting(expense, "ExpenseLabelSecurityDeposit")
                || source.matchesSetting(expense, "ExpenseLabelTaxRemitted")
                || source.matchesSetting(revenue, "RevenueLabelAdvanceReturned")
                || source.matchesSetting(revenue, "RevenueLabelDepositReturned")
                || source.matchesSetting(revenue, "RevenueLabelTaxCollected");
        String bankTimingField = getFields("LedgerBankTiming").get(transactionIndex);
        String recognitionTimingField = getFields("LedgerRecognitionTiming").get(transactionIndex);
        if (reversed)
            result.put("Receivable", signedAmount);
        if (special)
            return result;
        if (!reversed)
        {
            if (source.matchesSetting(bankTimingField, "FutureTiming") &&
                (receipt || readText("LedgerCardMerchant", transactionIndex).isEmpty()))
                result.put(receipt ? "Receivable" : "Payable",
                           receipt ? signedAmount : signedAmount.negate());
            else if (source.matchesSetting(recognitionTimingField, "PreviousTiming"))
                result.put(receipt ? "Receivable" : "Payable",
                           receipt ? signedAmount.negate() : signedAmount);
        }
        if (linked)
            result.remove("Payable");
        if (source.matchesSetting(bankTimingField, "PreviousTiming"))
            result.put(receipt ? "Deferred" : "Prepaid", receipt ? signedAmount.negate() : signedAmount);
        else if (source.matchesSetting(recognitionTimingField, "FutureTiming"))
            result.put(receipt ? "Deferred" : "Prepaid", receipt ? signedAmount : signedAmount.negate());
        return result;
    }

    /**
     * Sums the full transaction before any register filter is applied.
     * @param transactionIndex zero-based ledger index
     * @return signed transaction value
     */
    private BigDecimal calculateNetAmount(int transactionIndex)
    {
        var total = ZERO;
        for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            total = total.add(calculateSignedAmount("Split" + splitNumber, transactionIndex));
        return total;
    }

    /**
     * Checks for a matching bad-debt entry through the reporting quarter.
     * @param transactionIndex zero-based receipt index
     * @return true when the reversal creates a receivable
     */
    private boolean isUnmatched(int transactionIndex)
    {
        for (int candidateIndex = 0; candidateIndex < getFields("LedgerIssueDate").size(); candidateIndex++)
        {
            if (!readText("LedgerParty", transactionIndex)
                         .equalsIgnoreCase(readText("LedgerParty", candidateIndex)) ||
                !readText("LedgerReference", transactionIndex)
                         .equalsIgnoreCase(readText("LedgerReference", candidateIndex)))
                continue;
            var date = source.readDate(getFields("LedgerIssueDate").get(candidateIndex));
            if (date == null || date.getYear() != source.reportingYear || date.isAfter(cutoff))
                continue;
            if (calculateBadDebt(candidateIndex).signum() != 0 &&
                calculateNetAmount(candidateIndex).add(calculateNetAmount(transactionIndex)).signum() == 0)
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
        for (String fieldName : getFields("OtherLiabilitySettlement"))
            settlements.add(source.readNumber(fieldName).intValueExact());
        var total = ZERO;
        var bankTotal = ZERO;
        var budgetTotal = ZERO;
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            var issued = source.readDate(getFields("LedgerIssueDate").get(transactionIndex));
            if (issued == null || issued.getYear() != source.reportingYear)
                continue;
            String quarter = "Q" + ((issued.getMonthValue() + 2) / 3);
            String budgetItem = readText("LedgerBudgetItem", transactionIndex);
            String fund = readText("LedgerFund", transactionIndex);
            String merchant = readText("LedgerCardMerchant", transactionIndex);
            if ((period.startsWith("Q") && !period.equals(quarter))
                    || (period.equals("YTD") && issued.isAfter(cutoff))
                    || !matchesFilter("Budget", budgetItem) || !matchesFilter("Fund", fund)
                    || !matchesFilter("Merchant", merchant))
                continue;
            boolean receipt = calculateNetAmount(transactionIndex).signum() > 0;
            boolean reversed = receipt && !issued.isAfter(cutoff) &&
                               !readText("LedgerReversalDate", transactionIndex).isBlank() &&
                               isUnmatched(transactionIndex);
            var splitMovements = new ArrayList<Map<String, BigDecimal>>();
            var movementTotals = new HashMap<String, BigDecimal>();
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                var movement = calculateTimingAmounts(transactionIndex, "Split" + splitNumber, receipt,
                                                      reversed, settlements.contains(transactionIndex + 1));
                splitMovements.add(movement);
                movement.forEach(
                        (movementType, value) -> movementTotals.merge(movementType, value, BigDecimal::add));
            }
            String balanceType = "";
            for (String balanceCategory : List.of("Receivable", "Deferred", "Prepaid", "Payable"))
            {
                if (movementTotals.getOrDefault(balanceCategory, ZERO).signum() != 0)
                {
                    balanceType = source.readText("BalanceType" + balanceCategory);
                    if (balanceType.isBlank())
                        balanceType = balanceCategory;
                    break;
                }
            }
            if (!matchesFilter("BalanceType", balanceType))
                continue;
            boolean affectsBankNow = affectsCurrentBank(transactionIndex);
            boolean recognized = source.matchesSetting(
                    getFields("LedgerRecognitionTiming").get(transactionIndex), "CurrentTiming");
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String splitPrefix = "Split" + splitNumber;
                var amount = calculateSignedAmount(splitPrefix, transactionIndex);
                String expense = readText(splitPrefix + "Expense", transactionIndex);
                String revenue = readText(splitPrefix + "Revenue", transactionIndex);
                String function = readText(splitPrefix + "Function", transactionIndex);
                if (amount.signum() == 0 || (expense.isEmpty() ? !matchesFilter("Revenue", revenue)
                        : !matchesFilter("Expense", expense) || !matchesFilter("Function", function)))
                    continue;
                var cash = affectsBankNow ? amount : ZERO;
                var income = recognized ? amount : ZERO;
                total = total.add(amount);
                bankTotal = bankTotal.add(cash);
                budgetTotal = budgetTotal.add(income);
                var balance =
                        splitMovements.get(splitNumber - 1).values().stream().reduce(ZERO, BigDecimal::add);
                amounts.put("TransactionAmount_" + lines.size(), amount);
                amounts.put("TransactionBank_" + lines.size(), cash);
                amounts.put("TransactionBudget_" + lines.size(), income);
                amounts.put("TransactionBalance_" + lines.size(), balance);
                lines.add(formatRow(quarter, getFields(splitPrefix + "Amount").get(transactionIndex), issued,
                                    readText("LedgerReference", transactionIndex),
                                    readText("LedgerPayee", transactionIndex),
                                    readText("LedgerNotes", transactionIndex), revenue + expense, budgetItem,
                                    fund, function, amount, cash, income, balance, balanceType, merchant));
            }
        }
        lines.add(formatRow("Total", "", "", "", "", "", "", "", "", "", total, bankTotal, budgetTotal, "",
                            "", ""));
        amounts.put("TransactionTotal", total);
        amounts.put("TransactionBankTotal", bankTotal);
        amounts.put("TransactionBudgetTotal", budgetTotal);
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
        for (int openingItemIndex = 0; openingItemIndex < getFields("CarryAmount").size(); openingItemIndex++)
        {
            var amount = source.readNumber(getFields("CarryAmount").get(openingItemIndex));
            if (amount.signum() == 0)
                continue;
            var reversed = source.readDate(getFields("CarryReversalDate").get(openingItemIndex));
            var cleared = source.readDate(getFields("CarryClearingDate").get(openingItemIndex));
            var resolved = reversed != null ? reversed : cleared;
            if (resolved != null && !resolved.isAfter(cutoff))
                continue;
            amounts.put("PaymentAmount_" + lines.size(), amount);
            lines.add(formatRow(getFields("CarryAmount").get(openingItemIndex),
                                readText("CarryAccount", openingItemIndex),
                                readText("CarryReference", openingItemIndex),
                                source.readDate(getFields("CarryIssueDate").get(openingItemIndex)), cleared,
                                readText("CarryPayee", openingItemIndex),
                                readText("CarryNotes", openingItemIndex), amount, "Outstanding"));
        }
        var paymentGroups = new LinkedHashMap<String, List<Integer>>();
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            String reference = readText("LedgerReference", transactionIndex);
            if (reference.isBlank() || !affectsCurrentBank(transactionIndex))
                continue;
            var issued = source.readDate(getFields("LedgerIssueDate").get(transactionIndex));
            if (issued == null || issued.getYear() != source.reportingYear || issued.isAfter(cutoff))
                continue;
            if (calculateNetAmount(transactionIndex).signum() < 0)
                paymentGroups
                        .computeIfAbsent(reference.toUpperCase(Locale.ROOT), ignored -> new ArrayList<>())
                        .add(transactionIndex);
        }
        int paymentNumber = 0;
        for (var transactionIndices : paymentGroups.values())
        {
            int firstTransactionIndex = transactionIndices.get(0);
            var notes = new LinkedHashSet<String>();
            var keys = new StringJoiner(",");
            var paymentAmount = ZERO;
            for (int transactionIndex : transactionIndices)
            {
                keys.add(getFields("LedgerReference").get(transactionIndex));
                if (!readText("LedgerNotes", transactionIndex).isBlank())
                    notes.add(readText("LedgerNotes", transactionIndex));
                for (String field : List.of("LedgerAccount", "LedgerPayee", "LedgerIssueDate",
                                            "LedgerClearingDate", "LedgerReversalDate"))
                {
                    boolean same =
                            field.endsWith("Date")
                                    ? Objects.equals(
                                              source.readDate(getFields(field).get(firstTransactionIndex)),
                                              source.readDate(getFields(field).get(transactionIndex)))
                                    : readText(field, firstTransactionIndex)
                                              .strip()
                                              .equalsIgnoreCase(readText(field, transactionIndex).strip());
                    if (!same)
                        warnings.add("Conflicting " + getFields(field).get(firstTransactionIndex) + " and " +
                                     getFields(field).get(transactionIndex));
                }
                for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
                    paymentAmount =
                            paymentAmount.add(calculateSignedAmount("Split" + splitNumber, transactionIndex));
            }
            var cleared = source.readDate(getFields("LedgerClearingDate").get(firstTransactionIndex));
            var reversed = source.readDate(getFields("LedgerReversalDate").get(firstTransactionIndex));
            String status = reversed != null && !reversed.isAfter(cutoff) ? "Reversed"
                    : cleared != null && !cleared.isAfter(cutoff) ? "Cleared" : "Outstanding";
            if (outstandingOnly && !status.equals("Outstanding"))
                continue;
            if (outstandingOnly)
                amounts.put("PaymentAmount_" + lines.size(), paymentAmount);
            else
                amounts.put("GroupedPayment_" + (++paymentNumber), paymentAmount);
            lines.add(formatRow(keys, readText("LedgerAccount", firstTransactionIndex),
                                readText("LedgerReference", firstTransactionIndex),
                                source.readDate(getFields("LedgerIssueDate").get(firstTransactionIndex)),
                                cleared, readText("LedgerPayee", firstTransactionIndex),
                                String.join(", ", notes), paymentAmount, status));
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
        for (int supplyIndex = 0; supplyIndex < getFields("SupplyCount").size(); supplyIndex++)
        {
            var values = new ArrayList<Object>();
            values.add(supplyIndex + 1);
            boolean entered = false;
            for (String column : columns)
            {
                String fieldName = getFields("Supply" + column).get(supplyIndex);
                if (column.equals("UnitValue"))
                {
                    var price = calculateUnitValue(supplyIndex);
                    if (price != null)
                        amounts.put(fieldName, price);
                    values.add(price);
                }
                else
                {
                    String value = source.readText(fieldName);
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
     * @param supplyIndex zero-based supply position
     * @return rounded unit value or null when an operand is absent
     */
    private BigDecimal calculateUnitValue(int supplyIndex)
    {
        String supplyCountField = getFields("SupplyCount").get(supplyIndex);
        String supplyValueField = getFields("SupplyValue").get(supplyIndex);
        if (source.readText(supplyCountField).isBlank() || source.readText(supplyValueField).isBlank())
            return null;
        var units = source.readNumber(supplyCountField);
        return units.signum() == 0
                ? ZERO
                : source.readNumber(supplyValueField).divide(units, 2, java.math.RoundingMode.HALF_UP);
    }

}
