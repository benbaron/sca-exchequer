package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static org.sca.exchequer.BankReconciliation.*;

/** Maps workbook addresses to monthly reconciliation and optional cash schedules. */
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
     * @param source worksheet reader keyed by sheet-qualified address
     * @throws IllegalArgumentException if the reporting period is invalid
     */
    private BankReport(Function<String, String> source)
    {
        this.source = source;
        year = amount(cell("ReportingYear"), true).intValueExact();
        int quarter = amount(cell("ReportingQuarter"), true).intValueExact();
        if (year < 1901 || year > 9999 || quarter < 1 || quarter > 4)
            throw new IllegalArgumentException("Invalid year or quarter");
        lastMonth = quarter * 3;
    }

    /**
     * Reads a worksheet address as text, treating a missing cell as an empty string.
     *
     * @param key sheet-qualified address of the source cell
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
     * @param key sheet-qualified address of the source cell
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
     * @param key sheet-qualified address of the source cell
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
     * @param key sheet-qualified address of the source cell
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
            String name = text(range("AccountName").get(n)).strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.equals("-"))
                continue;
            if (accounts.putIfAbsent(name, new Account(n, new ArrayList<>(), new ArrayList<>())) != null)
                throw new IllegalArgumentException("Duplicate bank at Summary!B" + (19 + n));
        }
        if (accounts.isEmpty())
            throw new IllegalArgumentException("Supply bank names in Summary!B19:B28");
        for (int r = 0; r < range("CarryAmount").size(); r++)
        {
            var value = amount(range("CarryAmount").get(r), false);
            if (value.signum() == 0)
                continue;
            var cleared = date(range("CarryClearingDate").get(r));
            var reversed = date(range("CarryReversalDate").get(r));
            var event = reversed != null ? reversed : cleared;
            if (event != null && event.getYear() < year)
                throw new IllegalArgumentException("Opening item already resolved at " +
                                                   range("CarryAmount").get(r));
            account(range("CarryAccount").get(r)).opening().add(new Entry(value, null, cleared, reversed));
        }
        var now = text(cell("CurrentTiming"));
        if (now.isBlank())
            throw new IllegalArgumentException("Missing Summary!AE25");
        for (int r = 0; r < range("LedgerIssueDate").size(); r++)
        {
            var net = BigDecimal.ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String splitName = "Split" + part;
                var value = amount(range(splitName + "Amount").get(r), false);
                var signed = text(range(splitName + "Expense").get(r)).isEmpty() ? value : value.negate();
                splits.put(range(splitName + "Signed").get(r), signed);
                net = net.add(signed);
            }
            if (net.signum() == 0)
                continue;
            var issued = date(range("LedgerIssueDate").get(r));
            if (issued == null || issued.getYear() != year)
                throw new IllegalArgumentException("Check issue year at " + range("LedgerIssueDate").get(r));
            var timing = text(range("LedgerBankTiming").get(r));
            if (timing.isBlank())
                throw new IllegalArgumentException("Missing " + range("LedgerBankTiming").get(r));
            if (!timing.equalsIgnoreCase(now))
            {
                if (!timing.equalsIgnoreCase(text(cell("AlternateTiming"))) &&
                    !timing.equalsIgnoreCase(text(cell("FutureTiming"))))
                    throw new IllegalArgumentException("Unrecognized bank timing at " +
                                                       range("LedgerBankTiming").get(r));
                continue;
            }
            var cleared = date(range("LedgerClearingDate").get(r));
            var reversed = date(range("LedgerReversalDate").get(r));
            if (cleared != null && cleared.isBefore(issued))
                warnings.add(range("LedgerClearingDate").get(r) +
                             " precedes issue date. Review the affected months.");
            if (reversed != null &&
                (reversed.isBefore(issued) || cleared == null || reversed.isBefore(cleared)))
                throw new IllegalArgumentException("Review reversal at " +
                                                   range("LedgerReversalDate").get(r));
            account(range("LedgerAccount").get(r)).movements().add(new Entry(net, issued, cleared, reversed));
        }
    }

    private final List<String> warnings = new ArrayList<>();
    /**
     * Read-only results of a bank report run.
     *
     * @param cells calculated amounts keyed by worksheet address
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
     * @param source worksheet reader keyed by sheet-qualified address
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
        var closing = adapter.amount(cell("UndepositedReportedBalance"), false);
        cells.put(cell("UndepositedReportedBalance"), closing);
        cells.put(cell("BankClosing_10"), closing);
        for (var bank : adapter.accounts.values())
        {
            if (bank.index() == 9)
            {
                adapter.writeUndeposited(bank, cells);
                continue;
            }
            total = total.add(adapter.write(bank, cells));
            closing = closing.add(cells.get(range("BankClosing").get(bank.index())));
        }
        cells.put(cell("AllBanksClosing"), closing);
        cells.put(cell("AllBanksDifference"), total);
        adapter.classify(cells);
        if (List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt", "ExpenseLabelTransferOut")
                    .stream()
                    .anyMatch(k -> !adapter.text(cell(k)).isEmpty()))
        {
            if (!cells.containsKey(cell("OpeningBankTotal")))
                throw new IllegalArgumentException("Cash totals require Summary!AH17 and Summary!AH16");
            Schedules.outstanding(source, adapter.splits).forEach((key, value) ->
            {
                if (!key.startsWith("Ledger!"))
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
        String no = text(cell("InterestNo")), yes = text(cell("InterestYes"));
        var categories = new ArrayList<String>();
        for (int n = 0; n < 10; n++)
            categories.add(text(cell(bankName(n) + "InterestFlag")));
        if (no.isEmpty() && yes.isEmpty() && categories.stream().allMatch(String::isEmpty) &&
            text(cell("AccountOpening_10")).isEmpty())
            return;
        if (no.isBlank() || yes.isBlank() || no.equalsIgnoreCase(yes))
            throw new IllegalArgumentException("Supply distinct labels in Summary!AH17 and Summary!AH16");

        for (String period : List.of("Opening", "Closing"))
            for (String group : List.of("Interest", "NonInterest"))
                cells.put(cell(period + "Bank" + group), BigDecimal.ZERO);
        for (int n = 0; n < 10; n++)
        {
            var opening = n == 9 ? amount(cell("AccountOpening_10"), false)
                                 : cells.get(cell(bankName(n) + "OpeningStatement"));
            if (opening == null)
                continue;
            var closing = cells.get(range("BankClosing").get(n));
            if (n < 9)
                cells.put(range("AccountOpening").get(n), opening);
            cells.put(range("BankOpening").get(n), opening);
            cells.merge(cell("AllBanksOpening"), opening, BigDecimal::add);
            if (opening.signum() == 0 && closing.signum() == 0)
                continue;
            String label = categories.get(n);
            String group;
            if (label.equalsIgnoreCase(no))
                group = "NonInterest";
            else if (label.equalsIgnoreCase(yes))
                group = "Interest";
            else
                throw new IllegalArgumentException("Unmapped classification at " +
                                                   cell(bankName(n) + "InterestFlag"));
            cells.merge(cell("OpeningBank" + group), opening, BigDecimal::add);
            cells.merge(cell("ClosingBank" + group), closing, BigDecimal::add);
        }
        for (String period : List.of("Opening", "Closing"))
            cells.put(cell(period + "BankTotal"), cells.get(cell(period + "BankNonInterest"))
                                                            .add(cells.get(cell(period + "BankInterest"))));
        for (String group : List.of("Interest", "NonInterest"))
        {
            String line = group.equals("Interest") ? "InterestBearingCash" : "NonInterestCash";
            var opening = cells.get(cell("OpeningBank" + group));
            var closing = cells.get(cell("ClosingBank" + group));
            cells.put(cell("Opening" + line), opening);
            cells.put(cell("Closing" + line), closing);
            cells.put(cell("Change" + line), Rules.round(closing.subtract(opening)));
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
    private void writeUndeposited(Account account, Map<String, BigDecimal> cells)
    {
        var opening = account.opening().stream().map(Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        cells.put(cell("UndepositedInitialBook"), opening);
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
            // Ledger UC45 and subsequent months select issued, uncleared splits.
            for (var entry : account.movements())
                if (!entry.issued().isAfter(cutoff) &&
                    (entry.cleared() == null || entry.cleared().isAfter(cutoff)))
                    book = book.add(entry.amount());
            if (m > 0)
                book = Rules.round(book);
            String snapshot = "Undeposited" + months().get(m);
            cells.put(cell("UndepositedRemaining" + months().get(m)), remaining);
            cells.put(cell(snapshot + "Book"), book);
            cells.put(cell(snapshot + "Statement"), book.subtract(remaining));
            cells.put(cell(snapshot + "Pending"), remaining);
            var adjusted = Rules.round(book);
            cells.put(cell(snapshot + "Adjusted"), adjusted);
            cells.put(cell(snapshot + "Difference"), Rules.round(book.subtract(adjusted)));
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
    private BigDecimal write(Account bank, Map<String, BigDecimal> cells)
    {
        String prefix = bankName(bank.index());
        var balances = new ArrayList<BigDecimal>();
        balances.add(amount(cell(prefix + "InitialStatement"), true));
        for (int m = 1; m <= lastMonth; m++)
            balances.add(amount(cell(prefix + months().get(m) + "Statement"), true));
        var months = calculate(year, amount(cell(prefix + "InitialBook"), true), balances, bank.opening(),
                               bank.movements());
        for (int m = 0; m <= lastMonth; m++)
        {
            var row = months.get(m);
            String snapshot = prefix + months().get(m);
            cells.put(cell(snapshot + "Book"), row.ledger());
            cells.put(cell(snapshot + "Statement"), row.statement());
            cells.put(cell(snapshot + "Pending"), row.outstanding());
            cells.put(cell(snapshot + "Adjusted"), row.adjusted());
            cells.put(cell(snapshot + "Difference"), row.difference());
            if (row.difference().signum() != 0)
                warnings.add(cell(snapshot + "Difference") + " difference " + row.difference());
        }
        var end = months.get(lastMonth);
        var review =
                end.priorException() || end.difference().signum() != 0 ? BigDecimal.ONE : BigDecimal.ZERO;
        // Preserve the template link to adjusted balance for the fourth bank only.
        var reported = bank.index() == 3 ? end.adjusted() : end.statement();
        if (reported.compareTo(end.statement()) != 0)
            warnings.add("BalanceStmt!V12 uses adjusted balance via Accounts!X55. Check statement row 54.");
        cells.put(cell(prefix + "ReportedBalance"), reported);
        cells.put(cell(prefix + "Difference"), end.difference());
        cells.put(cell(prefix + "Review"), review);
        cells.put(range("BankClosing").get(bank.index()), reported);
        cells.put(range("BankDifference").get(bank.index()), end.difference());
        cells.put(range("BankReview").get(bank.index()), review);
        if (bank.index() > 0 && end.openingReversals().signum() != 0)
            warnings.add("Account " + (bank.index() + 1) +
                         " counts opening reversals once. Check template duplication.");
        return end.difference();
    }
}
