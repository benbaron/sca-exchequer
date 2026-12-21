package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.*;

/** Reconstructs the Kingdom summary from statement detail and displays independent controls. */
final class ConsolidatedReport
{
    /** Only static calculations are needed. */
    private ConsolidatedReport()
    {
    }

    /**
     * Projects a detail range from the statements and returns its signed subtotal.
     * @param read statement value reader
     * @param result consolidated lines
     * @param group symbolic range in presentation order
     * @return sum after deducting separately presented sales costs
     */
    private static BigDecimal sumDetail(Function<String, BigDecimal> read, Map<String, BigDecimal> result,
                                     String group)
    {
        var total = ZERO;
        for (String field : getFields(group))
        {
            var value = read.apply(field);
            if (field.equals("IncomeInventorySalesCost") || field.equals("IncomeAdvertisingCost"))
                value = value.negate();
            result.put("Consolidated" + field, value);
            total = total.add(value);
        }
        return total;
    }

    /**
     * Rebuilds the consolidation directly from statement detail. The summary
     * subtracts the two period positions before rounding the final difference.
     * @param read source of balance and income detail, excluding calculated totals
     * @return ordered signed amounts for the consolidated report
     */
    static Map<String, BigDecimal> consolidateStatements(Function<String, BigDecimal> read)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing"))
        {
            var assets = sumDetail(read, result, period + "Assets");
            var liabilities = sumDetail(read, result, period + "Liabilities");
            result.put("Consolidated" + period + "TotalAssets", assets);
            result.put("Consolidated" + period + "TotalLiabilities", liabilities);
            result.put("Consolidated" + period + "NetWorth", assets.subtract(liabilities));
        }
        var change =
                result.get("ConsolidatedClosingNetWorth").subtract(result.get("ConsolidatedOpeningNetWorth"));
        var revenue = sumDetail(read, result, "ConsolidatedRevenueLines");
        var expenses = ZERO;
        for (String function : getFunctions())
        {
            var amount = sumDetail(read, result, function + "ExpenseLines");
            result.put("Consolidated" + function + "ExpenseTotal", amount);
            expenses = expenses.add(amount);
        }
        result.put("ConsolidatedOperatingExpenses", expenses);
        for (String field : getFields("ExpenseLines"))
        {
            if (field.equals("OperatingExpenses"))
                continue;
            var amount = read.apply(field);
            result.put("Consolidated" + field, amount);
            expenses = expenses.add(amount);
        }
        var income = revenue.subtract(expenses);
        result.put("ConsolidatedGrossIncome", revenue);
        result.put("ConsolidatedTotalExpenses", expenses);
        result.put("ConsolidatedNetIncome", income);
        result.put("ConsolidatedChangeNetWorth", change);
        result.put("ConsolidatedReportedIncome", income);
        result.put("ConsolidatedDifference", StatementCalculations.roundToCents(change.subtract(income)));
        return Collections.unmodifiableMap(result);
    }

    /**
     * Separates the workbook's quarter-based status from the review findings.
     * The book review date is independent of officer signatures and the filing date.
     * @param source named ledger, branch and reporting inputs
     * @return tab-separated summary, numeric controls and warnings for review
     * @throws IllegalArgumentException if required financial inputs cannot be calculated
     * @see AccountingSchedules#buildReport
     * @see ReturnValidation#validateReturn
     */
    static AccountingRegisters.RegisterOutput buildReport(Function<String, String> source)
    {
        var input = new AccountingSchedules(source);
        var report = AccountingSchedules.buildReport(source);
        var amounts = new LinkedHashMap<>(
                consolidateStatements(key -> Objects.requireNonNull(report.amounts().get(key), key)));
        amounts.put("ReconciliationDifference", report.amounts().get("ReconciliationDifference"));
        var warnings = new ArrayList<String>();
        for (var finding : ReturnValidation.validateReturn(source, () -> report))
            warnings.add(AccountingRegisters.formatRow(finding.level(), finding.field(), finding.message()));
        if (amounts.get("ConsolidatedDifference").signum() != 0)
            warnings.add(AccountingRegisters.formatRow("REVIEW", "ConsolidatedDifference",
                                                       amounts.get("ConsolidatedDifference")));
        if (input.quarter != 4)
            warnings.add(AccountingRegisters.formatRow("REVIEW", "ReportingQuarter",
                                                       "Interim figures. Recalculate at year end."));
        var review = input.readDate("LastBookReviewDate");
        for (String field : List.of("BranchName", "BranchType", "LastBookReviewDate"))
            if (input.readText(field).isBlank())
                warnings.add(AccountingRegisters.formatRow("REVIEW", field, "Missing summary information."));
        var lines = new ArrayList<String>();
        lines.add(AccountingRegisters.formatRow("Field", "Value"));
        lines.add(AccountingRegisters.formatRow("BranchName", input.readText("BranchName")));
        lines.add(AccountingRegisters.formatRow("BranchType", input.readText("BranchType")));
        lines.add(AccountingRegisters.formatRow("ReportingYear", input.year));
        lines.add(AccountingRegisters.formatRow("ReportingQuarter", input.quarter));
        lines.add(AccountingRegisters.formatRow("LastBookReviewDate", review));
        lines.add(AccountingRegisters.formatRow("WorkbookReportStatus",
                                                input.quarter == 4 ? "FINAL" : "Incomplete"));
        lines.add(AccountingRegisters.formatRow("NegativeReportFiled", "N/A"));
        lines.add(AccountingRegisters.formatRow("ReviewFindings", warnings.size()));
        amounts.forEach((field, amount) -> lines.add(AccountingRegisters.formatRow(field, amount)));
        return new AccountingRegisters.RegisterOutput(
                List.copyOf(lines), Collections.unmodifiableMap(amounts), List.copyOf(warnings));
    }
}
