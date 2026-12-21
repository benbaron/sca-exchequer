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
     * @param readAmount statement value reader
     * @param consolidatedAmounts consolidated lines
     * @param group symbolic range in presentation order
     * @return sum after deducting separately presented sales costs
     */
    private static BigDecimal sumDetail(Function<String, BigDecimal> readAmount,
                                        Map<String, BigDecimal> consolidatedAmounts, String group)
    {
        var total = ZERO;
        for (String field : getFields(group))
        {
            var value = readAmount.apply(field);
            if (field.equals("IncomeInventorySalesCost") || field.equals("IncomeAdvertisingCost"))
                value = value.negate();
            consolidatedAmounts.put("Consolidated" + field, value);
            total = total.add(value);
        }
        return total;
    }

    /**
     * Rebuilds the consolidation directly from statement detail. The summary
     * subtracts the two period positions before rounding the final difference.
     * @param readAmount source of balance and income detail, excluding calculated totals
     * @return ordered signed amounts for the consolidated report
     */
    static Map<String, BigDecimal> consolidateStatements(Function<String, BigDecimal> readAmount)
    {
        var consolidatedAmounts = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing"))
        {
            var assets = sumDetail(readAmount, consolidatedAmounts, period + "Assets");
            var liabilities = sumDetail(readAmount, consolidatedAmounts, period + "Liabilities");
            consolidatedAmounts.put("Consolidated" + period + "TotalAssets", assets);
            consolidatedAmounts.put("Consolidated" + period + "TotalLiabilities", liabilities);
            consolidatedAmounts.put("Consolidated" + period + "NetWorth", assets.subtract(liabilities));
        }
        var netWorthChange = consolidatedAmounts.get("ConsolidatedClosingNetWorth")
                                     .subtract(consolidatedAmounts.get("ConsolidatedOpeningNetWorth"));
        var revenue = sumDetail(readAmount, consolidatedAmounts, "ConsolidatedRevenueLines");
        var expenses = ZERO;
        for (String function : getFunctions())
        {
            var amount = sumDetail(readAmount, consolidatedAmounts, function + "ExpenseLines");
            consolidatedAmounts.put("Consolidated" + function + "ExpenseTotal", amount);
            expenses = expenses.add(amount);
        }
        consolidatedAmounts.put("ConsolidatedOperatingExpenses", expenses);
        for (String field : getFields("ExpenseLines"))
        {
            if (field.equals("OperatingExpenses"))
                continue;
            var amount = readAmount.apply(field);
            consolidatedAmounts.put("Consolidated" + field, amount);
            expenses = expenses.add(amount);
        }
        var netIncome = revenue.subtract(expenses);
        consolidatedAmounts.put("ConsolidatedGrossIncome", revenue);
        consolidatedAmounts.put("ConsolidatedTotalExpenses", expenses);
        consolidatedAmounts.put("ConsolidatedNetIncome", netIncome);
        consolidatedAmounts.put("ConsolidatedChangeNetWorth", netWorthChange);
        consolidatedAmounts.put("ConsolidatedReportedIncome", netIncome);
        consolidatedAmounts.put("ConsolidatedDifference",
                                StatementCalculations.roundToCents(netWorthChange.subtract(netIncome)));
        return Collections.unmodifiableMap(consolidatedAmounts);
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
        var amounts = new LinkedHashMap<>(consolidateStatements(
                fieldName -> Objects.requireNonNull(report.amounts().get(fieldName), fieldName)));
        amounts.put("ReconciliationDifference", report.amounts().get("ReconciliationDifference"));
        var warnings = new ArrayList<String>();
        for (var finding : ReturnValidation.validateReturn(source, () -> report))
            warnings.add(AccountingRegisters.formatRow(finding.level(), finding.field(), finding.message()));
        if (amounts.get("ConsolidatedDifference").signum() != 0)
            warnings.add(AccountingRegisters.formatRow("REVIEW", "ConsolidatedDifference",
                                                       amounts.get("ConsolidatedDifference")));
        if (input.reportingQuarter != 4)
            warnings.add(AccountingRegisters.formatRow("REVIEW", "ReportingQuarter",
                                                       "Interim figures. Recalculate at year end."));
        var lastBookReviewDate = input.readDate("LastBookReviewDate");
        for (String field : List.of("BranchName", "BranchType", "LastBookReviewDate"))
            if (input.readText(field).isBlank())
                warnings.add(AccountingRegisters.formatRow("REVIEW", field, "Missing summary information."));
        var lines = new ArrayList<String>();
        lines.add(AccountingRegisters.formatRow("Field", "Value"));
        lines.add(AccountingRegisters.formatRow("BranchName", input.readText("BranchName")));
        lines.add(AccountingRegisters.formatRow("BranchType", input.readText("BranchType")));
        lines.add(AccountingRegisters.formatRow("ReportingYear", input.reportingYear));
        lines.add(AccountingRegisters.formatRow("ReportingQuarter", input.reportingQuarter));
        lines.add(AccountingRegisters.formatRow("LastBookReviewDate", lastBookReviewDate));
        lines.add(AccountingRegisters.formatRow("WorkbookReportStatus",
                                                input.reportingQuarter == 4 ? "FINAL" : "Incomplete"));
        lines.add(AccountingRegisters.formatRow("NegativeReportFiled", "N/A"));
        lines.add(AccountingRegisters.formatRow("ReviewFindings", warnings.size()));
        amounts.forEach((field, amount) -> lines.add(AccountingRegisters.formatRow(field, amount)));
        return new AccountingRegisters.RegisterOutput(
                List.copyOf(lines), Collections.unmodifiableMap(amounts), List.copyOf(warnings));
    }
}
