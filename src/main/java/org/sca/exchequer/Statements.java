package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** Statement formulas in dependency order. Inputs are numeric schedule lines. */
final class Statements {
    private static final String B = "BalanceStmt!", I = "IncomeStmt!";
    private final Map<String, BigDecimal> cells = new LinkedHashMap<>();
    private final Function<String, BigDecimal> source;

    /**
     * Creates an empty statement calculation backed by a reader for numeric schedule lines.
     *
     * @param source numeric schedule reader keyed by sheet-qualified address
     */
    private Statements(Function<String, BigDecimal> source) { this.source = source; }

    /**
     * Returns a previously computed amount or reads the source schedule when the address has
     * not yet been calculated.
     *
     * @param key sheet-qualified address of the source cell
     * @return calculated amount or its source value
     */
    private BigDecimal value(String key) {
        return cells.containsKey(key) ? cells.get(key) : source.apply(key);
    }

    /**
     * Resolves a local income statement address through the same calculated-cell lookup as
     * other statements.
     *
     * @param key local IncomeStmt address such as {@code L12}
     * @return amount at the requested income statement address
     */
    private BigDecimal income(String key) { return value(I + key); }

    /**
     * Calculates only the cash lines needed by the bank report from outstanding totals and
     * account classifications.
     *
     * @param source numeric schedule reader keyed by sheet-qualified address
     * @return cash detail, subtotals and changes keyed by balance statement address
     * @see #cashRows
     */
    static Map<String,BigDecimal> cash(Function<String,BigDecimal> source) {
        var statement=new Statements(source);
        statement.cashRows();
        return statement.cells;
    }

    /**
     * Combines signed outstanding items with non-interest-bearing balances and carries
     * interest-bearing cash separately.
     * <p>J12 sums individually rounded changes. J15 rounds the difference of the totals, so
     * fractional cents can make these two values differ.
     *
     * @see BankReport#read
     */
    private void cashRows() {
        for (int side = 0; side < 2; side++) {
            String summary = "Summary!" + "GH".charAt(side);
            String col = B + "HI".charAt(side);
            String bank = B + "PQ".charAt(side);
            for (int r=8; r<=10; r++) cells.put(col+r, value(summary+(r+5)));
            cells.put(col+11, value(bank+10));
            cells.put(col+12, Rules.sum(this::value,col,8,11));
            cells.put(col+15, value(col+12));
            cells.put(col+16, value(bank+11));
        }
        for (int r : new int[]{8,9,10,11,15,16})
            cells.put(B+"J"+r, Rules.round(value(B+"I"+r).subtract(value(B+"H"+r))));
        cells.put(B+"J12", Rules.sum(this::value,B+"J",8,11));
    }

    /**
     * Adds asset and liability lines to the cash rows and computes changes. Row 27 retains the
     * unrounded difference used by the template.
     */
    private void balance() {
        cashRows();
        int[] assets = {32,38,41,39,40,33,34};
        for (int side=0; side<2; side++) {
            String summary = "Summary!" + "GH".charAt(side);
            String col = B + "HI".charAt(side);
            for (int n=0; n<assets.length; n++)
                cells.put(col+(17+n), value(summary+assets[n]));
            for (int r=28; r<=30; r++) cells.put(col+r, value(summary+(r+17)));
        }
        for (int r=17; r<=30; r++) {
            if (r>=24 && r<=26) continue;
            var delta = value(B+"I"+r).subtract(value(B+"H"+r));
            cells.put(B+"J"+r, r==27 ? delta : Rules.round(delta));
        }
    }

    /**
     * Maps revenue schedules into direct receipts and gross receipts less costs. Reversed
     * opening payments and receipts feed separate statement adjustments.
     */
    private void revenue() {
        cells.put(I+"Q9", Rules.sum(this::value,I+"Q",6,8));
        cells.put(I+"Q20", value("Outstanding!AH57").negate());
        cells.put(I+"Q22", value("Outstanding!AH60"));
        cells.put(I+"Q24", value("Summary!AB10"));
        int[] direct = {12,13,4,5,0,15,16,7,0,0,20};
        for (int n=0; n<direct.length; n++)
            if (direct[n]!=0) cells.put(I+"H"+(8+n), income("L"+direct[n]));
        grossLessCost(12, income("L3"), income("O54").add(income("O32")));
        grossLessCost(16, income("L9"), income("Q3"));
        grossLessCost(17, income("L8").add(income("L11")), income("Q9"));
        grossLessCost(19, income("L21"), income("O55"));
        cells.put(I+"H20",income("L14").add(income("L19")).add(income("Q20")).add(income("L18")));
    }

    /**
     * Writes gross receipts, associated costs and their difference into columns F, G and H of
     * one revenue row.
     *
     * @param row one-based worksheet row
     * @param gross revenue before deducting associated costs
     * @param cost amount to subtract from gross receipts
     */
    private void grossLessCost(int row, BigDecimal gross, BigDecimal cost) {
        cells.put(I+"F"+row,gross);
        cells.put(I+"G"+row,cost);
        cells.put(I+"H"+row,gross.subtract(cost));
    }

    /**
     * Allocates expenses across three functions and computes the remaining expense lines.
     * <p>Depreciation is enabled by the asset schedule. The merchant entity flag moves the
     * remittance between rows 41 and 43 without changing total expense.
     */
    private void expenses() {
        int[] categories = {30,56,31,0,35,36,37,38,41,42,44,45,0,46,47};
        boolean depreciation = value("Assets&Inventory!BD2").signum()!=0;
        for (int r=24; r<=38; r++) {
            BigDecimal total = BigDecimal.ZERO;
            for (int n=0; n<3; n++) {
                BigDecimal amount = switch (r) {
                    case 27 -> depreciation ? value("Assets&Inventory!A"+"XYZ".charAt(n)+"10") : BigDecimal.ZERO;
                    case 36 -> value("Assets&Inventory!"+new String[]{"CZ","DA","DB"}[n]+"10");
                    default -> income(""+ "LMN".charAt(n)+categories[r-24]);
                };
                if (r==25 && n==0) amount=amount.add(income("Q22"));
                cells.put(I+"EFG".charAt(n)+r, amount);
                total=total.add(amount);
            }
            cells.put(I+"H"+r,total);
        }
        for (char c : "EFGH".toCharArray())
            cells.put(I+c+39, Rules.sum(this::value,I+c,24,38));
        boolean sameEntity = income("Q24").signum()!=0;
        cells.put(I+"H40",income("O53").add(income("O57")).subtract(income("L22")));
        cells.put(I+"H41",income("O48").add(sameEntity ? BigDecimal.ZERO : income("O33")));
        cells.put(I+"H42",income("O49"));
        cells.put(I+"H43",income("O50").add(income("O51")).add(sameEntity ? income("O33") : BigDecimal.ZERO));
    }

    /**
     * Builds balance and income lines before passing the completed details to the net worth
     * and reconciliation rules.
     *
     * @param source numeric schedule reader keyed by sheet-qualified address
     * @return statement lines, totals and reconciliation differences
     * @see Rules#calculate
     */
    static Map<String,BigDecimal> calculate(Function<String,BigDecimal> source) {
        var s = new Statements(source);
        s.balance();
        for (int r=30; r<=58; r++)
            s.cells.put(I+"O"+r,s.income("L"+r).add(s.income("M"+r)).add(s.income("N"+r)));
        s.revenue();
        s.expenses();
        s.cells.putAll(Rules.calculate(s::value));
        return s.cells;
    }
}
