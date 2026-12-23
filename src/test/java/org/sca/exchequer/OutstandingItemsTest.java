package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises register selection and signed category totals. */
class OutstandingItemsTest
{
    final Properties inputs = new Properties();

    /**
     * Loads fresh reconciliation inputs for each register scenario.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void loadFixture() throws Exception
    {
        try (var input = Files.newBufferedReader(Path.of("examples/reconcile.txt")))
        {
            inputs.load(input);
            ExchequerCli.normalizeInputs(inputs);
        }
    }
    /**
     * Rebuilds the register and statements from the current properties.
     *
     * @return recalculated register, schedules and statement amounts
     */
    Map<String, BigDecimal> runReport()
    {
        return AccountingSchedules.reconcileStatements(inputs::getProperty);
    }

    /** Checks cutoff selection and the diagnostic for a malformed statement date. */
    @Test void verifyCutoffAndInvalidDate()
    {
        var result = runReport();
        assertEquals(new BigDecimal("-15"), result.get("RegisterClosingOutstandingPayments"));
        assertEquals(0, result.get("ReconciliationDifference").signum());
        inputs.setProperty("LedgerClearingDate_2", "2026-09-30");
        assertEquals(0, runReport().get("RegisterClosingOutstandingPayments").signum());
        inputs.setProperty("LedgerClearingDate_2", "2026-09-29");
        assertEquals(BigDecimal.ONE, runReport().get("LedgerEarlyClearance_2"));
        inputs.setProperty("LedgerClearingDate_2", "not cashed");
        assertTrue(assertThrows(IllegalArgumentException.class, this::runReport)
                           .getMessage()
                           .contains("LedgerClearingDate_2"));
    }

    /** Checks how opening reversals and new receipts affect signed outstanding totals. */
    @Test void verifyOpeningReversalsAndCurrentDeposits()
    {
        inputs.setProperty("CarryAmount_1", "-8");
        inputs.setProperty("CarryClearingDate_1", "2026-01-02");
        inputs.setProperty("CarryReversalDate_1", "2026-10-01");
        inputs.setProperty("CarryAmount_2", "11");
        inputs.setProperty("CarryReversalDate_2", "2026-09-30");
        inputs.setProperty("LedgerClearingDate_1", "");
        var result = runReport();
        assertEquals(new BigDecimal("-23"), result.get("RegisterClosingOutstandingPayments"));
        assertEquals(new BigDecimal("11"), result.get("ReversedReceipts"));
        assertEquals(new BigDecimal("50"), result.get("ClosingPendingCash"));
        inputs.setProperty("LedgerReference_1", "ABC");
        inputs.setProperty("CarryReversalDate_1", "2026-09-30");
        result = runReport();
        assertEquals(new BigDecimal("-8"), result.get("ReversedPayments"));
        assertEquals(new BigDecimal("50"), result.get("ClosingPendingChecks"));
        assertEquals(0, result.get("ClosingPendingCash").signum());
    }

    /** Checks which movements qualify for the outstanding register. */
    @Test void verifyEligibility()
    {
        inputs.setProperty("LedgerBankTiming_2", "Future");
        assertEquals(0, runReport().get("RegisterAddedOutstandingPayments").signum());
        inputs.setProperty("LedgerBankTiming_2", "Now");
        inputs.setProperty("Split4Expense_2", "BadDebt");
        assertEquals(0, runReport().get("RegisterAddedOutstandingPayments").signum());
        inputs.setProperty("LedgerClearingDate_1", "");
        inputs.setProperty("Split1Revenue_1", "InternalIn");
        assertFalse(runReport().containsKey("RegisterSourceRow_1"));
    }
}
