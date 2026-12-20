package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static java.math.BigDecimal.ZERO;
import static java.math.BigDecimal.ONE;

/** Sparse worksheet inputs for the 2026-03 template. Only source cells are read. */
final class Schedules {
    private static final String L="Ledger!", S="Summary!", I="IncomeStmt!",
            B="BalanceStmt!", A="Assets&Inventory!", BANK="Accounts!";
    private final Function<String,String> input;
    private final Map<String,BigDecimal> out = new LinkedHashMap<>();
    private final int year, quarter;

    /**
     * Binds the sparse input reader to a validated reporting year and quarter.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     */
    private Schedules(Function<String,String> input) {
        this.input = input;
        year = number(S+"H6").intValueExact();
        quarter = number(S+"H7").intValueExact();
        if (year < 1901 || year > 9999 || quarter < 1 || quarter > 4)
            throw new IllegalArgumentException("Expected reporting year in Summary!H6 and quarter 1-4 in Summary!H7");
    }

    /**
     * Reads a source cell and normalizes missing text to the empty string.
     *
     * @param key sheet-qualified address of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    private String text(String key) {
        return Objects.requireNonNullElse(input.apply(key), "");
    }

    /**
     * Reads an unrounded decimal, interpreting a blank schedule amount as zero and identifying
     * malformed cells by address.
     *
     * @param key sheet-qualified address of the source cell
     * @return decimal amount or zero for an absent or empty cell
     * @throws IllegalArgumentException if a nonblank amount cannot be parsed
     */
    private BigDecimal number(String key) {
        String raw = text(key);
        if (raw.isEmpty()) return ZERO;
        try { return new BigDecimal(raw); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid amount at "+key); }
    }

    /**
     * Converts an optional ISO date or integral Excel date serial to a calendar date.
     *
     * @param key sheet-qualified address of the source cell
     * @return calendar date, or {@code null} for a blank cell
     */
    private LocalDate date(String key) {
        String raw = text(key);
        if (raw.isEmpty()) return null;
        if (raw.contains("-")) return LocalDate.parse(raw);
        return LocalDate.of(1899,12,30).plusDays(number(key).longValueExact());
    }

    /**
     * Finds a nonempty classification's zero-based position without regard to case. Reports
     * the source address when no label matches.
     *
     * @param names ordered classification labels from the template
     * @param value classification text to locate
     * @param key sheet-qualified address of the source cell
     * @return zero-based position of the first matching label
     * @throws IllegalArgumentException if no nonempty classification matches
     */
    private static int index(List<String> names, String value, String key) {
        for (int n=0; n<names.size(); n++)
            if (!value.isEmpty() && value.equalsIgnoreCase(names.get(n))) return n;
        throw new IllegalArgumentException("Unmapped classification at "+key);
    }

    /**
     * Aggregates four signed splits per ledger row into revenue categories and expense
     * functions.
     * <p>Bank timing and income recognition can differ. The income schedule uses the reporting
     * period and recognition timing. The worksheet additionally excludes reversed expenses,
     * but its revenue formulas omit that reversal test.
     *
     * @throws IllegalArgumentException if an included split lacks valid classification or timing
     */
    private void ledger() {
        var revenues = new ArrayList<String>();
        var costs = new ArrayList<String>();
        for (int r=16; r<=36; r++) revenues.add(text(S+"Y"+r));
        for (int r=16; r<=44; r++) costs.add(text(S+"AB"+r));
        var functions = List.of(text(S+"AE21"),text(S+"AE20"),text(S+"AE22"));
        String now = text(S+"AE25");
        String[] incomeCols = {"SX","SY","SZ","TA"};
        String[] expenseCols = {"TG","TH","TI","TJ","TK","TL","TM","TN","TO","TP","TQ","TR"};
        for (int r=9; r<=608; r++) {
            var transaction = date(L+"D"+r);
            var reversal = date(L+"Q"+r);
            int month = Rules.statementMonth(transaction,year,true);
            boolean included = month>0 && month<=3*quarter;
            boolean active = reversal==null || reversal.getYear()!=year || reversal.getMonthValue()>3*quarter;
            boolean current = !now.isEmpty() && now.equalsIgnoreCase(text(L+"M"+r));
            out.put(L+"V"+r,BigDecimal.valueOf(month));
            out.put(L+"W"+r,included?ONE:ZERO);
            out.put(L+"X"+r,active?ONE:ZERO);
            out.put(L+"HW"+r,current?ONE:ZERO);
            for (int split=0; split<4; split++) {
                String base=L+"ABCD".charAt(split);
                var amount=number(base+"H"+r);
                String inc=text(base+"I"+r), exp=text(base+"J"+r);
                var signed=exp.isEmpty()?amount:amount.negate();
                var expense=included && current && active ? amount : ZERO;
                out.put(base+"O"+r,signed);
                out.put(base+"R"+r,expense);
                if (amount.signum()==0) continue;
                if (transaction==null || now.isEmpty() || text(L+"M"+r).isEmpty())
                    throw new IllegalArgumentException("Missing date or timing for Ledger row "+r);
                if (!included || !current) continue;
                if (inc.isEmpty()==exp.isEmpty())
                    throw new IllegalArgumentException("Expected one category at "+base+"H"+r);
                // The template's income SUMIFS omits the reversal criterion used for expenses.
                if (!inc.isEmpty()) {
                    int row=9+index(revenues,inc,base+"I"+r);
                    out.merge(L+incomeCols[split]+row,signed,BigDecimal::add);
                } else if (active) {
                    int row=9+index(costs,exp,base+"J"+r);
                    int fn=index(functions,text(base+"K"+r),base+"K"+r);
                    out.merge(L+expenseCols[3*split+fn]+row,expense,BigDecimal::add);
                }
            }
        }
        for (int r=9; r<=29; r++) {
            var total=ZERO;
            for (String col:incomeCols) {
                out.putIfAbsent(L+col+r,ZERO);
                total=total.add(out.get(L+col+r));
            }
            out.put(L+"TB"+r,total);
            out.put(I+"L"+(r-6),total);
        }
        for (int r=9; r<=37; r++) {
            var total=ZERO;
            for (int fn=0; fn<3; fn++) {
                var subtotal=ZERO;
                for (int split=0; split<4; split++) {
                    String key=L+expenseCols[3*split+fn]+r;
                    out.putIfAbsent(key,ZERO);
                    subtotal=subtotal.add(out.get(key));
                }
                out.put(L+"T"+"STU".charAt(fn)+r,subtotal);
                out.put(I+"LMN".charAt(fn)+(r+21),subtotal);
                total=total.add(subtotal);
            }
            out.put(L+"TV"+r,total);
        }
    }

    /**
     * Groups ten opening and closing balances by interest flag for the statement.
     * <p>The fourth slot selects adjusted row 56 and the tenth reads literal X145. Other slots
     * use the quarter-end statement column.
     */
    private void banks() {
        for (String col:List.of("P","Q"))
            for (int r=10;r<=11;r++) out.put(B+col+r,ZERO);
        for (int n=0; n<10; n++) {
            int base=10+n*15;
            var opening=number(S+"G"+(19+n));
            // X55 selects row 56. X145 is a literal, unlike the first nine accounts.
            var closing=n==9 ? number(BANK+"X145") :
                    number(BANK+"HKNQ".charAt(quarter-1)+(n==3?56:base-1));
            if (n<9) out.put(BANK+"X"+base,closing);
            out.put(B+"U"+(9+n),opening);
            out.put(B+"V"+(9+n),closing);
            if (opening.signum()==0 && closing.signum()==0) continue;
            String key=BANK+"B"+(base+4);
            int row=10+index(List.of(text(S+"AH17"),text(S+"AH16")),text(key),key);
            out.merge(B+"P"+row,opening,BigDecimal::add);
            out.merge(B+"Q"+row,closing,BigDecimal::add);
        }
    }

    /**
     * Totals asset detail rows 11 through 519 and maps them to balance and income schedules.
     * Accumulated depreciation reduces assets, and the fourth quarter enables the annual
     * depreciation expense.
     */
    private void assets() {
        for (String col:"AN AW AX AY AZ BZ CA CB CC CK CL CM CN CP CQ CR CS CZ DA DB".split(" "))
            out.put(A+col+10,Rules.sum(this::number,A+col,11,519));
        out.put(A+"BD2",quarter==4?ONE:ZERO);
        for (int side=0;side<2;side++) {
            String col=S+"GH".charAt(side);
            out.put(col+38,out.get(A+(side==0?"BZ10":"CK10")));
            out.put(col+39,out.get(A+(side==0?"CB10":"CM10")).add(out.get(A+(side==0?"CC10":"CN10"))));
            out.put(col+40,out.get(A+(side==0?"AN10":"AW10")).negate());
            out.put(col+41,out.get(A+(side==0?"CA10":"CL10")));
        }
        // Standard inventory, 5-year, 7-year and appreciable item order.
        out.put(I+"Q3",out.get(A+"CP10"));
        out.put(I+"Q6",out.get(A+"CR10"));
        out.put(I+"Q7",out.get(A+"CS10"));
        out.put(I+"Q8",out.get(A+"CQ10"));
    }

    /**
     * Parses a date and translates calendar, serial and numeric errors into a diagnostic
     * naming the input cell.
     *
     * @param key sheet-qualified address of the source cell
     * @return parsed date or {@code null} for a blank cell
     * @throws IllegalArgumentException if the source contains an invalid date
     * @see #date
     */
    private LocalDate checkedDate(String key) {
        try {
            return date(key);
        } catch (java.time.DateTimeException | ArithmeticException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Expected a valid date or blank at "+key);
        }
    }

    /**
     * Tests a nonempty ledger value against a Summary classification label without regard to
     * case.
     *
     * @param key sheet-qualified address of the source cell
     * @param setting local Summary address containing the expected label
     * @return true for a nonempty match ignoring case
     */
    private boolean matches(String key,String setting) {
        return !text(key).isEmpty() && text(key).equalsIgnoreCase(text(S+setting));
    }

    /**
     * Builds just the outstanding schedule from source fields and previously signed ledger
     * splits, without requiring a full income schedule.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     * @param splits signed ledger amounts keyed by split output address
     * @return register and summary amounts keyed by worksheet address
     * @see Outstanding#calculate
     */
    static Map<String,BigDecimal> outstanding(Function<String,String> input, Map<String,BigDecimal> splits) {
        var schedule=new Schedules(input);
        schedule.outstanding(splits);
        return schedule.out;
    }

    /**
     * Writes register entries, category totals and opening reversals into the current
     * schedule.
     * <p>Rows 41 through 325 retain source row numbers for tracing. The early-clearance flag
     * is advisory. Selection still uses the recorded date. Register overflow is rejected to
     * avoid truncating financial activity.
     *
     * @param splits signed ledger amounts keyed by split output address
     * @see Outstanding#calculate
     */
    private void outstanding(Map<String,BigDecimal> splits) {
        for (String key:List.of("Y35","AB42","AB43","AE25"))
            if (text(S+key).isBlank()) throw new IllegalArgumentException("Missing classification "+S+key);
        var opening = new ArrayList<Outstanding.Item>();
        var movements = new ArrayList<Outstanding.Movement>();
        String o="Outstanding!";
        for (int r=14;r<=33;r++) {
            var amount=number(o+"K"+r);
            if (amount.signum()!=0)
                opening.add(new Outstanding.Item(amount,!text(o+"E"+r).isEmpty(),
                        checkedDate(o+"F"+r),checkedDate(o+"L"+r)));
        }
        for (int r=9;r<=608;r++) {
            var net=ZERO;
            var badDebt=ZERO;
            for (char split : "ABCD".toCharArray()) {
                var amount=splits.get(L+split+"O"+r);
                net=net.add(amount);
                if (matches(L+split+"J"+r,"AB42")) badDebt=badDebt.add(amount);
            }
            out.put(L+"C"+r,net);
            if (net.signum()==0) continue;
            var issued=checkedDate(L+"D"+r);
            var cleared=checkedDate(L+"E"+r);
            if (text(L+"K"+r).isEmpty()) throw new IllegalArgumentException("Missing bank timing at Ledger!K"+r);
            // FU is a review flag. HR still uses the recorded date.
            boolean early=cleared!=null && cleared.isAfter(LocalDate.of(year,1,1)) && cleared.isBefore(issued);
            out.put(L+"FU"+r,early?ONE:ZERO);
            var item=new Outstanding.Item(net,!text(L+"F"+r).isEmpty(),cleared,checkedDate(L+"Q"+r));
            movements.add(new Outstanding.Movement(r,issued,item,matches(L+"K"+r,"AE25"),
                    matches(L+"AI"+r,"Y35") || matches(L+"AJ"+r,"AB43"),badDebt.signum()!=0));
        }
        var end=java.time.YearMonth.of(year,quarter*3).atEndOfMonth();
        var result=Outstanding.calculate(end,opening,movements);
        int row=41;
        for (var m:result.selected()) {
            if (row>325) throw new IllegalArgumentException("Outstanding register exceeds template row 325");
            out.put(o+"P"+row,BigDecimal.valueOf(m.sourceRow()));
            out.put(o+"K"+row,m.item().amount());
            row++;
        }
        int n=0;
        for (var kind:Outstanding.Kind.values()) {
            var v=result.totals().get(kind);
            out.put(o+"AG"+(53+n),v.opening());
            out.put(o+"AH"+(53+n),v.resolved());
            out.put(o+"AI"+(53+n),v.additions());
            out.put(o+"AJ"+(53+n),v.closing());
            out.put(S+"G"+(13+n),v.opening());
            out.put(S+"H"+(13+n),v.closing());
            n++;
        }
        out.put(o+"AH57",result.reversedPayments());
        out.put(o+"AH60",result.reversedReceipts());
        for (String col:List.of("G","H")) out.put(S+col+16,Rules.sum(out::get,S+col,13,15));
    }

    /**
     * Calculates statements after reconstructing outstanding amounts from opening items and
     * ledger activity.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     * @return calculated schedules and statements including the rebuilt register
     * @see Outstanding#calculate
     * @see Statements#calculate
     */
    static Map<String,BigDecimal> reconcile(Function<String,String> input) {
        return calculate(input,true);
    }

    /**
     * Calculates statements using supplied outstanding schedule balances.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     * @return calculated schedule and statement cells keyed by worksheet address
     * @see #reconcile
     */
    static Map<String,BigDecimal> calculate(Function<String,String> input) {
        return calculate(input,false);
    }

    /**
     * Runs the schedules in dependency order. Calculated cells take precedence over source
     * values when assembling the statements.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     * @param reconcile whether to rebuild outstanding amounts from individual movements
     * @return calculated schedule and statement cells keyed by worksheet address
     * @see #reconcile
     */
    private static Map<String,BigDecimal> calculate(Function<String,String> input, boolean reconcile) {
        var s=new Schedules(input);
        s.ledger();
        if (reconcile) s.outstanding(s.out);
        s.banks();
        s.assets();
        s.out.putAll(Statements.calculate(k -> s.out.containsKey(k)?s.out.get(k):s.number(k)));
        return s.out;
    }
}
