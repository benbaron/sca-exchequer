package org.sca.exchequer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.fields;

/** Reconstructs asset balances from opening detail, ledger splits and the inventory register. */
final class AssetReport
{
    private final Schedules input;
    private final LocalDate cutoff;
    private final boolean includeLiabilities;
    private final List<String> warnings = new ArrayList<>();
    private final Set<Integer> settlements = new HashSet<>();
    private final Map<String, BigDecimal> out = new LinkedHashMap<>();
    private final Map<Integer, Stock> stock = new HashMap<>();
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
    static Registers.Result property(Function<String, String> source)
    {
        var report = new AssetReport(source, false);
        report.ledger(true);
        var property = report.new Property();
        report.inventory(false, null, property);
        return property.result();
    }

    /** Keeps independent output positions for stock and depreciable property. */
    private final class Property
    {
        private final Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        private final List<String> stockRows = new ArrayList<>();
        private final List<String> equipmentRows = new ArrayList<>();

        /**
         * Records a visible value and accumulates its column where the form has a total.
         * @param field symbolic schedule column
         * @param row compact zero-based output position
         * @param value amount or quantity
         * @return the same value for rendering
         */
        private BigDecimal put(String field, int row, BigDecimal value)
        {
            amounts.put(fields(field).get(row), value);
            if (!field.equals("EquipmentLife") && !field.equals("EquipmentUnits"))
                amounts.merge(field + "Total", value, BigDecimal::add);
            return value;
        }

        /**
         * Separates depreciation on released units from the annual charge on retained cost.
         * @param i source lot index
         * @param type normalized property class
         * @param acquired acquisition date
         * @param value movements and basis through the cutoff
         * @param amountsByPeriod shared depreciation calculation
         */
        private void add(int i, String type, LocalDate acquired, Valuation value, Depreciation amountsByPeriod)
        {
            boolean annual = input.quarter == 4;
            String description = input.text(fields("ItemDescription").get(i));
            var opening = input.number(fields("ItemOpeningCost").get(i));
            var units = input.number(fields("ItemOpeningUnits").get(i));
            int life = switch (type)
            {
                case "FiveYear" -> 5;
                case "SevenYear" -> 7;
                default -> 0;
            };
            if (life == 0)
            {
                int row = stockRows.size();
                stockRows.add(Registers.row("Stock", i + 1, type, description, acquired,
                        put("StockOpeningUnits", row, units), put("StockOpeningCost", row, opening),
                        annual ? put("StockClosingUnits", row, value.remaining()) : null,
                        annual ? put("StockClosingCost", row, value.closing()) : null,
                        null, null, null, null, null, value.released(), value.removed()));
                return;
            }
            int row = equipmentRows.size();
            equipmentRows.add(Registers.row("Equipment", i + 1, type, description, acquired,
                    units, put("EquipmentOpeningCost", row, opening),
                    put("EquipmentUnits", row, value.remaining()), put("EquipmentClosingCost", row, value.closing()),
                    put("EquipmentLife", row, BigDecimal.valueOf(life)),
                    put("EquipmentPriorDepreciation", row, amountsByPeriod.opening()),
                    annual ? put("EquipmentCharge", row, amountsByPeriod.charge()) : null,
                    put("EquipmentRetiredDepreciation", row, value.removed().multiply(amountsByPeriod.prior())),
                    annual ? put("EquipmentClosingDepreciation", row, amountsByPeriod.closing()) : null,
                    value.released(), value.removed()));
        }

        /**
         * Leaves suppressed annual totals blank during interim quarters.
         * @return grouped rows with totals and source warnings
         */
        private Registers.Result result()
        {
            for (String field : List.of("StockOpeningUnits", "StockOpeningCost", "EquipmentOpeningCost",
                    "EquipmentClosingCost", "EquipmentPriorDepreciation", "EquipmentRetiredDepreciation"))
                amounts.putIfAbsent(field + "Total", ZERO);
            if (input.quarter == 4)
                for (String field : List.of("StockClosingUnits", "StockClosingCost", "EquipmentCharge",
                        "EquipmentClosingDepreciation"))
                    amounts.putIfAbsent(field + "Total", ZERO);
            var lines = new ArrayList<String>();
            lines.add(Registers.row("Schedule", "Item", "Class", "Description", "Acquired", "OpeningUnits",
                    "OpeningCost", "ClosingUnits", "ClosingCost", "Life", "PriorDepreciation", "Charge",
                    "RetiredDepreciation", "ClosingDepreciation", "ReleasedUnits", "ReleasedCost"));
            lines.addAll(stockRows);
            lines.add(Registers.row("Stock", "Total", null, null, null, amounts.get("StockOpeningUnitsTotal"),
                    amounts.get("StockOpeningCostTotal"), amounts.get("StockClosingUnitsTotal"),
                    amounts.get("StockClosingCostTotal"), null, null, null, null, null, null, null));
            lines.addAll(equipmentRows);
            lines.add(Registers.row("Equipment", "Total", null, null, null, null,
                    amounts.get("EquipmentOpeningCostTotal"), null, amounts.get("EquipmentClosingCostTotal"),
                    null, amounts.get("EquipmentPriorDepreciationTotal"), amounts.get("EquipmentChargeTotal"),
                    amounts.get("EquipmentRetiredDepreciationTotal"), amounts.get("EquipmentClosingDepreciationTotal"),
                    null, null));
            return new Registers.Result(List.copyOf(lines), Map.copyOf(amounts), List.copyOf(warnings));
        }
    }


    /** Quantities and acquisition cost accumulated for a single asset identifier. */
    private static final class Stock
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
    private record Split(BigDecimal value, String revenue, String expense, BigDecimal item, BigDecimal quantity)
    {
    }

    /**
     * Binds the report to one inclusive quarter cutoff.
     * @param source named accounting inputs
     * @param includeLiabilities whether to calculate obligations alongside assets
     */
    private AssetReport(Function<String, String> source, boolean includeLiabilities)
    {
        input = new Schedules(source);
        this.includeLiabilities = includeLiabilities;
        if (includeLiabilities)
            loadSettlements();
        cutoff = YearMonth.of(input.year, input.quarter * 3).atEndOfMonth();
    }

    /**
     * Calculates opening, closing and change lines through TotalAssets.
     * @param source named inputs including cash from the reconciliation schedule
     * @return asset detail and totals keyed by accounting name
     * @throws IllegalArgumentException if the period, amounts or item classifications are invalid
     * @see Schedules#summarizeInventory
     */
    static Map<String, BigDecimal> calculate(Function<String, String> source)
    {
        var report = new AssetReport(source, false);
        report.ledger(false);
        report.inventory(false, null, null);
        report.balance();
        return Collections.unmodifiableMap(report.out);
    }

    /**
     * Named balances and review messages for the reporting period.
     * @param amounts asset, liability and net worth lines
     * @param warnings transactions requiring review before closing
     */
    record Balance(Map<String, BigDecimal> amounts, List<String> warnings)
    {
    }

    /**
     * Calculates net worth from the same period and signed splits used for the asset report.
     * @param source named asset, liability, cash and ledger inputs
     * @return immutable detail, totals and changes for both sides of the balance statement
     * @throws IllegalArgumentException if the reporting inputs or settlement identifiers are invalid
     * @see Rules#netWorth
     */
    static Balance netWorth(Function<String, String> source)
    {
        return netWorth(source, false);
    }

    /**
     * Optionally allocates inventory costs while building the balance statement.
     * @param source named ledger, cash and opening detail
     * @param allocate whether the income statement also needs functional expenses
     * @return balance lines, requested inventory costs and warnings
     * @see Schedules#report
     */
    static Balance netWorth(Function<String, String> source, boolean allocate)
    {
        var report = new AssetReport(source, true);
        report.ledger(false);
        report.inventory(allocate, null, null);
        report.balance();
        report.liabilities();
        return new Balance(Collections.unmodifiableMap(report.out), List.copyOf(report.warnings));
    }

    /**
     * Indexes one-based transaction identifiers settling opening other liabilities.
     * Repeated references still identify just one transaction.
     * @throws IllegalArgumentException if an identifier is fractional or outside the ledger
     */
    private void loadSettlements()
    {
        for (String field : fields("OtherLiabilitySettlement"))
        {
            if (input.text(field).isBlank())
                continue;
            var id = input.number(field);
            if (id.stripTrailingZeros().scale() > 0 || id.signum() <= 0 ||
                id.compareTo(BigDecimal.valueOf(fields("LedgerIssueDate").size())) > 0)
                throw new IllegalArgumentException("Invalid transaction identifier in " + field);
            settlements.add(id.intValueExact());
        }
    }

    /** Collects the three liability controls independently of cash and newsletter balances. */
    private void liabilityActivity()
    {
        rollForward("DeferredRevenue", "Deferred");
        rollForward("Payables", "Payable");
        rollForward("OtherLiabilities", "OtherLiability");
    }

    /**
     * Uses the statement posting rules and cutoff to produce item-level support schedules.
     * @param source named opening items, ledger classifications and settlement links
     * @return detail, control totals and review findings
     */
    static Registers.Result openItems(Function<String, String> source)
    {
        var report = new AssetReport(source, true);
        report.ledger(false);
        report.liabilityActivity();
        return OpenItems.calculate(report.input, report.out, report.warnings);
    }

    /**
     * Rolls opening obligations forward and adds separately supplied newsletter balances.
     * Only ChangeNewsletterLiability retains sub-cent precision before net worth is rounded.
     */
    private void liabilities()
    {
        liabilityActivity();
        for (String opening : fields("OpeningLiabilities"))
        {
            String line = opening.substring("Opening".length());
            boolean newsletter = line.equals("NewsletterLiability");
            for (String period : List.of("Opening", "Closing"))
            {
                String key = period + line;
                out.put(key, newsletter ? input.number(key) : out.get("Summary" + key));
            }
            var delta = out.get("Closing" + line).subtract(out.get(opening));
            out.put("Change" + line, newsletter ? delta : Rules.round(delta));
        }
        out.putAll(Rules.netWorth(out::get));
    }

    /**
     * Compares a supplied classification to its template label, accepting a symbolic fallback.
     * @param value classification from the source transaction
     * @param setting symbolic label field
     * @return true if the nonempty value identifies this class
     */
    private boolean is(String value, String setting)
    {
        String label = input.text(setting);
        return !value.isBlank() && value.equalsIgnoreCase(label.isBlank() ? setting : label);
    }

    /**
     * Reads four signed splits for a ledger position.
     * @param index zero-based transaction position
     * @return nonzero splits in entry order
     */
    private List<Split> splits(int index)
    {
        var result = new ArrayList<Split>();
        for (int part = 1; part <= 4; part++)
        {
            String prefix = "Split" + part;
            var amount = input.number(fields(prefix + "Amount").get(index));
            if (amount.signum() == 0)
                continue;
            String expense = input.text(fields(prefix + "Expense").get(index));
            result.add(new Split(expense.isEmpty() ? amount : amount.negate(),
                    input.text(fields(prefix + "Revenue").get(index)), expense,
                    input.number(fields(prefix + "Item").get(index)),
                    input.number(fields(prefix + "Quantity").get(index))));
        }
        return result;
    }

    /**
     * Builds the matching key used to distinguish bad-debt offsets from reversed receipts.
     * @param index zero-based transaction position
     * @param amount signed total to match
     * @return case-insensitive party, reference and normalized amount
     */
    private String matchKey(int index, BigDecimal amount)
    {
        return (input.text(fields("LedgerParty").get(index)) + "-" +
                input.text(fields("LedgerReference").get(index)) + amount.stripTrailingZeros().toPlainString())
                .toLowerCase(Locale.ROOT);
    }

    /**
     * Collects bad-debt matches before processing reversals so row order cannot affect the result.
     * Asset timing follows LedgerInPeriod. Inventory movements also require LedgerActive.
     * @param inventoryOnly skip account timing and collect only physical movements
     */
    private void ledger(boolean inventoryOnly)
    {
        var rows = new LinkedHashMap<Integer, List<Split>>();
        var offsets = new HashSet<String>();
        for (int i = 0; i < fields("LedgerIssueDate").size(); i++)
        {
            var entries = splits(i);
            if (entries.isEmpty())
                continue;
            String key = fields("LedgerIssueDate").get(i);
            var date = input.checkedDate(key);
            if (date == null)
                throw new IllegalArgumentException("Missing " + key);
            if (date.getYear() != input.year || date.isAfter(cutoff))
                continue;
            var reversal = input.checkedDate(fields("LedgerReversalDate").get(i));
            if (reversal == null || reversal.getYear() != input.year || reversal.isAfter(cutoff))
                entries.forEach(this::movement);
            if (inventoryOnly)
                continue;
            rows.put(i, entries);
            var debt = entries.stream().filter(s -> is(s.expense(), "ExpenseLabelBadDebt"))
                    .map(Split::value).reduce(ZERO, BigDecimal::add);
            if (debt.signum() != 0)
                offsets.add(matchKey(i, entries.stream().map(Split::value).reduce(ZERO, BigDecimal::add)));
        }
        if (inventoryOnly)
            return;
        for (var row : rows.entrySet())
            post(row.getKey(), row.getValue(), offsets);
        rollForward("Receivables", "Receivable");
        rollForward("PrepaidExpenses", "Prepaid");
        rollForward("OtherAssets", "OtherAsset");
    }

    /**
     * Separates timing differences from advances, deposits and taxes.
     * The transaction sign selects the branch, while each eligible split contributes its signed value.
     * @param index zero-based transaction position
     * @param entries transaction splits
     * @param offsets bad-debt matching keys
     */
    private void post(int index, List<Split> entries, Set<String> offsets)
    {
        var net = entries.stream().map(Split::value).reduce(ZERO, BigDecimal::add);
        var reversal = input.checkedDate(fields("LedgerReversalDate").get(index));
        String bank = input.text(fields("LedgerBankTiming").get(index));
        String recognition = input.text(fields("LedgerRecognitionTiming").get(index));
        for (String timing : List.of(bank, recognition))
        {
            if (!is(timing, "CurrentTiming") && !is(timing, "PreviousTiming") && !is(timing, "FutureTiming"))
                throw new IllegalArgumentException("Unknown bank or recognition timing for " +
                        fields("LedgerIssueDate").get(index));
        }
        boolean receipt = net.signum() > 0;
        boolean reversedReceipt = receipt && reversal != null && !offsets.contains(matchKey(index, net.negate()));
        var deferred = ZERO;
        var payable = ZERO;
        var obligations = ZERO;
        boolean linked = settlements.contains(index + 1);
        boolean merchant = includeLiabilities && !input.text(fields("LedgerCardMerchant").get(index)).isEmpty();
        var due = ZERO;
        var prepaid = ZERO;
        var other = ZERO;
        boolean outgoing = !receipt && entries.stream().map(s -> s.expense().isEmpty() ?
                s.value() : s.value().negate()).reduce(ZERO, BigDecimal::add).signum() > 0;
        for (var s : entries)
        {
            boolean advance = is(s.revenue(), "RevenueLabelAdvanceReturned") || is(s.expense(), "ExpenseLabelAdvance");
            boolean deposit = is(s.revenue(), "RevenueLabelDepositReturned") || is(s.expense(), "ExpenseLabelSecurityDeposit");
            boolean tax = is(s.revenue(), "RevenueLabelTaxCollected") || is(s.expense(), "ExpenseLabelTaxRemitted");
            boolean ordinary = !advance && !deposit && !tax;
            if (includeLiabilities)
            {
                if (ordinary && receipt)
                {
                    if (is(bank, "PreviousTiming"))
                        deferred = deferred.subtract(s.value());
                    else if (is(recognition, "FutureTiming"))
                        deferred = deferred.add(s.value());
                }
                if (ordinary && outgoing && !linked)
                {
                    if (is(bank, "FutureTiming") && !merchant)
                        payable = payable.subtract(s.value());
                    else if (is(recognition, "PreviousTiming"))
                        payable = payable.add(s.value());
                }
                // The template compares each tax split with the whole transaction before
                // adding a linked settlement. Preserve that distinction for mixed payments.
                var taxAmount = tax ? s.value() : ZERO;
                obligations = obligations.add(taxAmount);
                if (linked && taxAmount.compareTo(net) != 0)
                {
                    obligations = obligations.add(s.value());
                    if (tax)
                        warnings.add(fields("OtherLiabilityActivity").get(index) +
                                " includes a tax split twice under the template settlement rule. Review before closing.");
                }
            }
            if (advance)
                other = other.subtract(s.value());
            if (deposit)
                other = other.subtract(s.value());
            if (reversedReceipt || (ordinary && receipt && is(bank, "FutureTiming")))
                due = due.add(s.value());
            else if (ordinary && receipt && is(recognition, "PreviousTiming"))
                due = due.subtract(s.value());
            if (ordinary && outgoing)
            {
                if (is(bank, "PreviousTiming"))
                    prepaid = prepaid.add(s.value());
                else if (is(recognition, "FutureTiming"))
                    prepaid = prepaid.subtract(s.value());
            }
        }
        if (includeLiabilities)
        {
            out.put(fields("DeferredActivity").get(index), deferred);
            out.put(fields("PayableActivity").get(index), payable);
            out.put(fields("OtherLiabilityActivity").get(index), obligations);
        }
        out.put(fields("ReceivableActivity").get(index), due);
        out.put(fields("PrepaidActivity").get(index), prepaid);
        out.put(fields("OtherAssetActivity").get(index), other);
    }

    /**
     * Adds activity to opening detail. The two intermediate detail subtotals cancel their
     * shared unresolved balance when recombined, so only the opening sum is needed.
     * @param line balance statement line
     * @param prefix detail and activity range prefix
     */
    private void rollForward(String line, String prefix)
    {
        var opening = Rules.sum(input::number, prefix + "Detail");
        var change = Rules.sum(k -> out.getOrDefault(k, ZERO), prefix + "Activity");
        out.put("SummaryOpening" + line, opening);
        out.put("SummaryClosing" + line, opening.add(change));
    }

    /**
     * Collects purchases at positive cost and sales by unit count.
     * @param split eligible ledger entry
     * @throws IllegalArgumentException if a purchase or sale lacks a valid item identifier
     */
    private void movement(Split split)
    {
        boolean purchase = is(split.expense(), "ExpenseLabelInventory") || is(split.expense(), "ExpenseLabelEquipment");
        boolean sale = is(split.revenue(), "RevenueLabelInventorySales") || is(split.revenue(), "RevenueLabelAssetSales");
        if (!purchase && !sale)
            return;
        int id = split.item().intValueExact();
        if (id < 1 || id > fields("ItemClass").size())
            throw new IllegalArgumentException("Invalid inventory item " + id);
        var item = stock.computeIfAbsent(id, ignored -> new Stock());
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
     * @param type symbolic asset class
     * @param years number of annual charges to include
     * @return cumulative fraction capped at the end of the schedule
     */
    private static BigDecimal depreciation(String type, int years)
    {
        List<Integer> rates = switch (type)
        {
            case "FiveYear" -> List.of(2000, 3200, 1920, 1152, 1152, 576);
            case "SevenYear" -> List.of(1429, 2449, 1749, 1249, 893, 892, 893, 446);
            default -> List.of();
        };
        int points = rates.stream().limit(Math.max(0, years)).mapToInt(Integer::intValue).sum();
        return BigDecimal.valueOf(points, 4);
    }

    /**
     * Replays active item movements without requiring a bank statement or expense allocations.
     * @param source named ledger and asset inputs
     * @return one line per acquired item and its valuation fields
     * @see #inventory(boolean, List, Property)
     */
    static Registers.Result inventoryRegister(Function<String, String> source)
    {
        var report = new AssetReport(source, false);
        report.ledger(true);
        var lines = new ArrayList<String>();
        lines.add(Registers.row("Item", "Description", "Class", "Acquired", "OpeningUnits", "OpeningCost",
                "PurchasedUnits", "PurchaseCost", "UnitValue", "SoldUnits", "Proceeds", "NetCostSold",
                "SaleGain", "ReleasedUnits", "ClosingUnits", "ClosingValue", "Guardian", "Confirmed"));
        report.inventory(false, lines, null);
        report.out.keySet().removeIf(key -> !key.startsWith("Item"));
        return new Registers.Result(List.copyOf(lines), Map.copyOf(report.out), List.copyOf(report.warnings));
    }

    /**
     * Presents physical quantities beside the same valuation used by the balance sheet.
     * The displayed unit price prefers an opening lot. Sales use the acquisition basis
     * selected by the valuation calculation, reduced by prior depreciation.
     * @param i zero-based asset index
     * @param item current ledger movements
     * @param value valuation at the cutoff
     * @param prior accumulated depreciation fraction before this year
     * @return printable inventory line
     */
    private String inventoryLine(int i, Stock item, Valuation value, BigDecimal prior)
    {
        var units = input.number(fields("ItemOpeningUnits").get(i));
        var opening = input.number(fields("ItemOpeningCost").get(i));
        boolean useOpening = !input.text(fields("ItemOpeningUnits").get(i)).isBlank() && opening.signum() != 0;
        var count = useOpening ? units : item.purchased;
        var cost = useOpening ? opening : item.cost;
        BigDecimal price = null;
        if (cost.signum() != 0 && count.signum() != 0)
        {
            price = cost.divide(count, 2, RoundingMode.HALF_UP);
            out.put(fields("ItemUnitValue").get(i), price);
        }
        else if (cost.signum() != 0)
            warnings.add("Cannot calculate " + fields("ItemUnitValue").get(i) + " with zero units");
        var netCost = value.sold().multiply(BigDecimal.ONE.subtract(prior));
        var gain = item.proceeds.subtract(netCost);
        out.put(fields("ItemPurchasedUnits").get(i), item.purchased);
        out.put(fields("ItemPurchaseCost").get(i), item.cost);
        out.put(fields("ItemSoldUnits").get(i), item.sold);
        out.put(fields("ItemProceeds").get(i), item.proceeds);
        out.put(fields("ItemCostSold").get(i), value.sold());
        out.put(fields("ItemNetCostSold").get(i), netCost);
        out.put(fields("ItemSaleGain").get(i), gain);
        out.put(fields("ItemClosingUnits").get(i), value.remaining());
        out.put(fields("ItemClosingValue").get(i), value.closing());
        return Registers.row(i + 1, input.text(fields("ItemDescription").get(i)),
                input.text(fields("ItemClass").get(i)), input.checkedDate(fields("ItemAcquired").get(i)),
                units, opening, item.purchased, item.cost, price, item.sold, item.proceeds, netCost, gain,
                value.released(), value.remaining(), value.closing(), input.text(fields("ItemGuardian").get(i)),
                input.text(fields("ItemConfirmed").get(i)));
    }

    /**
     * Values each item and derives statement amounts from the same basis and accumulated rates.
     * @param allocate whether to include costs of sales, depreciation and released assets
     * @param lines optional inventory register destination
     * @param property optional compact support schedules
     */
    private void inventory(boolean allocate, List<String> lines, Property property)
    {
        for (int i = 0; i < fields("ItemClass").size(); i++)
        {
            String key = fields("ItemClass").get(i);
            String label = input.text(key);
            var acquired = input.checkedDate(fields("ItemAcquired").get(i));
            var opening = input.number(fields("ItemOpeningCost").get(i));
            var units = input.number(fields("ItemOpeningUnits").get(i));
            var item = stock.getOrDefault(i + 1, new Stock());
            if ((label.isBlank() || label.equals(input.text("ItemClassPlaceholder"))) &&
                    opening.signum() == 0 && units.signum() == 0 && !stock.containsKey(i + 1))
                continue;
            String type = TYPES.stream().filter(t -> t.equalsIgnoreCase(label) || is(label, "AssetLabel" + t))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("Invalid " + key));
            if (acquired == null)
                throw new IllegalArgumentException("Missing " + fields("ItemAcquired").get(i));
            if (acquired.isAfter(cutoff))
                continue;
            int age = input.year - acquired.getYear();
            var basis = item.cost.signum() == 0 ? opening : item.cost;
            var quantities = valuation(i, item, units, basis);
            var closing = quantities.closing();
            var prior = depreciation(type, age);
            if (lines != null)
                lines.add(inventoryLine(i, item, quantities, prior));
            var annual = depreciation(type, age + 1);
            var amountsByPeriod = new Depreciation(prior, Rules.round(opening.multiply(prior).max(ZERO)),
                    Rules.round(closing.multiply(annual.subtract(prior))),
                    Rules.round(closing.multiply(input.quarter == 4 ? annual : prior)));
            if (property != null)
                property.add(i, type, acquired, quantities, amountsByPeriod);
            if (allocate)
            {
                var unexpired = BigDecimal.ONE.subtract(prior);
                out.put(fields("Asset" + type + "Sold").get(i), quantities.sold().multiply(unexpired));
                var charge = amountsByPeriod.charge();
                var disposal = quantities.removed().multiply(unexpired);
                if (charge.signum() != 0 || disposal.signum() != 0)
                {
                    String functionKey = fields("ItemFunction").get(i);
                    String functionLabel = input.text(functionKey);
                    String function = WorkbookNames.functions().stream()
                            .filter(f -> is(functionLabel, f + "Label")).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("Missing or invalid " + functionKey));
                    out.put(fields("Asset" + function + "Depreciation").get(i), charge);
                    out.put(fields("Asset" + function + "Disposals").get(i), disposal);
                }
            }
            out.put(fields("AssetOpening" + type).get(i), age > 0 ? basis : ZERO);
            out.put(fields("AssetClosing" + type).get(i), closing);
            out.put(fields("AssetOpeningDepreciation").get(i), amountsByPeriod.opening());
            out.put(fields("AssetClosingDepreciation").get(i), amountsByPeriod.closing());
        }
        for (String period : List.of("Opening", "Closing"))
            for (String type : List.of("Inventory", "Regalia", "FiveYear", "SevenYear", "Depreciation"))
            {
                String field = period + type;
                out.put("AssetTotal" + field, Rules.sum(k -> out.getOrDefault(k, ZERO), "Asset" + field));
            }
        Schedules.summarizeInventory(out);
        if (allocate)
        {
            for (String field : WorkbookNames.assetFields())
                out.computeIfAbsent("AssetTotal" + field,
                        ignored -> Rules.sum(k -> out.getOrDefault(k, ZERO), "Asset" + field));
            Schedules.inventoryCosts(out, input.quarter);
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
    private record Valuation(BigDecimal closing, BigDecimal sold, BigDecimal removed,
                             BigDecimal released, BigDecimal remaining)
    {
    }

    /**
     * Values remaining units using an appraisal override or rounded per-unit disposal cost.
     * @param index zero-based inventory position
     * @param stockItem eligible purchases and sales
     * @param units quantity brought forward
     * @param basis cost before disposals
     * @return remaining cost and separate costs for sales and releases
     */
    private Valuation valuation(int index, Stock stockItem, BigDecimal units, BigDecimal basis)
    {
        var released = input.checkedDate(fields("ItemReleased").get(index));
        var removed = input.number(fields("ItemReleasedUnits").get(index));
        if (released == null || released.isAfter(cutoff))
            removed = ZERO;
        var appraisal = input.checkedDate(fields("ItemAppraisalDate").get(index));
        String price = fields("ItemAppraisedUnitValue").get(index);
        var available = units.add(stockItem.purchased).subtract(removed).subtract(stockItem.sold);
        var divisor = stockItem.purchased.signum() == 0 ? units : stockItem.purchased;
        var unitCost = divisor.signum() == 0 ? ZERO : basis.divide(divisor, 2, RoundingMode.HALF_UP);
        var soldCost = unitCost.multiply(stockItem.sold);
        var releasedCost = unitCost.multiply(removed);
        var closing = ZERO;
        if (available.signum() > 0 && divisor.signum() != 0)
        {
            closing = appraisal != null && !appraisal.isAfter(cutoff) && !input.text(price).isBlank()
                    ? Rules.round(available.multiply(input.number(price)))
                    : Rules.round(basis.subtract(releasedCost).subtract(soldCost));
        }
        return new Valuation(closing, soldCost, releasedCost, removed, available.max(ZERO));
    }

    /** Combines the separate cash categories and noncash lines, preserving per-line change rounding. */
    private void balance()
    {
        for (String opening : fields("OpeningAssets"))
        {
            String line = opening.substring("Opening".length());
            boolean cash = line.equals("Cash") || line.equals("InterestBearingCash");
            for (String period : List.of("Opening", "Closing"))
            {
                String key = period + line;
                out.put(key, cash ? input.number(key) : out.get("Summary" + key));
            }
            out.put("Change" + line, Rules.round(out.get("Closing" + line).subtract(out.get(opening))));
        }
        for (String period : List.of("Opening", "Closing", "Change"))
            out.put(period + "TotalAssets", Rules.sum(out::get, period + "Assets"));
    }
}
