package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.fields;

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
    static Registers.Result render(Schedules source, Map<String, BigDecimal> ledger,
                                   Map<String, StringJoiner> sources, List<String> warnings)
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        lines.add(Registers.row("Schedule", "Source", "Splits", "Name", "Channel", "Gross", "Fees", "Refunds",
                "Net", "FinalEventNet"));
        fundraising(source, ledger, lines, amounts);
        var rows = new ArrayList<List<Object>>();
        var gross = ZERO;
        var fees = ZERO;
        var refunds = ZERO;
        for (int i = 0; i < fields("BudgetEventName").size(); i++)
        {
            String key = fields("BudgetEventName").get(i);
            if (source.text(key).isBlank())
                continue;
            for (int channel = 0; channel <= fields("EventMerchant").size(); channel++)
            {
                String prefix = "EventChannel" + channel;
                String suffix = "_" + (i + 1);
                var receipt = ledger.getOrDefault(prefix + "Receipts" + suffix, ZERO);
                var fee = ledger.getOrDefault(prefix + "Fees" + suffix, ZERO);
                var refund = ledger.getOrDefault(prefix + "Refunds" + suffix, ZERO);
                if (receipt.signum() == 0 && fee.signum() == 0 && refund.signum() == 0)
                    continue;
                String label = channel == 0 ? "" : source.text(fields("EventMerchant").get(channel - 1));
                var net = receipt.add(fee).add(refund);
                int row = rows.size();
                amounts.put(fields("EventGross").get(row), receipt);
                amounts.put(fields("EventFeesSigned").get(row), fee);
                amounts.put(fields("EventRefundsSigned").get(row), refund);
                amounts.put(fields("EventProceeds").get(row), net);
                rows.add(List.of("Event", key, sources.get(prefix + "Net" + suffix), source.text(key), label, receipt, fee, refund, net));
                gross = gross.add(receipt);
                fees = fees.add(fee);
                refunds = refunds.add(refund);
            }
        }
        var total = gross.add(fees).add(refunds);
        amounts.put("EventGrossTotal", gross);
        amounts.put("EventFeesSignedTotal", fees);
        amounts.put("EventRefundsSignedTotal", refunds);
        amounts.put("EventProceedsTotal", total);
        amounts.put("EventFinalProceedsTotal", total);
        for (int i = 0; i < rows.size(); i++)
        {
            boolean last = i == rows.size() - 1;
            if (last)
                amounts.put(fields("EventFinalProceeds").get(i), total);
            lines.add(Registers.row(rows.get(i).toArray()) + "\t" + (last ? total : ""));
        }
        lines.add(Registers.row("Event", "Total", "", "", "", gross, fees, refunds, total, ""));
        return new Registers.Result(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
    }

    /**
     * Combines internal and external fundraising splits on each active, currently recognized row.
     * @param source ledger labels, payees and notes
     * @param ledger calculated flags and signed amounts
     * @param lines output rows in ledger order
     * @param amounts numeric schedule values
     */
    private static void fundraising(Schedules source, Map<String, BigDecimal> ledger, List<String> lines,
                                    Map<String, BigDecimal> amounts)
    {
        int row = 0;
        var total = ZERO;
        for (int i = 0; i < fields("LedgerBudgetItem").size(); i++)
        {
            if (ledger.get(fields("LedgerActive").get(i)).signum() == 0 ||
                    ledger.get(fields("LedgerCurrentRecognition").get(i)).signum() == 0)
                continue;
            var splits = new StringJoiner(", ");
            var internal = ZERO;
            var external = ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String prefix = "Split" + part;
                String category = fields(prefix + "Revenue").get(i);
                var amount = ledger.get(fields(prefix + "Signed").get(i));
                if (amount.signum() == 0)
                    continue;
                if (source.matches(category, "RevenueLabelInternalFundraising"))
                    internal = internal.add(amount);
                else if (source.matches(category, "RevenueLabelExternalFundraising"))
                    external = external.add(amount);
                else
                    continue;
                splits.add(fields(prefix + "Amount").get(i));
            }
            var value = internal.add(external);
            if (value.signum() == 0)
                continue;
            amounts.put(fields("FundraiserAmount").get(row++), value);
            total = total.add(value);
            String key = fields("LedgerBudgetItem").get(i);
            String detail = source.text(fields("LedgerPayee").get(i)) + ", " + source.text(fields("LedgerNotes").get(i));
            lines.add(Registers.row("Fundraising", key, splits, source.text(key) + " " + detail,
                    internal.signum() == 0 ? "External" : "Internal", value, "", "", value, ""));
        }
        amounts.put("FundraiserAmountTotal", total);
        lines.add(Registers.row("Fundraising", "Total", "", "", "", total, "", "", total, ""));
    }
}
