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
class AccountingRegistersTest
{
    private final Properties input = new Properties();
    private AccountingRegisters registers;

    /**
     * Loads the small ledger without any calculated amounts.
     * @throws IOException if the example is unavailable
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/registers.txt")))
        {
            input.load(reader);
        }
        ExchequerCli.normalizeInputs(input);
        registers = new AccountingRegisters(new AccountingSchedules(input::getProperty));
    }

    /** All four quarters are visible until a period is selected. */
    @Test void verifyTimingAndPeriods()
    {
        var allTransactions = registers.buildTransactionRegister();
        assertEquals(new BigDecimal("-25"), allTransactions.amounts().get("TransactionTotal"));
        assertEquals(new BigDecimal("-37"), allTransactions.amounts().get("TransactionBankTotal"));
        assertEquals(new BigDecimal("-15"), allTransactions.amounts().get("TransactionBudgetTotal"));
        input.setProperty("FilterPeriod", "YTD");
        assertEquals(new BigDecimal("-23"),
                     registers.buildTransactionRegister().amounts().get("TransactionTotal"));
        input.setProperty("FilterPeriod", "Q2");
        assertEquals(new BigDecimal("-2"),
                     registers.buildTransactionRegister().amounts().get("TransactionTotal"));
        input.setProperty("FilterPeriod", "Q5");
        assertThrows(IllegalArgumentException.class, registers::buildTransactionRegister);
    }

    /** A function selection applies only to expense splits. */
    @Test void verifySplitFilters()
    {
        input.setProperty("FilterFunction", "admin");
        input.setProperty("FilterBudget", "fair");
        var result = registers.buildTransactionRegister();
        assertEquals(3, result.lines().size());
        assertTrue(result.lines().get(1).contains("Split2Amount_1"));
        input.remove("FilterBudget");
        assertEquals(new BigDecimal("7"),
                     registers.buildTransactionRegister().amounts().get("TransactionTotal"));
    }

    /** A future deposit creates a prepayment and a future bank receipt creates a receivable. */
    @Test void verifyBalanceTypes()
    {
        input.setProperty("FilterBalanceType", "Prepaid");
        assertTrue(registers.buildTransactionRegister().lines().get(1).contains("\t10\tPrepaid"));
        input.setProperty("FilterBalanceType", "Receivable");
        assertTrue(registers.buildTransactionRegister().lines().get(1).contains("\t12\tReceivable"));
    }

    /** Repeated references produce a single payment with distinct notes and all sources. */
    @Test void verifyCombinedPayment()
    {
        var result = registers.buildPaymentRegister(true);
        assertEquals(3, result.lines().size());
        assertEquals(new BigDecimal("-8"), result.amounts().get("PaymentAmount_1"));
        assertEquals(new BigDecimal("-35"), result.amounts().get("PaymentAmount_2"));
        assertTrue(result.lines().get(2).contains("Rent, Deposit"));
        assertTrue(result.warnings().isEmpty());
        input.setProperty("LedgerPayee_2", "Other");
        assertTrue(registers.buildPaymentRegister(true).warnings().contains(
                "Conflicting LedgerPayee_1 and LedgerPayee_2"));
    }

    /** Settlement on the cutoff removes a group only from the outstanding view. */
    @Test void verifyCutoff()
    {
        input.setProperty("LedgerClearingDate_1", "2026-03-31");
        input.setProperty("LedgerClearingDate_2", "2026-03-31");
        assertEquals(2, registers.buildPaymentRegister(true).lines().size());
        assertTrue(registers.buildPaymentRegister(false).lines().get(2).endsWith("Cleared"));
        input.setProperty("CarryReversalDate_1", "2026-03-30");
        assertEquals(1, registers.buildPaymentRegister(true).lines().size());
    }

    /** Bad debt and noncurrent payments stay out of the payment register. */
    @Test void verifyExclusions()
    {
        input.setProperty("Split2Expense_1", "Writeoff");
        input.setProperty("LedgerBankTiming_2", "Later");
        assertEquals(2, registers.buildPaymentRegister(false).lines().size());
    }
}
