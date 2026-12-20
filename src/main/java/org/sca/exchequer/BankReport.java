package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static org.sca.exchequer.BankReconciliation.*;

/** Maps workbook addresses to monthly reconciliation and optional cash schedules. */
final class BankReport {
    private final Function<String,String> source;
    private final int year, lastMonth;
    private final Map<String,Account> accounts = new LinkedHashMap<>();
    /**
     * Movements grouped by the original account position.
     *
     * @param index zero-based slot, with nine reserved for undeposited funds
     * @param opening items carried into the year
     * @param movements current bank movements
     */
    private record Account(int index, List<Entry> opening, List<Entry> movements) {}

    /**
     * Validates the reporting year and quarter and fixes the last month required for this
     * report.
     *
     * @param source worksheet reader keyed by sheet-qualified address
     * @throws IllegalArgumentException if the reporting period is invalid
     */
    private BankReport(Function<String,String> source) {
        this.source=source;
        year=amount("Summary!H6",true).intValueExact();
        int quarter=amount("Summary!H7",true).intValueExact();
        if (year<1901 || year>9999 || quarter<1 || quarter>4)
            throw new IllegalArgumentException("Invalid year or quarter");
        lastMonth=quarter*3;
    }

    /**
     * Reads a worksheet address as text, treating a missing cell as an empty string.
     *
     * @param key sheet-qualified address of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    private String text(String key) { return Objects.requireNonNullElse(source.apply(key),""); }
    /**
     * Parses a decimal without rounding. Only optional blanks become zero, since a missing
     * bank statement must be distinguishable from a reported zero balance.
     *
     * @param key sheet-qualified address of the source cell
     * @param required whether a blank amount must be rejected
     * @return parsed amount or zero for an optional blank
     * @throws IllegalArgumentException if a required value is missing or an amount is malformed
     */
    private BigDecimal amount(String key, boolean required) {
        var raw=text(key);
        if (raw.isEmpty() && !required) return BigDecimal.ZERO;
        try { return new BigDecimal(raw); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Missing or invalid amount at "+key); }
    }
    /**
     * Reads an optional ISO date or whole Excel serial using the workbook's 1900 date system.
     * Invalid input identifies the source cell.
     *
     * @param key sheet-qualified address of the source cell
     * @return calendar date, or {@code null} for a blank cell
     * @throws IllegalArgumentException if the cell contains an invalid date
     */
    private LocalDate date(String key) {
        var raw=text(key);
        if (raw.isEmpty()) return null;
        try {
            return raw.contains("-") ? LocalDate.parse(raw)
                : LocalDate.of(1899,12,30).plusDays(new BigDecimal(raw).longValueExact());
        } catch (RuntimeException e) { throw new IllegalArgumentException("Invalid date at "+key); }
    }

    /**
     * Resolves an account reference by trimmed, case-insensitive name and rejects references
     * outside the configured account slots.
     *
     * @param key sheet-qualified address of the source cell
     * @return configured account matching the referenced name
     * @throws IllegalArgumentException if the account name is unknown
     */
    private Account account(String key) {
        var result=accounts.get(text(key).strip().toLowerCase(Locale.ROOT));
        if (result==null) throw new IllegalArgumentException("Unknown bank at "+key);
        return result;
    }

    private final Map<String,BigDecimal> splits=new HashMap<>();

    /**
     * Groups opening items and current bank activity by their original account slots.
     * <p>Expense splits reduce the signed transaction total. All split values remain available
     * to the separate outstanding register, which applies its own timing and category filters.
     * An early clearance produces a warning, while an inconsistent reversal stops the report.
     *
     * @throws IllegalArgumentException if a movement has invalid timing, account or reversal data
     */
    private void load() {
        for (int n=0;n<10;n++) {
            String name=text("Summary!B"+(19+n)).strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.equals("-")) continue;
            if (accounts.putIfAbsent(name,new Account(n,new ArrayList<>(),new ArrayList<>()))!=null)
                throw new IllegalArgumentException("Duplicate bank at Summary!B"+(19+n));
        }
        if (accounts.isEmpty()) throw new IllegalArgumentException("Supply bank names in Summary!B19:B28");
        for (int r=14;r<=33;r++) {
            var value=amount("Outstanding!K"+r,false);
            if (value.signum()==0) continue;
            var cleared=date("Outstanding!F"+r);
            var reversed=date("Outstanding!L"+r);
            var event=reversed!=null ? reversed : cleared;
            if (event!=null && event.getYear()<year)
                throw new IllegalArgumentException("Opening item already resolved at Outstanding!K"+r);
            account("Outstanding!J"+r).opening().add(new Entry(value,null,cleared,reversed));
        }
        var now=text("Summary!AE25");
        if (now.isBlank()) throw new IllegalArgumentException("Missing Summary!AE25");
        for (int r=9;r<=608;r++) {
            var net=BigDecimal.ZERO;
            for (char split : "ABCD".toCharArray()) {
                String prefix="Ledger!"+split;
                var value=amount(prefix+"H"+r,false);
                var signed=text(prefix+"J"+r).isEmpty()?value:value.negate();
                splits.put(prefix+"O"+r,signed);
                net=net.add(signed);
            }
            if (net.signum()==0) continue;
            var issued=date("Ledger!D"+r);
            if (issued==null || issued.getYear()!=year)
                throw new IllegalArgumentException("Check issue year at Ledger!D"+r);
            var timing=text("Ledger!K"+r);
            if (timing.isBlank()) throw new IllegalArgumentException("Missing Ledger!K"+r);
            if (!timing.equalsIgnoreCase(now)) {
                if (!timing.equalsIgnoreCase(text("Summary!AE24")) && !timing.equalsIgnoreCase(text("Summary!AE26")))
                    throw new IllegalArgumentException("Unrecognized bank timing at Ledger!K"+r);
                continue;
            }
            var cleared=date("Ledger!E"+r);
            var reversed=date("Ledger!Q"+r);
            if (cleared!=null && cleared.isBefore(issued))
                warnings.add("Ledger!E"+r+" precedes issue date. Review the affected months.");
            if (reversed!=null && (reversed.isBefore(issued) || cleared==null || reversed.isBefore(cleared)))
                throw new IllegalArgumentException("Review reversal at Ledger!Q"+r);
            account("Ledger!J"+r).movements().add(new Entry(net,issued,cleared,reversed));
        }
    }

    private final List<String> warnings=new ArrayList<>();
    /**
     * Read-only results of a bank report run.
     *
     * @param cells calculated amounts keyed by worksheet address
     * @param warnings review messages in encounter order
     */
    record Report(Map<String,BigDecimal> cells, List<String> warnings) {}

    /**
     * Builds a read-only snapshot of calculated cells and review warnings from worksheet
     * inputs.
     * <p>The statement total includes the tenth slot's literal balance. Only the nine
     * independent statements contribute reconciliation differences. Classification settings
     * enable the additional cash schedules.
     *
     * @param source worksheet reader keyed by sheet-qualified address
     * @return immutable calculated amounts and review warnings
     * @throws IllegalArgumentException if required inputs are missing or inconsistent
     * @see BankReconciliation#calculate
     * @see Statements#cash
     */
    static Report read(Function<String,String> source) {
        var adapter=new BankReport(source);
        adapter.load();
        var cells=new LinkedHashMap<String,BigDecimal>();
        var total=BigDecimal.ZERO;
        var closing=adapter.amount("Accounts!X145",false);
        cells.put("Accounts!X145",closing);
        cells.put("BalanceStmt!V18",closing);
        for (var bank:adapter.accounts.values()) {
            if (bank.index()==9) {
                adapter.writeUndeposited(bank,cells);
                continue;
            }
            total=total.add(adapter.write(bank,cells));
            closing=closing.add(cells.get("BalanceStmt!V"+(9+bank.index())));
        }
        cells.put("BalanceStmt!V19",closing);
        cells.put("BalanceStmt!X19",total);
        adapter.classify(cells);
        if (List.of("Y35","AB42","AB43").stream().anyMatch(k -> !adapter.text("Summary!"+k).isEmpty())) {
            if (!cells.containsKey("BalanceStmt!P12"))
                throw new IllegalArgumentException("Cash totals require Summary!AH17 and Summary!AH16");
            Schedules.outstanding(source,adapter.splits).forEach((key,value) -> {
                if (!key.startsWith("Ledger!")) cells.put(key,value);
            });
            cells.putAll(Statements.cash(cells::get));
        }
        return new Report(Collections.unmodifiableMap(cells),List.copyOf(adapter.warnings));
    }

    /**
     * Groups opening and closing statement amounts by interest status when classification
     * inputs are present.
     * <p>Account slot numbers preserve gaps in the form. Opening amounts come from statements,
     * not the book balances used for reconciliation. Rejecting unknown labels prevents nonzero
     * amounts from disappearing from both groups.
     *
     * @param cells destination map of calculated worksheet amounts
     * @throws IllegalArgumentException if interest labels are ambiguous or a balance cannot be classified
     * @see Schedules#banks
     */
    private void classify(Map<String,BigDecimal> cells) {
        String no=text("Summary!AH17"), yes=text("Summary!AH16");
        var categories=new ArrayList<String>();
        for (int n=0;n<10;n++) categories.add(text("Accounts!B"+(14+15*n)));
        if (no.isEmpty() && yes.isEmpty() && categories.stream().allMatch(String::isEmpty)
                && text("Summary!G28").isEmpty()) return;
        if (no.isBlank() || yes.isBlank() || no.equalsIgnoreCase(yes))
            throw new IllegalArgumentException("Supply distinct labels in Summary!AH17 and Summary!AH16");

        String b="BalanceStmt!";
        for (String col:List.of("P","Q"))
            for (int row=10;row<=11;row++) cells.put(b+col+row,BigDecimal.ZERO);
        for (int n=0;n<10;n++) {
            int row=9+n;
            var opening=n==9 ? amount("Summary!G28",false) : cells.get("Accounts!E"+(9+15*n));
            if (opening==null) continue;
            var closing=cells.get(b+"V"+row);
            if (n<9) cells.put("Summary!G"+(19+n),opening);
            cells.put(b+"U"+row,opening);
            cells.merge(b+"U19",opening,BigDecimal::add);
            if (opening.signum()==0 && closing.signum()==0) continue;
            String label=categories.get(n);
            int group;
            if (label.equalsIgnoreCase(no)) group=10;
            else if (label.equalsIgnoreCase(yes)) group=11;
            else throw new IllegalArgumentException("Unmapped classification at Accounts!B"+(14+15*n));
            cells.merge(b+"P"+group,opening,BigDecimal::add);
            cells.merge(b+"Q"+group,closing,BigDecimal::add);
        }
        for (String col:List.of("P","Q"))
            cells.put(b+col+12,cells.get(b+col+10).add(cells.get(b+col+11)));
        for (int group=10;group<=11;group++) {
            int row=group==10 ? 11 : 16;
            var opening=cells.get(b+"P"+group);
            var closing=cells.get(b+"Q"+group);
            cells.put(b+"H"+row,opening);
            cells.put(b+"I"+row,closing);
            cells.put(b+"J"+row,Rules.round(closing.subtract(opening)));
        }
    }

    /**
     * Derives the tenth account's monthly activity without an independent statement.
     * <p>A clearance removes an opening item from the remaining amount. A reversal also
     * removes it from the book. Row 144 is the difference between those amounts, while the
     * balance statement reads the separate literal X145.
     *
     * @param account tenth account slot containing undeposited items
     * @param cells destination map of calculated worksheet amounts
     * @see #classify
     */
    private void writeUndeposited(Account account, Map<String,BigDecimal> cells) {
        var opening=account.opening().stream().map(Entry::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
        cells.put("Accounts!C152",opening);
        var columns=List.of("AR","AS","AT","AU","AV","AW","AX","AY","AZ","BA","BB","BC","BD");
        for (int m=0;m<=lastMonth;m++) {
            var cutoff=java.time.YearMonth.of(year,1).plusMonths(m-1).atEndOfMonth();
            var remaining=opening;
            var book=opening;
            for (var entry:account.opening()) {
                var event=entry.reversed()!=null ? entry.reversed() : entry.cleared();
                if (event==null || event.isAfter(cutoff)) continue;
                remaining=remaining.subtract(entry.amount());
                if (entry.reversed()!=null) book=book.subtract(entry.amount());
            }
            // Ledger UC45 and subsequent months select issued, uncleared splits.
            for (var entry:account.movements())
                if (!entry.issued().isAfter(cutoff) && (entry.cleared()==null || entry.cleared().isAfter(cutoff)))
                    book=book.add(entry.amount());
            if (m>0) book=Rules.round(book);
            var col="Accounts!"+"EFGHIJKLMNOPQ".charAt(m);
            cells.put("Outstanding!"+columns.get(m)+"47",remaining);
            cells.put(col+143,book);
            cells.put(col+144,book.subtract(remaining));
            cells.put(col+145,remaining);
            var adjusted=Rules.round(book);
            cells.put(col+146,adjusted);
            cells.put(col+147,Rules.round(book.subtract(adjusted)));
        }
    }

    /**
     * Writes a bank's monthly snapshots and returns its quarter-end difference for the
     * statement total.
     * <p>The review flag survives a later balanced month. The fourth slot follows the
     * workbook's X55 link to the adjusted balance and warns when this changes the reported
     * amount.
     *
     * @param bank independent bank slot with its opening and current movements
     * @param cells destination map of calculated worksheet amounts
     * @return signed ledger balance less adjusted bank balance at cutoff
     * @see BankReconciliation#calculate
     */
    private BigDecimal write(Account bank, Map<String,BigDecimal> cells) {
        int start=8+15*bank.index();
        var balances=new ArrayList<BigDecimal>();
        balances.add(amount("Accounts!C"+(start+8),true));
        for (int m=1;m<=lastMonth;m++)
            balances.add(amount("Accounts!"+"EFGHIJKLMNOPQ".charAt(m)+(start+1),true));
        var months=calculate(year,amount("Accounts!C"+(start+9),true),balances,bank.opening(),bank.movements());
        for (int m=0;m<=lastMonth;m++) {
            var row=months.get(m);
            var col="Accounts!"+"EFGHIJKLMNOPQ".charAt(m);
            cells.put(col+start,row.ledger());
            cells.put(col+(start+1),row.statement());
            cells.put(col+(start+2),row.outstanding());
            cells.put(col+(start+3),row.adjusted());
            cells.put(col+(start+4),row.difference());
            if (row.difference().signum()!=0) warnings.add(col+(start+4)+" difference "+row.difference());
        }
        var end=months.get(lastMonth);
        var review=end.priorException()||end.difference().signum()!=0 ? BigDecimal.ONE : BigDecimal.ZERO;
        // Preserve the template link to adjusted balance for the fourth bank only.
        var reported=bank.index()==3 ? end.adjusted() : end.statement();
        if (reported.compareTo(end.statement())!=0)
            warnings.add("BalanceStmt!V12 uses adjusted balance via Accounts!X55. Check statement row 54.");
        cells.put("Accounts!X"+(start+2),reported);
        cells.put("Accounts!X"+(start+4),end.difference());
        cells.put("Accounts!X"+(start+5),review);
        int row=9+bank.index();
        cells.put("BalanceStmt!V"+row,reported);
        cells.put("BalanceStmt!X"+row,end.difference());
        cells.put("BalanceStmt!Z"+row,review);
        if (bank.index()>0 && end.openingReversals().signum()!=0)
            warnings.add("Account "+(bank.index()+1)+" counts opening reversals once. Check template duplication.");
        return end.difference();
    }
}
