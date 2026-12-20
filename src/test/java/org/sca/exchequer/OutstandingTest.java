package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises register selection and signed category totals. */
class OutstandingTest
{
    final Properties p = new Properties();

    /**
     * Loads fresh reconciliation inputs for each register scenario.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void setup() throws Exception
    {
        try (var input = Files.newBufferedReader(Path.of("examples/reconcile.txt")))
        {
            p.load(input);
        }
    }
    /**
     * Rebuilds the register and statements from the current properties.
     *
     * @return recalculated register, schedules and statement amounts
     */
    Map<String, BigDecimal> runReport()
    {
        return Schedules.reconcile(p::getProperty);
    }

    /** Checks cutoff selection and the diagnostic for a malformed statement date. */
    @Test void cutoffAndInvalidDate()
    {
        var result = runReport();
        assertEquals(new BigDecimal("-15"), result.get("Outstanding!AJ53"));
        assertEquals(0, result.get("BalanceStmt!J37").signum());
        p.setProperty("Ledger!E10", "2026-09-30");
        assertEquals(0, runReport().get("Outstanding!AJ53").signum());
        p.setProperty("Ledger!E10", "2026-09-29");
        assertEquals(BigDecimal.ONE, runReport().get("Ledger!FU10"));
        p.setProperty("Ledger!E10", "not cashed");
        assertTrue(
                assertThrows(IllegalArgumentException.class, this::runReport).getMessage().contains("E10"));
    }

    /** Checks how opening reversals and new receipts affect signed outstanding totals. */
    @Test void openingReversalsAndCurrentDeposits()
    {
        p.setProperty("Outstanding!K14", "-8");
        p.setProperty("Outstanding!F14", "2026-01-02");
        p.setProperty("Outstanding!L14", "2026-10-01");
        p.setProperty("Outstanding!K15", "11");
        p.setProperty("Outstanding!L15", "2026-09-30");
        p.setProperty("Ledger!E9", "");
        var result = runReport();
        assertEquals(new BigDecimal("-23"), result.get("Outstanding!AJ53"));
        assertEquals(new BigDecimal("11"), result.get("Outstanding!AH60"));
        assertEquals(new BigDecimal("50"), result.get("BalanceStmt!I10"));
        p.setProperty("Ledger!F9", "ABC");
        p.setProperty("Outstanding!L14", "2026-09-30");
        result = runReport();
        assertEquals(new BigDecimal("-8"), result.get("Outstanding!AH57"));
        assertEquals(new BigDecimal("50"), result.get("BalanceStmt!I9"));
        assertEquals(0, result.get("BalanceStmt!I10").signum());
    }

    /** Checks which movements qualify for the outstanding register. */
    @Test void eligibility()
    {
        p.setProperty("Ledger!K10", "Future");
        assertEquals(0, runReport().get("Outstanding!AI53").signum());
        p.setProperty("Ledger!K10", "Now");
        p.setProperty("Ledger!DJ10", "BadDebt");
        assertEquals(0, runReport().get("Outstanding!AI53").signum());
        p.setProperty("Ledger!E9", "");
        p.setProperty("Ledger!AI9", "InternalIn");
        assertFalse(runReport().containsKey("Outstanding!P41"));
    }
}
