package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Income and expense support forms in workbook order. Each row represents one transaction. */
enum CategorySchedules
{
    DonationsReceived("Revenue", "Donations"),
    OtherIncome("Revenue", "OtherIncome"),
    Advertising("Expense", "Advertising"),
    BadDebt("Expense", "BadDebt"),
    Honoraria("Expense", "Honoraria"),
    Insurance("Expense", "Insurance"),
    OtherExpenses("Expense", "OtherExpenses"),
    DonationsPaid("Expense", "Donations");

    private final String side;
    private final String label;

    /**
     * Resolves the transaction side and category through the configured labels.
     * @param side revenue or expense classification
     * @param category symbolic category suffix
     */
    CategorySchedules(String side, String category)
    {
        this.side = side;
        this.label = side + "Label" + category;
    }

    /**
     * Places qualifying opening reversals before current ledger detail.
     * @param input reporting period, labels and source transactions
     * @param ledger signed splits and calculated recognition and reversal flags
     * @return printable rows and numeric form bindings
     */
    static AccountingRegisters.RegisterOutput buildCategorySchedules(AccountingSchedules input, Map<String, BigDecimal> ledger)
    {
        var lines = new ArrayList<String>();
        var warnings = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        lines.add(AccountingRegisters.formatRow("Schedule", "Sources", "Date", "Party", "Notes", "Amount"));
        for (var category : values())
        {
            int firstDetailLine = lines.size();
            var total = ZERO;
            if (category == OtherIncome || category == BadDebt)
            {
                for (int openingItemIndex = 0; openingItemIndex < getFields("CarryAmount").size();
                     openingItemIndex++)
                {
                    String openingAmountField = getFields("CarryAmount").get(openingItemIndex);
                    var amount = input.readNumber(openingAmountField);
                    if (amount.signum() != (category == OtherIncome ? -1 : 1))
                        continue;
                    var reversed = input.readDate(getFields("CarryReversalDate").get(openingItemIndex));
                    if (reversed == null || reversed.getMonthValue() > input.reportingQuarter * 3 ||
                        input.readText(getFields("CarryAccount").get(openingItemIndex))
                                .equalsIgnoreCase(input.readText("AccountName_10")))
                        continue;
                    if (category == BadDebt && openingItemIndex == 0)
                        warnings.add("Workbook may skip " + openingAmountField +
                                     " in SupportBadDebt. Included once for review.");
                    if (reversed.getYear() != input.reportingYear)
                        warnings.add(
                                openingAmountField +
                                " reversal year differs from ReportingYear. Verify the month-based selection.");
                    amounts.put(getFields("Support" + category).get(lines.size() - firstDetailLine),
                                amount.abs());
                    lines.add(AccountingRegisters.formatRow(
                            category, openingAmountField, reversed,
                            input.readText(getFields("CarryPayee").get(openingItemIndex)),
                            input.readText(getFields("CarryNotes").get(openingItemIndex)), amount.abs()));
                    total = total.add(amount.abs());
                }
            }
            for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
                 transactionIndex++)
            {
                if (ledger.get(getFields("LedgerActive").get(transactionIndex)).signum() == 0 ||
                    ledger.get(getFields("LedgerCurrentRecognition").get(transactionIndex)).signum() == 0)
                    continue;
                var sources = new StringJoiner(", ");
                var amount = category.calculateTransactionAmount(input, ledger, transactionIndex, sources);
                if (amount.signum() == 0)
                    continue;
                amounts.put(getFields("Support" + category).get(lines.size() - firstDetailLine), amount);
                lines.add(AccountingRegisters.formatRow(
                        category, sources, input.readDate(getFields("LedgerIssueDate").get(transactionIndex)),
                        input.readText(getFields("LedgerPayee").get(transactionIndex)),
                        input.readText(getFields("LedgerNotes").get(transactionIndex)), amount));
                total = total.add(amount);
            }
            amounts.put("Support" + category + "Total", total);
            lines.add(AccountingRegisters.formatRow(category, "Total", "", "", "", total));
        }
        return new AccountingRegisters.RegisterOutput(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
    }

    /**
     * Combines matching splits before suppressing zero rows. Other income reverses the
     * ledger sign on this form, as do the expense schedules. Donations received retain it.
     * @param input named classifications and merchant relationship
     * @param ledger signed split amounts
     * @param transactionIndex zero-based transaction index
     * @param sources contributing input names for the printed trace
     * @return amount in the support form's sign convention
     */
    private BigDecimal calculateTransactionAmount(AccountingSchedules input, Map<String, BigDecimal> ledger,
                                                  int transactionIndex, StringJoiner sources)
    {
        var amount = ZERO;
        for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
        {
            String prefix = "Split" + splitNumber;
            String field = getFields(prefix + side).get(transactionIndex);
            var signed = ledger.get(getFields(prefix + "Signed").get(transactionIndex));
            if (signed.signum() == 0)
                continue;
            if (input.matchesSetting(field, label) || (this == DonationsPaid &&
                    input.matchesSetting(field, "ExpenseLabelMerchantRemittance") &&
                    input.readNumber("MerchantSameEntity").signum() == 0))
            {
                sources.add(getFields(prefix + "Amount").get(transactionIndex));
                amount = amount.add(signed);
            }
        }
        return this == DonationsReceived ? amount : amount.negate();
    }
}
