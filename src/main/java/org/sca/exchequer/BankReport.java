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
    private final int reportingYear, lastReportingMonth;
    private final Map<String, BankAccount> accounts = new LinkedHashMap<>();

    /** Owns the opening entries and ledger movements for one reconciliation. */
    private static final class BankAccount
    {
        private final int accountIndex;
        private final List<BankEntry> openingEntries = new ArrayList<>();
        private final List<BankEntry> ledgerMovements = new ArrayList<>();

        /**
         * Creates an empty account.
         * @param accountIndex zero-based slot, with nine reserved for undeposited funds
         */
        private BankAccount(int accountIndex)
        {
            this.accountIndex = accountIndex;
        }

        /**
         * Carries an unresolved prior-year item into the account.
         * @param openingEntry outstanding item
         */
        private void addOpeningEntry(BankEntry openingEntry)
        {
            openingEntries.add(openingEntry);
        }

        /**
         * Posts a current-year movement to the account.
         * @param ledgerMovement signed transaction with its settlement dates
         */
        private void addLedgerMovement(BankEntry ledgerMovement)
        {
            ledgerMovements.add(ledgerMovement);
        }

        /**
         * Provides opening items for reconciliation.
         * @return read-only view in input order
         */
        private List<BankEntry> getOpeningEntries()
        {
            return Collections.unmodifiableList(openingEntries);
        }

        /**
         * Provides current transactions for reconciliation.
         * @return read-only view in ledger order
         */
        private List<BankEntry> getLedgerMovements()
        {
            return Collections.unmodifiableList(ledgerMovements);
        }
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
        reportingYear = readAmount("ReportingYear", true).intValueExact();
        int quarter = readAmount("ReportingQuarter", true).intValueExact();
        if (reportingYear < 1901 || reportingYear > 9999 || quarter < 1 || quarter > 4)
            throw new IllegalArgumentException("Invalid year or quarter");
        lastReportingMonth = quarter * 3;
    }

    /**
     * Reads an accounting field as text, treating a missing cell as an empty string.
     *
     * @param fieldName accounting field name of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    private String readText(String fieldName)
    {
        return Objects.requireNonNullElse(source.apply(fieldName), "");
    }
    /**
     * Parses a decimal without rounding. Only optional blanks become zero, since a missing
     * bank statement must be distinguishable from a reported zero balance.
     *
     * @param fieldName accounting field name of the source cell
     * @param required whether a blank amount must be rejected
     * @return parsed amount or zero for an optional blank
     * @throws IllegalArgumentException if a required value is missing or an amount is malformed
     */
    private BigDecimal readAmount(String fieldName, boolean required)
    {
        var rawValue = readText(fieldName);
        if (rawValue.isEmpty() && !required)
            return BigDecimal.ZERO;
        try
        {
            return new BigDecimal(rawValue);
        }
        catch (NumberFormatException exception)
        {
            throw new IllegalArgumentException("Missing or invalid amount at " + fieldName);
        }
    }
    /**
     * Reads an optional ISO date or whole Excel serial using the workbook's 1900 date system.
     * Invalid input identifies the source cell.
     *
     * @param fieldName accounting field name of the source cell
     * @return calendar date, or {@code null} for a blank cell
     * @throws IllegalArgumentException if the cell contains an invalid date
     */
    private LocalDate readDate(String fieldName)
    {
        var rawValue = readText(fieldName);
        if (rawValue.isEmpty())
            return null;
        try
        {
            return rawValue.contains("-")
                    ? LocalDate.parse(rawValue)
                    : LocalDate.of(1899, 12, 30).plusDays(new BigDecimal(rawValue).longValueExact());
        }
        catch (RuntimeException exception)
        {
            throw new IllegalArgumentException("Invalid date at " + fieldName);
        }
    }

    /**
     * Resolves an account reference by trimmed, case-insensitive name and rejects references
     * outside the configured account slots.
     *
     * @param fieldName accounting field name of the source cell
     * @return configured account matching the referenced name
     * @throws IllegalArgumentException if the account name is unknown
     */
    private BankAccount resolveAccount(String fieldName)
    {
        String accountName = readText(fieldName).strip().toLowerCase(Locale.ROOT);
        BankAccount bankAccount = accounts.get(accountName);
        if (bankAccount == null)
            throw new IllegalArgumentException("Unknown bank at " + fieldName);
        return bankAccount;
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
        for (int bankIndex = 0; bankIndex < 10; bankIndex++)
        {
            String name = readText(getFields("AccountName").get(bankIndex)).strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.equals("-"))
                continue;
            if (accounts.putIfAbsent(
                        name, new BankAccount(bankIndex)) != null)
                throw new IllegalArgumentException("Duplicate bank at " +
                                                   getFields("AccountName").get(bankIndex));
        }
        if (accounts.isEmpty())
            throw new IllegalArgumentException("Supply bank names in AccountName");
        for (int openingItemIndex = 0; openingItemIndex < getFields("CarryAmount").size(); openingItemIndex++)
        {
            var value = readAmount(getFields("CarryAmount").get(openingItemIndex), false);
            if (value.signum() == 0)
                continue;
            var cleared = readDate(getFields("CarryClearingDate").get(openingItemIndex));
            var reversed = readDate(getFields("CarryReversalDate").get(openingItemIndex));
            var event = reversed != null ? reversed : cleared;
            if (event != null && event.getYear() < reportingYear)
                throw new IllegalArgumentException("Opening item already resolved at " +
                                                   getFields("CarryAmount").get(openingItemIndex));
            String accountField = getFields("CarryAccount").get(openingItemIndex);
            BankAccount bankAccount = resolveAccount(accountField);
            BankEntry openingEntry = new BankEntry(value, null, cleared, reversed);
            bankAccount.addOpeningEntry(openingEntry);
        }
        var currentTimingLabel = readText("CurrentTiming");
        if (currentTimingLabel.isBlank())
            throw new IllegalArgumentException("Missing CurrentTiming");
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            var netAmount = BigDecimal.ZERO;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String splitName = "Split" + splitNumber;
                var value = readAmount(getFields(splitName + "Amount").get(transactionIndex), false);
                var signed = readText(getFields(splitName + "Expense").get(transactionIndex)).isEmpty()
                                     ? value
                                     : value.negate();
                splits.put(getFields(splitName + "Signed").get(transactionIndex), signed);
                netAmount = netAmount.add(signed);
            }
            if (netAmount.signum() == 0)
                continue;
            var issued = readDate(getFields("LedgerIssueDate").get(transactionIndex));
            if (issued == null || issued.getYear() != reportingYear)
                throw new IllegalArgumentException("Check issue year at " +
                                                   getFields("LedgerIssueDate").get(transactionIndex));
            var timing = readText(getFields("LedgerBankTiming").get(transactionIndex));
            if (timing.isBlank())
                throw new IllegalArgumentException("Missing " +
                                                   getFields("LedgerBankTiming").get(transactionIndex));
            if (!timing.equalsIgnoreCase(currentTimingLabel))
            {
                if (!timing.equalsIgnoreCase(readText("PreviousTiming")) &&
                    !timing.equalsIgnoreCase(readText("AlternateTiming")) &&
                    !timing.equalsIgnoreCase(readText("FutureTiming")))
                    throw new IllegalArgumentException("Unrecognized bank timing at " +
                                                       getFields("LedgerBankTiming").get(transactionIndex));
                continue;
            }
            var cleared = readDate(getFields("LedgerClearingDate").get(transactionIndex));
            var reversed = readDate(getFields("LedgerReversalDate").get(transactionIndex));
            if (cleared != null && cleared.isBefore(issued))
                warnings.add(getFields("LedgerClearingDate").get(transactionIndex) +
                             " precedes issue date. Review the affected months.");
            if (reversed != null &&
                (reversed.isBefore(issued) || cleared == null || reversed.isBefore(cleared)))
                throw new IllegalArgumentException("Review reversal at " +
                                                   getFields("LedgerReversalDate").get(transactionIndex));
            String accountField = getFields("LedgerAccount").get(transactionIndex);
            BankAccount bankAccount = resolveAccount(accountField);
            BankEntry ledgerMovement = new BankEntry(netAmount, issued, cleared, reversed);
            bankAccount.addLedgerMovement(ledgerMovement);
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
            if (bank.accountIndex == 9)
            {
                adapter.writeUndeposited(bank, cells);
                continue;
            }
            adapter.writeAccountBalances(bank, cells);
            BigDecimal accountDifference = cells.get(getFields("BankDifference").get(bank.accountIndex));
            total = total.add(accountDifference);
            closing = closing.add(cells.get(getFields("BankClosing").get(bank.accountIndex)));
        }
        cells.put("AllBanksClosing", closing);
        cells.put("AllBanksDifference", total);
        adapter.classifyAccounts(cells);
        if (List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt", "ExpenseLabelTransferOut")
                    .stream()
                    .anyMatch(fieldName -> !adapter.readText(fieldName).isEmpty()))
        {
            if (!cells.containsKey("OpeningBankTotal"))
                throw new IllegalArgumentException("Cash totals require InterestNo and InterestYes");
            AccountingSchedules.calculateOutstandingItems(source, adapter.splits)
                    .forEach((cashField, value) -> {
                        if (!cashField.startsWith("Ledger"))
                            cells.put(cashField, value);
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
        String nonInterestLabel = readText("InterestNo"), interestLabel = readText("InterestYes");
        var categories = new ArrayList<String>();
        for (int bankIndex = 0; bankIndex < 10; bankIndex++)
            categories.add(readText(getBankName(bankIndex) + "InterestFlag"));
        if (nonInterestLabel.isEmpty() && interestLabel.isEmpty() &&
            categories.stream().allMatch(String::isEmpty) && readText("AccountOpening_10").isEmpty())
            return;
        if (nonInterestLabel.isBlank() || interestLabel.isBlank() ||
            nonInterestLabel.equalsIgnoreCase(interestLabel))
            throw new IllegalArgumentException("Supply distinct labels in InterestNo and InterestYes");

        for (String period : List.of("Opening", "Closing"))
            for (String group : List.of("Interest", "NonInterest"))
                cells.put(period + "Bank" + group, BigDecimal.ZERO);
        for (int bankIndex = 0; bankIndex < 10; bankIndex++)
        {
            var opening = bankIndex == 9 ? readAmount("AccountOpening_10", false)
                                 : cells.get(getBankName(bankIndex) + "OpeningStatement");
            if (opening == null)
                continue;
            var closing = cells.get(getFields("BankClosing").get(bankIndex));
            if (bankIndex < 9)
                cells.put(getFields("AccountOpening").get(bankIndex), opening);
            cells.put(getFields("BankOpening").get(bankIndex), opening);
            cells.merge("AllBanksOpening", opening, BigDecimal::add);
            if (opening.signum() == 0 && closing.signum() == 0)
                continue;
            String label = categories.get(bankIndex);
            String group;
            if (label.equalsIgnoreCase(nonInterestLabel))
                group = "NonInterest";
            else if (label.equalsIgnoreCase(interestLabel))
                group = "Interest";
            else
                throw new IllegalArgumentException("Unmapped classification at " + getBankName(bankIndex) +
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
                account.getOpeningEntries().stream().map(BankEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        cells.put("UndepositedInitialBook", opening);
        for (int monthIndex = 0; monthIndex <= lastReportingMonth; monthIndex++)
        {
            var cutoff = java.time.YearMonth.of(reportingYear, 1).plusMonths(monthIndex - 1).atEndOfMonth();
            var remaining = opening;
            var book = opening;
            for (var entry : account.getOpeningEntries())
            {
                var event = entry.reversed() != null ? entry.reversed() : entry.cleared();
                if (event == null || event.isAfter(cutoff))
                    continue;
                remaining = remaining.subtract(entry.amount());
                if (entry.reversed() != null)
                    book = book.subtract(entry.amount());
            }
            // LedgerIssueDate and LedgerClearingDate determine which splits are pending.
            for (var entry : account.getLedgerMovements())
                if (!entry.issued().isAfter(cutoff) &&
                    (entry.cleared() == null || entry.cleared().isAfter(cutoff)))
                    book = book.add(entry.amount());
            if (monthIndex > 0)
                book = StatementCalculations.roundToCents(book);
            String snapshot = "Undeposited" + getMonths().get(monthIndex);
            cells.put("UndepositedRemaining" + getMonths().get(monthIndex), remaining);
            cells.put(snapshot + "Book", book);
            cells.put(snapshot + "Statement", book.subtract(remaining));
            cells.put(snapshot + "Pending", remaining);
            var adjusted = StatementCalculations.roundToCents(book);
            cells.put(snapshot + "Adjusted", adjusted);
            cells.put(snapshot + "Difference", StatementCalculations.roundToCents(book.subtract(adjusted)));
        }
    }

    /**
     * Writes monthly snapshots and the quarter-end difference used in the statement total.
     * <p>The review flag survives a later balanced month. The fourth slot follows the
     * Bank4ReportedBalance link to the adjusted balance and warns when this changes the reported
     * amount.
     *
     * @param bank independent bank slot with its opening and current movements
     * @param cells destination map of calculated worksheet amounts
     * @see BankReconciliation#reconcileMonths
     */
    private void writeAccountBalances(BankAccount bank, Map<String, BigDecimal> cells)
    {
        String prefix = getBankName(bank.accountIndex);
        var balances = new ArrayList<BigDecimal>();
        balances.add(readAmount(prefix + "InitialStatement", true));
        for (int monthIndex = 1; monthIndex <= lastReportingMonth; monthIndex++)
            balances.add(readAmount(prefix + getMonths().get(monthIndex) + "Statement", true));
        var months = reconcileMonths(reportingYear, readAmount(prefix + "InitialBook", true), balances,
                                     bank.getOpeningEntries(), bank.getLedgerMovements());
        for (int monthIndex = 0; monthIndex <= lastReportingMonth; monthIndex++)
        {
            var monthlyBalance = months.get(monthIndex);
            String snapshot = prefix + getMonths().get(monthIndex);
            cells.put(snapshot + "Book", monthlyBalance.ledger());
            cells.put(snapshot + "Statement", monthlyBalance.statement());
            cells.put(snapshot + "Pending", monthlyBalance.outstanding());
            cells.put(snapshot + "Adjusted", monthlyBalance.adjusted());
            cells.put(snapshot + "Difference", monthlyBalance.difference());
            if (monthlyBalance.difference().signum() != 0)
                warnings.add(snapshot + "Difference"
                             + " difference " + monthlyBalance.difference());
        }
        var quarterEndBalance = months.get(lastReportingMonth);
        var review = quarterEndBalance.priorException() || quarterEndBalance.difference().signum() != 0
                             ? BigDecimal.ONE
                             : BigDecimal.ZERO;
        // Preserve the template link to adjusted balance for the fourth bank only.
        var reported = bank.accountIndex == 3 ? quarterEndBalance.adjusted() : quarterEndBalance.statement();
        if (reported.compareTo(quarterEndBalance.statement()) != 0)
            warnings.add("BankClosing_4 uses Bank4ReportedBalance. Check the original bank statement.");
        cells.put(prefix + "ReportedBalance", reported);
        cells.put(prefix + "Difference", quarterEndBalance.difference());
        cells.put(prefix + "Review", review);
        cells.put(getFields("BankClosing").get(bank.accountIndex), reported);
        cells.put(getFields("BankDifference").get(bank.accountIndex), quarterEndBalance.difference());
        cells.put(getFields("BankReview").get(bank.accountIndex), review);
        if (bank.accountIndex > 0 && quarterEndBalance.openingReversals().signum() != 0)
            warnings.add("Account " + (bank.accountIndex + 1) +
                         " counts opening reversals once. Check template duplication.");
    }
}
