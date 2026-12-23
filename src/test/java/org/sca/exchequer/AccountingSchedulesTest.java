package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises input mapping and period selection. */
class AccountingSchedulesTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads a clean schedule fixture to isolate changes between tests.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void loadFixture() throws Exception
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/schedules.txt")))
        {
            inputs.load(reader);
            ExchequerCli.normalizeInputs(inputs);
        }
    }

    /** Checks how reporting cutoffs and reversal dates affect recognized activity. */
    @Test void verifyCutoffAndReversal()
    {
        var result = AccountingSchedules.calculateSchedules(inputs::getProperty);
        assertEquals(new BigDecimal("35"), result.get("NetIncome"));
        assertEquals(0, result.get("ReconciliationDifference").signum());
        inputs.setProperty("LedgerIssueDate_1", "2026-10-01");
        inputs.setProperty("LedgerReversalDate_2", "2026-09-30");
        assertEquals(0,
                     AccountingSchedules.calculateSchedules(inputs::getProperty).get("NetIncome").signum());
        inputs.setProperty("LedgerReversalDate_2", "2026-10-01");
        assertEquals(new BigDecimal("-15"),
                     AccountingSchedules.calculateSchedules(inputs::getProperty).get("NetIncome"));
    }

    /**
     * Checks split routing by category, function and timing and rejects incomplete
     * classifications.
     */
    @Test void verifySplitClassificationAndTiming()
    {
        inputs.setProperty("Split2Amount_1", "3");
        inputs.setProperty("Split2Revenue_1", "REGISTRATION");
        inputs.setProperty("Split3Amount_1", "2");
        inputs.setProperty("Split3Expense_1", "Rent");
        inputs.setProperty("Split3Function_1", "Activity");
        inputs.setProperty("LedgerRecognitionTiming_2", "Future");
        assertEquals(new BigDecimal("51"),
                     AccountingSchedules.calculateSchedules(inputs::getProperty).get("NetIncome"));
        inputs.setProperty("Split3Function_1", "Unknown");
        assertThrows(IllegalArgumentException.class,
                     () -> AccountingSchedules.calculateSchedules(inputs::getProperty));
    }

    /** Exercises special bank mappings and the year-end asset schedules. */
    @Test void verifyBankExceptionsAndYearEndAssets()
    {
        inputs.setProperty("ReportingQuarter", "4");
        inputs.setProperty("Bank4InterestFlag", "Yes");
        inputs.setProperty("Bank4DecemberAdjusted", "70");
        inputs.setProperty("UndepositedReportedBalance", "10");
        inputs.setProperty("UndepositedInterestFlag", "Yes");
        inputs.setProperty("AssetActivityDepreciation_509", "42");
        inputs.setProperty("AssetFiveYearSold_1", "5");
        var result = AccountingSchedules.calculateSchedules(inputs::getProperty);
        assertEquals(new BigDecimal("80"), result.get("ClosingBankInterest"));
        assertEquals(new BigDecimal("42"), result.get("ActivityExpenseDepreciation"));
        assertEquals(new BigDecimal("5"), result.get("OtherSaleCosts"));
    }
}
