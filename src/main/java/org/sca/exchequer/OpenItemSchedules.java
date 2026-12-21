package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;

import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Outstanding asset and liability schedules supporting the consolidated return. */
final class OpenItemSchedules
{
    private final AccountingSchedules input;
    private final Map<String, BigDecimal> activity;
    private final List<String> warnings;
    private final List<String> lines = new ArrayList<>();
    private final Map<String, BigDecimal> amounts = new LinkedHashMap<>();

    /**
     * Shares the signed movements underlying the statement control totals.
     * @param input opening item metadata and settlement references
     * @param activity posted amounts through the reporting cutoff
     * @param warnings findings already collected during posting
     */
    private OpenItemSchedules(AccountingSchedules input, Map<String, BigDecimal> activity,
                              List<String> warnings)
    {
        this.input = input;
        this.activity = activity;
        this.warnings = new ArrayList<>(warnings);
    }

    /**
     * Builds all six schedules from the same reporting period.
     * @param input source of named item fields
     * @param activity signed ledger movements and closing balances
     * @param warnings existing posting findings
     * @return printable rows, numeric fields and unresolved differences
     */
    static AccountingRegisters.RegisterOutput
    buildSchedules(AccountingSchedules input, Map<String, BigDecimal> activity, List<String> warnings)
    {
        var report = new OpenItemSchedules(input, activity, warnings);
        report.lines.add(AccountingRegisters.formatRow("Schedule", "Source", "Year", "Party", "Reason",
                                                       "Type", "Budget", "Original", "Settlement", "Applied",
                                                       "Remaining", "ClosingBalance", "Difference"));
        report.appendSchedule("Receivable", "Receivables");
        report.appendSchedule("Prepaid", "PrepaidExpenses");
        report.appendSchedule("OtherAsset", "OtherAssets");
        report.appendSchedule("Deferred", "DeferredRevenue");
        report.appendSchedule("Payable", "Payables");
        report.appendSchedule("OtherLiability", "OtherLiabilities");
        return new AccountingRegisters.RegisterOutput(List.copyOf(report.lines), Map.copyOf(report.amounts),
                                    List.copyOf(report.warnings));
    }

    /**
     * Consumes each settlement once, in opening-item order followed by ledger order.
     * A negative posting without a matching source remains visible in the control difference.
     * @param prefix schedule field prefix
     * @param balance balance sheet line suffix
     */
    private void appendSchedule(String prefix, String balance)
    {
        var movements = getFields(prefix + "Activity");
        var available = new LinkedHashMap<Integer, BigDecimal>();
        for (int i = 0; i < movements.size(); i++)
        {
            var change = activity.getOrDefault(movements.get(i), ZERO);
            if (change.signum() < 0)
                available.put(i + 1, change.negate());
        }
        int row = 0;
        var total = ZERO;
        for (boolean opening : List.of(true, false))
        {
            var sources = opening ? getFields(prefix + "Detail") : movements;
            for (int i = 0; i < sources.size(); i++)
            {
                String key = sources.get(i);
                var original = opening ? input.readNumber(key) : activity.getOrDefault(key, ZERO);
                if (original.signum() == 0 || !opening && original.signum() < 0)
                    continue;
                String link = getFields(opening ? prefix + "Settlement" : "LedgerSettlement").get(i);
                String budget = readText(opening ? prefix + "Budget" : "LedgerBudgetItem", i);
                var applied = applySettlement(link, budget, original, available);
                var remaining = original.subtract(applied);
                if (opening)
                    amounts.put(getFields(prefix + "Remaining").get(i), remaining);
                if (!opening && remaining.signum() == 0)
                    continue;
                amounts.put(getFields(prefix + "OpenAmount").get(row++), remaining);
                total = total.add(remaining);
                lines.add(AccountingRegisters.formatRow(
                        prefix, key, opening ? readText(prefix + "Year", i) : input.year,
                        readText(opening ? prefix + "Party" : "LedgerPayee", i),
                        readText(opening ? prefix + "Reason" : "LedgerNotes", i),
                        opening ? readText(prefix + "Type", i) : "", budget, original, input.readText(link),
                        applied, remaining, "", ""));
            }
        }
        for (var entry : available.entrySet())
        {
            if (entry.getValue().signum() != 0)
                warnings.add(movements.get(entry.getKey() - 1) + " unapplied settlement " + entry.getValue());
        }
        var closing = activity.get("SummaryClosing" + balance);
        var difference = total.subtract(closing);
        amounts.put(prefix + "OpenTotal", total);
        amounts.put(prefix + "OpenDifference", difference);
        lines.add(AccountingRegisters.formatRow(prefix, "Total", "", "", "", "", "", "", "", "", total,
                                                closing, difference));
        if (difference.signum() != 0)
            warnings.add(prefix + "OpenDifference " + difference + " against Closing" + balance);
    }

    /**
     * Matches an explicit one-based ledger identifier within this schedule and budget.
     * A later settlement cannot reduce the current balance. Shared payments cannot
     * consume more than the amount still available.
     * @param link named settlement input on the originating item
     * @param budget source budget label
     * @param original amount due before applying the settlement
     * @param available remaining settlement capacity by ledger identifier
     * @return amount applied to this item
     */
    private BigDecimal applySettlement(String link, String budget, BigDecimal original,
                                       Map<Integer, BigDecimal> available)
    {
        if (input.readText(link).isBlank())
            return ZERO;
        var id = input.readNumber(link);
        if (id.signum() <= 0 || id.stripTrailingZeros().scale() > 0
                || id.compareTo(BigDecimal.valueOf(getFields("LedgerIssueDate").size())) > 0)
            throw new IllegalArgumentException("Invalid transaction identifier in " + link);
        int index = id.intValueExact() - 1;
        var issued = input.readDate(getFields("LedgerIssueDate").get(index));
        if (issued != null && issued.getYear() == input.year
                && issued.isAfter(YearMonth.of(input.year, input.quarter * 3).atEndOfMonth()))
            return ZERO;
        if (!budget.strip().equalsIgnoreCase(readText("LedgerBudgetItem", index).strip()))
        {
            warnings.add(link + " does not match " + getFields("LedgerBudgetItem").get(index));
            return ZERO;
        }
        var capacity = available.getOrDefault(index + 1, ZERO);
        if (capacity.signum() == 0)
        {
            warnings.add(link + " has no available settlement at " + getFields("LedgerIssueDate").get(index));
            return ZERO;
        }
        var used = original.max(ZERO).min(capacity);
        available.put(index + 1, capacity.subtract(used));
        return used;
    }

    /**
     * Reads one member of an ordered source range.
     * @param range named source column
     * @param index zero-based position
     * @return input text or an empty string
     */
    private String readText(String range, int index)
    {
        return input.readText(getFields(range).get(index));
    }
}
