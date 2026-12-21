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
    private final Map<String, BankAccount> accounts = new LinkedHashMap<>();
    /**
     * Movements grouped by the original account position.
     *
     * @param index zero-based slot, with nine reserved for undeposited funds
     * @param opening items carried into the year
     * @param movements current bank movements
     */
    private record BankAccount(int index, List<BankEntry> opening, List<BankEntry> movements)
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
        year = readAmount("ReportingYear", true).intValueExact();
        int quarter = readAmount("ReportingQuarter", true).intValueExact();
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
    private String readText(String key)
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
    private BigDecimal readAmount(String key, boolean required)
    {
        var raw = readText(key);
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
    private LocalDate readDate(String key)
    {
        var raw = readText(key);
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
    private BankAccount resolveAccount(String key)
    {
        var result = accounts.get(readText(key).strip().toLowerCase(Locale.ROOT));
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
    private void loadTransactions()
    {
        for (int n = 0; n < 10; n++)
        {
            String name = readText(getFields("AccountName").get(n)).strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.equals("-"))
                continue;
            if (accounts.putIfAbsent(name, new BankAccount(n, new ArrayList<>(), new ArrayList<>())) != null)
                throw new IllegalArgumentException("Duplicate bank at " + getFields("AccountName").get(n));
        }
        if (accounts.isEmpty())
            throw new IllegalArgumentException("Supply bank names in AccountName");
        for (int r = 0; r < getFields("CarryAmount").size(); r++)
        {
            var value = readAmount(getFields("CarryAmount").get(r), false);
            if (value.signum() == 0)
                continue;
            var cleared = readDate(getFields("CarryClearingDate").get(r));
            var reversed = readDate(getFields("CarryReversalDate").get(r));
            var event = reversed != null ? reversed : cleared;
            if (event != null && event.getYear() < year)
                throw new IllegalArgumentException("Opening item already resolved at " +
                                                   getFields("CarryAmount").get(r));
            resolveAccount(getFields("CarryAccount").get(r))
                    .opening()
                    .add(new BankEntry(value, null, cleared, reversed));
        }
        var now = readText("CurrentTiming");
        if (now.isBlank())
            throw new IllegalArgumentException("Missing CurrentTiming");
        for (int r = 0; r < getFields("LedgerIssueDate").size(); r++)
        {
            var net = BigDecimal.ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String splitName = "Split" + part;
                var value = readAmount(getFields(splitName + "Amount").get(r), false);
                var signed = readText(getFields(splitName + "Expense").get(r)).isEmpty() ? value
                                                                                           : value.negate();
                splits.put(getFields(splitName + "Signed").get(r), signed);
                net = net.add(signed);
            }
            if (net.signum() == 0)
                continue;
            var issued = readDate(getFields("LedgerIssueDate").get(r));
            if (issued == null || issued.getYear() != year)
                throw new IllegalArgumentException("Check issue year at " +
                                                   getFields("LedgerIssueDate").get(r));
            var timing = readText(getFields("LedgerBankTiming").get(r));
            if (timing.isBlank())
                throw new IllegalArgumentException("Missing " + getFields("LedgerBankTiming").get(r));
            if (!timing.equalsIgnoreCase(now))
            {
                if (!timing.equalsIgnoreCase(readText("PreviousTiming")) &&
                    !timing.equalsIgnoreCase(readText("AlternateTiming")) &&
                    !timing.equalsIgnoreCase(readText("FutureTiming")))
                    throw new IllegalArgumentException("Unrecognized bank timing at " +
                                                       getFields("LedgerBankTiming").get(r));
                continue;
            }
            var cleared = readDate(getFields("LedgerClearingDate").get(r));
            var reversed = readDate(getFields("LedgerReversalDate").get(r));
            if (cleared != null && cleared.isBefore(issued))
                warnings.add(getFields("LedgerClearingDate").get(r) +
                             " precedes issue date. Review the affected months.");
            if (reversed != null &&
                (reversed.isBefore(issued) || cleared == null || reversed.isBefore(cleared)))
                throw new IllegalArgumentException("Review reversal at " +
                                                   getFields("LedgerReversalDate").get(r));
            resolveAccount(getFields("LedgerAccount").get(r))
                    .movements()
                    .add(new BankEntry(net, issued, cleared, reversed));
        }
    }

    private final List<String> warnings = new ArrayList<>();
    /**
     * Read-only results of a bank report run.
     *
     * @param cells calculated amounts keyed by accounting field name
     * @param warnings review messages in encounter order
     */
    record BankBalances(Map<String, BigDecimal> cells, List<String> warnings)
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
     * @see BankReconciliation#reconcileMonths
     * @see FinancialStatements#calculateCash
     */
    static BankBalances buildReport(Function<String, String> source)
    {
        var adapter = new BankReport(source);
        adapter.loadTransactions();
        var cells = new LinkedHashMap<String, BigDecimal>();
        var total = BigDecimal.ZERO;
        var closing = adapter.readAmount("UndepositedReportedBalance", false);
        cells.put("UndepositedReportedBalance", closing);
        cells.put("BankClosing_10", closing);
        for (var bank : adapter.accounts.values())
        {
            if (bank.index() == 9)
            {
                adapter.writeUndeposited(bank, cells);
                continue;
            }
            total = total.add(adapter.writeAccountBalances(bank, cells));
            closing = closing.add(cells.get(getFields("BankClosing").get(bank.index())));
        }
        cells.put("AllBanksClosing", closing);
        cells.put("AllBanksDifference", total);
        adapter.classifyAccounts(cells);
        if (List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt", "ExpenseLabelTransferOut")
                    .stream()
                    .anyMatch(k -> !adapter.readText(k).isEmpty()))
        {
            if (!cells.containsKey("OpeningBankTotal"))
                throw new IllegalArgumentException("Cash totals require InterestNo and InterestYes");
            AccountingSchedules.calculateOutstandingItems(source, adapter.splits).forEach((key, value) ->
            {
                if (!key.startsWith("Ledger"))
                    cells.put(key, value);
            });
            cells.putAll(FinancialStatements.calculateCash(cells::get));
        }
        return new BankBalances(Collections.unmodifiableMap(cells), List.copyOf(adapter.warnings));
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
     * @see AccountingSchedules#calculateBankBalances
     */
    private void classifyAccounts(Map<String, BigDecimal> cells)
    {
        String no = readText("InterestNo"), yes = readText("InterestYes");
        var categories = new ArrayList<String>();
        for (int n = 0; n < 10; n++)
            categories.add(readText(getBankName(n) + "InterestFlag"));
        if (no.isEmpty() && yes.isEmpty() && categories.stream().allMatch(String::isEmpty) &&
            readText("AccountOpening_10").isEmpty())
            return;
        if (no.isBlank() || yes.isBlank() || no.equalsIgnoreCase(yes))
            throw new IllegalArgumentException("Supply distinct labels in InterestNo and InterestYes");

        for (String period : List.of("Opening", "Closing"))
            for (String group : List.of("Interest", "NonInterest"))
                cells.put(period + "Bank" + group, BigDecimal.ZERO);
        for (int n = 0; n < 10; n++)
        {
            var opening = n == 9 ? readAmount("AccountOpening_10", false)
                                 : cells.get(getBankName(n) + "OpeningStatement");
            if (opening == null)
                continue;
            var closing = cells.get(getFields("BankClosing").get(n));
            if (n < 9)
                cells.put(getFields("AccountOpening").get(n), opening);
            cells.put(getFields("BankOpening").get(n), opening);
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
                throw new IllegalArgumentException("Unmapped classification at " + getBankName(n) +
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
            cells.put("Change" + line, StatementCalculations.roundToCents(closing.subtract(opening)));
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
     * @see #classifyAccounts
     */
    private void writeUndeposited(BankAccount account, Map<String, BigDecimal> cells)
    {
        var opening =
                account.opening().stream().map(BankEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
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
                book = StatementCalculations.roundToCents(book);
            String snapshot = "Undeposited" + getMonths().get(m);
            cells.put("UndepositedRemaining" + getMonths().get(m), remaining);
            cells.put(snapshot + "Book", book);
            cells.put(snapshot + "Statement", book.subtract(remaining));
            cells.put(snapshot + "Pending", remaining);
            var adjusted = StatementCalculations.roundToCents(book);
            cells.put(snapshot + "Adjusted", adjusted);
            cells.put(snapshot + "Difference", StatementCalculations.roundToCents(book.subtract(adjusted)));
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
     * @see BankReconciliation#reconcileMonths
     */
    private BigDecimal writeAccountBalances(BankAccount bank, Map<String, BigDecimal> cells)
    {
        String prefix = getBankName(bank.index());
        var balances = new ArrayList<BigDecimal>();
        balances.add(readAmount(prefix + "InitialStatement", true));
        for (int m = 1; m <= lastMonth; m++)
            balances.add(readAmount(prefix + getMonths().get(m) + "Statement", true));
        var months = reconcileMonths(year, readAmount(prefix + "InitialBook", true), balances, bank.opening(),
                               bank.movements());
        for (int m = 0; m <= lastMonth; m++)
        {
            var row = months.get(m);
            String snapshot = prefix + getMonths().get(m);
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
        cells.put(getFields("BankClosing").get(bank.index()), reported);
        cells.put(getFields("BankDifference").get(bank.index()), end.difference());
        cells.put(getFields("BankReview").get(bank.index()), review);
        if (bank.index() > 0 && end.openingReversals().signum() != 0)
            warnings.add("Account " + (bank.index() + 1) +
                         " counts opening reversals once. Check template duplication.");
        return end.difference();
    }
}
