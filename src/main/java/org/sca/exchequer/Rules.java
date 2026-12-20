package org.sca.exchequer;

import java.math.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

public class Rules {
    /**
     * Returns the statement month for current bank timing within the reporting year. Zero
     * marks every other case, including a missing date.
     */
    static int statementMonth(LocalDate date, int year, boolean now) {
        return date != null && now && date.getYear() == year
            ? date.getMonthValue() : 0;
    }
    /**
     * Sums an inclusive row interval using a sheet-qualified column prefix. Missing values
     * fail with the cell address so callers must explicitly define their blank-cell policy.
     */
    static BigDecimal sum(Function<String,BigDecimal> get,
                          String column, int first, int last) {
        BigDecimal total = BigDecimal.ZERO;
        for (int r=first; r<=last; r++)
            total = total.add(Objects.requireNonNull(get.apply(column+r), column+r));
        return total;
    }
    /**
     * Rounds to cents with exact half-cent ties away from zero, matching the worksheet's
     * monetary rounding.
     */
    static BigDecimal round(BigDecimal n) {
        return n.setScale(2, RoundingMode.HALF_UP);
    }
    /**
     * Computes net worth, net income and the reconciliation difference from statement detail
     * lines.
     * <p>The change column is summed independently of opening and closing balances. J37
     * compares that change in net worth with rounded net income and is mirrored on IncomeStmt
     * at H47.
     */
    static Map<String,BigDecimal> calculate(Function<String,BigDecimal> get) {
        var result = new LinkedHashMap<String,BigDecimal>();
        String b = "BalanceStmt!", i = "IncomeStmt!";
        for (String col : List.of(b+"H", b+"I", b+"J")) {
            var assets = sum(get,col,15,23);
            var debts = sum(get,col,27,30);
            result.put(col+24,assets);
            result.put(col+31,debts);
            result.put(col+33,round(assets.subtract(debts)));
        }
        var change = result.get(b+"J33");
        var gross = sum(get,i+"H",8,20);
        var expenses = sum(get,i+"H",39,43);
        var net = gross.subtract(expenses);
        result.put(i+"H21",gross);
        result.put(i+"H44",expenses);
        result.put(i+"H45",net);
        result.put(b+"J35",round(change));
        result.put(b+"J36",round(net));
        result.put(b+"J37",round(change.subtract(round(net))));
        result.put(i+"H46",change);
        result.put(i+"H47",result.get(b+"J37"));
        return result;
    }
}
