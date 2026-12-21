package org.sca.exchequer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies transfer selection independently of the statement recognition period. */
class TransferSchedulesTest
{
    private final Properties input = new Properties();

    /**
     * Loads a branch payment and an equal internal allocation plus external receipts.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/transfers.txt")))
        {
            input.load(reader);
        }
        ExchequerCli.normalizeInputs(input);
    }

    /**
     * Calculates fresh forms from the current fixture.
     * @return printed forms and their numeric bindings
     */
    private AccountingRegisters.RegisterOutput buildReport()
    {
        return new AccountingSchedules(input::getProperty).buildTransferSchedules();
    }

    /** Keeps both legs of the fund movement out and uses the full signed instrument. */
    @Test void verifyBranchInstruments()
    {
        var result = buildReport();
        assertEquals(90, result.amounts().get("TransferKingdomInTotal").intValueExact());
        assertEquals(45, result.amounts().get("TransferKingdomOutTotal").intValueExact());
        assertTrue(result.lines().get(1).contains("Split1Amount_1, Split2Amount_1"));
        assertTrue(result.lines().get(1).contains("101\t2026-01-30"));
        assertTrue(result.lines().get(3).contains("2026-03-10\tPrior"));
        assertTrue(result.lines().stream().noneMatch(
                line -> line.contains("Amount_7") || line.contains("Amount_8")));
    }

    /** External receipts share row positions across two mutually exclusive columns. */
    @Test void verifyMerchantReceipt()
    {
        var result = buildReport();
        assertEquals(60, result.amounts().get("TransferExternalInTotal").intValueExact());
        assertEquals(25, result.amounts().get("TransferExternalEventIn_2").intValueExact());
        assertFalse(result.amounts().containsKey("TransferExternalIn_2"));
        assertFalse(result.amounts().containsKey("TransferExternalEventIn_1"));
        assertTrue(result.warnings().get(0).contains("LedgerCardMerchant_4"));
        input.remove("LedgerCardMerchant_4");
        assertEquals(85, buildReport().amounts().get("TransferExternalInTotal").intValueExact());
    }

    /** Only the remittance split joins the prior corporate payment on this form. */
    @Test void verifyMerchantExpense()
    {
        var result = buildReport();
        assertEquals(77, result.amounts().get("TransferExternalOutTotal").intValueExact());
        assertTrue(result.lines().stream().anyMatch(line -> line.contains("Split4Amount_6\tExample Branch")
                && line.contains("Example Corporation - NMR Through Example Card")));
        input.setProperty("MerchantSameEntity", "0");
        assertEquals(70, buildReport().amounts().get("TransferExternalOutTotal").intValueExact());
    }

    /** Reversals suppress ordinary payments while the separate merchant selector requires review. */
    @Test void verifyReversal()
    {
        input.setProperty("LedgerReversalDate_2", "2026-05-01");
        input.setProperty("LedgerReversalDate_6", "2026-09-30");
        var result = buildReport();
        assertEquals(0, result.amounts().get("TransferKingdomOutTotal").signum());
        assertEquals(77, result.amounts().get("TransferExternalOutTotal").intValueExact());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("Split4Amount_6")));
    }

    /** A noncorporate outgoing transfer retains its own counterparty and issue date. */
    @Test void verifyOtherBranch()
    {
        input.setProperty("Split1Expense_5", "Outside payment");
        input.setProperty("LedgerPayee_5", "Example neighbors");
        input.setProperty("LedgerReference_5", "219");
        assertTrue(buildReport().lines().stream().anyMatch(
                line -> line.contains("Example neighbors\t219\t2026-05-01")));
    }
}
