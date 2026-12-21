package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.fields;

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
    static Registers.Result render(Schedules input, Map<String, BigDecimal> ledger)
    {
        var lines = new ArrayList<String>();
        var warnings = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        lines.add(Registers.row("Schedule", "Sources", "Date", "Party", "Notes", "Amount"));
        for (var category : values())
        {
            int first = lines.size();
            var total = ZERO;
            if (category == OtherIncome || category == BadDebt)
            {
                for (int i = 0; i < fields("CarryAmount").size(); i++)
                {
                    String key = fields("CarryAmount").get(i);
                    var amount = input.number(key);
                    if (amount.signum() != (category == OtherIncome ? -1 : 1))
                        continue;
                    var reversed = input.checkedDate(fields("CarryReversalDate").get(i));
                    if (reversed == null || reversed.getMonthValue() > input.quarter * 3 ||
                            input.text(fields("CarryAccount").get(i)).equalsIgnoreCase(input.text("AccountName_10")))
                        continue;
                    if (category == BadDebt && i == 0)
                        warnings.add("Workbook may skip " + key + " in SupportBadDebt. Included once for review.");
                    if (reversed.getYear() != input.year)
                        warnings.add(key + " reversal year differs from ReportingYear. Verify the month-based selection.");
                    amounts.put(fields("Support" + category).get(lines.size() - first), amount.abs());
                    lines.add(Registers.row(category, key, reversed, input.text(fields("CarryPayee").get(i)),
                            input.text(fields("CarryNotes").get(i)), amount.abs()));
                    total = total.add(amount.abs());
                }
            }
            for (int i = 0; i < fields("LedgerIssueDate").size(); i++)
            {
                if (ledger.get(fields("LedgerActive").get(i)).signum() == 0 ||
                        ledger.get(fields("LedgerCurrentRecognition").get(i)).signum() == 0)
                    continue;
                var sources = new StringJoiner(", ");
                var amount = category.transaction(input, ledger, i, sources);
                if (amount.signum() == 0)
                    continue;
                amounts.put(fields("Support" + category).get(lines.size() - first), amount);
                lines.add(Registers.row(category, sources, input.checkedDate(fields("LedgerIssueDate").get(i)),
                        input.text(fields("LedgerPayee").get(i)), input.text(fields("LedgerNotes").get(i)), amount));
                total = total.add(amount);
            }
            amounts.put("Support" + category + "Total", total);
            lines.add(Registers.row(category, "Total", "", "", "", total));
        }
        return new Registers.Result(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
    }

    /**
     * Combines matching splits before suppressing zero rows. Other income reverses the
     * ledger sign on this form, as do the expense schedules. Donations received retain it.
     * @param input named classifications and merchant relationship
     * @param ledger signed split amounts
     * @param index zero-based transaction index
     * @param sources contributing input names for the printed trace
     * @return amount in the support form's sign convention
     */
    private BigDecimal transaction(Schedules input, Map<String, BigDecimal> ledger, int index, StringJoiner sources)
    {
        var amount = ZERO;
        for (int part = 1; part <= 4; part++)
        {
            String prefix = "Split" + part;
            String field = fields(prefix + side).get(index);
            var signed = ledger.get(fields(prefix + "Signed").get(index));
            if (signed.signum() == 0)
                continue;
            if (input.matches(field, label) || (this == DonationsPaid &&
                    input.matches(field, "ExpenseLabelMerchantRemittance") &&
                    input.number("MerchantSameEntity").signum() == 0))
            {
                sources.add(fields(prefix + "Amount").get(index));
                amount = amount.add(signed);
            }
        }
        return this == DonationsReceived ? amount : amount.negate();
    }
}
