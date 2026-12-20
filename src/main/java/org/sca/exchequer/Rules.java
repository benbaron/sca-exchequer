package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/** Calculates monetary totals and differences shared by the statement schedules. */
public class Rules
{
    /**
     * Returns the statement month for current bank timing within the reporting year. Zero
     * marks every other case, including a missing date.
     *
     * @param date statement date, or {@code null} if uncleared
     * @param year reporting calendar year
     * @param now whether the transaction affects the bank in the current period
     * @return month from 1 to 12, or zero when the date does not qualify
     */
    static int statementMonth(LocalDate date, int year, boolean now)
    {
        return date != null && now && date.getYear() == year ? date.getMonthValue() : 0;
    }
    /**
     * Sums an ordered set of financial lines without rounding the intermediate amounts.
     * @param get numeric worksheet reader
     * @param rangeName name of the line group or detail range
     * @return exact total of the named range
     * @see WorkbookNames#fields
     */
    static BigDecimal sum(Function<String, BigDecimal> get, String rangeName)
    {
        BigDecimal total = BigDecimal.ZERO;
        for (String field : fields(rangeName))
            total = total.add(Objects.requireNonNull(get.apply(field), field));
        return total;
    }
    /**
     * Rounds to cents with exact half-cent ties away from zero, matching the worksheet's
     * monetary rounding.
     *
     * @param n signed amount before rounding
     * @return amount at scale two with ties rounded away from zero
     */
    static BigDecimal round(BigDecimal n)
    {
        return n.setScale(2, RoundingMode.HALF_UP);
    }
    /**
     * Totals assets and liabilities separately for each period and for the change column.
     * The sum of rounded line changes can differ from the difference of period totals.
     * @param get accounting reader supplying each named asset and liability line
     * @return totals and rounded net worth for opening, closing and change
     * @see AssetReport#netWorth
     */
    static Map<String, BigDecimal> netWorth(Function<String, BigDecimal> get)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing", "Change"))
        {
            var assets = sum(get, period + "Assets");
            var debts = sum(get, period + "Liabilities");
            result.put(period + "TotalAssets", assets);
            result.put(period + "TotalLiabilities", debts);
            result.put(period + "NetWorth", round(assets.subtract(debts)));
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
     * @param get numeric cell reader keyed by accounting field name
     * @return statement totals and reconciliation differences keyed by name
     * @see Statements#calculate
     */
    static Map<String, BigDecimal> calculate(Function<String, BigDecimal> get)
    {
        var result = netWorth(get);
        var change = result.get("ChangeNetWorth");
        var gross = sum(get, "RevenueLines");
        var expenses = sum(get, "ExpenseLines");
        var net = gross.subtract(expenses);
        result.put("GrossIncome", gross);
        result.put("TotalExpenses", expenses);
        result.put("NetIncome", net);
        result.put("ReportedNetWorthChange", round(change));
        result.put("ReportedNetIncome", round(net));
        var difference = round(change.subtract(round(net)));
        result.put("ReconciliationDifference", difference);
        result.put("IncomeNetWorthChange", change);
        result.put("IncomeDifference", difference);
        return result;
    }
}
