package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies settlement links independently of the closing balance calculation. */
class OpenItemSchedulesTest
{
    private final Properties input = new Properties();

    /**
     * Reads all six schedules through the symbolic name resolver.
     * @throws IOException if the synthetic return is unavailable
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/open-items.txt")))
        {
            input.load(reader);
        }
        ExchequerCli.normalizeInputs(input);
    }

    /**
     * Calculates a fresh view after changing the fixture.
     * @return schedule detail and unapplied settlement warnings
     */
    private AccountingRegisters.RegisterOutput buildReport()
    {
        return AssetReport.buildOpenItemSchedules(input::getProperty);
    }

    /** A single receipt of 25 settles 20 and then 5 of the next 15. */
    @Test void verifySharedReceipt()
    {
        var result = buildReport();
        assertTrue(result.warnings().isEmpty(), result.warnings().toString());
        var amounts = result.amounts();
        assertEquals(BigDecimal.ZERO, amounts.get("ReceivableRemaining_1"));
        assertEquals(BigDecimal.TEN, amounts.get("ReceivableRemaining_2"));
        assertEquals(BigDecimal.TEN, amounts.get("ReceivableOpenTotal"));
        for (String prefix :
             List.of("Receivable", "Prepaid", "OtherAsset", "Deferred", "Payable", "OtherLiability"))
            assertEquals(0, amounts.get(prefix + "OpenDifference").signum(), prefix);
    }

    /** Current items use their own explicit links and only consume matching budget amounts. */
    @Test void verifyCurrentPayment()
    {
        input.setProperty("LedgerSettlement_3", "8");
        input.setProperty("LedgerIssueDate_8", "2026-09-30");
        input.setProperty("LedgerBankTiming_8", "Now");
        input.setProperty("LedgerRecognitionTiming_8", "Previous");
        input.setProperty("Split1Expense_8", "Rent");
        input.setProperty("Split1Amount_8", "6");
        input.setProperty("LedgerBudgetItem_3", "Fair");
        input.setProperty("LedgerBudgetItem_8", "FAIR");
        assertEquals(new BigDecimal("14"), buildReport().amounts().get("PayableOpenTotal"));
        input.setProperty("LedgerBudgetItem_8", "Other");
        assertEquals(new BigDecimal("6"), buildReport().amounts().get("PayableOpenDifference"));
        assertTrue(buildReport().warnings().stream().anyMatch(
                warning -> warning.contains("LedgerBudgetItem_8")));
    }

    /** A settlement after the cutoff leaves both prior balances untouched. */
    @Test void verifyLaterReceipt()
    {
        input.setProperty("LedgerIssueDate_7", "2026-10-01");
        var result = buildReport();
        assertTrue(result.warnings().isEmpty());
        assertEquals(new BigDecimal("35"), result.amounts().get("ReceivableOpenTotal"));
    }

    /** An excess settlement is never turned into a negative item or silently discarded. */
    @Test void verifyOverpayment()
    {
        input.setProperty("Split1Amount_7", "35.01");
        var result = buildReport();
        assertEquals(0, result.amounts().get("ReceivableOpenTotal").signum());
        assertEquals(new BigDecimal("0.01"), result.amounts().get("ReceivableOpenDifference"));
        assertTrue(result.warnings().contains("ReceivableActivity_7 unapplied settlement 0.01"));
    }

    /** Without an explicit link, a reduction remains a discrepancy even when the amount matches. */
    @Test void verifyMissingLink()
    {
        input.remove("DeferredSettlement_1");
        assertEquals(BigDecimal.TEN, buildReport().amounts().get("DeferredOpenDifference"));
    }

    /** Invalid links are reported with the field that owns them. */
    @Test void verifyInvalidReference()
    {
        input.setProperty("OtherAssetSettlement_1", "1.5");
        assertTrue(assertThrows(IllegalArgumentException.class, this::buildReport)
                .getMessage().contains("OtherAssetSettlement_1"));
    }
}
