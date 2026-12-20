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
     * @see WorkbookNames#range
     */
    static BigDecimal sum(Function<String, BigDecimal> get, String rangeName)
    {
        BigDecimal total = BigDecimal.ZERO;
        for (String address : range(rangeName))
            total = total.add(Objects.requireNonNull(get.apply(address), address));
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
     * Computes net worth, net income and the reconciliation difference from statement detail
     * lines.
     * <p>The change column is summed independently of opening and closing balances. J37
     * compares that change in net worth with rounded net income and is mirrored on IncomeStmt
     * at H47.
     *
     * @param get numeric cell reader keyed by sheet-qualified address
     * @return statement totals and reconciliation differences keyed by address
     * @see Statements#calculate
     */
    static Map<String, BigDecimal> calculate(Function<String, BigDecimal> get)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing", "Change"))
        {
            var assets = sum(get, period + "Assets");
            var debts = sum(get, period + "Liabilities");
            result.put(cell(period + "TotalAssets"), assets);
            result.put(cell(period + "TotalLiabilities"), debts);
            result.put(cell(period + "NetWorth"), round(assets.subtract(debts)));
        }
        var change = result.get(cell("ChangeNetWorth"));
        var gross = sum(get, "RevenueLines");
        var expenses = sum(get, "ExpenseLines");
        var net = gross.subtract(expenses);
        result.put(cell("GrossIncome"), gross);
        result.put(cell("TotalExpenses"), expenses);
        result.put(cell("NetIncome"), net);
        result.put(cell("ReportedNetWorthChange"), round(change));
        result.put(cell("ReportedNetIncome"), round(net));
        var difference = round(change.subtract(round(net)));
        result.put(cell("ReconciliationDifference"), difference);
        result.put(cell("IncomeNetWorthChange"), change);
        result.put(cell("IncomeDifference"), difference);
        return result;
    }
}
