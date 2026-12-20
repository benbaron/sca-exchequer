package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks independent filters, payment groups and cutoff behavior. */
class RegistersTest
{
    private final Properties input = new Properties();
    private Registers registers;

    /**
     * Loads the small ledger without any calculated amounts.
     * @throws IOException if the example is unavailable
     */
    @BeforeEach void load() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/registers.txt")))
        {
            input.load(reader);
        }
        Main.normalize(input);
        registers = new Registers(new Schedules(input::getProperty));
    }

    /** All four quarters are visible until a period is selected. */
    @Test void timingAndPeriods()
    {
        var all = registers.transactions();
        assertEquals(new BigDecimal("-25"), all.amounts().get("TransactionTotal"));
        assertEquals(new BigDecimal("-37"), all.amounts().get("TransactionBankTotal"));
        assertEquals(new BigDecimal("-15"), all.amounts().get("TransactionBudgetTotal"));
        input.setProperty("FilterPeriod", "YTD");
        assertEquals(new BigDecimal("-23"), registers.transactions().amounts().get("TransactionTotal"));
        input.setProperty("FilterPeriod", "Q2");
        assertEquals(new BigDecimal("-2"), registers.transactions().amounts().get("TransactionTotal"));
        input.setProperty("FilterPeriod", "Q5");
        assertThrows(IllegalArgumentException.class, registers::transactions);
    }

    /** A function selection applies only to expense splits. */
    @Test void splitFilters()
    {
        input.setProperty("FilterFunction", "admin");
        input.setProperty("FilterBudget", "fair");
        var result = registers.transactions();
        assertEquals(3, result.lines().size());
        assertTrue(result.lines().get(1).contains("Split2Amount_1"));
        input.remove("FilterBudget");
        assertEquals(new BigDecimal("7"), registers.transactions().amounts().get("TransactionTotal"));
    }

    /** A future deposit creates a prepayment and a future bank receipt creates a receivable. */
    @Test void balanceTypes()
    {
        input.setProperty("FilterBalanceType", "Prepaid");
        assertTrue(registers.transactions().lines().get(1).contains("\t10\tPrepaid"));
        input.setProperty("FilterBalanceType", "Receivable");
        assertTrue(registers.transactions().lines().get(1).contains("\t12\tReceivable"));
    }

    /** Repeated references produce a single payment with distinct notes and all sources. */
    @Test void combinedPayment()
    {
        var result = registers.payments(true);
        assertEquals(3, result.lines().size());
        assertEquals(new BigDecimal("-8"), result.amounts().get("PaymentAmount_1"));
        assertEquals(new BigDecimal("-35"), result.amounts().get("PaymentAmount_2"));
        assertTrue(result.lines().get(2).contains("Rent, Deposit"));
        assertTrue(result.warnings().isEmpty());
        input.setProperty("LedgerPayee_2", "Other");
        assertTrue(registers.payments(true).warnings().contains("Conflicting LedgerPayee_1 and LedgerPayee_2"));
    }

    /** Settlement on the cutoff removes a group only from the outstanding view. */
    @Test void cutoff()
    {
        input.setProperty("LedgerClearingDate_1", "2026-03-31");
        input.setProperty("LedgerClearingDate_2", "2026-03-31");
        assertEquals(2, registers.payments(true).lines().size());
        assertTrue(registers.payments(false).lines().get(2).endsWith("Cleared"));
        input.setProperty("CarryReversalDate_1", "2026-03-30");
        assertEquals(1, registers.payments(true).lines().size());
    }

    /** Bad debt and noncurrent payments stay out of the payment register. */
    @Test void exclusions()
    {
        input.setProperty("Split2Expense_1", "Writeoff");
        input.setProperty("LedgerBankTiming_2", "Later");
        assertEquals(2, registers.payments(false).lines().size());
    }
}
