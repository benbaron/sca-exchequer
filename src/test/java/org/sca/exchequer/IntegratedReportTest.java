package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Reconciles independent cash, inventory and income calculations from a single source. */
class IntegratedReportTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads the first-quarter example without calculated statement amounts.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/report.txt")))
        {
            inputs.load(reader);
        }
    }

    /**
     * Checks the requested amounts and returns the report for warning assertions.
     * @param expected numeric values keyed by symbolic field
     * @return report computed from this test's inputs
     */
    private AssetReport.ReportBalances verifyReport(Map<String, String> expected)
    {
        var report = AccountingSchedules.buildReport(inputs::getProperty);
        expected.forEach((field, value) ->
        {
            var actual = report.amounts().get(field);
            assertEquals(0, actual.compareTo(new BigDecimal(value)), field + " was " + actual);
        });
        return report;
    }

    /** The sold unit reduces inventory and sales income by the same cost. */
    @Test void verifyRecognizedIncomeAndFunctions()
    {
        var report = verifyReport(Map.of("IncomeInventorySales", "3", "GrossIncome", "11",
                "ActivityExpenseTotal", "20", "AdministrationExpenseTotal", "5",
                "FundraisingExpenseTotal", "15", "TotalExpenses", "40",
                "NetIncome", "-29", "ChangeNetWorth", "-29", "ReconciliationDifference", "0"));
        assertTrue(report.warnings().isEmpty());
    }

    /** Recognition in a later period defers receipts without removing the pending check. */
    @Test void verifyDeferredReceipt()
    {
        inputs.setProperty("FutureTiming", "Later");
        inputs.setProperty("LedgerRecognitionTiming_3", "Later");
        verifyReport(Map.of("ClosingPendingChecks", "8", "ClosingDeferredRevenue", "8",
                "NetIncome", "-37", "ChangeNetWorth", "-37", "ReconciliationDifference", "0"));
    }

    /** A statement error changes net worth while income stays fixed. */
    @Test void verifyIndependentDiscrepancy()
    {
        inputs.setProperty("Bank1MarchStatement", "65.01");
        var report = verifyReport(Map.of("NetIncome", "-29", "ChangeNetWorth", "-28.99",
                "ReconciliationDifference", "0.01"));
        assertTrue(
                report.warnings().stream().anyMatch(warning -> warning.contains("ReconciliationDifference")));
        assertTrue(report.warnings().stream().anyMatch(warning -> warning.contains("Bank1MarchDifference")));
    }

    /** The final unit's remaining book value is expensed even though no units remain. */
    @Test void verifyFullDisposal()
    {
        inputs.setProperty("ItemClass_2", "FiveYear");
        inputs.setProperty("ItemFunction_2", "Admin");
        inputs.setProperty("ItemOpeningCost_2", "100");
        inputs.setProperty("ItemOpeningUnits_2", "1");
        inputs.setProperty("ItemAcquired_2", "2025-01-01");
        inputs.setProperty("ItemReleased_2", "2026-03-31");
        inputs.setProperty("ItemReleasedUnits_2", "1");
        verifyReport(Map.of("AdministrationExpenseAssetDisposals", "80", "NetIncome", "-109",
                "ChangeNetWorth", "-109", "ReconciliationDifference", "0"));
        inputs.remove("ItemFunction_2");
        assertTrue(assertThrows(IllegalArgumentException.class,
                                () -> AccountingSchedules.buildReport(inputs::getProperty))
                           .getMessage()
                           .contains("ItemFunction_2"));
    }

    /** Annual depreciation is charged to the item's function only at year-end. */
    @Test void verifyAnnualDepreciation()
    {
        inputs.setProperty("ItemClass_2", "FiveYear");
        inputs.setProperty("ItemFunction_2", "Activity");
        inputs.setProperty("ItemOpeningCost_2", "100");
        inputs.setProperty("ItemOpeningUnits_2", "1");
        inputs.setProperty("ItemAcquired_2", "2025-01-01");
        verifyReport(Map.of("AssetTotalActivityDepreciation", "32",
                "ActivityExpenseDepreciation", "0", "ReconciliationDifference", "0"));
        inputs.setProperty("ReportingQuarter", "4");
        for (String month : WorkbookNames.getMonths().subList(4, 13))
            inputs.setProperty("Bank1" + month + "Statement", "50");
        verifyReport(Map.of("ActivityExpenseDepreciation", "32", "NetIncome", "-61",
                "ChangeNetWorth", "-61", "ReconciliationDifference", "0"));
    }

    /** Partial bank inputs cannot silently turn into a zero cash balance. */
    @Test void verifyIncompleteCash()
    {
        inputs.remove("RevenueLabelTransferIn");
        inputs.remove("ExpenseLabelTransferOut");
        inputs.remove("ExpenseLabelBadDebt");
        assertThrows(IllegalArgumentException.class,
                     () -> AccountingSchedules.buildReport(inputs::getProperty));
    }

    /**
     * Loads a matched pair spanning both groups of named funds.
     * @throws IOException if the fund example cannot be read
     */
    private void loadFunds() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/funds.txt")))
        {
            inputs.load(reader);
        }
    }

    /**
     * Checks that inventory and internal transfers do not inflate available funds.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyFundBalances() throws IOException
    {
        loadFunds();
        var report = verifyReport(Map.of("FundTransfersOut_1", "-10", "FundTransfersIn_16", "10",
                "FundTransferDifference", "0", "OpeningFundDifference", "0", "ClosingFundDifference", "0",
                "FundTotalChange", "-27", "NetIncome", "-29", "FundChange_1", "-37"));
        assertTrue(report.warnings().isEmpty());
    }

    /**
     * Keeps daily differences visible even when the period balances.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyDifferentTransferDates() throws IOException
    {
        loadFunds();
        inputs.setProperty("LedgerIssueDate_6", "2026-03-18");
        var report = verifyReport(Map.of("FundTransferDifference", "0"));
        assertTrue(report.warnings().contains("FundTransferDifference on 2026-03-17 is -10"));
        assertTrue(report.warnings().contains("FundTransferDifference on 2026-03-18 is 10"));
    }

    /**
     * Identifies missing allocations separately from a declaration error.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyUnresolvedFund() throws IOException
    {
        loadFunds();
        inputs.setProperty("LedgerFund_6", "Unknown");
        inputs.setProperty("FundClosing_16", "9.99");
        var report = verifyReport(Map.of("ClosingFundDifference", "-0.01", "FundTransfersIn", "10"));
        assertTrue(report.warnings().contains("Missing or unknown LedgerFund_6"));
        assertTrue(report.warnings().contains("ClosingFundDifference -0.01"));
    }

    /**
     * Prevents double counting when names differ only in capitalization.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyAmbiguousFund() throws IOException
    {
        loadFunds();
        inputs.setProperty("FundName_16", "GENERAL");
        assertTrue(assertThrows(IllegalArgumentException.class,
                                () -> AccountingSchedules.buildReport(inputs::getProperty))
                           .getMessage()
                           .contains("FundName_16"));
    }

    /**
     * Loads an event with receipts, purchases and a separate administration plan.
     * @throws IOException if the budget example cannot be read
     */
    private void loadBudget() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/budget.txt")))
        {
            inputs.load(reader);
        }
    }

    /**
     * Verifies one-sided event netting and the distinct workbook variance.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyBudgetBridge() throws IOException
    {
        loadBudget();
        var report = verifyReport(Map.of("BudgetEventActual", "-12", "BudgetExpenseVariance", "5",
                "BudgetNetActual", "-27", "BudgetNetPlan", "-5", "BudgetNetVariance", "-32",
                "BudgetNetActualLessPlan", "-22", "BudgetAdjustments", "-2",
                "BudgetAdjustedNet", "-29", "BudgetDifference", "0", "EventNet_1", "8"));
        assertTrue(report.warnings().isEmpty(), report.warnings().toString());
    }

    /**
     * Separates receipts from purchases when both sides name the same event.
     * @throws IOException if the example cannot be read
     */
    @Test void verifySeparateEventSpending() throws IOException
    {
        loadBudget();
        inputs.setProperty("BudgetOfficerName_1", "SPRING FAIR");
        verifyReport(Map.of("BudgetEventActual", "13", "BudgetOfficerActual", "25",
                "BudgetOfficerRate", "0", "BudgetNetActual", "-27"));
        inputs.setProperty("BudgetGeneralName_1", "Spring Fair");
        assertThrows(IllegalArgumentException.class,
                     () -> AccountingSchedules.buildReport(inputs::getProperty));
    }

    /**
     * Distinguishes missing classifications from unknown budget names.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyBudgetExceptions() throws IOException
    {
        loadBudget();
        inputs.remove("LedgerBudgetItem_2");
        inputs.setProperty("LedgerBudgetItem_3", "Unknown");
        var report = verifyReport(Map.of("BudgetUnassigned", "-15", "BudgetDifference", "-8"));
        assertTrue(report.warnings().contains("Unknown LedgerBudgetItem_3"));
    }

    /**
     * Traces merchant fees and refunds separately from unrelated event spending.
     * @throws IOException if the example cannot be read
     */
    @Test void verifyEventChannels() throws IOException
    {
        loadBudget();
        inputs.setProperty("EventMerchant_1", "Cards");
        inputs.setProperty("LedgerCardMerchant_3", "Cards");
        inputs.setProperty("ExpenseLabelMerchantFees", "Fee");
        inputs.setProperty("ExpenseLabelEventRefunds", "Refund");
        inputs.setProperty("Split1Expense_1", "Fee");
        inputs.setProperty("Split2Expense_1", "Refund");
        verifyReport(Map.of("EventChannel1Receipts_1", "8", "EventChannel0Fees_1", "-20",
                "EventChannel0Refunds_1", "-5", "EventNet_1", "-17"));
    }
}
