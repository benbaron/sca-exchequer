package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static org.sca.exchequer.BankReconciliation.*;

final class BankReport {
    private final Function<String,String> source;
    private final int year, lastMonth;
    private final Map<String,Account> accounts = new LinkedHashMap<>();
    private record Account(int index, List<Entry> opening, List<Entry> movements) {}

    private BankReport(Function<String,String> source) {
        this.source=source;
        year=amount("Summary!H6",true).intValueExact();
        int quarter=amount("Summary!H7",true).intValueExact();
        if (year<1901 || year>9999 || quarter<1 || quarter>4)
            throw new IllegalArgumentException("Invalid year or quarter");
        lastMonth=quarter*3;
    }

    private String text(String key) { return Objects.requireNonNullElse(source.apply(key),""); }
    private BigDecimal amount(String key, boolean required) {
        var raw=text(key);
        if (raw.isEmpty() && !required) return BigDecimal.ZERO;
        try { return new BigDecimal(raw); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Missing or invalid amount at "+key); }
    }
    private LocalDate date(String key) {
        var raw=text(key);
        if (raw.isEmpty()) return null;
        try {
            return raw.contains("-") ? LocalDate.parse(raw)
                : LocalDate.of(1899,12,30).plusDays(new BigDecimal(raw).longValueExact());
        } catch (RuntimeException e) { throw new IllegalArgumentException("Invalid date at "+key); }
    }

    private Account account(String key) {
        var result=accounts.get(text(key).strip().toLowerCase(Locale.ROOT));
        if (result==null) throw new IllegalArgumentException("Unknown bank at "+key);
        return result;
    }

    private void load() {
        for (int n=0;n<9;n++) {
            String name=text("Summary!B"+(19+n)).strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.equals("-")) continue;
            if (accounts.putIfAbsent(name,new Account(n,new ArrayList<>(),new ArrayList<>()))!=null)
                throw new IllegalArgumentException("Duplicate bank at Summary!B"+(19+n));
        }
        if (accounts.isEmpty()) throw new IllegalArgumentException("Supply bank names in Summary!B19:B27");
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
                net=net.add(text(prefix+"J"+r).isEmpty()?value:value.negate());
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
    record Report(Map<String,BigDecimal> cells, List<String> warnings) {}

    static Report read(Function<String,String> source) {
        var adapter=new BankReport(source);
        adapter.load();
        var cells=new LinkedHashMap<String,BigDecimal>();
        var total=BigDecimal.ZERO;
        for (var bank:adapter.accounts.values())
            total=total.add(adapter.write(bank,cells));
        cells.put("BalanceStmt!X19",total);
        return new Report(Collections.unmodifiableMap(cells),List.copyOf(adapter.warnings));
    }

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
