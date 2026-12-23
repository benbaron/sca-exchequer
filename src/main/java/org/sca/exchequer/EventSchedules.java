package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Projects ledger classifications and channel totals into the two Kingdom schedules. */
final class EventSchedules
{
    /** Only the static renderer is needed. */
    private EventSchedules()
    {
    }

    /**
     * Preserves event order, followed within each event by direct and configured channels.
     * The cumulative figure appears once, even if the final row contains only refunds.
     * @param source named transaction and configuration fields
     * @param ledger signed splits and grouped event amounts
     * @param sources ledger split names by event and channel net
     * @param warnings unresolved merchants from the event calculation
     * @return tab-separated rows and compact numeric bindings
     */
    static AccountingRegisters.RegisterOutput buildEventSchedules(AccountingSchedules source,
                                                                  Map<String, BigDecimal> ledger,
                                                                  Map<String, StringJoiner> sources,
                                                                  List<String> warnings)
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        lines.add(AccountingRegisters.formatRow("Schedule", "Source", "Splits", "Name", "Channel", "Gross",
                                                "Fees", "Refunds", "Net", "FinalEventNet"));
        appendFundraisingRows(source, ledger, lines, amounts);
        var rows = new ArrayList<List<Object>>();
        var grossReceipts = ZERO;
        var fees = ZERO;
        var refunds = ZERO;
        for (int eventIndex = 0; eventIndex < getFields("BudgetEventName").size(); eventIndex++)
        {
            String eventNameField = getFields("BudgetEventName").get(eventIndex);
            if (source.readText(eventNameField).isBlank())
                continue;
            for (int channel = 0; channel <= getFields("EventMerchant").size(); channel++)
            {
                String prefix = "EventChannel" + channel;
                String suffix = "_" + (eventIndex + 1);
                var receipt = ledger.getOrDefault(prefix + "Receipts" + suffix, ZERO);
                var merchantFee = ledger.getOrDefault(prefix + "Fees" + suffix, ZERO);
                var refund = ledger.getOrDefault(prefix + "Refunds" + suffix, ZERO);
                if (receipt.signum() == 0 && merchantFee.signum() == 0 && refund.signum() == 0)
                    continue;
                String label =
                        channel == 0 ? "" : source.readText(getFields("EventMerchant").get(channel - 1));
                var netProceeds = receipt.add(merchantFee).add(refund);
                int detailIndex = rows.size();
                amounts.put(getFields("EventGross").get(detailIndex), receipt);
                amounts.put(getFields("EventFeesSigned").get(detailIndex), merchantFee);
                amounts.put(getFields("EventRefundsSigned").get(detailIndex), refund);
                amounts.put(getFields("EventProceeds").get(detailIndex), netProceeds);
                rows.add(List.of("Event", eventNameField, sources.get(prefix + "Net" + suffix),
                                 source.readText(eventNameField), label, receipt, merchantFee, refund,
                                 netProceeds));
                grossReceipts = grossReceipts.add(receipt);
                fees = fees.add(merchantFee);
                refunds = refunds.add(refund);
            }
        }
        var total = grossReceipts.add(fees).add(refunds);
        amounts.put("EventGrossTotal", grossReceipts);
        amounts.put("EventFeesSignedTotal", fees);
        amounts.put("EventRefundsSignedTotal", refunds);
        amounts.put("EventProceedsTotal", total);
        amounts.put("EventFinalProceedsTotal", total);
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++)
        {
            boolean last = rowIndex == rows.size() - 1;
            if (last)
                amounts.put(getFields("EventFinalProceeds").get(rowIndex), total);
            lines.add(AccountingRegisters.formatRow(rows.get(rowIndex).toArray()) + "\t" +
                      (last ? total : ""));
        }
        lines.add(AccountingRegisters.formatRow("Event", "Total", "", "", "", grossReceipts, fees, refunds,
                                                total, ""));
        return new AccountingRegisters.RegisterOutput(List.copyOf(lines), Map.copyOf(amounts),
                                                      List.copyOf(warnings));
    }

    /**
     * Combines internal and external fundraising splits on each active, currently recognized row.
     * @param source ledger labels, payees and notes
     * @param ledger calculated flags and signed amounts
     * @param lines output rows in ledger order
     * @param amounts numeric schedule values
     */
    private static void appendFundraisingRows(AccountingSchedules source, Map<String, BigDecimal> ledger,
                                              List<String> lines, Map<String, BigDecimal> amounts)
    {
        int detailIndex = 0;
        var total = ZERO;
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerBudgetItem").size();
             transactionIndex++)
        {
            if (ledger.get(getFields("LedgerActive").get(transactionIndex)).signum() == 0 ||
                    ledger.get(getFields("LedgerCurrentRecognition").get(transactionIndex)).signum() == 0)
                continue;
            var splits = new StringJoiner(", ");
            var internalReceipts = ZERO;
            var externalReceipts = ZERO;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String prefix = "Split" + splitNumber;
                String category = getFields(prefix + "Revenue").get(transactionIndex);
                var amount = ledger.get(getFields(prefix + "Signed").get(transactionIndex));
                if (amount.signum() == 0)
                    continue;
                if (source.matchesSetting(category, "RevenueLabelInternalFundraising"))
                    internalReceipts = internalReceipts.add(amount);
                else if (source.matchesSetting(category, "RevenueLabelExternalFundraising"))
                    externalReceipts = externalReceipts.add(amount);
                else
                    continue;
                splits.add(getFields(prefix + "Amount").get(transactionIndex));
            }
            var value = internalReceipts.add(externalReceipts);
            if (value.signum() == 0)
                continue;
            amounts.put(getFields("FundraiserAmount").get(detailIndex++), value);
            total = total.add(value);
            String budgetItemField = getFields("LedgerBudgetItem").get(transactionIndex);
            String detail = source.readText(getFields("LedgerPayee").get(transactionIndex)) + ", " +
                            source.readText(getFields("LedgerNotes").get(transactionIndex));
            lines.add(AccountingRegisters.formatRow(
                    "Fundraising", budgetItemField, splits, source.readText(budgetItemField) + " " + detail,
                    internalReceipts.signum() == 0 ? "External" : "Internal", value, "", "", value, ""));
        }
        amounts.put("FundraiserAmountTotal", total);
        lines.add(
                AccountingRegisters.formatRow("Fundraising", "Total", "", "", "", total, "", "", total, ""));
    }
}
