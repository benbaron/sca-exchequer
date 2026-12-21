package org.sca.exchequer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies source selection and sign conventions on the eight support forms. */
class CategorySchedulesTest
{
    private final Properties input = new Properties();

    /**
     * Loads synthetic opening balances and four-way ledger splits.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/categories.txt")))
        {
            input.load(reader);
        }
        ExchequerCli.normalizeInputs(input);
    }

    /**
     * Replays the modified inputs without reusing previous totals.
     * @return support rows, totals and review warnings
     */
    private AccountingRegisters.RegisterOutput buildReport()
    {
        return new AccountingSchedules(input::getProperty).buildCategorySchedules();
    }

    /** Traces repeated splits and keeps opening reversals ahead of ledger rows. */
    @Test void verifyDetailAndSigns()
    {
        var result = buildReport();
        var values = result.amounts();
        assertTrue(result.warnings().isEmpty());
        assertTrue(result.lines().get(1).contains("Split1Amount_1, Split4Amount_1"));
        assertEquals(30, values.get("SupportDonationsReceivedTotal").intValueExact());
        assertFalse(values.containsKey("SupportDonationsReceived_2"));
        assertEquals(30, values.get("SupportOtherIncome_1").intValueExact());
        assertEquals(-8, values.get("SupportOtherIncome_2").intValueExact());
        assertEquals(22, values.get("SupportOtherIncomeTotal").intValueExact());
        assertEquals(60, values.get("SupportAdvertisingTotal").intValueExact());
        assertEquals(18, values.get("SupportBadDebtTotal").intValueExact());
        assertEquals(75, values.get("SupportHonorariaTotal").intValueExact());
        assertEquals(80, values.get("SupportInsuranceTotal").intValueExact());
        assertEquals(15, values.get("SupportOtherExpensesTotal").intValueExact());
        assertEquals(42, values.get("SupportDonationsPaidTotal").intValueExact());
    }

    /** Clearing alone never contributes a reversal. A later reversal waits for its quarter. */
    @Test void verifyClearingAndCutoff()
    {
        input.remove("CarryReversalDate_2");
        input.setProperty("CarryReversalDate_1", "2026-10-01");
        var values = buildReport().amounts();
        assertEquals(6, values.get("SupportBadDebtTotal").intValueExact());
        assertEquals(-8, values.get("SupportOtherIncomeTotal").intValueExact());
    }

    /** A qualifying first receipt must not disappear when the template advances its selector. */
    @Test void verifyFirstReceipt()
    {
        input.setProperty("CarryAmount_1", "9");
        var result = buildReport();
        assertEquals(27, result.amounts().get("SupportBadDebtTotal").intValueExact());
        assertTrue(result.warnings().get(0).contains("CarryAmount_1"));
    }

    /** Checks the excluded account and remittances within the same entity. */
    @Test void verifyExclusions()
    {
        input.setProperty("CarryAccount_2", "Excluded");
        input.setProperty("MerchantSameEntity", "1");
        var values = buildReport().amounts();
        assertEquals(6, values.get("SupportBadDebtTotal").intValueExact());
        assertEquals(40, values.get("SupportDonationsPaidTotal").intValueExact());
    }

    /** Active recognition controls these forms independently of issue quarter. */
    @Test void verifyRecognition()
    {
        input.setProperty("LedgerIssueDate_1", "2026-12-01");
        input.setProperty("LedgerRecognitionTiming_2", "Future");
        input.setProperty("LedgerReversalDate_3", "2026-09-30");
        var values = buildReport().amounts();
        assertEquals(30, values.get("SupportDonationsReceivedTotal").intValueExact());
        assertEquals(0, values.get("SupportAdvertisingTotal").signum());
        assertEquals(0, values.get("SupportDonationsPaidTotal").signum());
        assertEquals(12, values.get("SupportBadDebtTotal").intValueExact());
    }
}
