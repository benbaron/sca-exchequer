package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises input mapping and period selection. */
class SchedulesTest
{
    private final Properties p = new Properties();

    /**
     * Loads a clean schedule fixture to isolate changes between tests.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void load() throws Exception
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/schedules.txt")))
        {
            p.load(reader);
        }
    }

    /** Checks how reporting cutoffs and reversal dates affect recognized activity. */
    @Test void cutoffAndReversal()
    {
        var result = Schedules.calculate(p::getProperty);
        assertEquals(new BigDecimal("35"), result.get("IncomeStmt!H45"));
        assertEquals(0, result.get("BalanceStmt!J37").signum());
        p.setProperty("Ledger!D9", "2026-10-01");
        p.setProperty("Ledger!Q10", "2026-09-30");
        assertEquals(0, Schedules.calculate(p::getProperty).get("IncomeStmt!H45").signum());
        p.setProperty("Ledger!Q10", "2026-10-01");
        assertEquals(new BigDecimal("-15"), Schedules.calculate(p::getProperty).get("IncomeStmt!H45"));
    }

    /**
     * Checks split routing by category, function and timing and rejects incomplete
     * classifications.
     */
    @Test void splitClassificationAndTiming()
    {
        p.setProperty("Ledger!BH9", "3");
        p.setProperty("Ledger!BI9", "REGISTRATION");
        p.setProperty("Ledger!CH9", "2");
        p.setProperty("Ledger!CJ9", "Rent");
        p.setProperty("Ledger!CK9", "Activity");
        p.setProperty("Ledger!M10", "Future");
        assertEquals(new BigDecimal("51"), Schedules.calculate(p::getProperty).get("IncomeStmt!H45"));
        p.setProperty("Ledger!CK9", "Unknown");
        assertThrows(IllegalArgumentException.class, () -> Schedules.calculate(p::getProperty));
    }

    /** Exercises special bank mappings and the year-end asset schedules. */
    @Test void bankExceptionsAndYearEndAssets()
    {
        p.setProperty("Summary!H7", "4");
        p.setProperty("Accounts!B59", "Yes");
        p.setProperty("Accounts!Q56", "70");
        p.setProperty("Accounts!X145", "10");
        p.setProperty("Accounts!B149", "Yes");
        p.setProperty("Assets&Inventory!AY519", "42");
        p.setProperty("Assets&Inventory!CR11", "5");
        var result = Schedules.calculate(p::getProperty);
        assertEquals(new BigDecimal("80"), result.get("BalanceStmt!Q11"));
        assertEquals(new BigDecimal("42"), result.get("IncomeStmt!F27"));
        assertEquals(new BigDecimal("5"), result.get("IncomeStmt!Q9"));
    }
}
