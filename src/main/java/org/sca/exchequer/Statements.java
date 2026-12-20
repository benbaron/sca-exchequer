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
     * @param source numeric schedule reader keyed by sheet-qualified address
     */
    private Statements(Function<String, BigDecimal> source)
    {
        this.source = source;
    }

    /**
     * Returns a previously computed amount or reads the source schedule when the address has
     * not yet been calculated.
     *
     * @param key sheet-qualified address of the source cell
     * @return calculated amount or its source value
     */
    private BigDecimal value(String key)
    {
        return cells.containsKey(key) ? cells.get(key) : source.apply(key);
    }

    /**
     * Reads an accounting value by purpose from the current calculation or its input.
     * @param field canonical workbook name
     * @return amount assigned to the field
     */
    private BigDecimal amount(String field)
    {
        return value(cell(field));
    }

    /**
     * Calculates only the cash lines needed by the bank report from outstanding totals and
     * account classifications.
     *
     * @param source numeric schedule reader keyed by sheet-qualified address
     * @return cash detail, subtotals and changes keyed by balance statement address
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
     * <p>J12 sums individually rounded changes. J15 rounds the difference of the totals, so
     * fractional cents can make these two values differ.
     *
     * @see BankReport#read
     */
    private void cashRows()
    {
        for (String period : List.of("Opening", "Closing"))
        {
            for (String item : List.of("OutstandingPayments", "PendingChecks", "PendingCash"))
                cells.put(cell(period + item), amount("Summary" + period + item));
            cells.put(cell(period + "NonInterestCash"), amount(period + "BankNonInterest"));
            var subtotal = Rules.sum(this::value, period + "CashComponents");
            cells.put(cell(period + "CashSubtotal"), subtotal);
            cells.put(cell(period + "Cash"), subtotal);
            cells.put(cell(period + "InterestBearingCash"), amount(period + "BankInterest"));
        }
        for (String item : List.of("OutstandingPayments", "PendingChecks", "PendingCash", "NonInterestCash",
                                   "Cash", "InterestBearingCash"))
            cells.put(cell("Change" + item),
                      Rules.round(amount("Closing" + item).subtract(amount("Opening" + item))));
        cells.put(cell("ChangeCashSubtotal"), Rules.sum(this::value, "ChangeCashComponents"));
    }

    /**
     * Adds asset and liability lines to the cash rows and computes changes. Row 27 retains the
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
                    cells.put(cell(period + line), amount("Summary" + period + line));
            var delta = amount("Closing" + line).subtract(amount("Opening" + line));
            cells.put(cell("Change" + line), direct ? delta : Rules.round(delta));
        }
    }

    /**
     * Maps revenue schedules into direct receipts and gross receipts less costs. Reversed
     * opening payments and receipts feed separate statement adjustments.
     */
    private void revenue()
    {
        cells.put(cell("OtherSaleCosts"), Rules.sum(this::value, "OtherSaleCostLines"));
        cells.put(cell("PaymentRecovery"), amount("ReversedPayments").negate());
        cells.put(cell("ReceiptReversal"), amount("ReversedReceipts"));
        cells.put(cell("IncomeSameEntity"), amount("MerchantSameEntity"));
        cells.put(cell("IncomeFundraising"), amount("RevenueInternalFundraising"));
        for (String line : List.of("ExternalFundraising", "Donations", "Demonstrations", "KingdomTransfers",
                                   "OtherTransfers", "Interest", "Newsletter"))
            cells.put(cell("Income" + line), amount("Revenue" + line));
        grossLessCost("Events", amount("RevenueEvents"),
                      amount("CategoryTotalEventRefunds").add(amount("CategoryTotalMerchantFees")));
        grossLessCost("InventorySales", amount("RevenueInventorySales"), amount("InventorySaleCost"));
        grossLessCost("OtherSales", amount("RevenueAssetSales").add(amount("RevenueOtherSales")),
                      amount("OtherSaleCosts"));
        grossLessCost("Advertising", amount("RevenueAdvertising"),
                      amount("CategoryTotalAdvertisingMaterials"));
        cells.put(cell("IncomeOtherIncome"), amount("RevenueOtherIncome")
                                                     .add(amount("RevenueStaleChecks"))
                                                     .add(amount("PaymentRecovery"))
                                                     .add(amount("RevenueDebtRecovery")));
    }

    /**
     * Writes gross receipts, associated costs and their difference into columns F, G and H of
     * one revenue row.
     *
     * @param line revenue category
     * @param gross revenue before deducting associated costs
     * @param cost amount to subtract from gross receipts
     */
    private void grossLessCost(String line, BigDecimal gross, BigDecimal cost)
    {
        cells.put(cell("Income" + line + "Gross"), gross);
        cells.put(cell("Income" + line + "Cost"), cost);
        cells.put(cell("Income" + line), gross.subtract(cost));
    }

    /**
     * Allocates expenses across three functions and computes the remaining expense lines.
     * <p>Depreciation is enabled by the asset schedule. The merchant entity flag moves the
     * remittance between rows 41 and 43 without changing total expense.
     */
    private void expenses()
    {
        boolean depreciation = amount("DepreciationEnabled").signum() != 0;
        for (String line : expenseLines())
        {
            BigDecimal total = BigDecimal.ZERO;
            for (String function : functions())
            {
                BigDecimal cost = switch (line)
                {
                    case "Depreciation" ->
                        depreciation ? amount("AssetTotal" + function + "Depreciation") : BigDecimal.ZERO;
                    case "AssetDisposals" -> amount("AssetTotal" + function + "Disposals");
                    default -> amount("Category" + function + line);
                };
                if (line.equals("BadDebt") && function.equals("Administration"))
                    cost = cost.add(amount("ReceiptReversal"));
                cells.put(cell(function + "Expense" + line), cost);
                total = total.add(cost);
            }
            cells.put(cell("Expense" + line), total);
        }
        for (String function : functions())
            cells.put(cell(function + "ExpenseTotal"), Rules.sum(this::value, function + "ExpenseLines"));
        cells.put(cell("OperatingExpenses"), Rules.sum(this::value, "ExpenseLinesDetail"));
        boolean sameEntity = amount("IncomeSameEntity").signum() != 0;
        var remittance = amount("CategoryTotalMerchantRemittance");
        cells.put(cell("OtherExpenses"), amount("CategoryTotalOtherExpenses")
                                                 .add(amount("CategoryTotalTransferOut"))
                                                 .subtract(amount("RevenueTransferIn")));
        cells.put(cell("Donations"),
                  amount("CategoryTotalDonations").add(sameEntity ? BigDecimal.ZERO : remittance));
        cells.put(cell("TransfersOut"), amount("CategoryTotalKingdomTransfers"));
        cells.put(cell("OtherRemittances"), amount("CategoryTotalOtherTransfers")
                                                    .add(amount("CategoryTotalCorporateTransfers"))
                                                    .add(sameEntity ? remittance : BigDecimal.ZERO));
    }

    /**
     * Builds balance and income lines before passing the completed details to the net worth
     * and reconciliation rules.
     *
     * @param source numeric schedule reader keyed by sheet-qualified address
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
                total = total.add(s.amount("Category" + function + category));
            s.cells.put(cell("CategoryTotal" + category), total);
        }
        s.revenue();
        s.expenses();
        s.cells.putAll(Rules.calculate(s::value));
        return s.cells;
    }
}
