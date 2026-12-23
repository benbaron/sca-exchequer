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
    private final Map<String, BigDecimal> calculatedAmounts = new LinkedHashMap<>();
    final int reportingYear, reportingQuarter;

    /**
     * Selects branch and corporate transfers using the signed ledger and reversal flags.
     * @return four transfer forms with separate event receipts
     */
    AccountingRegisters.RegisterOutput buildTransferSchedules()
    {
        calculateLedgerActivity();
        return TransferSchedules.buildTransferSchedules(this, calculatedAmounts);
    }

    /**
     * Applies the support forms' recognition rules to signed ledger splits.
     * @return income and expense details with their workbook totals
     */
    AccountingRegisters.RegisterOutput buildCategorySchedules()
    {
        calculateLedgerActivity();
        return CategorySchedules.buildCategorySchedules(this, calculatedAmounts);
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
        var sources = BudgetReport.groupEventTransactions(this, calculatedAmounts, warnings);
        return EventSchedules.buildEventSchedules(this, calculatedAmounts, sources, warnings);
    }

    /**
     * Binds the sparse input reader to a validated reporting year and quarter.
     *
     * @param input sparse source-cell reader keyed by accounting field name
     */
    AccountingSchedules(Function<String, String> input)
    {
        this.input = input;
        reportingYear = readNumber("ReportingYear").intValueExact();
        reportingQuarter = readNumber("ReportingQuarter").intValueExact();
        if (reportingYear < 1901 || reportingYear > 9999 || reportingQuarter < 1 || reportingQuarter > 4)
            throw new IllegalArgumentException(
                    "Expected reporting year in ReportingYear and quarter 1-4 in ReportingQuarter");
    }

    /**
     * Reads a source cell and normalizes missing text to the empty string.
     *
     * @param fieldName accounting field name of the source cell
     * @return cell text, or an empty string for an absent cell
     */
    String readText(String fieldName)
    {
        return Objects.requireNonNullElse(input.apply(fieldName), "");
    }

    /**
     * Reads an unrounded decimal, interpreting a blank schedule amount as zero and identifying
     * malformed cells by name.
     *
     * @param fieldName accounting field name of the source cell
     * @return decimal amount or zero for an absent or empty cell
     * @throws IllegalArgumentException if a nonblank amount cannot be parsed
     */
    BigDecimal readNumber(String fieldName)
    {
        String rawValue = readText(fieldName);
        if (rawValue.isEmpty())
            return ZERO;
        try
        {
            return new BigDecimal(rawValue);
        }
        catch (NumberFormatException exception)
        {
            throw new IllegalArgumentException("Invalid amount at " + fieldName);
        }
    }

    /**
     * Converts an optional ISO date or integral Excel date serial to a calendar date.
     *
     * @param fieldName accounting field name of the source cell
     * @return calendar date, or {@code null} for a blank cell
     */
    private LocalDate parseDate(String fieldName)
    {
        String rawValue = readText(fieldName);
        if (rawValue.isEmpty())
            return null;
        if (rawValue.contains("-"))
            return LocalDate.parse(rawValue);
        return LocalDate.of(1899, 12, 30).plusDays(readNumber(fieldName).longValueExact());
    }

    /**
     * Finds a nonempty classification's zero-based position without regard to case. Reports
     * the source field when no label matches.
     *
     * @param names ordered classification labels from the template
     * @param value classification text to locate
     * @param fieldName accounting field name of the source cell
     * @return zero-based position of the first matching label
     * @throws IllegalArgumentException if no nonempty classification matches
     */
    private static int findLabelIndex(List<String> names, String value, String fieldName)
    {
        for (int labelIndex = 0; labelIndex < names.size(); labelIndex++)
            if (!value.isEmpty() && value.equalsIgnoreCase(names.get(labelIndex)))
                return labelIndex;
        throw new IllegalArgumentException("Unmapped classification at " + fieldName);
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
        var functions =
                getFunctions().stream().map(functionName -> readText(functionName + "Label")).toList();
        String currentTimingLabel = readText("CurrentTiming");
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            var issueDate = readDate(getFields("LedgerIssueDate").get(transactionIndex));
            var reversal = readDate(getFields("LedgerReversalDate").get(transactionIndex));
            int month = StatementCalculations.determineStatementMonth(issueDate, reportingYear, true);
            boolean inReportingPeriod = month > 0 && month <= 3 * reportingQuarter;
            boolean isActive = reversal == null || reversal.getYear() != reportingYear ||
                               reversal.getMonthValue() > 3 * reportingQuarter;
            boolean recognizedNow = !currentTimingLabel.isEmpty() &&
                                    currentTimingLabel.equalsIgnoreCase(readText(
                                            getFields("LedgerRecognitionTiming").get(transactionIndex)));
            calculatedAmounts.put(getFields("LedgerIssueMonth").get(transactionIndex),
                                  BigDecimal.valueOf(month));
            calculatedAmounts.put(getFields("LedgerInPeriod").get(transactionIndex),
                                  inReportingPeriod ? ONE : ZERO);
            calculatedAmounts.put(getFields("LedgerActive").get(transactionIndex), isActive ? ONE : ZERO);
            calculatedAmounts.put(getFields("LedgerCurrentRecognition").get(transactionIndex),
                                  recognizedNow ? ONE : ZERO);
            for (int split = 0; split < 4; split++)
            {
                String splitName = "Split" + (split + 1);
                var splitAmount = readNumber(getFields(splitName + "Amount").get(transactionIndex));
                String revenueLabel = readText(getFields(splitName + "Revenue").get(transactionIndex)),
                       expenseLabel = readText(getFields(splitName + "Expense").get(transactionIndex));
                var signedAmount = expenseLabel.isEmpty() ? splitAmount : splitAmount.negate();
                var recognizedExpense = inReportingPeriod && recognizedNow && isActive ? splitAmount : ZERO;
                calculatedAmounts.put(getFields(splitName + "Signed").get(transactionIndex), signedAmount);
                calculatedAmounts.put(getFields(splitName + "Recognized").get(transactionIndex),
                                      recognizedExpense);
                if (splitAmount.signum() == 0)
                    continue;
                if (issueDate == null || currentTimingLabel.isEmpty() ||
                    readText(getFields("LedgerRecognitionTiming").get(transactionIndex)).isEmpty())
                    throw new IllegalArgumentException("Missing date or timing for " +
                                                       getFields(splitName + "Amount").get(transactionIndex));
                if (!inReportingPeriod || !recognizedNow)
                    continue;
                if (revenueLabel.isEmpty() == expenseLabel.isEmpty())
                    throw new IllegalArgumentException("Expected one category at " +
                                                       getFields(splitName + "Amount").get(transactionIndex));
                // The template's income SUMIFS omits the reversal criterion used for expenses.
                if (!revenueLabel.isEmpty())
                {
                    int category = findLabelIndex(revenues, revenueLabel,
                                                  getFields(splitName + "Revenue").get(transactionIndex));
                    calculatedAmounts.merge(splitName + "Revenue" + getRevenueCategories().get(category),
                                            signedAmount, BigDecimal::add);
                }
                else if (isActive)
                {
                    int category = findLabelIndex(costs, expenseLabel,
                                                  getFields(splitName + "Expense").get(transactionIndex));
                    int functionIndex = findLabelIndex(
                            functions, readText(getFields(splitName + "Function").get(transactionIndex)),
                            getFields(splitName + "Function").get(transactionIndex));
                    calculatedAmounts.merge(splitName + getFunctions().get(functionIndex) +
                                                    getExpenseCategories().get(category),
                                            recognizedExpense, BigDecimal::add);
                }
            }
        }
        for (String category : getRevenueCategories())
        {
            var categoryRevenue = ZERO;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String fieldName = "Split" + splitNumber + "Revenue" + category;
                calculatedAmounts.putIfAbsent(fieldName, ZERO);
                categoryRevenue = categoryRevenue.add(calculatedAmounts.get(fieldName));
            }
            calculatedAmounts.put("LedgerRevenue" + category, categoryRevenue);
            calculatedAmounts.put("Revenue" + category, categoryRevenue);
        }
        for (String category : getExpenseCategories())
        {
            var categoryExpense = ZERO;
            for (String function : getFunctions())
            {
                var subtotal = ZERO;
                for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
                {
                    String fieldName = "Split" + splitNumber + function + category;
                    calculatedAmounts.putIfAbsent(fieldName, ZERO);
                    subtotal = subtotal.add(calculatedAmounts.get(fieldName));
                }
                calculatedAmounts.put("Ledger" + function + category, subtotal);
                calculatedAmounts.put("Category" + function + category, subtotal);
                categoryExpense = categoryExpense.add(subtotal);
            }
            calculatedAmounts.put("LedgerExpense" + category, categoryExpense);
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
                calculatedAmounts.put(period + "Bank" + group, ZERO);
        for (int bankIndex = 0; bankIndex < 10; bankIndex++)
        {
            String bankPrefix = getBankName(bankIndex);
            var opening = readNumber(getFields("AccountOpening").get(bankIndex));
            // The fourth bank reports its adjusted balance. The tenth uses a literal.
            var closing = bankIndex == 9 ? readNumber("UndepositedReportedBalance")
                                 : readNumber(bankPrefix + getMonths().get(reportingQuarter * 3) +
                                              (bankIndex == 3 ? "Adjusted" : "Statement"));
            if (bankIndex < 9)
                calculatedAmounts.put(bankPrefix + "ReportedBalance", closing);
            calculatedAmounts.put(getFields("BankOpening").get(bankIndex), opening);
            calculatedAmounts.put(getFields("BankClosing").get(bankIndex), closing);
            if (opening.signum() == 0 && closing.signum() == 0)
                continue;
            String fieldName = bankPrefix + "InterestFlag";
            String interestCategory = findLabelIndex(List.of(readText("InterestNo"), readText("InterestYes")),
                                                     readText(fieldName), fieldName) == 0
                                              ? "NonInterest"
                                              : "Interest";
            calculatedAmounts.merge("OpeningBank" + interestCategory, opening, BigDecimal::add);
            calculatedAmounts.merge("ClosingBank" + interestCategory, closing, BigDecimal::add);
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
            calculatedAmounts.put("AssetTotal" + field,
                                  StatementCalculations.sumRange(this::readNumber, "Asset" + field));
        summarizeInventory(calculatedAmounts);
        calculateInventoryCosts(calculatedAmounts, reportingQuarter);
    }

    /**
     * Supplies the sales deductions and year-end gate shared by both income paths.
     * @param calculatedAmounts named asset totals and destination statement inputs
     * @param reportingQuarter reporting quarter, one through four
     */
    static void calculateInventoryCosts(Map<String, BigDecimal> calculatedAmounts, int reportingQuarter)
    {
        calculatedAmounts.put("DepreciationEnabled", reportingQuarter == 4 ? ONE : ZERO);
        for (String type : List.of("Inventory", "FiveYear", "SevenYear", "Regalia"))
            calculatedAmounts.put(type + "SaleCost", calculatedAmounts.get("AssetTotal" + type + "Sold"));
    }

    /**
     * Maps item totals to the summary with depreciation presented as a reduction.
     * @param calculatedAmounts named inventory totals and destination summary amounts
     * @see AssetReport#calculateAssets
     */
    static void summarizeInventory(Map<String, BigDecimal> calculatedAmounts)
    {
        for (String period : List.of("Opening", "Closing"))
        {
            String summary = "Summary" + period, asset = "AssetTotal" + period;
            calculatedAmounts.put(summary + "Inventory", calculatedAmounts.get(asset + "Inventory"));
            calculatedAmounts.put(summary + "DepreciableEquipment",
                                  calculatedAmounts.get(asset + "FiveYear")
                                          .add(calculatedAmounts.get(asset + "SevenYear")));
            calculatedAmounts.put(summary + "AccumulatedDepreciation",
                                  calculatedAmounts.get(asset + "Depreciation").negate());
            calculatedAmounts.put(summary + "Regalia", calculatedAmounts.get(asset + "Regalia"));
        }
    }

    /**
     * Parses a date and translates calendar, serial and numeric errors into a diagnostic
     * naming the input cell.
     *
     * @param fieldName accounting field name of the source cell
     * @return parsed date or {@code null} for a blank cell
     * @throws IllegalArgumentException if the source contains an invalid date
     * @see #parseDate
     */
    LocalDate readDate(String fieldName)
    {
        try
        {
            return parseDate(fieldName);
        }
        catch (java.time.DateTimeException | ArithmeticException | IllegalArgumentException exception)
        {
            throw new IllegalArgumentException("Expected a valid date or blank at " + fieldName);
        }
    }

    /**
     * Tests a nonempty ledger value against a Summary classification label without regard to
     * case.
     *
     * @param fieldName accounting field name of the source cell
     * @param setting Summary field name containing the expected label
     * @return true for a nonempty match ignoring case
     */
    boolean matchesSetting(String fieldName, String setting)
    {
        return !readText(fieldName).isEmpty() && readText(fieldName).equalsIgnoreCase(readText(setting));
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
        return schedule.calculatedAmounts;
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
        for (String fieldName : List.of("RevenueLabelTransferIn", "ExpenseLabelBadDebt",
                                        "ExpenseLabelTransferOut", "CurrentTiming"))
            if (readText(fieldName).isBlank())
                throw new IllegalArgumentException("Missing classification " + fieldName);
        var openingItems = new ArrayList<OutstandingItems.PendingItem>();
        var movements = new ArrayList<OutstandingItems.LedgerMovement>();

        for (int openingItemIndex = 0; openingItemIndex < getFields("CarryAmount").size(); openingItemIndex++)
        {
            var amount = readNumber(getFields("CarryAmount").get(openingItemIndex));
            if (amount.signum() != 0)
                openingItems.add(new OutstandingItems.PendingItem(
                        amount, !readText(getFields("CarryReference").get(openingItemIndex)).isEmpty(),
                        readDate(getFields("CarryClearingDate").get(openingItemIndex)),
                        readDate(getFields("CarryReversalDate").get(openingItemIndex))));
        }
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            var netAmount = ZERO;
            var badDebt = ZERO;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String splitName = "Split" + splitNumber;
                var amount = splits.get(getFields(splitName + "Signed").get(transactionIndex));
                netAmount = netAmount.add(amount);
                if (matchesSetting(getFields(splitName + "Expense").get(transactionIndex),
                                   "ExpenseLabelBadDebt"))
                    badDebt = badDebt.add(amount);
            }
            calculatedAmounts.put(getFields("LedgerNetAmount").get(transactionIndex), netAmount);
            if (netAmount.signum() == 0)
                continue;
            var issued = readDate(getFields("LedgerIssueDate").get(transactionIndex));
            var cleared = readDate(getFields("LedgerClearingDate").get(transactionIndex));
            if (readText(getFields("LedgerBankTiming").get(transactionIndex)).isEmpty())
                throw new IllegalArgumentException("Missing bank timing at " +
                                                   getFields("LedgerBankTiming").get(transactionIndex));
            // LedgerEarlyClearance is advisory. RegisterSourceRow still uses LedgerClearingDate.
            boolean early = cleared != null && cleared.isAfter(LocalDate.of(reportingYear, 1, 1)) &&
                            cleared.isBefore(issued);
            calculatedAmounts.put(getFields("LedgerEarlyClearance").get(transactionIndex),
                                  early ? ONE : ZERO);
            var pendingItem = new OutstandingItems.PendingItem(
                    netAmount, !readText(getFields("LedgerReference").get(transactionIndex)).isEmpty(),
                    cleared, readDate(getFields("LedgerReversalDate").get(transactionIndex)));
            movements.add(new OutstandingItems.LedgerMovement(
                    getLedgerRow(transactionIndex), issued, pendingItem,
                    matchesSetting(getFields("LedgerBankTiming").get(transactionIndex), "CurrentTiming"),
                    matchesSetting(getFields("Split1Revenue").get(transactionIndex),
                                   "RevenueLabelTransferIn") ||
                            matchesSetting(getFields("Split1Expense").get(transactionIndex),
                                           "ExpenseLabelTransferOut"),
                    badDebt.signum() != 0));
        }
        var quarterEnd = java.time.YearMonth.of(reportingYear, reportingQuarter * 3).atEndOfMonth();
        var outstandingRegister =
                OutstandingItems.calculateOutstandingItems(quarterEnd, openingItems, movements);
        int registerIndex = 0;
        for (var movement : outstandingRegister.selected())
        {
            if (registerIndex >= getFields("RegisterAmount").size())
                throw new IllegalArgumentException("Outstanding register exceeds RegisterAmount capacity");
            calculatedAmounts.put(getFields("RegisterSourceRow").get(registerIndex),
                                  BigDecimal.valueOf(movement.sourceRow()));
            calculatedAmounts.put(getFields("RegisterAmount").get(registerIndex), movement.item().amount());
            registerIndex++;
        }
        for (var kind : OutstandingItems.ItemKind.values())
        {
            var movementTotals = outstandingRegister.totals().get(kind);
            String balanceSuffix = switch (kind)
            {
                case OUTGOING -> "OutstandingPayments";
                case INCOMING_INSTRUMENT -> "PendingChecks";
                case CASH -> "PendingCash";
            };
            calculatedAmounts.put("RegisterOpening" + balanceSuffix, movementTotals.opening());
            calculatedAmounts.put("RegisterResolved" + balanceSuffix, movementTotals.resolved());
            calculatedAmounts.put("RegisterAdded" + balanceSuffix, movementTotals.additions());
            calculatedAmounts.put("RegisterClosing" + balanceSuffix,
                                  movementTotals.calculateClosingBalance());
            calculatedAmounts.put("SummaryOpening" + balanceSuffix, movementTotals.opening());
            calculatedAmounts.put("SummaryClosing" + balanceSuffix, movementTotals.calculateClosingBalance());
        }
        calculatedAmounts.put("ReversedPayments", outstandingRegister.reversedPayments());
        calculatedAmounts.put("ReversedReceipts", outstandingRegister.reversedReceipts());
        for (String period : List.of("Opening", "Closing"))
            calculatedAmounts.put(
                    "Summary" + period + "OutstandingTotal",
                    StatementCalculations.sumRange(calculatedAmounts::get, period + "OutstandingItems"));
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
        var bankReport = BankReport.buildReport(source);
        if (!bankReport.cells().containsKey("ClosingCash"))
            throw new IllegalArgumentException(
                    "Supply interest, transfer and bad-debt labels for ClosingCash");
        var balanceReport = AssetReport.calculateNetWorth(fieldName ->
        {
            var amount = bankReport.cells().get(fieldName);
            return amount == null ? source.apply(fieldName) : amount.toPlainString();
        }, true);
        var schedule = new AccountingSchedules(source);
        schedule.calculateLedgerActivity();
        var reportAmounts = schedule.calculatedAmounts;
        reportAmounts.putAll(bankReport.cells());
        reportAmounts.putAll(balanceReport.amounts());
        var warnings = new ArrayList<>(bankReport.warnings());
        warnings.addAll(balanceReport.warnings());
        var statementAmounts = FinancialStatements.calculateStatements(
                fieldName
                -> fieldName.equals("MerchantSameEntity")
                           ? schedule.readNumber(fieldName)
                           : Objects.requireNonNull(reportAmounts.get(fieldName), fieldName));
        if (statementAmounts.get("ChangeNetWorth").compareTo(reportAmounts.get("ChangeNetWorth")) != 0)
            throw new IllegalStateException("Balance and statement disagree on ChangeNetWorth");
        reportAmounts.putAll(statementAmounts);
        schedule.calculateFundBalances(warnings);
        BudgetReport.calculateBudget(schedule, reportAmounts, warnings);
        var difference = reportAmounts.get("ReconciliationDifference");
        if (difference.signum() != 0)
            warnings.add("ReconciliationDifference " + difference + " requires review before closing.");
        return new AssetReport.ReportBalances(Collections.unmodifiableMap(reportAmounts),
                                              List.copyOf(warnings));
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
        var schedules = new AccountingSchedules(input);
        schedules.calculateLedgerActivity();
        if (reconcile)
            schedules.calculateOutstandingItems(schedules.calculatedAmounts);
        schedules.calculateBankBalances();
        schedules.calculateAssets();
        schedules.calculatedAmounts.putAll(FinancialStatements.calculateStatements(
                fieldName
                -> schedules.calculatedAmounts.containsKey(fieldName)
                           ? schedules.calculatedAmounts.get(fieldName)
                           : schedules.readNumber(fieldName)));
        return schedules.calculatedAmounts;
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
        for (int fundIndex = 0; fundIndex < getFields("FundName").size(); fundIndex++)
        {
            String nameKey = getFields("FundName").get(fundIndex);
            String name = readText(nameKey).strip();
            String openingField = getFields("FundOpening").get(fundIndex);
            String closingField = getFields("FundClosing").get(fundIndex);
            if (name.isEmpty() && readText(openingField).isEmpty() && readText(closingField).isEmpty())
                continue;
            supplied = true;
            if (name.isEmpty())
                warnings.add("Missing " + nameKey);
            else if (names.putIfAbsent(name, fundIndex + 1) != null)
                throw new IllegalArgumentException("Duplicate fund at " + nameKey);
            opening = opening.add(readNumber(openingField));
            closing = closing.add(readNumber(closingField));
            calculatedAmounts.put(getFields("FundChange").get(fundIndex),
                                  StatementCalculations.roundToCents(
                                          readNumber(closingField).subtract(readNumber(openingField))));
        }
        if (supplied)
        {
            checkFunds("Opening", StatementCalculations.roundToCents(opening), warnings);
            checkFunds("Closing", StatementCalculations.roundToCents(closing), warnings);
            calculatedAmounts.put("FundTotalChange",
                                  calculatedAmounts.get("ClosingFundTotal")
                                          .subtract(calculatedAmounts.get("OpeningFundTotal")));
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
        var basis = calculatedAmounts.get(period + "Cash")
                            .add(calculatedAmounts.get(period + "InterestBearingCash"));
        for (String asset : List.of("Receivables", "PrepaidExpenses", "OtherAssets"))
            basis = basis.add(calculatedAmounts.get(period + asset));
        for (String debt : List.of("DeferredRevenue", "Payables", "OtherLiabilities"))
            basis = basis.subtract(calculatedAmounts.get(period + debt));
        basis = StatementCalculations.roundToCents(basis);
        calculatedAmounts.put(period + "FundTotal", total);
        calculatedAmounts.put(period + "FundBasis", basis);
        var difference = total.subtract(basis);
        calculatedAmounts.put(period + "FundDifference", difference);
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
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerFund").size(); transactionIndex++)
        {
            if (!matchesSetting(getFields("Split1Revenue").get(transactionIndex), "RevenueLabelTransferIn") &&
                !matchesSetting(getFields("Split1Expense").get(transactionIndex), "ExpenseLabelTransferOut"))
                continue;
            var amount = ZERO;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
                amount = amount.add(calculatedAmounts.get(
                        getFields("Split" + splitNumber + "Signed").get(transactionIndex)));
            if (amount.signum() == 0)
                continue;
            days.merge(readDate(getFields("LedgerIssueDate").get(transactionIndex)), amount, BigDecimal::add);
            String fundField = getFields("LedgerFund").get(transactionIndex);
            Integer fund = names.get(readText(fundField).strip());
            if (fund == null)
                warnings.add("Missing or unknown " + fundField);
            else
                calculatedAmounts.merge((amount.signum() < 0 ? "FundTransfersOut_" : "FundTransfersIn_") +
                                                fund,
                                        amount, BigDecimal::add);
            if (amount.signum() < 0)
                outgoing = outgoing.add(amount);
            else
                incoming = incoming.add(amount);
        }
        calculatedAmounts.put("FundTransfersOut", outgoing);
        calculatedAmounts.put("FundTransfersIn", incoming);
        calculatedAmounts.put("FundTransferDifference", incoming.add(outgoing));
        days.forEach((day, amount) ->
        {
            if (amount.signum() != 0)
                warnings.add("FundTransferDifference on " + day + " is " + amount);
        });
    }

}
