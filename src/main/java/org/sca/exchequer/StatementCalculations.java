package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/** Calculates monetary totals and differences shared by the statement schedules. */
public class StatementCalculations
{
    /**
     * Returns the statement month for current bank timing within the reporting year. Zero
     * marks every other case, including a missing date.
     *
     * @param statementDate statement date, or {@code null} if uncleared
     * @param reportingYear reporting calendar year
     * @param affectsBankNow whether the transaction affects the bank in the current period
     * @return month from 1 to 12, or zero when the date does not qualify
     */
    static int determineStatementMonth(LocalDate statementDate, int reportingYear, boolean affectsBankNow)
    {
        return statementDate != null && affectsBankNow && statementDate.getYear() == reportingYear
                ? statementDate.getMonthValue()
                : 0;
    }
    /**
     * Sums an ordered set of financial lines without rounding the intermediate amounts.
     * @param readAmount numeric worksheet reader
     * @param rangeName name of the line group or detail range
     * @return exact total of the named range
     * @see WorkbookNames#getFields
     */
    static BigDecimal sumRange(Function<String, BigDecimal> readAmount, String rangeName)
    {
        BigDecimal total = BigDecimal.ZERO;
        for (String field : getFields(rangeName))
            total = total.add(Objects.requireNonNull(readAmount.apply(field), field));
        return total;
    }
    /**
     * Rounds to cents with exact half-cent ties away from zero, matching the worksheet's
     * monetary rounding.
     *
     * @param amount signed amount before rounding
     * @return amount at scale two with ties rounded away from zero
     */
    static BigDecimal roundToCents(BigDecimal amount)
    {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
    /**
     * Totals assets and liabilities separately for each period and for the change column.
     * The sum of rounded line changes can differ from the difference of period totals.
     * @param readAmount accounting reader supplying each named asset and liability line
     * @return totals and rounded net worth for opening, closing and change
     * @see AssetReport#calculateNetWorth
     */
    static Map<String, BigDecimal> calculateNetWorth(Function<String, BigDecimal> readAmount)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing", "Change"))
        {
            var assets = sumRange(readAmount, period + "Assets");
            var liabilities = sumRange(readAmount, period + "Liabilities");
            result.put(period + "TotalAssets", assets);
            result.put(period + "TotalLiabilities", liabilities);
            result.put(period + "NetWorth", roundToCents(assets.subtract(liabilities)));
        }
        return result;
    }

    /**
     * Computes net worth, net income and the reconciliation difference from statement detail
     * lines.
     * <p>The change column is summed independently of opening and closing balances. ReconciliationDifference
     * compares that change in net worth with rounded net income and is mirrored on IncomeStmt
     * as IncomeDifference.
     *
     * @param readAmount numeric cell reader keyed by accounting field name
     * @return statement totals and reconciliation differences keyed by name
     * @see FinancialStatements#calculateStatements
     */
    static Map<String, BigDecimal> calculateStatementTotals(Function<String, BigDecimal> readAmount)
    {
        var result = calculateNetWorth(readAmount);
        var netWorthChange = result.get("ChangeNetWorth");
        var grossIncome = sumRange(readAmount, "RevenueLines");
        var expenses = sumRange(readAmount, "ExpenseLines");
        var netIncome = grossIncome.subtract(expenses);
        result.put("GrossIncome", grossIncome);
        result.put("TotalExpenses", expenses);
        result.put("NetIncome", netIncome);
        result.put("ReportedNetWorthChange", roundToCents(netWorthChange));
        result.put("ReportedNetIncome", roundToCents(netIncome));
        var difference = roundToCents(netWorthChange.subtract(roundToCents(netIncome)));
        result.put("ReconciliationDifference", difference);
        result.put("IncomeNetWorthChange", netWorthChange);
        result.put("IncomeDifference", difference);
        return result;
    }
}
