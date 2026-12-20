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
class ReportTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads the first-quarter example without calculated statement amounts.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void load() throws IOException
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
    private AssetReport.Balance verify(Map<String, String> expected)
    {
        var report = Schedules.report(inputs::getProperty);
        expected.forEach((field, value) ->
        {
            var actual = report.amounts().get(field);
            assertEquals(0, actual.compareTo(new BigDecimal(value)), field + " was " + actual);
        });
        return report;
    }

    /** The sold unit reduces inventory and sales income by the same cost. */
    @Test void recognizedIncomeAndFunctions()
    {
        var report = verify(Map.of("IncomeInventorySales", "3", "GrossIncome", "11",
                "ActivityExpenseTotal", "20", "AdministrationExpenseTotal", "5",
                "FundraisingExpenseTotal", "15", "TotalExpenses", "40",
                "NetIncome", "-29", "ChangeNetWorth", "-29", "ReconciliationDifference", "0"));
        assertTrue(report.warnings().isEmpty());
    }

    /** Recognition in a later period defers receipts without removing the pending check. */
    @Test void deferredReceipt()
    {
        inputs.setProperty("FutureTiming", "Later");
        inputs.setProperty("LedgerRecognitionTiming_3", "Later");
        verify(Map.of("ClosingPendingChecks", "8", "ClosingDeferredRevenue", "8",
                "NetIncome", "-37", "ChangeNetWorth", "-37", "ReconciliationDifference", "0"));
    }

    /** A statement error changes net worth while income stays fixed. */
    @Test void independentDiscrepancy()
    {
        inputs.setProperty("Bank1MarchStatement", "65.01");
        var report = verify(Map.of("NetIncome", "-29", "ChangeNetWorth", "-28.99",
                "ReconciliationDifference", "0.01"));
        assertTrue(report.warnings().stream().anyMatch(w -> w.contains("ReconciliationDifference")));
        assertTrue(report.warnings().stream().anyMatch(w -> w.contains("Bank1MarchDifference")));
    }

    /** The final unit's remaining book value is expensed even though no units remain. */
    @Test void fullDisposal()
    {
        inputs.setProperty("ItemClass_2", "FiveYear");
        inputs.setProperty("ItemFunction_2", "Admin");
        inputs.setProperty("ItemOpeningCost_2", "100");
        inputs.setProperty("ItemOpeningUnits_2", "1");
        inputs.setProperty("ItemAcquired_2", "2025-01-01");
        inputs.setProperty("ItemReleased_2", "2026-03-31");
        inputs.setProperty("ItemReleasedUnits_2", "1");
        verify(Map.of("AdministrationExpenseAssetDisposals", "80", "NetIncome", "-109",
                "ChangeNetWorth", "-109", "ReconciliationDifference", "0"));
        inputs.remove("ItemFunction_2");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Schedules.report(inputs::getProperty))
                .getMessage().contains("ItemFunction_2"));
    }

    /** Annual depreciation is charged to the item's function only at year-end. */
    @Test void annualDepreciation()
    {
        inputs.setProperty("ItemClass_2", "FiveYear");
        inputs.setProperty("ItemFunction_2", "Activity");
        inputs.setProperty("ItemOpeningCost_2", "100");
        inputs.setProperty("ItemOpeningUnits_2", "1");
        inputs.setProperty("ItemAcquired_2", "2025-01-01");
        verify(Map.of("AssetTotalActivityDepreciation", "32",
                "ActivityExpenseDepreciation", "0", "ReconciliationDifference", "0"));
        inputs.setProperty("ReportingQuarter", "4");
        for (String month : WorkbookNames.months().subList(4, 13))
            inputs.setProperty("Bank1" + month + "Statement", "50");
        verify(Map.of("ActivityExpenseDepreciation", "32", "NetIncome", "-61",
                "ChangeNetWorth", "-61", "ReconciliationDifference", "0"));
    }

    /** Partial bank inputs cannot silently turn into a zero cash balance. */
    @Test void incompleteCash()
    {
        inputs.remove("RevenueLabelTransferIn");
        inputs.remove("ExpenseLabelTransferOut");
        inputs.remove("ExpenseLabelBadDebt");
        assertThrows(IllegalArgumentException.class, () -> Schedules.report(inputs::getProperty));
    }
}
