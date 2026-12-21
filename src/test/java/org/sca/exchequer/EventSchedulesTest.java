package org.sca.exchequer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks channel ordering, timing and the single cumulative event amount. */
class EventSchedulesTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads the public example with two payment channels and a refund-only event.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/events.txt")))
        {
            inputs.load(reader);
        }
        ExchequerCli.normalizeInputs(inputs);
    }

    /**
     * Replays the current ledger through the support schedule.
     * @return numeric controls and printable detail
     */
    private AccountingRegisters.RegisterOutput buildReport()
    {
        return new AccountingSchedules(inputs::getProperty).buildEventSchedules();
    }

    /** Retains refund-only activity and traces the signed components to their inputs. */
    @Test void verifyChannels()
    {
        var result = buildReport();
        var amounts = result.amounts();
        assertEquals(80, amounts.get("EventProceeds_1").intValueExact());
        assertEquals(97, amounts.get("EventProceeds_2").intValueExact());
        assertEquals(-20, amounts.get("EventProceeds_3").intValueExact());
        assertEquals(157, amounts.get("EventFinalProceeds_3").intValueExact());
        assertEquals(157, amounts.get("EventProceedsTotal").intValueExact());
        assertFalse(amounts.containsKey("EventFinalProceeds_2"));
        assertEquals(55, amounts.get("FundraiserAmountTotal").intValueExact());
        assertTrue(result.lines().get(1).contains("Split1Amount_4, Split4Amount_4"));
        assertTrue(result.lines().get(4).contains("Split1Amount_2, Split2Amount_2"));
        assertTrue(result.lines().stream().allMatch(line -> line.split("\t", -1).length == 10));
    }

    /** Preserves distinct reversal rules for events and fundraising. */
    @Test void verifyReversals()
    {
        inputs.setProperty("LedgerReversalDate_4", "2026-09-15");
        inputs.setProperty("LedgerReversalDate_2", "2026-03-15");
        var amounts = buildReport().amounts();
        assertEquals(0, amounts.get("FundraiserAmountTotal").signum());
        assertEquals(157, amounts.get("EventFinalProceedsTotal").intValueExact());
    }

    /** An empty event section has zero controls and no synthetic final detail. */
    @Test void verifyEmptySchedule()
    {
        inputs.remove("BudgetEventName_2");
        inputs.remove("BudgetEventName_5");
        var amounts = buildReport().amounts();
        assertFalse(amounts.containsKey("EventFinalProceeds_1"));
        assertEquals(0, amounts.get("EventFinalProceedsTotal").signum());
    }

    /** An unconfigured card channel cannot silently become a direct receipt. */
    @Test void verifyUnknownMerchant()
    {
        inputs.setProperty("LedgerCardMerchant_2", "Missing");
        var result = buildReport();
        assertTrue(result.warnings().contains("Unknown LedgerCardMerchant_2"));
        assertEquals(60, result.amounts().get("EventProceedsTotal").intValueExact());
    }

    /** Equal gross and fees still warrant a detail row even when net is zero. */
    @Test void verifyOffset()
    {
        inputs.setProperty("Split2Amount_2", "100");
        var values = buildReport().amounts();
        assertEquals(0, values.get("EventProceeds_2").signum());
        assertEquals(60, values.get("EventFinalProceeds_3").intValueExact());
    }
}
