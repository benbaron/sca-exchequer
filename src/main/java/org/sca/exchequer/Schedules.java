package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static java.math.BigDecimal.ZERO;
import static java.math.BigDecimal.ONE;

/** Sparse worksheet inputs for the 2026-03 template. Only source cells are read. */
final class Schedules
{
    private final Function<String, String> input;
    private final Map<String, BigDecimal> out = new LinkedHashMap<>();
    private final int year, quarter;

    /**
     * Binds the sparse input reader to a validated reporting year and quarter.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     */
    private Schedules(Function<String, String> input)
    {
        this.input = input;
        year = number(cell("ReportingYear")).intValueExact();
        quarter = number(cell("ReportingQuarter")).intValueExact();
        if (year < 1901 || year > 9999 || quarter < 1 || quarter > 4)
            throw new IllegalArgumentException(
                    "Expected reporting year in Summary!H6 and quarter 1-4 in Summary!H7");
    }

    /**
     * Reads a source cell and normalizes missing text to the empty string.
     *
     * @param key sheet-qualified address of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    private String text(String key)
    {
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
    private BigDecimal number(String key)
    {
        String raw = text(key);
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
     * @param key sheet-qualified address of the source cell
     * @return calendar date, or {@code null} for a blank cell
     */
    private LocalDate date(String key)
    {
        String raw = text(key);
        if (raw.isEmpty())
            return null;
        if (raw.contains("-"))
            return LocalDate.parse(raw);
        return LocalDate.of(1899, 12, 30).plusDays(number(key).longValueExact());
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
    private static int index(List<String> names, String value, String key)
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
    private void ledger()
    {
        var revenues = new ArrayList<String>();
        var costs = new ArrayList<String>();
        for (String category : revenueCategories())
            revenues.add(text(cell("RevenueLabel" + category)));
        for (String category : expenseCategories())
            costs.add(text(cell("ExpenseLabel" + category)));
        var functions = functions().stream().map(f -> text(cell(f + "Label"))).toList();
        String now = text(cell("CurrentTiming"));
        for (int r = 0; r < range("LedgerIssueDate").size(); r++)
        {
            var transaction = date(range("LedgerIssueDate").get(r));
            var reversal = date(range("LedgerReversalDate").get(r));
            int month = Rules.statementMonth(transaction, year, true);
            boolean included = month > 0 && month <= 3 * quarter;
            boolean active =
                    reversal == null || reversal.getYear() != year || reversal.getMonthValue() > 3 * quarter;
            boolean current =
                    !now.isEmpty() && now.equalsIgnoreCase(text(range("LedgerRecognitionTiming").get(r)));
            out.put(range("LedgerIssueMonth").get(r), BigDecimal.valueOf(month));
            out.put(range("LedgerInPeriod").get(r), included ? ONE : ZERO);
            out.put(range("LedgerActive").get(r), active ? ONE : ZERO);
            out.put(range("LedgerCurrentRecognition").get(r), current ? ONE : ZERO);
            for (int split = 0; split < 4; split++)
            {
                String splitName = "Split" + (split + 1);
                var amount = number(range(splitName + "Amount").get(r));
                String inc = text(range(splitName + "Revenue").get(r)),
                       exp = text(range(splitName + "Expense").get(r));
                var signed = exp.isEmpty() ? amount : amount.negate();
                var expense = included && current && active ? amount : ZERO;
                out.put(range(splitName + "Signed").get(r), signed);
                out.put(range(splitName + "Recognized").get(r), expense);
                if (amount.signum() == 0)
                    continue;
                if (transaction == null || now.isEmpty() ||
                    text(range("LedgerRecognitionTiming").get(r)).isEmpty())
                    throw new IllegalArgumentException("Missing date or timing for Ledger row " +
                                                       ledgerRow(r));
                if (!included || !current)
                    continue;
                if (inc.isEmpty() == exp.isEmpty())
                    throw new IllegalArgumentException("Expected one category at " +
                                                       range(splitName + "Amount").get(r));
                // The template's income SUMIFS omits the reversal criterion used for expenses.
                if (!inc.isEmpty())
                {
                    int category = index(revenues, inc, range(splitName + "Revenue").get(r));
                    out.merge(cell(splitName + "Revenue" + revenueCategories().get(category)), signed,
                              BigDecimal::add);
                }
                else if (active)
                {
                    int category = index(costs, exp, range(splitName + "Expense").get(r));
                    int fn = index(functions, text(range(splitName + "Function").get(r)),
                                   range(splitName + "Function").get(r));
                    out.merge(cell(splitName + functions().get(fn) + expenseCategories().get(category)),
                              expense, BigDecimal::add);
                }
            }
        }
        for (String category : revenueCategories())
        {
            var total = ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String key = cell("Split" + part + "Revenue" + category);
                out.putIfAbsent(key, ZERO);
                total = total.add(out.get(key));
            }
            out.put(cell("LedgerRevenue" + category), total);
            out.put(cell("Revenue" + category), total);
        }
        for (String category : expenseCategories())
        {
            var total = ZERO;
            for (String function : functions())
            {
                var subtotal = ZERO;
                for (int part = 1; part <= 4; part++)
                {
                    String key = cell("Split" + part + function + category);
                    out.putIfAbsent(key, ZERO);
                    subtotal = subtotal.add(out.get(key));
                }
                out.put(cell("Ledger" + function + category), subtotal);
                out.put(cell("Category" + function + category), subtotal);
                total = total.add(subtotal);
            }
            out.put(cell("LedgerExpense" + category), total);
        }
    }

    /**
     * Groups ten opening and closing balances by interest flag for the statement.
     * <p>The fourth slot selects adjusted row 56 and the tenth reads literal X145. Other slots
     * use the quarter-end statement column.
     */
    private void banks()
    {
        for (String period : List.of("Opening", "Closing"))
            for (String group : List.of("Interest", "NonInterest"))
                out.put(cell(period + "Bank" + group), ZERO);
        for (int n = 0; n < 10; n++)
        {
            String bank = bankName(n);
            var opening = number(range("AccountOpening").get(n));
            // The fourth bank reports its adjusted balance. The tenth uses a literal.
            var closing = n == 9 ? number(cell("UndepositedReportedBalance"))
                                 : number(cell(bank + months().get(quarter * 3) +
                                               (n == 3 ? "Adjusted" : "Statement")));
            if (n < 9)
                out.put(cell(bank + "ReportedBalance"), closing);
            out.put(range("BankOpening").get(n), opening);
            out.put(range("BankClosing").get(n), closing);
            if (opening.signum() == 0 && closing.signum() == 0)
                continue;
            String key = cell(bank + "InterestFlag");
            String group =
                    index(List.of(text(cell("InterestNo")), text(cell("InterestYes"))), text(key), key) == 0
                            ? "NonInterest"
                            : "Interest";
            out.merge(cell("OpeningBank" + group), opening, BigDecimal::add);
            out.merge(cell("ClosingBank" + group), closing, BigDecimal::add);
        }
    }

    /**
     * Totals asset detail rows 11 through 519 and maps them to balance and income schedules.
     * Accumulated depreciation reduces assets, and the fourth quarter enables the annual
     * depreciation expense.
     */
    private void assets()
    {
        for (String field : assetFields())
            out.put(cell("AssetTotal" + field), Rules.sum(this::number, "Asset" + field));
        out.put(cell("DepreciationEnabled"), quarter == 4 ? ONE : ZERO);
        for (String period : List.of("Opening", "Closing"))
        {
            String summary = "Summary" + period, asset = "AssetTotal" + period;
            out.put(cell(summary + "Inventory"), out.get(cell(asset + "Inventory")));
            out.put(cell(summary + "DepreciableEquipment"),
                    out.get(cell(asset + "FiveYear")).add(out.get(cell(asset + "SevenYear"))));
            out.put(cell(summary + "AccumulatedDepreciation"),
                    out.get(cell(asset + "Depreciation")).negate());
            out.put(cell(summary + "Regalia"), out.get(cell(asset + "Regalia")));
        }
        for (String type : List.of("Inventory", "FiveYear", "SevenYear", "Regalia"))
            out.put(cell(type + "SaleCost"), out.get(cell("AssetTotal" + type + "Sold")));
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
    private LocalDate checkedDate(String key)
    {
        try
        {
            return date(key);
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
     * @param key sheet-qualified address of the source cell
     * @param setting Summary field name containing the expected label
     * @return true for a nonempty match ignoring case
     */
    private boolean matches(String key, String setting)
    {
        return !text(key).isEmpty() && text(key).equalsIgnoreCase(text(cell(setting)));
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
    static Map<String, BigDecimal> outstanding(Function<String, String> input, Map<String, BigDecimal> splits)
    {
        var schedule = new Schedules(input);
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
    private void outstanding(Map<String, BigDecimal> splits)
    {
        for (String key : List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt", "ExpenseLabelTransferOut",
                                  "CurrentTiming"))
            if (text(cell(key)).isBlank())
                throw new IllegalArgumentException("Missing classification " + cell(key));
        var opening = new ArrayList<Outstanding.Item>();
        var movements = new ArrayList<Outstanding.Movement>();

        for (int r = 0; r < range("CarryAmount").size(); r++)
        {
            var amount = number(range("CarryAmount").get(r));
            if (amount.signum() != 0)
                opening.add(new Outstanding.Item(amount, !text(range("CarryReference").get(r)).isEmpty(),
                                                 checkedDate(range("CarryClearingDate").get(r)),
                                                 checkedDate(range("CarryReversalDate").get(r))));
        }
        for (int r = 0; r < range("LedgerIssueDate").size(); r++)
        {
            var net = ZERO;
            var badDebt = ZERO;
            for (int part = 1; part <= 4; part++)
            {
                String splitName = "Split" + part;
                var amount = splits.get(range(splitName + "Signed").get(r));
                net = net.add(amount);
                if (matches(range(splitName + "Expense").get(r), "ExpenseLabelBadDebt"))
                    badDebt = badDebt.add(amount);
            }
            out.put(range("LedgerNetAmount").get(r), net);
            if (net.signum() == 0)
                continue;
            var issued = checkedDate(range("LedgerIssueDate").get(r));
            var cleared = checkedDate(range("LedgerClearingDate").get(r));
            if (text(range("LedgerBankTiming").get(r)).isEmpty())
                throw new IllegalArgumentException("Missing bank timing at " +
                                                   range("LedgerBankTiming").get(r));
            // FU is a review flag. HR still uses the recorded date.
            boolean early =
                    cleared != null && cleared.isAfter(LocalDate.of(year, 1, 1)) && cleared.isBefore(issued);
            out.put(range("LedgerEarlyClearance").get(r), early ? ONE : ZERO);
            var item = new Outstanding.Item(net, !text(range("LedgerReference").get(r)).isEmpty(), cleared,
                                            checkedDate(range("LedgerReversalDate").get(r)));
            movements.add(new Outstanding.Movement(
                    ledgerRow(r), issued, item, matches(range("LedgerBankTiming").get(r), "CurrentTiming"),
                    matches(range("Split1Revenue").get(r), "RevenueLabelTransferIn") ||
                            matches(range("Split1Expense").get(r), "ExpenseLabelTransferOut"),
                    badDebt.signum() != 0));
        }
        var end = java.time.YearMonth.of(year, quarter * 3).atEndOfMonth();
        var result = Outstanding.calculate(end, opening, movements);
        int row = 0;
        for (var m : result.selected())
        {
            if (row >= range("RegisterAmount").size())
                throw new IllegalArgumentException("Outstanding register exceeds template row 325");
            out.put(range("RegisterSourceRow").get(row), BigDecimal.valueOf(m.sourceRow()));
            out.put(range("RegisterAmount").get(row), m.item().amount());
            row++;
        }
        for (var kind : Outstanding.Kind.values())
        {
            var v = result.totals().get(kind);
            String item = switch (kind)
            {
                case OUTGOING -> "OutstandingPayments";
                case INCOMING_INSTRUMENT -> "PendingChecks";
                case CASH -> "PendingCash";
            };
            out.put(cell("RegisterOpening" + item), v.opening());
            out.put(cell("RegisterResolved" + item), v.resolved());
            out.put(cell("RegisterAdded" + item), v.additions());
            out.put(cell("RegisterClosing" + item), v.closing());
            out.put(cell("SummaryOpening" + item), v.opening());
            out.put(cell("SummaryClosing" + item), v.closing());
        }
        out.put(cell("ReversedPayments"), result.reversedPayments());
        out.put(cell("ReversedReceipts"), result.reversedReceipts());
        for (String period : List.of("Opening", "Closing"))
            out.put(cell("Summary" + period + "OutstandingTotal"),
                    Rules.sum(out::get, period + "OutstandingItems"));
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
    static Map<String, BigDecimal> reconcile(Function<String, String> input)
    {
        return calculate(input, true);
    }

    /**
     * Calculates statements using supplied outstanding schedule balances.
     *
     * @param input sparse source-cell reader keyed by worksheet address
     * @return calculated schedule and statement cells keyed by worksheet address
     * @see #reconcile
     */
    static Map<String, BigDecimal> calculate(Function<String, String> input)
    {
        return calculate(input, false);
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
    private static Map<String, BigDecimal> calculate(Function<String, String> input, boolean reconcile)
    {
        var s = new Schedules(input);
        s.ledger();
        if (reconcile)
            s.outstanding(s.out);
        s.banks();
        s.assets();
        s.out.putAll(Statements.calculate(k -> s.out.containsKey(k) ? s.out.get(k) : s.number(k)));
        return s.out;
    }
}
