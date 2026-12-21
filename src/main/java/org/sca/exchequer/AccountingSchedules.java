package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static java.math.BigDecimal.ZERO;
import static java.math.BigDecimal.ONE;

/** Sparse worksheet inputs for the 2026-03 template. Only source cells are read. */
final class AccountingSchedules
{
    private final Function<String, String> input;
    private final Map<String, BigDecimal> out = new LinkedHashMap<>();
    final int year, quarter;

    /**
     * Selects branch and corporate transfers using the signed ledger and reversal flags.
     * @return four transfer forms with separate event receipts
     */
    AccountingRegisters.RegisterOutput buildTransferSchedules()
    {
        calculateLedgerActivity();
        return TransferSchedules.buildTransferSchedules(this, out);
    }

    /**
     * Applies the support forms' recognition rules to signed ledger splits.
     * @return income and expense details with their workbook totals
     */
    AccountingRegisters.RegisterOutput buildCategorySchedules()
    {
        calculateLedgerActivity();
        return CategorySchedules.buildCategorySchedules(this, out);
    }

    /**
     * Reuses signed splits and recognition flags without requiring bank balances.
     * @return compact fundraising and event rows with their control totals
     * @see BudgetReport#groupEventTransactions
     */
    AccountingRegisters.RegisterOutput buildEventSchedules()
    {
        calculateLedgerActivity();
        var warnings = new ArrayList<String>();
        var sources = BudgetReport.groupEventTransactions(this, out, warnings);
        return EventSchedules.buildEventSchedules(this, out, sources, warnings);
    }

    /**
     * Binds the sparse input reader to a validated reporting year and quarter.
     *
     * @param input sparse source-cell reader keyed by accounting field name
     */
    AccountingSchedules(Function<String, String> input)
    {
        this.input = input;
        year = readNumber("ReportingYear").intValueExact();
        quarter = readNumber("ReportingQuarter").intValueExact();
        if (year < 1901 || year > 9999 || quarter < 1 || quarter > 4)
            throw new IllegalArgumentException(
                    "Expected reporting year in ReportingYear and quarter 1-4 in ReportingQuarter");
    }

    /**
     * Reads a source cell and normalizes missing text to the empty string.
     *
     * @param key accounting field name of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    String readText(String key)
    {
        return Objects.requireNonNullElse(input.apply(key), "");
    }

    /**
     * Reads an unrounded decimal, interpreting a blank schedule amount as zero and identifying
     * malformed cells by name.
     *
     * @param key accounting field name of the source cell
     * @return decimal amount or zero for an absent or empty cell
     * @throws IllegalArgumentException if a nonblank amount cannot be parsed
     */
    BigDecimal readNumber(String key)
    {
        String raw = readText(key);
        if (raw.isEmpty())
            return ZERO;
        try
        {
            return new BigDecimal(raw);
        }
        catch (NumberFormatException e)
        {
            throw new IllegalArgumentException("Invalid amount at " + key);
        }
    }

    /**
     * Converts an optional ISO date or integral Excel date serial to a calendar date.
     *
     * @param key accounting field name of the source cell
     * @return calendar date, or {@code null} for a blank cell
     */
    private LocalDate parseDate(String key)
    {
        String raw = readText(key);
        if (raw.isEmpty())
            return null;
        if (raw.contains("-"))
            return LocalDate.parse(raw);
        return LocalDate.of(1899, 12, 30).plusDays(readNumber(key).longValueExact());
    }

    /**
     * Finds a nonempty classification's zero-based position without regard to case. Reports
     * the source field when no label matches.
     *
     * @param names ordered classification labels from the template
     * @param value classification text to locate
     * @param key accounting field name of the source cell
     * @return zero-based position of the first matching label
     * @throws IllegalArgumentException if no nonempty classification matches
     */
    private static int findLabelIndex(List<String> names, String value, String key)
    {
        for (int n = 0; n < names.size(); n++)
            if (!value.isEmpty() && value.equalsIgnoreCase(names.get(n)))
                return n;
        throw new IllegalArgumentException("Unmapped classification at " + key);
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
    private void calculateLedgerActivity()
    {
        var revenues = new ArrayList<String>();
        var costs = new ArrayList<String>();
        for (String category : getRevenueCategories())
            revenues.add(readText("RevenueLabel" + category));
        for (String category : getExpenseCategories())
            costs.add(readText("ExpenseLabel" + category));
        var functions = getFunctions().stream().map(f -> readText(f + "Label")).toList();
        String now = readText("CurrentTiming");
        for (int r = 0; r < getFields("LedgerIssueDate").size(); r++)
        {
            var transaction = readDate(getFields("LedgerIssueDate").get(r));
            var reversal = readDate(getFields("LedgerReversalDate").get(r));
            int month = StatementCalculations.determineStatementMonth(transaction, year, true);
            boolean included = month > 0 && month <= 3 * quarter;
            boolean active =
                    reversal == null || reversal.getYear() != year || reversal.getMonthValue() > 3 * quarter;
            boolean current = !now.isEmpty() &&
                              now.equalsIgnoreCase(readText(getFields("LedgerRecognitionTiming").get(r)));
            out.put(getFields("LedgerIssueMonth").get(r), BigDecimal.valueOf(month));
            out.put(getFields("LedgerInPeriod").get(r), included ? ONE : ZERO);
            out.put(getFields("LedgerActive").get(r), active ? ONE : ZERO);
            out.put(getFields("LedgerCurrentRecognition").get(r), current ? ONE : ZERO);
            for (int split = 0; split < 4; split++)
            {
                String splitName = "Split" + (split + 1);
                var amount = readNumber(getFields(splitName + "Amount").get(r));
                String inc = readText(getFields(splitName + "Revenue").get(r)),
                       exp = readText(getFields(splitName + "Expense").get(r));
                var signed = exp.isEmpty() ? amount : amount.negate();
                var expense = included && current && active ? amount : ZERO;
                out.put(getFields(splitName + "Signed").get(r), signed);
                out.put(getFields(splitName + "Recognized").get(r), expense);
                if (amount.signum() == 0)
                    continue;
                if (transaction == null || now.isEmpty() ||
                    readText(getFields("LedgerRecognitionTiming").get(r)).isEmpty())
                    throw new IllegalArgumentException("Missing date or timing for " +
                                                       getFields(splitName + "Amount").get(r));
                if (!included || !current)
                    continue;
                if (inc.isEmpty() == exp.isEmpty())
                    throw new IllegalArgumentException("Expected one category at " +
                                                       getFields(splitName + "Amount").get(r));
                // The template's income SUMIFS omits the reversal criterion used for expenses.
                if (!inc.isEmpty())
                {
                    int category = findLabelIndex(revenues, inc, getFields(splitName + "Revenue").get(r));
                    out.merge(splitName + "Revenue" + getRevenueCategories().get(category), signed,
                              BigDecimal::add);
                }
                else if (active)
                {
                    int category = findLabelIndex(costs, exp, getFields(splitName + "Expense").get(r));
                    int fn = findLabelIndex(functions, readText(getFields(splitName + "Function").get(r)),
                                   getFields(splitName + "Function").get(r));
                    out.merge(splitName + getFunctions().get(fn) + getExpenseCategories().get(category),
                              expense, BigDecimal::add);
                }
            }
        }
        for (String category : getRevenueCategories())
        {
            var total = ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String key = "Split" + part + "Revenue" + category;
                out.putIfAbsent(key, ZERO);
                total = total.add(out.get(key));
            }
            out.put("LedgerRevenue" + category, total);
            out.put("Revenue" + category, total);
        }
        for (String category : getExpenseCategories())
        {
            var total = ZERO;
            for (String function : getFunctions())
            {
                var subtotal = ZERO;
                for (int part = 1; part <= 4; part++)
                {
                    String key = "Split" + part + function + category;
                    out.putIfAbsent(key, ZERO);
                    subtotal = subtotal.add(out.get(key));
                }
                out.put("Ledger" + function + category, subtotal);
                out.put("Category" + function + category, subtotal);
                total = total.add(subtotal);
            }
            out.put("LedgerExpense" + category, total);
        }
    }

    /**
     * Groups ten opening and closing balances by interest flag for the statement.
     * <p>Bank4ReportedBalance uses the adjusted balance. UndepositedReportedBalance is a literal. Other slots
     * use the quarter-end statement column.
     */
    private void calculateBankBalances()
    {
        for (String period : List.of("Opening", "Closing"))
            for (String group : List.of("Interest", "NonInterest"))
                out.put(period + "Bank" + group, ZERO);
        for (int n = 0; n < 10; n++)
        {
            String bank = getBankName(n);
            var opening = readNumber(getFields("AccountOpening").get(n));
            // The fourth bank reports its adjusted balance. The tenth uses a literal.
            var closing = n == 9 ? readNumber("UndepositedReportedBalance")
                                 : readNumber(bank + getMonths().get(quarter * 3) +
                                              (n == 3 ? "Adjusted" : "Statement"));
            if (n < 9)
                out.put(bank + "ReportedBalance", closing);
            out.put(getFields("BankOpening").get(n), opening);
            out.put(getFields("BankClosing").get(n), closing);
            if (opening.signum() == 0 && closing.signum() == 0)
                continue;
            String key = bank + "InterestFlag";
            String group = findLabelIndex(List.of(readText("InterestNo"), readText("InterestYes")),
                                          readText(key), key) == 0
                                   ? "NonInterest"
                                   : "Interest";
            out.merge("OpeningBank" + group, opening, BigDecimal::add);
            out.merge("ClosingBank" + group, closing, BigDecimal::add);
        }
    }

    /**
     * Totals assetFields detail ranges and maps them to balance and income schedules.
     * Accumulated depreciation reduces assets, and the fourth quarter enables the annual
     * depreciation expense.
     */
    private void calculateAssets()
    {
        for (String field : getAssetFields())
            out.put("AssetTotal" + field, StatementCalculations.sumRange(this::readNumber, "Asset" + field));
        summarizeInventory(out);
        calculateInventoryCosts(out, quarter);
    }

    /**
     * Supplies the sales deductions and year-end gate shared by both income paths.
     * @param out named asset totals and destination statement inputs
     * @param quarter reporting quarter, one through four
     */
    static void calculateInventoryCosts(Map<String, BigDecimal> out, int quarter)
    {
        out.put("DepreciationEnabled", quarter == 4 ? ONE : ZERO);
        for (String type : List.of("Inventory", "FiveYear", "SevenYear", "Regalia"))
            out.put(type + "SaleCost", out.get("AssetTotal" + type + "Sold"));
    }

    /**
     * Maps item totals to the summary with depreciation presented as a reduction.
     * @param out named inventory totals and destination summary amounts
     * @see AssetReport#calculateAssets
     */
    static void summarizeInventory(Map<String, BigDecimal> out)
    {
        for (String period : List.of("Opening", "Closing"))
        {
            String summary = "Summary" + period, asset = "AssetTotal" + period;
            out.put(summary + "Inventory", out.get(asset + "Inventory"));
            out.put(summary + "DepreciableEquipment",
                    out.get(asset + "FiveYear").add(out.get(asset + "SevenYear")));
            out.put(summary + "AccumulatedDepreciation", out.get(asset + "Depreciation").negate());
            out.put(summary + "Regalia", out.get(asset + "Regalia"));
        }
    }

    /**
     * Parses a date and translates calendar, serial and numeric errors into a diagnostic
     * naming the input cell.
     *
     * @param key accounting field name of the source cell
     * @return parsed date or {@code null} for a blank cell
     * @throws IllegalArgumentException if the source contains an invalid date
     * @see #parseDate
     */
    LocalDate readDate(String key)
    {
        try
        {
            return parseDate(key);
        }
        catch (java.time.DateTimeException | ArithmeticException | IllegalArgumentException e)
        {
            throw new IllegalArgumentException("Expected a valid date or blank at " + key);
        }
    }

    /**
     * Tests a nonempty ledger value against a Summary classification label without regard to
     * case.
     *
     * @param key accounting field name of the source cell
     * @param setting Summary field name containing the expected label
     * @return true for a nonempty match ignoring case
     */
    boolean matchesSetting(String key, String setting)
    {
        return !readText(key).isEmpty() && readText(key).equalsIgnoreCase(readText(setting));
    }

    /**
     * Builds just the outstanding schedule from source fields and previously signed ledger
     * splits, without requiring a full income schedule.
     *
     * @param input sparse source-cell reader keyed by accounting field name
     * @param splits signed ledger amounts keyed by split output name
     * @return register and summary amounts keyed by accounting field name
     * @see OutstandingItems#calculateOutstandingItems
     */
    static Map<String, BigDecimal> calculateOutstandingItems(Function<String, String> input,
                                                             Map<String, BigDecimal> splits)
    {
        var schedule = new AccountingSchedules(input);
        schedule.calculateOutstandingItems(splits);
        return schedule.out;
    }

    /**
     * Writes register entries, category totals and opening reversals into the current
     * schedule.
     * <p>RegisterSourceRow members retain ledger row numbers for tracing. The early-clearance flag
     * is advisory. Selection still uses the recorded date. Register overflow is rejected to
     * avoid truncating financial activity.
     *
     * @param splits signed ledger amounts keyed by split output name
     * @see OutstandingItems#calculateOutstandingItems
     */
    private void calculateOutstandingItems(Map<String, BigDecimal> splits)
    {
        for (String key : List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt", "ExpenseLabelTransferOut",
                                  "CurrentTiming"))
            if (readText(key).isBlank())
                throw new IllegalArgumentException("Missing classification " + key);
        var opening = new ArrayList<OutstandingItems.PendingItem>();
        var movements = new ArrayList<OutstandingItems.LedgerMovement>();

        for (int r = 0; r < getFields("CarryAmount").size(); r++)
        {
            var amount = readNumber(getFields("CarryAmount").get(r));
            if (amount.signum() != 0)
                opening.add(new OutstandingItems.PendingItem(
                        amount, !readText(getFields("CarryReference").get(r)).isEmpty(),
                        readDate(getFields("CarryClearingDate").get(r)),
                        readDate(getFields("CarryReversalDate").get(r))));
        }
        for (int r = 0; r < getFields("LedgerIssueDate").size(); r++)
        {
            var net = ZERO;
            var badDebt = ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String splitName = "Split" + part;
                var amount = splits.get(getFields(splitName + "Signed").get(r));
                net = net.add(amount);
                if (matchesSetting(getFields(splitName + "Expense").get(r), "ExpenseLabelBadDebt"))
                    badDebt = badDebt.add(amount);
            }
            out.put(getFields("LedgerNetAmount").get(r), net);
            if (net.signum() == 0)
                continue;
            var issued = readDate(getFields("LedgerIssueDate").get(r));
            var cleared = readDate(getFields("LedgerClearingDate").get(r));
            if (readText(getFields("LedgerBankTiming").get(r)).isEmpty())
                throw new IllegalArgumentException("Missing bank timing at " +
                                                   getFields("LedgerBankTiming").get(r));
            // LedgerEarlyClearance is advisory. RegisterSourceRow still uses LedgerClearingDate.
            boolean early =
                    cleared != null && cleared.isAfter(LocalDate.of(year, 1, 1)) && cleared.isBefore(issued);
            out.put(getFields("LedgerEarlyClearance").get(r), early ? ONE : ZERO);
            var item = new OutstandingItems.PendingItem(
                    net, !readText(getFields("LedgerReference").get(r)).isEmpty(), cleared,
                    readDate(getFields("LedgerReversalDate").get(r)));
            movements.add(new OutstandingItems.LedgerMovement(
                    getLedgerRow(r), issued, item,
                    matchesSetting(getFields("LedgerBankTiming").get(r), "CurrentTiming"),
                    matchesSetting(getFields("Split1Revenue").get(r), "RevenueLabelTransferIn") ||
                            matchesSetting(getFields("Split1Expense").get(r), "ExpenseLabelTransferOut"),
                    badDebt.signum() != 0));
        }
        var end = java.time.YearMonth.of(year, quarter * 3).atEndOfMonth();
        var result = OutstandingItems.calculateOutstandingItems(end, opening, movements);
        int row = 0;
        for (var m : result.selected())
        {
            if (row >= getFields("RegisterAmount").size())
                throw new IllegalArgumentException("Outstanding register exceeds RegisterAmount capacity");
            out.put(getFields("RegisterSourceRow").get(row), BigDecimal.valueOf(m.sourceRow()));
            out.put(getFields("RegisterAmount").get(row), m.item().amount());
            row++;
        }
        for (var kind : OutstandingItems.ItemKind.values())
        {
            var v = result.totals().get(kind);
            String item = switch (kind)
            {
                case OUTGOING -> "OutstandingPayments";
                case INCOMING_INSTRUMENT -> "PendingChecks";
                case CASH -> "PendingCash";
            };
            out.put("RegisterOpening" + item, v.opening());
            out.put("RegisterResolved" + item, v.resolved());
            out.put("RegisterAdded" + item, v.additions());
            out.put("RegisterClosing" + item, v.calculateClosingBalance());
            out.put("SummaryOpening" + item, v.opening());
            out.put("SummaryClosing" + item, v.calculateClosingBalance());
        }
        out.put("ReversedPayments", result.reversedPayments());
        out.put("ReversedReceipts", result.reversedReceipts());
        for (String period : List.of("Opening", "Closing"))
            out.put("Summary" + period + "OutstandingTotal",
                    StatementCalculations.sumRange(out::get, period + "OutstandingItems"));
    }

    /**
     * Reconciles independently derived cash and net worth against recognized income and expenses.
     * Bank results supply both cash classes. Inventory supplies sale costs and functional charges.
     * @param source named inputs shared by all schedules
     * @return named calculations and all review warnings, including an unexplained difference
     * @throws IllegalArgumentException if cash classification or transaction inputs are incomplete
     * @see BankReport#buildReport
     * @see AssetReport#calculateNetWorth(Function, boolean)
     * @see FinancialStatements#calculateStatements
     */
    static AssetReport.ReportBalances buildReport(Function<String, String> source)
    {
        var bank = BankReport.buildReport(source);
        if (!bank.cells().containsKey("ClosingCash"))
            throw new IllegalArgumentException(
                    "Supply interest, transfer and bad-debt labels for ClosingCash");
        var balance = AssetReport.calculateNetWorth(key ->
        {
            var amount = bank.cells().get(key);
            return amount == null ? source.apply(key) : amount.toPlainString();
        }, true);
        var schedule = new AccountingSchedules(source);
        schedule.calculateLedgerActivity();
        var lines = schedule.out;
        lines.putAll(bank.cells());
        lines.putAll(balance.amounts());
        var warnings = new ArrayList<>(bank.warnings());
        warnings.addAll(balance.warnings());
        var statement = FinancialStatements.calculateStatements(key -> key.equals("MerchantSameEntity")
                ? schedule.readNumber(key) : Objects.requireNonNull(lines.get(key), key));
        if (statement.get("ChangeNetWorth").compareTo(lines.get("ChangeNetWorth")) != 0)
            throw new IllegalStateException("Balance and statement disagree on ChangeNetWorth");
        lines.putAll(statement);
        schedule.calculateFundBalances(warnings);
        BudgetReport.calculateBudget(schedule, lines, warnings);
        var difference = lines.get("ReconciliationDifference");
        if (difference.signum() != 0)
            warnings.add("ReconciliationDifference " + difference + " requires review before closing.");
        return new AssetReport.ReportBalances(Collections.unmodifiableMap(lines), List.copyOf(warnings));
    }

    /**
     * Calculates statements after reconstructing outstanding amounts from opening items and
     * ledger activity.
     *
     * @param input sparse source-cell reader keyed by accounting field name
     * @return calculated schedules and statements including the rebuilt register
     * @see OutstandingItems#calculateOutstandingItems
     * @see FinancialStatements#calculateStatements
     */
    static Map<String, BigDecimal> reconcileStatements(Function<String, String> input)
    {
        return calculateSchedules(input, true);
    }

    /**
     * Calculates statements using supplied outstanding schedule balances.
     *
     * @param input sparse source-cell reader keyed by accounting field name
     * @return calculated schedule and statement cells keyed by accounting field name
     * @see #reconcileStatements
     */
    static Map<String, BigDecimal> calculateSchedules(Function<String, String> input)
    {
        return calculateSchedules(input, false);
    }

    /**
     * Runs the schedules in dependency order. Calculated cells take precedence over source
     * values when assembling the statements.
     *
     * @param input sparse source-cell reader keyed by accounting field name
     * @param reconcile whether to rebuild outstanding amounts from individual movements
     * @return calculated schedule and statement cells keyed by accounting field name
     * @see #reconcileStatements
     */
    private static Map<String, BigDecimal> calculateSchedules(Function<String, String> input,
                                                              boolean reconcile)
    {
        var s = new AccountingSchedules(input);
        s.calculateLedgerActivity();
        if (reconcile)
            s.calculateOutstandingItems(s.out);
        s.calculateBankBalances();
        s.calculateAssets();
        s.out.putAll(FinancialStatements.calculateStatements(
                k -> s.out.containsKey(k) ? s.out.get(k) : s.readNumber(k)));
        return s.out;
    }

    /**
     * Checks declared fund balances independently of transfer activity. A transfer
     * moves money between funds without changing the branch's available resources.
     *
     * @param warnings review items shared with the bank and statement checks
     * @see #calculateLedgerActivity()
     */
    private void calculateFundBalances(List<String> warnings)
    {
        var names = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        var opening = ZERO;
        var closing = ZERO;
        boolean supplied = false;
        for (int i = 0; i < getFields("FundName").size(); i++)
        {
            String nameKey = getFields("FundName").get(i);
            String name = readText(nameKey).strip();
            String start = getFields("FundOpening").get(i);
            String end = getFields("FundClosing").get(i);
            if (name.isEmpty() && readText(start).isEmpty() && readText(end).isEmpty())
                continue;
            supplied = true;
            if (name.isEmpty())
                warnings.add("Missing " + nameKey);
            else if (names.putIfAbsent(name, i + 1) != null)
                throw new IllegalArgumentException("Duplicate fund at " + nameKey);
            opening = opening.add(readNumber(start));
            closing = closing.add(readNumber(end));
            out.put(getFields("FundChange").get(i),
                    StatementCalculations.roundToCents(readNumber(end).subtract(readNumber(start))));
        }
        if (supplied)
        {
            checkFunds("Opening", StatementCalculations.roundToCents(opening), warnings);
            checkFunds("Closing", StatementCalculations.roundToCents(closing), warnings);
            out.put("FundTotalChange", out.get("ClosingFundTotal").subtract(out.get("OpeningFundTotal")));
        }
        checkFundTransfers(names, warnings);
    }

    /**
     * Compares declarations with cash plus short-term assets less obligations.
     * Inventory, equipment, regalia and newsletter liabilities are excluded.
     *
     * @param period Opening or Closing
     * @param total rounded sum of the declarations
     * @param warnings destination for differences
     */
    private void checkFunds(String period, BigDecimal total, List<String> warnings)
    {
        var basis = out.get(period + "Cash").add(out.get(period + "InterestBearingCash"));
        for (String asset : List.of("Receivables", "PrepaidExpenses", "OtherAssets"))
            basis = basis.add(out.get(period + asset));
        for (String debt : List.of("DeferredRevenue", "Payables", "OtherLiabilities"))
            basis = basis.subtract(out.get(period + debt));
        basis = StatementCalculations.roundToCents(basis);
        out.put(period + "FundTotal", total);
        out.put(period + "FundBasis", basis);
        var difference = total.subtract(basis);
        out.put(period + "FundDifference", difference);
        if (difference.signum() != 0)
            warnings.add(period + "FundDifference " + difference);
    }

    /**
     * Selects transfers by the first split and groups the entire signed entry
     * by issue date. Opposite differences on different dates must remain visible.
     *
     * @param names case-insensitive lookup of declared fund numbers
     * @param warnings destination for unknown funds and unbalanced dates
     */
    private void checkFundTransfers(Map<String, Integer> names, List<String> warnings)
    {
        var days = new TreeMap<LocalDate, BigDecimal>();
        var incoming = ZERO;
        var outgoing = ZERO;
        for (int i = 0; i < getFields("LedgerFund").size(); i++)
        {
            if (!matchesSetting(getFields("Split1Revenue").get(i), "RevenueLabelTransferIn")
                    && !matchesSetting(getFields("Split1Expense").get(i), "ExpenseLabelTransferOut"))
                continue;
            var amount = ZERO;
            for (int part = 1; part <= 4; part++)
                amount = amount.add(out.get(getFields("Split" + part + "Signed").get(i)));
            if (amount.signum() == 0)
                continue;
            days.merge(readDate(getFields("LedgerIssueDate").get(i)), amount, BigDecimal::add);
            String key = getFields("LedgerFund").get(i);
            Integer fund = names.get(readText(key).strip());
            if (fund == null)
                warnings.add("Missing or unknown " + key);
            else
                out.merge((amount.signum() < 0 ? "FundTransfersOut_" : "FundTransfersIn_") + fund,
                          amount, BigDecimal::add);
            if (amount.signum() < 0)
                outgoing = outgoing.add(amount);
            else
                incoming = incoming.add(amount);
        }
        out.put("FundTransfersOut", outgoing);
        out.put("FundTransfersIn", incoming);
        out.put("FundTransferDifference", incoming.add(outgoing));
        days.forEach((day, amount) ->
        {
            if (amount.signum() != 0)
                warnings.add("FundTransferDifference on " + day + " is " + amount);
        });
    }

}
