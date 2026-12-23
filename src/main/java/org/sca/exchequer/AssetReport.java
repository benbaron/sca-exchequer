package org.sca.exchequer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Reconstructs asset balances from opening detail, ledger splits and the inventory register. */
final class AssetReport
{
    private final AccountingSchedules input;
    private final LocalDate cutoff;
    private final boolean includeLiabilities;
    private final List<String> warnings = new ArrayList<>();
    private final Set<Integer> settlements = new HashSet<>();
    private final Map<String, BigDecimal> calculatedAmounts = new LinkedHashMap<>();
    private final Map<Integer, StockMovements> stock = new HashMap<>();
    private static final List<String> TYPES = List.of("Inventory", "Regalia", "FiveYear", "SevenYear");

    /**
     * Depreciation calculated once for statement, allocation and support views.
     * @param prior fraction charged before the reporting year
     * @param opening accumulated depreciation at the start of the year
     * @param charge annual expense on retained property
     * @param closing accumulated depreciation at the selected cutoff
     */
    private record Depreciation(BigDecimal prior, BigDecimal opening, BigDecimal charge, BigDecimal closing)
    {
    }

    /**
     * Builds compact support rows from the same eligible lots as the balance statement.
     * @param source named property and ledger inputs
     * @return tab-separated schedules and their numeric workbook bindings
     */
    static AccountingRegisters.RegisterOutput buildPropertySchedules(Function<String, String> source)
    {
        var report = new AssetReport(source, false);
        report.processLedger(true);
        var property = report.new PropertySchedules();
        report.valueInventory(false, null, property);
        return property.buildRegister();
    }

    /** Keeps independent output positions for stock and depreciable property. */
    private final class PropertySchedules
    {
        private final Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        private final List<String> stockRows = new ArrayList<>();
        private final List<String> equipmentRows = new ArrayList<>();

        /**
         * Records a visible value and accumulates its column where the form has a total.
         * @param field symbolic schedule column
         * @param scheduleIndex compact zero-based output position
         * @param value amount or quantity
         * @return the same value for rendering
         */
        private BigDecimal recordAmount(String field, int scheduleIndex, BigDecimal value)
        {
            amounts.put(getFields(field).get(scheduleIndex), value);
            if (!field.equals("EquipmentLife") && !field.equals("EquipmentUnits"))
                amounts.merge(field + "Total", value, BigDecimal::add);
            return value;
        }

        /**
         * Separates depreciation on released units from the annual charge on retained cost.
         * @param lotIndex source lot index
         * @param type normalized property class
         * @param acquired acquisition date
         * @param valuation movements and basis through the cutoff
         * @param depreciation shared depreciation calculation
         */
        private void addLot(int lotIndex, String type, LocalDate acquired, LotValuation valuation,
                            Depreciation depreciation)
        {
            boolean isYearEnd = input.reportingQuarter == 4;
            String description = input.readText(getFields("ItemDescription").get(lotIndex));
            var openingCost = input.readNumber(getFields("ItemOpeningCost").get(lotIndex));
            var openingUnits = input.readNumber(getFields("ItemOpeningUnits").get(lotIndex));
            int life = switch (type)
            {
                case "FiveYear" -> 5;
                case "SevenYear" -> 7;
                default -> 0;
            };
            if (life == 0)
            {
                int scheduleIndex = stockRows.size();
                stockRows.add(AccountingRegisters.formatRow(
                        "Stock", lotIndex + 1, type, description, acquired,
                        recordAmount("StockOpeningUnits", scheduleIndex, openingUnits),
                        recordAmount("StockOpeningCost", scheduleIndex, openingCost),
                        isYearEnd ? recordAmount("StockClosingUnits", scheduleIndex, valuation.remaining())
                                  : null,
                        isYearEnd ? recordAmount("StockClosingCost", scheduleIndex, valuation.closing())
                                  : null,
                        null, null, null, null, null, valuation.released(), valuation.removed()));
                return;
            }
            int scheduleIndex = equipmentRows.size();
            equipmentRows.add(AccountingRegisters.formatRow(
                    "Equipment", lotIndex + 1, type, description, acquired, openingUnits,
                    recordAmount("EquipmentOpeningCost", scheduleIndex, openingCost),
                    recordAmount("EquipmentUnits", scheduleIndex, valuation.remaining()),
                    recordAmount("EquipmentClosingCost", scheduleIndex, valuation.closing()),
                    recordAmount("EquipmentLife", scheduleIndex, BigDecimal.valueOf(life)),
                    recordAmount("EquipmentPriorDepreciation", scheduleIndex, depreciation.opening()),
                    isYearEnd ? recordAmount("EquipmentCharge", scheduleIndex, depreciation.charge()) : null,
                    recordAmount("EquipmentRetiredDepreciation", scheduleIndex,
                                 valuation.removed().multiply(depreciation.prior())),
                    isYearEnd ? recordAmount("EquipmentClosingDepreciation", scheduleIndex,
                                             depreciation.closing())
                              : null,
                    valuation.released(), valuation.removed()));
        }

        /**
         * Leaves suppressed annual totals blank during interim quarters.
         * @return grouped rows with totals and source warnings
         */
        private AccountingRegisters.RegisterOutput buildRegister()
        {
            for (String field : List.of("StockOpeningUnits", "StockOpeningCost", "EquipmentOpeningCost",
                    "EquipmentClosingCost", "EquipmentPriorDepreciation", "EquipmentRetiredDepreciation"))
                amounts.putIfAbsent(field + "Total", ZERO);
            if (input.reportingQuarter == 4)
                for (String field : List.of("StockClosingUnits", "StockClosingCost", "EquipmentCharge",
                        "EquipmentClosingDepreciation"))
                    amounts.putIfAbsent(field + "Total", ZERO);
            var lines = new ArrayList<String>();
            lines.add(AccountingRegisters.formatRow("Schedule", "Item", "Class", "Description", "Acquired", "OpeningUnits",
                    "OpeningCost", "ClosingUnits", "ClosingCost", "Life", "PriorDepreciation", "Charge",
                    "RetiredDepreciation", "ClosingDepreciation", "ReleasedUnits", "ReleasedCost"));
            lines.addAll(stockRows);
            lines.add(AccountingRegisters.formatRow("Stock", "Total", null, null, null, amounts.get("StockOpeningUnitsTotal"),
                    amounts.get("StockOpeningCostTotal"), amounts.get("StockClosingUnitsTotal"),
                    amounts.get("StockClosingCostTotal"), null, null, null, null, null, null, null));
            lines.addAll(equipmentRows);
            lines.add(AccountingRegisters.formatRow("Equipment", "Total", null, null, null, null,
                    amounts.get("EquipmentOpeningCostTotal"), null, amounts.get("EquipmentClosingCostTotal"),
                    null, amounts.get("EquipmentPriorDepreciationTotal"), amounts.get("EquipmentChargeTotal"),
                    amounts.get("EquipmentRetiredDepreciationTotal"), amounts.get("EquipmentClosingDepreciationTotal"),
                    null, null));
            return new AccountingRegisters.RegisterOutput(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
        }
    }


    /** Quantities and acquisition cost accumulated for a single asset identifier. */
    private static final class StockMovements
    {
        BigDecimal purchased = ZERO;
        BigDecimal cost = ZERO;
        BigDecimal sold = ZERO;
        BigDecimal proceeds = ZERO;
    }

    /**
     * Captures a transaction's signed amount and source classifications.
     * @param value signed amount with expenses negative
     * @param revenue income classification
     * @param expense expense classification
     * @param item inventory identifier
     * @param quantity units purchased or sold
     */
    private record LedgerSplit(BigDecimal value, String revenue, String expense, BigDecimal item, BigDecimal quantity)
    {
    }

    /**
     * Binds the report to one inclusive quarter cutoff.
     * @param source named accounting inputs
     * @param includeLiabilities whether to calculate obligations alongside assets
     */
    private AssetReport(Function<String, String> source, boolean includeLiabilities)
    {
        input = new AccountingSchedules(source);
        this.includeLiabilities = includeLiabilities;
        if (includeLiabilities)
            loadSettlements();
        cutoff = YearMonth.of(input.reportingYear, input.reportingQuarter * 3).atEndOfMonth();
    }

    /**
     * Calculates opening, closing and change lines through TotalAssets.
     * @param source named inputs including cash from the reconciliation schedule
     * @return asset detail and totals keyed by accounting name
     * @throws IllegalArgumentException if the period, amounts or item classifications are invalid
     * @see AccountingSchedules#summarizeInventory
     */
    static Map<String, BigDecimal> calculateAssets(Function<String, String> source)
    {
        var report = new AssetReport(source, false);
        report.processLedger(false);
        report.valueInventory(false, null, null);
        report.calculateAssetBalances();
        return Collections.unmodifiableMap(report.calculatedAmounts);
    }

    /**
     * Named balances and review messages for the reporting period.
     * @param amounts asset, liability and net worth lines
     * @param warnings transactions requiring review before closing
     */
    record ReportBalances(Map<String, BigDecimal> amounts, List<String> warnings)
    {
    }

    /**
     * Calculates net worth from the same period and signed splits used for the asset report.
     * @param source named asset, liability, cash and ledger inputs
     * @return immutable detail, totals and changes for both sides of the balance statement
     * @throws IllegalArgumentException if the reporting inputs or settlement identifiers are invalid
     * @see StatementCalculations#calculateNetWorth
     */
    static ReportBalances calculateNetWorth(Function<String, String> source)
    {
        return calculateNetWorth(source, false);
    }

    /**
     * Optionally allocates inventory costs while building the balance statement.
     * @param source named ledger, cash and opening detail
     * @param allocate whether the income statement also needs functional expenses
     * @return balance lines, requested inventory costs and warnings
     * @see AccountingSchedules#buildReport
     */
    static ReportBalances calculateNetWorth(Function<String, String> source, boolean allocate)
    {
        var report = new AssetReport(source, true);
        report.processLedger(false);
        report.valueInventory(allocate, null, null);
        report.calculateAssetBalances();
        report.calculateLiabilities();
        return new ReportBalances(Collections.unmodifiableMap(report.calculatedAmounts),
                                  List.copyOf(report.warnings));
    }

    /**
     * Indexes one-based transaction identifiers settling opening other liabilities.
     * Repeated references still identify just one transaction.
     * @throws IllegalArgumentException if an identifier is fractional or outside the ledger
     */
    private void loadSettlements()
    {
        for (String field : getFields("OtherLiabilitySettlement"))
        {
            if (input.readText(field).isBlank())
                continue;
            var settlementId = input.readNumber(field);
            if (settlementId.stripTrailingZeros().scale() > 0 || settlementId.signum() <= 0 ||
                settlementId.compareTo(BigDecimal.valueOf(getFields("LedgerIssueDate").size())) > 0)
                throw new IllegalArgumentException("Invalid transaction identifier in " + field);
            settlements.add(settlementId.intValueExact());
        }
    }

    /** Collects the three liability controls independently of cash and newsletter balances. */
    private void calculateLiabilityActivity()
    {
        rollForwardBalance("DeferredRevenue", "Deferred");
        rollForwardBalance("Payables", "Payable");
        rollForwardBalance("OtherLiabilities", "OtherLiability");
    }

    /**
     * Uses the statement posting rules and cutoff to produce item-level support schedules.
     * @param source named opening items, ledger classifications and settlement links
     * @return detail, control totals and review findings
     */
    static AccountingRegisters.RegisterOutput buildOpenItemSchedules(Function<String, String> source)
    {
        var report = new AssetReport(source, true);
        report.processLedger(false);
        report.calculateLiabilityActivity();
        return OpenItemSchedules.buildSchedules(report.input, report.calculatedAmounts, report.warnings);
    }

    /**
     * Rolls opening obligations forward and adds separately supplied newsletter balances.
     * Only ChangeNewsletterLiability retains sub-cent precision before net worth is rounded.
     */
    private void calculateLiabilities()
    {
        calculateLiabilityActivity();
        for (String opening : getFields("OpeningLiabilities"))
        {
            String line = opening.substring("Opening".length());
            boolean newsletter = line.equals("NewsletterLiability");
            for (String period : List.of("Opening", "Closing"))
            {
                String fieldName = period + line;
                calculatedAmounts.put(fieldName, newsletter ? input.readNumber(fieldName)
                                                            : calculatedAmounts.get("Summary" + fieldName));
            }
            var delta = calculatedAmounts.get("Closing" + line).subtract(calculatedAmounts.get(opening));
            calculatedAmounts.put("Change" + line,
                                  newsletter ? delta : StatementCalculations.roundToCents(delta));
        }
        calculatedAmounts.putAll(StatementCalculations.calculateNetWorth(calculatedAmounts::get));
    }

    /**
     * Compares a supplied classification to its template label, accepting a symbolic fallback.
     * @param value classification from the source transaction
     * @param setting symbolic label field
     * @return true if the nonempty value identifies this class
     */
    private boolean matchesSetting(String value, String setting)
    {
        String label = input.readText(setting);
        return !value.isBlank() && value.equalsIgnoreCase(label.isBlank() ? setting : label);
    }

    /**
     * Reads four signed splits for a ledger position.
     * @param transactionIndex zero-based transaction position
     * @return nonzero splits in entry order
     */
    private List<LedgerSplit> readSplits(int transactionIndex)
    {
        var result = new ArrayList<LedgerSplit>();
        for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
        {
            String prefix = "Split" + splitNumber;
            var splitAmount = input.readNumber(getFields(prefix + "Amount").get(transactionIndex));
            if (splitAmount.signum() == 0)
                continue;
            String expense = input.readText(getFields(prefix + "Expense").get(transactionIndex));
            result.add(new LedgerSplit(
                    expense.isEmpty() ? splitAmount : splitAmount.negate(),
                    input.readText(getFields(prefix + "Revenue").get(transactionIndex)), expense,
                    input.readNumber(getFields(prefix + "Item").get(transactionIndex)),
                    input.readNumber(getFields(prefix + "Quantity").get(transactionIndex))));
        }
        return result;
    }

    /**
     * Builds the matching key used to distinguish bad-debt offsets from reversed receipts.
     * @param transactionIndex zero-based transaction position
     * @param amount signed total to match
     * @return case-insensitive party, reference and normalized amount
     */
    private String buildMatchKey(int transactionIndex, BigDecimal amount)
    {
        return (input.readText(getFields("LedgerParty").get(transactionIndex)) + "-" +
                input.readText(getFields("LedgerReference").get(transactionIndex)) +
                amount.stripTrailingZeros().toPlainString())
                .toLowerCase(Locale.ROOT);
    }

    /**
     * Collects bad-debt matches before processing reversals so row order cannot affect the result.
     * Asset timing follows LedgerInPeriod. Inventory movements also require LedgerActive.
     * @param inventoryOnly skip account timing and collect only physical movements
     */
    private void processLedger(boolean inventoryOnly)
    {
        var splitsByTransaction = new LinkedHashMap<Integer, List<LedgerSplit>>();
        var offsets = new HashSet<String>();
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            var entries = readSplits(transactionIndex);
            if (entries.isEmpty())
                continue;
            String issueDateField = getFields("LedgerIssueDate").get(transactionIndex);
            var issueDate = input.readDate(issueDateField);
            if (issueDate == null)
                throw new IllegalArgumentException("Missing " + issueDateField);
            if (issueDate.getYear() != input.reportingYear || issueDate.isAfter(cutoff))
                continue;
            var reversal = input.readDate(getFields("LedgerReversalDate").get(transactionIndex));
            if (reversal == null || reversal.getYear() != input.reportingYear || reversal.isAfter(cutoff))
                entries.forEach(this::recordStockMovement);
            if (inventoryOnly)
                continue;
            splitsByTransaction.put(transactionIndex, entries);
            var debt = entries.stream()
                               .filter(ledgerSplit
                                       -> matchesSetting(ledgerSplit.expense(), "ExpenseLabelBadDebt"))
                               .map(LedgerSplit::value)
                               .reduce(ZERO, BigDecimal::add);
            if (debt.signum() != 0)
                offsets.add(buildMatchKey(
                        transactionIndex,
                        entries.stream().map(LedgerSplit::value).reduce(ZERO, BigDecimal::add)));
        }
        if (inventoryOnly)
            return;
        for (var transactionEntry : splitsByTransaction.entrySet())
            postSplits(transactionEntry.getKey(), transactionEntry.getValue(), offsets);
        rollForwardBalance("Receivables", "Receivable");
        rollForwardBalance("PrepaidExpenses", "Prepaid");
        rollForwardBalance("OtherAssets", "OtherAsset");
    }

    /**
     * Separates timing differences from advances, deposits and taxes.
     * The transaction sign selects the branch, while each eligible split contributes its signed value.
     * @param transactionIndex zero-based transaction position
     * @param entries transaction splits
     * @param offsets bad-debt matching keys
     */
    private void postSplits(int transactionIndex, List<LedgerSplit> entries, Set<String> offsets)
    {
        var netAmount = entries.stream().map(LedgerSplit::value).reduce(ZERO, BigDecimal::add);
        var reversal = input.readDate(getFields("LedgerReversalDate").get(transactionIndex));
        String bankTiming = input.readText(getFields("LedgerBankTiming").get(transactionIndex));
        String recognitionTiming = input.readText(getFields("LedgerRecognitionTiming").get(transactionIndex));
        for (String timing : List.of(bankTiming, recognitionTiming))
        {
            if (!matchesSetting(timing, "CurrentTiming") && !matchesSetting(timing, "PreviousTiming") && !matchesSetting(timing, "FutureTiming"))
                throw new IllegalArgumentException("Unknown bank or recognition timing for " +
                        getFields("LedgerIssueDate").get(transactionIndex));
        }
        boolean isReceipt = netAmount.signum() > 0;
        boolean reversedReceipt = isReceipt && reversal != null &&
                                  !offsets.contains(buildMatchKey(transactionIndex, netAmount.negate()));
        var deferredRevenueChange = ZERO;
        var payableChange = ZERO;
        var obligations = ZERO;
        boolean hasLinkedSettlement = settlements.contains(transactionIndex + 1);
        boolean usesCardMerchant =
                includeLiabilities &&
                !input.readText(getFields("LedgerCardMerchant").get(transactionIndex)).isEmpty();
        var receivableChange = ZERO;
        var prepaidChange = ZERO;
        var otherAssetChange = ZERO;
        boolean isOutgoing = !isReceipt && entries.stream().map(ledgerSplit
                                                                -> ledgerSplit.expense().isEmpty()
                                                                           ? ledgerSplit.value()
                                                                           : ledgerSplit.value().negate())
                                                           .reduce(ZERO, BigDecimal::add)
                                                           .signum() > 0;
        for (var ledgerSplit : entries)
        {
            boolean isAdvance = matchesSetting(ledgerSplit.revenue(), "RevenueLabelAdvanceReturned") ||
                                matchesSetting(ledgerSplit.expense(), "ExpenseLabelAdvance");
            boolean isDeposit = matchesSetting(ledgerSplit.revenue(), "RevenueLabelDepositReturned") ||
                                matchesSetting(ledgerSplit.expense(), "ExpenseLabelSecurityDeposit");
            boolean isTaxSplit = matchesSetting(ledgerSplit.revenue(), "RevenueLabelTaxCollected") ||
                                 matchesSetting(ledgerSplit.expense(), "ExpenseLabelTaxRemitted");
            boolean isOrdinarySplit = !isAdvance && !isDeposit && !isTaxSplit;
            if (includeLiabilities)
            {
                if (isOrdinarySplit && isReceipt)
                {
                    if (matchesSetting(bankTiming, "PreviousTiming"))
                        deferredRevenueChange = deferredRevenueChange.subtract(ledgerSplit.value());
                    else if (matchesSetting(recognitionTiming, "FutureTiming"))
                        deferredRevenueChange = deferredRevenueChange.add(ledgerSplit.value());
                }
                if (isOrdinarySplit && isOutgoing && !hasLinkedSettlement)
                {
                    if (matchesSetting(bankTiming, "FutureTiming") && !usesCardMerchant)
                        payableChange = payableChange.subtract(ledgerSplit.value());
                    else if (matchesSetting(recognitionTiming, "PreviousTiming"))
                        payableChange = payableChange.add(ledgerSplit.value());
                }
                // The template compares each tax split with the whole transaction before
                // adding a linked settlement. Preserve that distinction for mixed payments.
                var taxAmount = isTaxSplit ? ledgerSplit.value() : ZERO;
                obligations = obligations.add(taxAmount);
                if (hasLinkedSettlement && taxAmount.compareTo(netAmount) != 0)
                {
                    obligations = obligations.add(ledgerSplit.value());
                    if (isTaxSplit)
                        warnings.add(getFields("OtherLiabilityActivity").get(transactionIndex) +
                                " includes a tax split twice under the template settlement rule. Review before closing.");
                }
            }
            if (isAdvance)
                otherAssetChange = otherAssetChange.subtract(ledgerSplit.value());
            if (isDeposit)
                otherAssetChange = otherAssetChange.subtract(ledgerSplit.value());
            if (reversedReceipt ||
                (isOrdinarySplit && isReceipt && matchesSetting(bankTiming, "FutureTiming")))
                receivableChange = receivableChange.add(ledgerSplit.value());
            else if (isOrdinarySplit && isReceipt && matchesSetting(recognitionTiming, "PreviousTiming"))
                receivableChange = receivableChange.subtract(ledgerSplit.value());
            if (isOrdinarySplit && isOutgoing)
            {
                if (matchesSetting(bankTiming, "PreviousTiming"))
                    prepaidChange = prepaidChange.add(ledgerSplit.value());
                else if (matchesSetting(recognitionTiming, "FutureTiming"))
                    prepaidChange = prepaidChange.subtract(ledgerSplit.value());
            }
        }
        if (includeLiabilities)
        {
            calculatedAmounts.put(getFields("DeferredActivity").get(transactionIndex), deferredRevenueChange);
            calculatedAmounts.put(getFields("PayableActivity").get(transactionIndex), payableChange);
            calculatedAmounts.put(getFields("OtherLiabilityActivity").get(transactionIndex), obligations);
        }
        calculatedAmounts.put(getFields("ReceivableActivity").get(transactionIndex), receivableChange);
        calculatedAmounts.put(getFields("PrepaidActivity").get(transactionIndex), prepaidChange);
        calculatedAmounts.put(getFields("OtherAssetActivity").get(transactionIndex), otherAssetChange);
    }

    /**
     * Adds activity to opening detail. The two intermediate detail subtotals cancel their
     * shared unresolved balance when recombined, so only the opening sum is needed.
     * @param line balance statement line
     * @param prefix detail and activity range prefix
     */
    private void rollForwardBalance(String line, String prefix)
    {
        var openingBalance = StatementCalculations.sumRange(input::readNumber, prefix + "Detail");
        var netActivity = StatementCalculations.sumRange(
                fieldName -> calculatedAmounts.getOrDefault(fieldName, ZERO), prefix + "Activity");
        calculatedAmounts.put("SummaryOpening" + line, openingBalance);
        calculatedAmounts.put("SummaryClosing" + line, openingBalance.add(netActivity));
    }

    /**
     * Collects purchases at positive cost and sales by unit count.
     * @param split eligible ledger entry
     * @throws IllegalArgumentException if a purchase or sale lacks a valid item identifier
     */
    private void recordStockMovement(LedgerSplit split)
    {
        boolean purchase = matchesSetting(split.expense(), "ExpenseLabelInventory") || matchesSetting(split.expense(), "ExpenseLabelEquipment");
        boolean sale = matchesSetting(split.revenue(), "RevenueLabelInventorySales") || matchesSetting(split.revenue(), "RevenueLabelAssetSales");
        if (!purchase && !sale)
            return;
        int itemId = split.item().intValueExact();
        if (itemId < 1 || itemId > getFields("ItemClass").size())
            throw new IllegalArgumentException("Invalid inventory item " + itemId);
        var item = stock.computeIfAbsent(itemId, ignored -> new StockMovements());
        if (purchase)
        {
            item.purchased = item.purchased.add(split.quantity());
            item.cost = item.cost.subtract(split.value());
        }
        else
        {
            item.sold = item.sold.add(split.quantity());
            item.proceeds = item.proceeds.add(split.value());
        }
    }

    /**
     * Sums the template's half-year depreciation percentages in basis points.
     * @param assetClass symbolic asset class
     * @param years number of annual charges to include
     * @return cumulative fraction capped at the end of the schedule
     */
    private static BigDecimal calculateDepreciationRate(String assetClass, int years)
    {
        List<Integer> annualBasisPoints = switch (assetClass)
        {
            case "FiveYear" -> List.of(2000, 3200, 1920, 1152, 1152, 576);
            case "SevenYear" -> List.of(1429, 2449, 1749, 1249, 893, 892, 893, 446);
            default -> List.of();
        };
        int cumulativeBasisPoints =
                annualBasisPoints.stream().limit(Math.max(0, years)).mapToInt(Integer::intValue).sum();
        return BigDecimal.valueOf(cumulativeBasisPoints, 4);
    }

    /**
     * Replays active item movements without requiring a bank statement or expense allocations.
     * @param source named ledger and asset inputs
     * @return one line per acquired item and its valuation fields
     * @see #valueInventory(boolean, List, PropertySchedules)
     */
    static AccountingRegisters.RegisterOutput buildInventoryRegister(Function<String, String> source)
    {
        var report = new AssetReport(source, false);
        report.processLedger(true);
        var lines = new ArrayList<String>();
        lines.add(AccountingRegisters.formatRow("Item", "Description", "Class", "Acquired", "OpeningUnits", "OpeningCost",
                "PurchasedUnits", "PurchaseCost", "UnitValue", "SoldUnits", "Proceeds", "NetCostSold",
                "SaleGain", "ReleasedUnits", "ClosingUnits", "ClosingValue", "Guardian", "Confirmed"));
        report.valueInventory(false, lines, null);
        report.calculatedAmounts.keySet().removeIf(fieldName -> !fieldName.startsWith("Item"));
        return new AccountingRegisters.RegisterOutput(
                List.copyOf(lines), Map.copyOf(report.calculatedAmounts), List.copyOf(report.warnings));
    }

    /**
     * Presents physical quantities beside the same valuation used by the balance sheet.
     * The displayed unit price prefers an opening lot. Sales use the acquisition basis
     * selected by the valuation calculation, reduced by prior depreciation.
     * @param lotIndex zero-based asset index
     * @param item current ledger movements
     * @param valuation valuation at the cutoff
     * @param priorDepreciationRate accumulated depreciation fraction before this year
     * @return printable inventory line
     */
    private String formatInventoryLine(int lotIndex, StockMovements item, LotValuation valuation,
                                       BigDecimal priorDepreciationRate)
    {
        var openingUnits = input.readNumber(getFields("ItemOpeningUnits").get(lotIndex));
        var openingCost = input.readNumber(getFields("ItemOpeningCost").get(lotIndex));
        boolean useOpening = !input.readText(getFields("ItemOpeningUnits").get(lotIndex)).isBlank() &&
                             openingCost.signum() != 0;
        var count = useOpening ? openingUnits : item.purchased;
        var cost = useOpening ? openingCost : item.cost;
        BigDecimal price = null;
        if (cost.signum() != 0 && count.signum() != 0)
        {
            price = cost.divide(count, 2, RoundingMode.HALF_UP);
            calculatedAmounts.put(getFields("ItemUnitValue").get(lotIndex), price);
        }
        else if (cost.signum() != 0)
            warnings.add("Cannot calculate " + getFields("ItemUnitValue").get(lotIndex) + " with zero units");
        var netCost = valuation.sold().multiply(BigDecimal.ONE.subtract(priorDepreciationRate));
        var gain = item.proceeds.subtract(netCost);
        calculatedAmounts.put(getFields("ItemPurchasedUnits").get(lotIndex), item.purchased);
        calculatedAmounts.put(getFields("ItemPurchaseCost").get(lotIndex), item.cost);
        calculatedAmounts.put(getFields("ItemSoldUnits").get(lotIndex), item.sold);
        calculatedAmounts.put(getFields("ItemProceeds").get(lotIndex), item.proceeds);
        calculatedAmounts.put(getFields("ItemCostSold").get(lotIndex), valuation.sold());
        calculatedAmounts.put(getFields("ItemNetCostSold").get(lotIndex), netCost);
        calculatedAmounts.put(getFields("ItemSaleGain").get(lotIndex), gain);
        calculatedAmounts.put(getFields("ItemClosingUnits").get(lotIndex), valuation.remaining());
        calculatedAmounts.put(getFields("ItemClosingValue").get(lotIndex), valuation.closing());
        return AccountingRegisters.formatRow(
                lotIndex + 1, input.readText(getFields("ItemDescription").get(lotIndex)),
                input.readText(getFields("ItemClass").get(lotIndex)),
                input.readDate(getFields("ItemAcquired").get(lotIndex)), openingUnits, openingCost,
                item.purchased, item.cost, price, item.sold, item.proceeds, netCost, gain,
                valuation.released(), valuation.remaining(), valuation.closing(),
                input.readText(getFields("ItemGuardian").get(lotIndex)),
                input.readText(getFields("ItemConfirmed").get(lotIndex)));
    }

    /**
     * Values each item and derives statement amounts from the same basis and accumulated rates.
     * @param allocate whether to include costs of sales, depreciation and released assets
     * @param lines optional inventory register destination
     * @param property optional compact support schedules
     */
    private void valueInventory(boolean allocate, List<String> lines, PropertySchedules property)
    {
        for (int lotIndex = 0; lotIndex < getFields("ItemClass").size(); lotIndex++)
        {
            String classField = getFields("ItemClass").get(lotIndex);
            String label = input.readText(classField);
            var acquired = input.readDate(getFields("ItemAcquired").get(lotIndex));
            var openingCost = input.readNumber(getFields("ItemOpeningCost").get(lotIndex));
            var openingUnits = input.readNumber(getFields("ItemOpeningUnits").get(lotIndex));
            var item = stock.getOrDefault(lotIndex + 1, new StockMovements());
            if ((label.isBlank() || label.equals(input.readText("ItemClassPlaceholder"))) &&
                openingCost.signum() == 0 && openingUnits.signum() == 0 && !stock.containsKey(lotIndex + 1))
                continue;
            String type = TYPES.stream()
                                  .filter(assetClass
                                          -> assetClass.equalsIgnoreCase(label) ||
                                                     matchesSetting(label, "AssetLabel" + assetClass))
                                  .findFirst()
                                  .orElseThrow(() -> new IllegalArgumentException("Invalid " + classField));
            if (acquired == null)
                throw new IllegalArgumentException("Missing " + getFields("ItemAcquired").get(lotIndex));
            if (acquired.isAfter(cutoff))
                continue;
            int yearsHeld = input.reportingYear - acquired.getYear();
            var costBasis = item.cost.signum() == 0 ? openingCost : item.cost;
            var lotValuation = calculateLotValuation(lotIndex, item, openingUnits, costBasis);
            var closing = lotValuation.closing();
            var priorDepreciationRate = calculateDepreciationRate(type, yearsHeld);
            if (lines != null)
                lines.add(formatInventoryLine(lotIndex, item, lotValuation, priorDepreciationRate));
            var yearEndDepreciationRate = calculateDepreciationRate(type, yearsHeld + 1);
            var depreciation = new Depreciation(
                    priorDepreciationRate,
                    StatementCalculations.roundToCents(openingCost.multiply(priorDepreciationRate).max(ZERO)),
                    StatementCalculations.roundToCents(
                            closing.multiply(yearEndDepreciationRate.subtract(priorDepreciationRate))),
                    StatementCalculations.roundToCents(closing.multiply(
                            input.reportingQuarter == 4 ? yearEndDepreciationRate : priorDepreciationRate)));
            if (property != null)
                property.addLot(lotIndex, type, acquired, lotValuation, depreciation);
            if (allocate)
            {
                var undepreciatedFraction = BigDecimal.ONE.subtract(priorDepreciationRate);
                calculatedAmounts.put(getFields("Asset" + type + "Sold").get(lotIndex),
                                      lotValuation.sold().multiply(undepreciatedFraction));
                var charge = depreciation.charge();
                var disposal = lotValuation.removed().multiply(undepreciatedFraction);
                if (charge.signum() != 0 || disposal.signum() != 0)
                {
                    String functionKey = getFields("ItemFunction").get(lotIndex);
                    String functionLabel = input.readText(functionKey);
                    String function =
                            WorkbookNames.getFunctions()
                                    .stream()
                                    .filter(functionName
                                            -> matchesSetting(functionLabel, functionName + "Label"))
                                    .findFirst()
                                    .orElseThrow(()
                                                         -> new IllegalArgumentException(
                                                                 "Missing or invalid " + functionKey));
                    calculatedAmounts.put(getFields("Asset" + function + "Depreciation").get(lotIndex),
                                          charge);
                    calculatedAmounts.put(getFields("Asset" + function + "Disposals").get(lotIndex),
                                          disposal);
                }
            }
            calculatedAmounts.put(getFields("AssetOpening" + type).get(lotIndex),
                                  yearsHeld > 0 ? costBasis : ZERO);
            calculatedAmounts.put(getFields("AssetClosing" + type).get(lotIndex), closing);
            calculatedAmounts.put(getFields("AssetOpeningDepreciation").get(lotIndex),
                                  depreciation.opening());
            calculatedAmounts.put(getFields("AssetClosingDepreciation").get(lotIndex),
                                  depreciation.closing());
        }
        for (String period : List.of("Opening", "Closing"))
            for (String type : List.of("Inventory", "Regalia", "FiveYear", "SevenYear", "Depreciation"))
            {
                String field = period + type;
                calculatedAmounts.put(
                        "AssetTotal" + field,
                        StatementCalculations.sumRange(fieldName
                                                       -> calculatedAmounts.getOrDefault(fieldName, ZERO),
                                                       "Asset" + field));
            }
        AccountingSchedules.summarizeInventory(calculatedAmounts);
        if (allocate)
        {
            for (String field : WorkbookNames.getAssetFields())
                calculatedAmounts.computeIfAbsent(
                        "AssetTotal" + field,
                        ignored
                        -> StatementCalculations.sumRange(fieldName
                                                          -> calculatedAmounts.getOrDefault(fieldName, ZERO),
                                                          "Asset" + field));
            AccountingSchedules.calculateInventoryCosts(calculatedAmounts, input.reportingQuarter);
        }
    }

    /**
     * Item values before applying accumulated depreciation.
     * @param closing cost of units still held
     * @param sold basis removed by sales
     * @param removed basis removed without sales proceeds
     * @param released units removed without sale by the cutoff
     * @param remaining nonnegative closing quantity
     */
    private record LotValuation(BigDecimal closing, BigDecimal sold, BigDecimal removed,
                             BigDecimal released, BigDecimal remaining)
    {
    }

    /**
     * Values remaining units using an appraisal override or rounded per-unit disposal cost.
     * @param lotIndex zero-based inventory position
     * @param stockItem eligible purchases and sales
     * @param openingUnits quantity brought forward
     * @param costBasis cost before disposals
     * @return remaining cost and separate costs for sales and releases
     */
    private LotValuation calculateLotValuation(int lotIndex, StockMovements stockItem,
                                               BigDecimal openingUnits, BigDecimal costBasis)
    {
        var released = input.readDate(getFields("ItemReleased").get(lotIndex));
        var removed = input.readNumber(getFields("ItemReleasedUnits").get(lotIndex));
        if (released == null || released.isAfter(cutoff))
            removed = ZERO;
        var appraisal = input.readDate(getFields("ItemAppraisalDate").get(lotIndex));
        String price = getFields("ItemAppraisedUnitValue").get(lotIndex);
        var remainingUnits = openingUnits.add(stockItem.purchased).subtract(removed).subtract(stockItem.sold);
        var basisUnits = stockItem.purchased.signum() == 0 ? openingUnits : stockItem.purchased;
        var unitCost =
                basisUnits.signum() == 0 ? ZERO : costBasis.divide(basisUnits, 2, RoundingMode.HALF_UP);
        var soldCost = unitCost.multiply(stockItem.sold);
        var releasedCost = unitCost.multiply(removed);
        var closing = ZERO;
        if (remainingUnits.signum() > 0 && basisUnits.signum() != 0)
        {
            closing = appraisal != null && !appraisal.isAfter(cutoff) && !input.readText(price).isBlank()
                    ? StatementCalculations.roundToCents(remainingUnits.multiply(input.readNumber(price)))
                    : StatementCalculations.roundToCents(costBasis.subtract(releasedCost).subtract(soldCost));
        }
        return new LotValuation(closing, soldCost, releasedCost, removed, remainingUnits.max(ZERO));
    }

    /** Combines the separate cash categories and noncash lines, preserving per-line change rounding. */
    private void calculateAssetBalances()
    {
        for (String opening : getFields("OpeningAssets"))
        {
            String line = opening.substring("Opening".length());
            boolean cash = line.equals("Cash") || line.equals("InterestBearingCash");
            for (String period : List.of("Opening", "Closing"))
            {
                String fieldName = period + line;
                calculatedAmounts.put(fieldName, cash ? input.readNumber(fieldName)
                                                      : calculatedAmounts.get("Summary" + fieldName));
            }
            calculatedAmounts.put(
                    "Change" + line,
                    StatementCalculations.roundToCents(calculatedAmounts.get("Closing" + line)
                                                               .subtract(calculatedAmounts.get(opening))));
        }
        for (String period : List.of("Opening", "Closing", "Change"))
            calculatedAmounts.put(
                    period + "TotalAssets",
                    StatementCalculations.sumRange(calculatedAmounts::get, period + "Assets"));
    }
}
