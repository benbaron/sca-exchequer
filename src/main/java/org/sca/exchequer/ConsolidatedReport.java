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
    private static BigDecimal detail(Function<String, BigDecimal> read, Map<String, BigDecimal> result,
                                     String group)
    {
        var total = ZERO;
        for (String field : fields(group))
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
    static Map<String, BigDecimal> consolidate(Function<String, BigDecimal> read)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing"))
        {
            var assets = detail(read, result, period + "Assets");
            var liabilities = detail(read, result, period + "Liabilities");
            result.put("Consolidated" + period + "TotalAssets", assets);
            result.put("Consolidated" + period + "TotalLiabilities", liabilities);
            result.put("Consolidated" + period + "NetWorth", assets.subtract(liabilities));
        }
        var change = result.get("ConsolidatedClosingNetWorth").subtract(result.get("ConsolidatedOpeningNetWorth"));
        var revenue = detail(read, result, "ConsolidatedRevenueLines");
        var expenses = ZERO;
        for (String function : functions())
        {
            var amount = detail(read, result, function + "ExpenseLines");
            result.put("Consolidated" + function + "ExpenseTotal", amount);
            expenses = expenses.add(amount);
        }
        result.put("ConsolidatedOperatingExpenses", expenses);
        for (String field : fields("ExpenseLines"))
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
        result.put("ConsolidatedDifference", Rules.round(change.subtract(income)));
        return Collections.unmodifiableMap(result);
    }

    /**
     * Separates the workbook's quarter-based status from the review findings.
     * The book review date is independent of officer signatures and the filing date.
     * @param source named ledger, branch and reporting inputs
     * @return tab-separated summary, numeric controls and warnings for review
     * @throws IllegalArgumentException if required financial inputs cannot be calculated
     * @see Schedules#report
     * @see Validation#check
     */
    static Registers.Result render(Function<String, String> source)
    {
        var input = new Schedules(source);
        var report = Schedules.report(source);
        var amounts = new LinkedHashMap<>(consolidate(key -> Objects.requireNonNull(report.amounts().get(key), key)));
        amounts.put("ReconciliationDifference", report.amounts().get("ReconciliationDifference"));
        var warnings = new ArrayList<String>();
        for (var finding : Validation.check(source, () -> report))
            warnings.add(Registers.row(finding.level(), finding.field(), finding.message()));
        if (amounts.get("ConsolidatedDifference").signum() != 0)
            warnings.add(Registers.row("REVIEW", "ConsolidatedDifference", amounts.get("ConsolidatedDifference")));
        if (input.quarter != 4)
            warnings.add(Registers.row("REVIEW", "ReportingQuarter", "Interim figures. Recalculate at year end."));
        var review = input.checkedDate("LastBookReviewDate");
        for (String field : List.of("BranchName", "BranchType", "LastBookReviewDate"))
            if (input.text(field).isBlank())
                warnings.add(Registers.row("REVIEW", field, "Missing summary information."));
        var lines = new ArrayList<String>();
        lines.add(Registers.row("Field", "Value"));
        lines.add(Registers.row("BranchName", input.text("BranchName")));
        lines.add(Registers.row("BranchType", input.text("BranchType")));
        lines.add(Registers.row("ReportingYear", input.year));
        lines.add(Registers.row("ReportingQuarter", input.quarter));
        lines.add(Registers.row("LastBookReviewDate", review));
        lines.add(Registers.row("WorkbookReportStatus", input.quarter == 4 ? "FINAL" : "Incomplete"));
        lines.add(Registers.row("NegativeReportFiled", "N/A"));
        lines.add(Registers.row("ReviewFindings", warnings.size()));
        amounts.forEach((field, amount) -> lines.add(Registers.row(field, amount)));
        return new Registers.Result(List.copyOf(lines), Collections.unmodifiableMap(amounts), List.copyOf(warnings));
    }
}
