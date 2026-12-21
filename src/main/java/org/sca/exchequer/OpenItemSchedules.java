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
        var availableSettlements = new LinkedHashMap<Integer, BigDecimal>();
        for (int transactionIndex = 0; transactionIndex < movements.size(); transactionIndex++)
        {
            var change = activity.getOrDefault(movements.get(transactionIndex), ZERO);
            if (change.signum() < 0)
                availableSettlements.put(transactionIndex + 1, change.negate());
        }
        int detailIndex = 0;
        var total = ZERO;
        for (boolean opening : List.of(true, false))
        {
            var sources = opening ? getFields(prefix + "Detail") : movements;
            for (int sourceIndex = 0; sourceIndex < sources.size(); sourceIndex++)
            {
                String fieldName = sources.get(sourceIndex);
                var originalAmount =
                        opening ? input.readNumber(fieldName) : activity.getOrDefault(fieldName, ZERO);
                if (originalAmount.signum() == 0 || !opening && originalAmount.signum() < 0)
                    continue;
                String settlementField =
                        getFields(opening ? prefix + "Settlement" : "LedgerSettlement").get(sourceIndex);
                String budget = readText(opening ? prefix + "Budget" : "LedgerBudgetItem", sourceIndex);
                var appliedAmount =
                        applySettlement(settlementField, budget, originalAmount, availableSettlements);
                var remainingAmount = originalAmount.subtract(appliedAmount);
                if (opening)
                    amounts.put(getFields(prefix + "Remaining").get(sourceIndex), remainingAmount);
                if (!opening && remainingAmount.signum() == 0)
                    continue;
                amounts.put(getFields(prefix + "OpenAmount").get(detailIndex++), remainingAmount);
                total = total.add(remainingAmount);
                lines.add(AccountingRegisters.formatRow(
                        prefix, fieldName,
                        opening ? readText(prefix + "Year", sourceIndex) : input.reportingYear,
                        readText(opening ? prefix + "Party" : "LedgerPayee", sourceIndex),
                        readText(opening ? prefix + "Reason" : "LedgerNotes", sourceIndex),
                        opening ? readText(prefix + "Type", sourceIndex) : "", budget, originalAmount,
                        input.readText(settlementField), appliedAmount, remainingAmount, "", ""));
            }
        }
        for (var entry : availableSettlements.entrySet())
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
     * @param settlementField named settlement input on the originating item
     * @param budget source budget label
     * @param originalAmount amount due before applying the settlement
     * @param availableSettlements remaining settlement capacity by ledger identifier
     * @return amount applied to this item
     */
    private BigDecimal applySettlement(String settlementField, String budget, BigDecimal originalAmount,
                                       Map<Integer, BigDecimal> availableSettlements)
    {
        if (input.readText(settlementField).isBlank())
            return ZERO;
        var settlementId = input.readNumber(settlementField);
        if (settlementId.signum() <= 0 || settlementId.stripTrailingZeros().scale() > 0
                || settlementId.compareTo(BigDecimal.valueOf(getFields("LedgerIssueDate").size())) > 0)
            throw new IllegalArgumentException("Invalid transaction identifier in " + settlementField);
        int settlementIndex = settlementId.intValueExact() - 1;
        var issued = input.readDate(getFields("LedgerIssueDate").get(settlementIndex));
        if (issued != null && issued.getYear() == input.reportingYear &&
            issued.isAfter(YearMonth.of(input.reportingYear, input.reportingQuarter * 3).atEndOfMonth()))
            return ZERO;
        if (!budget.strip().equalsIgnoreCase(readText("LedgerBudgetItem", settlementIndex).strip()))
        {
            warnings.add(settlementField + " does not match " +
                         getFields("LedgerBudgetItem").get(settlementIndex));
            return ZERO;
        }
        var availableSettlement = availableSettlements.getOrDefault(settlementIndex + 1, ZERO);
        if (availableSettlement.signum() == 0)
        {
            warnings.add(settlementField + " has no available settlement at " +
                         getFields("LedgerIssueDate").get(settlementIndex));
            return ZERO;
        }
        var appliedAmount = originalAmount.max(ZERO).min(availableSettlement);
        availableSettlements.put(settlementIndex + 1, availableSettlement.subtract(appliedAmount));
        return appliedAmount;
    }

    /**
     * Reads one member of an ordered source range.
     * @param range named source column
     * @param rowIndex zero-based position
     * @return input text or an empty string
     */
    private String readText(String range, int rowIndex)
    {
        return input.readText(getFields(range).get(rowIndex));
    }
}
