package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static org.sca.exchequer.BankReconciliation.*;

/** Builds monthly reconciliation and cash schedules from named accounting fields. */
final class BankReport
{
    private final Function<String, String> source;
    private final int year, lastMonth;
    private final Map<String, Account> accounts = new LinkedHashMap<>();
    /**
     * Movements grouped by the original account position.
     *
     * @param index zero-based slot, with nine reserved for undeposited funds
     * @param opening items carried into the year
     * @param movements current bank movements
     */
    private record Account(int index, List<Entry> opening, List<Entry> movements)
    {
    }

    /**
     * Validates the reporting year and quarter and fixes the last month required for this
     * report.
     *
     * @param source input reader keyed by accounting field name
     * @throws IllegalArgumentException if the reporting period is invalid
     */
    private BankReport(Function<String, String> source)
    {
        this.source = source;
        year = amount("ReportingYear", true).intValueExact();
        int quarter = amount("ReportingQuarter", true).intValueExact();
        if (year < 1901 || year > 9999 || quarter < 1 || quarter > 4)
            throw new IllegalArgumentException("Invalid year or quarter");
        lastMonth = quarter * 3;
    }

    /**
     * Reads an accounting field as text, treating a missing cell as an empty string.
     *
     * @param key accounting field name of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    private String text(String key)
    {
        return Objects.requireNonNullElse(source.apply(key), "");
    }
    /**
     * Parses a decimal without rounding. Only optional blanks become zero, since a missing
     * bank statement must be distinguishable from a reported zero balance.
     *
     * @param key accounting field name of the source cell
     * @param required whether a blank amount must be rejected
     * @return parsed amount or zero for an optional blank
     * @throws IllegalArgumentException if a required value is missing or an amount is malformed
     */
    private BigDecimal amount(String key, boolean required)
    {
        var raw = text(key);
        if (raw.isEmpty() && !required)
            return BigDecimal.ZERO;
        try
        {
            return new BigDecimal(raw);
        }
        catch (NumberFormatException e)
        {
            throw new IllegalArgumentException("Missing or invalid amount at " + key);
        }
    }
    /**
     * Reads an optional ISO date or whole Excel serial using the workbook's 1900 date system.
     * Invalid input identifies the source cell.
     *
     * @param key accounting field name of the source cell
     * @return calendar date, or {@code null} for a blank cell
     * @throws IllegalArgumentException if the cell contains an invalid date
     */
    private LocalDate date(String key)
    {
        var raw = text(key);
        if (raw.isEmpty())
            return null;
        try
        {
            return raw.contains("-")
                    ? LocalDate.parse(raw)
                    : LocalDate.of(1899, 12, 30).plusDays(new BigDecimal(raw).longValueExact());
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException("Invalid date at " + key);
        }
    }

    /**
     * Resolves an account reference by trimmed, case-insensitive name and rejects references
     * outside the configured account slots.
     *
     * @param key accounting field name of the source cell
     * @return configured account matching the referenced name
     * @throws IllegalArgumentException if the account name is unknown
     */
    private Account account(String key)
    {
        var result = accounts.get(text(key).strip().toLowerCase(Locale.ROOT));
        if (result == null)
            throw new IllegalArgumentException("Unknown bank at " + key);
        return result;
    }

    private final Map<String, BigDecimal> splits = new HashMap<>();

    /**
     * Groups opening items and current bank activity by their original account slots.
     * <p>Expense splits reduce the signed transaction total. All split values remain available
     * to the separate outstanding register, which applies its own timing and category filters.
     * An early clearance produces a warning, while an inconsistent reversal stops the report.
     *
     * @throws IllegalArgumentException if a movement has invalid timing, account or reversal data
     */
    private void load()
    {
        for (int n = 0; n < 10; n++)
        {
            String name = text(fields("AccountName").get(n)).strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.equals("-"))
                continue;
            if (accounts.putIfAbsent(name, new Account(n, new ArrayList<>(), new ArrayList<>())) != null)
                throw new IllegalArgumentException("Duplicate bank at " + fields("AccountName").get(n));
        }
        if (accounts.isEmpty())
            throw new IllegalArgumentException("Supply bank names in AccountName");
        for (int r = 0; r < fields("CarryAmount").size(); r++)
        {
            var value = amount(fields("CarryAmount").get(r), false);
            if (value.signum() == 0)
                continue;
            var cleared = date(fields("CarryClearingDate").get(r));
            var reversed = date(fields("CarryReversalDate").get(r));
            var event = reversed != null ? reversed : cleared;
            if (event != null && event.getYear() < year)
                throw new IllegalArgumentException("Opening item already resolved at " +
                                                   fields("CarryAmount").get(r));
            account(fields("CarryAccount").get(r)).opening().add(new Entry(value, null, cleared, reversed));
        }
        var now = text("CurrentTiming");
        if (now.isBlank())
            throw new IllegalArgumentException("Missing CurrentTiming");
        for (int r = 0; r < fields("LedgerIssueDate").size(); r++)
        {
            var net = BigDecimal.ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String splitName = "Split" + part;
                var value = amount(fields(splitName + "Amount").get(r), false);
                var signed = text(fields(splitName + "Expense").get(r)).isEmpty() ? value : value.negate();
                splits.put(fields(splitName + "Signed").get(r), signed);
                net = net.add(signed);
            }
            if (net.signum() == 0)
                continue;
            var issued = date(fields("LedgerIssueDate").get(r));
            if (issued == null || issued.getYear() != year)
                throw new IllegalArgumentException("Check issue year at " + fields("LedgerIssueDate").get(r));
            var timing = text(fields("LedgerBankTiming").get(r));
            if (timing.isBlank())
                throw new IllegalArgumentException("Missing " + fields("LedgerBankTiming").get(r));
            if (!timing.equalsIgnoreCase(now))
            {
                if (!timing.equalsIgnoreCase(text("PreviousTiming")) &&
                    !timing.equalsIgnoreCase(text("AlternateTiming")) &&
                    !timing.equalsIgnoreCase(text("FutureTiming")))
                    throw new IllegalArgumentException("Unrecognized bank timing at " +
                                                       fields("LedgerBankTiming").get(r));
                continue;
            }
            var cleared = date(fields("LedgerClearingDate").get(r));
            var reversed = date(fields("LedgerReversalDate").get(r));
            if (cleared != null && cleared.isBefore(issued))
                warnings.add(fields("LedgerClearingDate").get(r) +
                             " precedes issue date. Review the affected months.");
            if (reversed != null &&
                (reversed.isBefore(issued) || cleared == null || reversed.isBefore(cleared)))
                throw new IllegalArgumentException("Review reversal at " +
                                                   fields("LedgerReversalDate").get(r));
            account(fields("LedgerAccount").get(r))
                    .movements()
                    .add(new Entry(net, issued, cleared, reversed));
        }
    }

    private final List<String> warnings = new ArrayList<>();
    /**
     * Read-only results of a bank report run.
     *
     * @param cells calculated amounts keyed by accounting field name
     * @param warnings review messages in encounter order
     */
    record Report(Map<String, BigDecimal> cells, List<String> warnings)
    {
    }

    /**
     * Builds a read-only snapshot of calculated cells and review warnings from worksheet
     * inputs.
     * <p>The statement total includes the tenth slot's literal balance. Only the nine
     * independent statements contribute reconciliation differences. Classification settings
     * enable the additional cash schedules.
     *
     * @param source input reader keyed by accounting field name
     * @return immutable calculated amounts and review warnings
     * @throws IllegalArgumentException if required inputs are missing or inconsistent
     * @see BankReconciliation#calculate
     * @see Statements#cash
     */
    static Report read(Function<String, String> source)
    {
        var adapter = new BankReport(source);
        adapter.load();
        var cells = new LinkedHashMap<String, BigDecimal>();
        var total = BigDecimal.ZERO;
        var closing = adapter.amount("UndepositedReportedBalance", false);
        cells.put("UndepositedReportedBalance", closing);
        cells.put("BankClosing_10", closing);
        for (var bank : adapter.accounts.values())
        {
            if (bank.index() == 9)
            {
                adapter.writeUndeposited(bank, cells);
                continue;
            }
            total = total.add(adapter.write(bank, cells));
            closing = closing.add(cells.get(fields("BankClosing").get(bank.index())));
        }
        cells.put("AllBanksClosing", closing);
        cells.put("AllBanksDifference", total);
        adapter.classify(cells);
        if (List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt", "ExpenseLabelTransferOut")
                    .stream()
                    .anyMatch(k -> !adapter.text(k).isEmpty()))
        {
            if (!cells.containsKey("OpeningBankTotal"))
                throw new IllegalArgumentException("Cash totals require InterestNo and InterestYes");
            Schedules.outstanding(source, adapter.splits).forEach((key, value) ->
            {
                if (!key.startsWith("Ledger"))
                    cells.put(key, value);
            });
            cells.putAll(Statements.cash(cells::get));
        }
        return new Report(Collections.unmodifiableMap(cells), List.copyOf(adapter.warnings));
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
    private void classify(Map<String, BigDecimal> cells)
    {
        String no = text("InterestNo"), yes = text("InterestYes");
        var categories = new ArrayList<String>();
        for (int n = 0; n < 10; n++)
            categories.add(text(bankName(n) + "InterestFlag"));
        if (no.isEmpty() && yes.isEmpty() && categories.stream().allMatch(String::isEmpty) &&
            text("AccountOpening_10").isEmpty())
            return;
        if (no.isBlank() || yes.isBlank() || no.equalsIgnoreCase(yes))
            throw new IllegalArgumentException("Supply distinct labels in InterestNo and InterestYes");

        for (String period : List.of("Opening", "Closing"))
            for (String group : List.of("Interest", "NonInterest"))
                cells.put(period + "Bank" + group, BigDecimal.ZERO);
        for (int n = 0; n < 10; n++)
        {
            var opening =
                    n == 9 ? amount("AccountOpening_10", false) : cells.get(bankName(n) + "OpeningStatement");
            if (opening == null)
                continue;
            var closing = cells.get(fields("BankClosing").get(n));
            if (n < 9)
                cells.put(fields("AccountOpening").get(n), opening);
            cells.put(fields("BankOpening").get(n), opening);
            cells.merge("AllBanksOpening", opening, BigDecimal::add);
            if (opening.signum() == 0 && closing.signum() == 0)
                continue;
            String label = categories.get(n);
            String group;
            if (label.equalsIgnoreCase(no))
                group = "NonInterest";
            else if (label.equalsIgnoreCase(yes))
                group = "Interest";
            else
                throw new IllegalArgumentException("Unmapped classification at " + bankName(n) +
                                                   "InterestFlag");
            cells.merge("OpeningBank" + group, opening, BigDecimal::add);
            cells.merge("ClosingBank" + group, closing, BigDecimal::add);
        }
        for (String period : List.of("Opening", "Closing"))
            cells.put(period + "BankTotal",
                      cells.get(period + "BankNonInterest").add(cells.get(period + "BankInterest")));
        for (String group : List.of("Interest", "NonInterest"))
        {
            String line = group.equals("Interest") ? "InterestBearingCash" : "NonInterestCash";
            var opening = cells.get("OpeningBank" + group);
            var closing = cells.get("ClosingBank" + group);
            cells.put("Opening" + line, opening);
            cells.put("Closing" + line, closing);
            cells.put("Change" + line, Rules.round(closing.subtract(opening)));
        }
    }

    /**
     * Derives the tenth account's monthly activity without an independent statement.
     * <p>A clearance removes an opening item from the remaining amount. A reversal also
     * removes it from the book. The monthly Undeposited statement is the difference.
     * The balance statement reads the separate {@code UndepositedReportedBalance}.
     *
     * @param account tenth account slot containing undeposited items
     * @param cells destination map of calculated worksheet amounts
     * @see #classify
     */
    private void writeUndeposited(Account account, Map<String, BigDecimal> cells)
    {
        var opening = account.opening().stream().map(Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        cells.put("UndepositedInitialBook", opening);
        for (int m = 0; m <= lastMonth; m++)
        {
            var cutoff = java.time.YearMonth.of(year, 1).plusMonths(m - 1).atEndOfMonth();
            var remaining = opening;
            var book = opening;
            for (var entry : account.opening())
            {
                var event = entry.reversed() != null ? entry.reversed() : entry.cleared();
                if (event == null || event.isAfter(cutoff))
                    continue;
                remaining = remaining.subtract(entry.amount());
                if (entry.reversed() != null)
                    book = book.subtract(entry.amount());
            }
            // LedgerIssueDate and LedgerClearingDate determine which splits are pending.
            for (var entry : account.movements())
                if (!entry.issued().isAfter(cutoff) &&
                    (entry.cleared() == null || entry.cleared().isAfter(cutoff)))
                    book = book.add(entry.amount());
            if (m > 0)
                book = Rules.round(book);
            String snapshot = "Undeposited" + months().get(m);
            cells.put("UndepositedRemaining" + months().get(m), remaining);
            cells.put(snapshot + "Book", book);
            cells.put(snapshot + "Statement", book.subtract(remaining));
            cells.put(snapshot + "Pending", remaining);
            var adjusted = Rules.round(book);
            cells.put(snapshot + "Adjusted", adjusted);
            cells.put(snapshot + "Difference", Rules.round(book.subtract(adjusted)));
        }
    }

    /**
     * Writes a bank's monthly snapshots and returns its quarter-end difference for the
     * statement total.
     * <p>The review flag survives a later balanced month. The fourth slot follows the
     * Bank4ReportedBalance link to the adjusted balance and warns when this changes the reported
     * amount.
     *
     * @param bank independent bank slot with its opening and current movements
     * @param cells destination map of calculated worksheet amounts
     * @return signed ledger balance less adjusted bank balance at cutoff
     * @see BankReconciliation#calculate
     */
    private BigDecimal write(Account bank, Map<String, BigDecimal> cells)
    {
        String prefix = bankName(bank.index());
        var balances = new ArrayList<BigDecimal>();
        balances.add(amount(prefix + "InitialStatement", true));
        for (int m = 1; m <= lastMonth; m++)
            balances.add(amount(prefix + months().get(m) + "Statement", true));
        var months = calculate(year, amount(prefix + "InitialBook", true), balances, bank.opening(),
                               bank.movements());
        for (int m = 0; m <= lastMonth; m++)
        {
            var row = months.get(m);
            String snapshot = prefix + months().get(m);
            cells.put(snapshot + "Book", row.ledger());
            cells.put(snapshot + "Statement", row.statement());
            cells.put(snapshot + "Pending", row.outstanding());
            cells.put(snapshot + "Adjusted", row.adjusted());
            cells.put(snapshot + "Difference", row.difference());
            if (row.difference().signum() != 0)
                warnings.add(snapshot + "Difference"
                             + " difference " + row.difference());
        }
        var end = months.get(lastMonth);
        var review =
                end.priorException() || end.difference().signum() != 0 ? BigDecimal.ONE : BigDecimal.ZERO;
        // Preserve the template link to adjusted balance for the fourth bank only.
        var reported = bank.index() == 3 ? end.adjusted() : end.statement();
        if (reported.compareTo(end.statement()) != 0)
            warnings.add("BankClosing_4 uses Bank4ReportedBalance. Check the original bank statement.");
        cells.put(prefix + "ReportedBalance", reported);
        cells.put(prefix + "Difference", end.difference());
        cells.put(prefix + "Review", review);
        cells.put(fields("BankClosing").get(bank.index()), reported);
        cells.put(fields("BankDifference").get(bank.index()), end.difference());
        cells.put(fields("BankReview").get(bank.index()), review);
        if (bank.index() > 0 && end.openingReversals().signum() != 0)
            warnings.add("Account " + (bank.index() + 1) +
                         " counts opening reversals once. Check template duplication.");
        return end.difference();
    }
}
