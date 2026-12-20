package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.function.Function;

/** Statement formulas in dependency order. Inputs are numeric schedule lines. */
final class Statements
{

    private final Map<String, BigDecimal> cells = new LinkedHashMap<>();
    private final Function<String, BigDecimal> source;

    /**
     * Creates an empty statement calculation backed by a reader for numeric schedule lines.
     *
     * @param source numeric schedule reader keyed by accounting field name
     */
    private Statements(Function<String, BigDecimal> source)
    {
        this.source = source;
    }

    /**
     * Returns a previously computed amount or reads the source schedule when the field has
     * not yet been calculated.
     *
     * @param key accounting field name of the source cell
     * @return calculated amount or its source value
     */
    private BigDecimal value(String key)
    {
        return cells.containsKey(key) ? cells.get(key) : source.apply(key);
    }

    /**
     * Calculates only the cash lines needed by the bank report from outstanding totals and
     * account classifications.
     *
     * @param source numeric schedule reader keyed by accounting field name
     * @return cash detail, subtotals and changes keyed by balance statement name
     * @see #cashRows
     */
    static Map<String, BigDecimal> cash(Function<String, BigDecimal> source)
    {
        var statement = new Statements(source);
        statement.cashRows();
        return statement.cells;
    }

    /**
     * Combines signed outstanding items with non-interest-bearing balances and carries
     * interest-bearing cash separately.
     * <p>ChangeCashSubtotal sums individually rounded changes. ChangeCash rounds the difference of the totals, so
     * fractional cents can make these two values differ.
     *
     * @see BankReport#read
     */
    private void cashRows()
    {
        for (String period : List.of("Opening", "Closing"))
        {
            for (String item : List.of("OutstandingPayments", "PendingChecks", "PendingCash"))
                cells.put(period + item, value("Summary" + period + item));
            cells.put(period + "NonInterestCash", value(period + "BankNonInterest"));
            var subtotal = Rules.sum(this::value, period + "CashComponents");
            cells.put(period + "CashSubtotal", subtotal);
            cells.put(period + "Cash", subtotal);
            cells.put(period + "InterestBearingCash", value(period + "BankInterest"));
        }
        for (String item : List.of("OutstandingPayments", "PendingChecks", "PendingCash", "NonInterestCash",
                                   "Cash", "InterestBearingCash"))
            cells.put("Change" + item,
                      Rules.round(value("Closing" + item).subtract(value("Opening" + item))));
        cells.put("ChangeCashSubtotal", Rules.sum(this::value, "ChangeCashComponents"));
    }

    /**
     * Adds asset and liability lines to the cash rows and computes changes. NewsletterLiability retains the
     * unrounded difference used by the template.
     */
    private void balance()
    {
        cashRows();
        for (String line : List.of("Receivables", "Inventory", "Regalia", "DepreciableEquipment",
                                   "AccumulatedDepreciation", "PrepaidExpenses", "OtherAssets",
                                   "NewsletterLiability", "DeferredRevenue", "Payables", "OtherLiabilities"))
        {
            boolean direct = line.equals("NewsletterLiability");
            if (!direct)
                for (String period : List.of("Opening", "Closing"))
                    cells.put(period + line, value("Summary" + period + line));
            var delta = value("Closing" + line).subtract(value("Opening" + line));
            cells.put("Change" + line, direct ? delta : Rules.round(delta));
        }
    }

    /**
     * Maps revenue schedules into direct receipts and gross receipts less costs. Reversed
     * opening payments and receipts feed separate statement adjustments.
     */
    private void revenue()
    {
        cells.put("OtherSaleCosts", Rules.sum(this::value, "OtherSaleCostLines"));
        cells.put("PaymentRecovery", value("ReversedPayments").negate());
        cells.put("ReceiptReversal", value("ReversedReceipts"));
        cells.put("IncomeSameEntity", value("MerchantSameEntity"));
        cells.put("IncomeFundraising", value("RevenueInternalFundraising"));
        for (String line : List.of("ExternalFundraising", "Donations", "Demonstrations", "KingdomTransfers",
                                   "OtherTransfers", "Interest", "Newsletter"))
            cells.put("Income" + line, value("Revenue" + line));
        grossLessCost("Events", value("RevenueEvents"),
                      value("CategoryTotalEventRefunds").add(value("CategoryTotalMerchantFees")));
        grossLessCost("InventorySales", value("RevenueInventorySales"), value("InventorySaleCost"));
        grossLessCost("OtherSales", value("RevenueAssetSales").add(value("RevenueOtherSales")),
                      value("OtherSaleCosts"));
        grossLessCost("Advertising", value("RevenueAdvertising"), value("CategoryTotalAdvertisingMaterials"));
        cells.put("IncomeOtherIncome", value("RevenueOtherIncome")
                                               .add(value("RevenueStaleChecks"))
                                               .add(value("PaymentRecovery"))
                                               .add(value("RevenueDebtRecovery")));
    }

    /**
     * Writes gross receipts, associated costs and their difference to the Gross, Cost and net fields
     * for one named revenue category.
     *
     * @param line revenue category
     * @param gross revenue before deducting associated costs
     * @param cost amount to subtract from gross receipts
     */
    private void grossLessCost(String line, BigDecimal gross, BigDecimal cost)
    {
        cells.put("Income" + line + "Gross", gross);
        cells.put("Income" + line + "Cost", cost);
        cells.put("Income" + line, gross.subtract(cost));
    }

    /**
     * Allocates expenses across three functions and computes the remaining expense lines.
     * <p>Depreciation is enabled by the asset schedule. The merchant entity flag moves the
     * remittance between Donations and OtherRemittances without changing total expense.
     */
    private void expenses()
    {
        boolean depreciation = value("DepreciationEnabled").signum() != 0;
        for (String line : expenseLines())
        {
            BigDecimal total = BigDecimal.ZERO;
            for (String function : functions())
            {
                BigDecimal cost = switch (line)
                {
                    case "Depreciation" ->
                        depreciation ? value("AssetTotal" + function + "Depreciation") : BigDecimal.ZERO;
                    case "AssetDisposals" -> value("AssetTotal" + function + "Disposals");
                    default -> value("Category" + function + line);
                };
                if (line.equals("BadDebt") && function.equals("Administration"))
                    cost = cost.add(value("ReceiptReversal"));
                cells.put(function + "Expense" + line, cost);
                total = total.add(cost);
            }
            cells.put("Expense" + line, total);
        }
        for (String function : functions())
            cells.put(function + "ExpenseTotal", Rules.sum(this::value, function + "ExpenseLines"));
        cells.put("OperatingExpenses", Rules.sum(this::value, "ExpenseLinesDetail"));
        boolean sameEntity = value("IncomeSameEntity").signum() != 0;
        var remittance = value("CategoryTotalMerchantRemittance");
        cells.put("OtherExpenses", value("CategoryTotalOtherExpenses")
                                           .add(value("CategoryTotalTransferOut"))
                                           .subtract(value("RevenueTransferIn")));
        cells.put("Donations",
                  value("CategoryTotalDonations").add(sameEntity ? BigDecimal.ZERO : remittance));
        cells.put("TransfersOut", value("CategoryTotalKingdomTransfers"));
        cells.put("OtherRemittances", value("CategoryTotalOtherTransfers")
                                              .add(value("CategoryTotalCorporateTransfers"))
                                              .add(sameEntity ? remittance : BigDecimal.ZERO));
    }

    /**
     * Builds balance and income lines before passing the completed details to the net worth
     * and reconciliation rules.
     *
     * @param source numeric schedule reader keyed by accounting field name
     * @return statement lines, totals and reconciliation differences
     * @see Rules#calculate
     */
    static Map<String, BigDecimal> calculate(Function<String, BigDecimal> source)
    {
        var s = new Statements(source);
        s.balance();
        for (String category : expenseCategories())
        {
            var total = BigDecimal.ZERO;
            for (String function : functions())
                total = total.add(s.value("Category" + function + category));
            s.cells.put("CategoryTotal" + category, total);
        }
        s.revenue();
        s.expenses();
        s.cells.putAll(Rules.calculate(s::value));
        return s.cells;
    }
}
