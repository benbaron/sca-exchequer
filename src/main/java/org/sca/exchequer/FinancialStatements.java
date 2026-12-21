package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.function.Function;

/** Statement formulas in dependency order. Inputs are numeric schedule lines. */
final class FinancialStatements
{

    private final Map<String, BigDecimal> cells = new LinkedHashMap<>();
    private final Function<String, BigDecimal> source;

    /**
     * Creates an empty statement calculation backed by a reader for numeric schedule lines.
     *
     * @param source numeric schedule reader keyed by accounting field name
     */
    private FinancialStatements(Function<String, BigDecimal> source)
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
    private BigDecimal readAmount(String key)
    {
        return cells.containsKey(key) ? cells.get(key) : source.apply(key);
    }

    /**
     * Calculates only the cash lines needed by the bank report from outstanding totals and
     * account classifications.
     *
     * @param source numeric schedule reader keyed by accounting field name
     * @return cash detail, subtotals and changes keyed by balance statement name
     * @see #calculateCashRows
     */
    static Map<String, BigDecimal> calculateCash(Function<String, BigDecimal> source)
    {
        var statement = new FinancialStatements(source);
        statement.calculateCashRows();
        return statement.cells;
    }

    /**
     * Combines signed outstanding items with non-interest-bearing balances and carries
     * interest-bearing cash separately.
     * <p>ChangeCashSubtotal sums individually rounded changes. ChangeCash rounds the difference of the totals, so
     * fractional cents can make these two values differ.
     *
     * @see BankReport#buildReport
     */
    private void calculateCashRows()
    {
        for (String period : List.of("Opening", "Closing"))
        {
            for (String item : List.of("OutstandingPayments", "PendingChecks", "PendingCash"))
                cells.put(period + item, readAmount("Summary" + period + item));
            cells.put(period + "NonInterestCash", readAmount(period + "BankNonInterest"));
            var subtotal = StatementCalculations.sumRange(this::readAmount, period + "CashComponents");
            cells.put(period + "CashSubtotal", subtotal);
            cells.put(period + "Cash", subtotal);
            cells.put(period + "InterestBearingCash", readAmount(period + "BankInterest"));
        }
        for (String item : List.of("OutstandingPayments", "PendingChecks", "PendingCash", "NonInterestCash",
                                   "Cash", "InterestBearingCash"))
            cells.put("Change" + item,
                      StatementCalculations.roundToCents(
                              readAmount("Closing" + item).subtract(readAmount("Opening" + item))));
        cells.put("ChangeCashSubtotal",
                  StatementCalculations.sumRange(this::readAmount, "ChangeCashComponents"));
    }

    /**
     * Adds asset and liability lines to the cash rows and computes changes. NewsletterLiability retains the
     * unrounded difference used by the template.
     */
    private void calculateBalanceSheet()
    {
        calculateCashRows();
        for (String line : List.of("Receivables", "Inventory", "Regalia", "DepreciableEquipment",
                                   "AccumulatedDepreciation", "PrepaidExpenses", "OtherAssets",
                                   "NewsletterLiability", "DeferredRevenue", "Payables", "OtherLiabilities"))
        {
            boolean direct = line.equals("NewsletterLiability");
            if (!direct)
                for (String period : List.of("Opening", "Closing"))
                    cells.put(period + line, readAmount("Summary" + period + line));
            var delta = readAmount("Closing" + line).subtract(readAmount("Opening" + line));
            cells.put("Change" + line, direct ? delta : StatementCalculations.roundToCents(delta));
        }
    }

    /**
     * Maps revenue schedules into direct receipts and gross receipts less costs. Reversed
     * opening payments and receipts feed separate statement adjustments.
     */
    private void calculateRevenue()
    {
        cells.put("OtherSaleCosts", StatementCalculations.sumRange(this::readAmount, "OtherSaleCostLines"));
        cells.put("PaymentRecovery", readAmount("ReversedPayments").negate());
        cells.put("ReceiptReversal", readAmount("ReversedReceipts"));
        cells.put("IncomeSameEntity", readAmount("MerchantSameEntity"));
        cells.put("IncomeFundraising", readAmount("RevenueInternalFundraising"));
        for (String line : List.of("ExternalFundraising", "Donations", "Demonstrations", "KingdomTransfers",
                                   "OtherTransfers", "Interest", "Newsletter"))
            cells.put("Income" + line, readAmount("Revenue" + line));
        calculateNetSales("Events", readAmount("RevenueEvents"),
                      readAmount("CategoryTotalEventRefunds").add(readAmount("CategoryTotalMerchantFees")));
        calculateNetSales("InventorySales", readAmount("RevenueInventorySales"),
                          readAmount("InventorySaleCost"));
        calculateNetSales("OtherSales", readAmount("RevenueAssetSales").add(readAmount("RevenueOtherSales")),
                      readAmount("OtherSaleCosts"));
        calculateNetSales("Advertising", readAmount("RevenueAdvertising"),
                          readAmount("CategoryTotalAdvertisingMaterials"));
        cells.put("IncomeOtherIncome", readAmount("RevenueOtherIncome")
                                               .add(readAmount("RevenueStaleChecks"))
                                               .add(readAmount("PaymentRecovery"))
                                               .add(readAmount("RevenueDebtRecovery")));
    }

    /**
     * Writes gross receipts, associated costs and their difference to the Gross, Cost and net fields
     * for one named revenue category.
     *
     * @param line revenue category
     * @param gross revenue before deducting associated costs
     * @param cost amount to subtract from gross receipts
     */
    private void calculateNetSales(String line, BigDecimal gross, BigDecimal cost)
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
    private void calculateExpenses()
    {
        boolean depreciation = readAmount("DepreciationEnabled").signum() != 0;
        for (String line : getExpenseLines())
        {
            BigDecimal total = BigDecimal.ZERO;
            for (String function : getFunctions())
            {
                BigDecimal cost = switch (line)
                {
                    case "Depreciation" ->
                        depreciation ? readAmount("AssetTotal" + function + "Depreciation") : BigDecimal.ZERO;
                    case "AssetDisposals" -> readAmount("AssetTotal" + function + "Disposals");
                    default -> readAmount("Category" + function + line);
                };
                if (line.equals("BadDebt") && function.equals("Administration"))
                    cost = cost.add(readAmount("ReceiptReversal"));
                cells.put(function + "Expense" + line, cost);
                total = total.add(cost);
            }
            cells.put("Expense" + line, total);
        }
        for (String function : getFunctions())
            cells.put(function + "ExpenseTotal",
                      StatementCalculations.sumRange(this::readAmount, function + "ExpenseLines"));
        cells.put("OperatingExpenses",
                  StatementCalculations.sumRange(this::readAmount, "ExpenseLinesDetail"));
        boolean sameEntity = readAmount("IncomeSameEntity").signum() != 0;
        var remittance = readAmount("CategoryTotalMerchantRemittance");
        cells.put("OtherExpenses", readAmount("CategoryTotalOtherExpenses")
                                           .add(readAmount("CategoryTotalTransferOut"))
                                           .subtract(readAmount("RevenueTransferIn")));
        cells.put("Donations",
                  readAmount("CategoryTotalDonations").add(sameEntity ? BigDecimal.ZERO : remittance));
        cells.put("TransfersOut", readAmount("CategoryTotalKingdomTransfers"));
        cells.put("OtherRemittances", readAmount("CategoryTotalOtherTransfers")
                                              .add(readAmount("CategoryTotalCorporateTransfers"))
                                              .add(sameEntity ? remittance : BigDecimal.ZERO));
    }

    /**
     * Builds balance and income lines before passing the completed details to the net worth
     * and reconciliation rules.
     *
     * @param source numeric schedule reader keyed by accounting field name
     * @return statement lines, totals and reconciliation differences
     * @see StatementCalculations#calculateStatementTotals
     */
    static Map<String, BigDecimal> calculateStatements(Function<String, BigDecimal> source)
    {
        var s = new FinancialStatements(source);
        s.calculateBalanceSheet();
        for (String category : getExpenseCategories())
        {
            var total = BigDecimal.ZERO;
            for (String function : getFunctions())
                total = total.add(s.readAmount("Category" + function + category));
            s.cells.put("CategoryTotal" + category, total);
        }
        s.calculateRevenue();
        s.calculateExpenses();
        s.cells.putAll(StatementCalculations.calculateStatementTotals(s::readAmount));
        return s.cells;
    }
}
