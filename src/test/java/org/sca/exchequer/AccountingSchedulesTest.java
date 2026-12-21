package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises input mapping and period selection. */
class AccountingSchedulesTest
{
    private final Properties p = new Properties();

    /**
     * Loads a clean schedule fixture to isolate changes between tests.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void loadFixture() throws Exception
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/schedules.txt")))
        {
            p.load(reader);
            ExchequerCli.normalizeInputs(p);
        }
    }

    /** Checks how reporting cutoffs and reversal dates affect recognized activity. */
    @Test void verifyCutoffAndReversal()
    {
        var result = AccountingSchedules.calculateSchedules(p::getProperty);
        assertEquals(new BigDecimal("35"), result.get("NetIncome"));
        assertEquals(0, result.get("ReconciliationDifference").signum());
        p.setProperty("LedgerIssueDate_1", "2026-10-01");
        p.setProperty("LedgerReversalDate_2", "2026-09-30");
        assertEquals(0, AccountingSchedules.calculateSchedules(p::getProperty).get("NetIncome").signum());
        p.setProperty("LedgerReversalDate_2", "2026-10-01");
        assertEquals(new BigDecimal("-15"),
                     AccountingSchedules.calculateSchedules(p::getProperty).get("NetIncome"));
    }

    /**
     * Checks split routing by category, function and timing and rejects incomplete
     * classifications.
     */
    @Test void verifySplitClassificationAndTiming()
    {
        p.setProperty("Split2Amount_1", "3");
        p.setProperty("Split2Revenue_1", "REGISTRATION");
        p.setProperty("Split3Amount_1", "2");
        p.setProperty("Split3Expense_1", "Rent");
        p.setProperty("Split3Function_1", "Activity");
        p.setProperty("LedgerRecognitionTiming_2", "Future");
        assertEquals(new BigDecimal("51"),
                     AccountingSchedules.calculateSchedules(p::getProperty).get("NetIncome"));
        p.setProperty("Split3Function_1", "Unknown");
        assertThrows(IllegalArgumentException.class,
                     () -> AccountingSchedules.calculateSchedules(p::getProperty));
    }

    /** Exercises special bank mappings and the year-end asset schedules. */
    @Test void verifyBankExceptionsAndYearEndAssets()
    {
        p.setProperty("ReportingQuarter", "4");
        p.setProperty("Bank4InterestFlag", "Yes");
        p.setProperty("Bank4DecemberAdjusted", "70");
        p.setProperty("UndepositedReportedBalance", "10");
        p.setProperty("UndepositedInterestFlag", "Yes");
        p.setProperty("AssetActivityDepreciation_509", "42");
        p.setProperty("AssetFiveYearSold_1", "5");
        var result = AccountingSchedules.calculateSchedules(p::getProperty);
        assertEquals(new BigDecimal("80"), result.get("ClosingBankInterest"));
        assertEquals(new BigDecimal("42"), result.get("ActivityExpenseDepreciation"));
        assertEquals(new BigDecimal("5"), result.get("OtherSaleCosts"));
    }
}
