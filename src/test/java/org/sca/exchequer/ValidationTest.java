package org.sca.exchequer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the same validation entry point used by the command line. */
class ValidationTest
{
    private final Properties values = new Properties();

    /**
     * Loads a complete first-quarter return with no review findings.
     * @throws IOException if the example is unavailable
     */
    @BeforeEach void load() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/validation.txt")))
        {
            values.load(reader);
        }
    }

    /**
     * Checks the process status, expected diagnostics and preservation of input.
     * @param expected required exit status
     * @param fragments output fragments expected in this run
     */
    private void verify(int expected, String... fragments)
    {
        var original = new Properties();
        original.putAll(values);
        var output = new ByteArrayOutputStream();
        int status = Main.validate(values, new PrintStream(output));
        assertEquals(expected, status, output::toString);
        for (String fragment : fragments)
            assertTrue(output.toString().contains(fragment), fragment + " missing from " + output);
        assertEquals(original, values);
    }

    /** A clean return completes all calculation passes. */
    @Test void clean()
    {
        verify(0, "No findings");
    }

    /** A bank discrepancy is visible even when the statement completes. */
    @Test void review()
    {
        values.setProperty("Bank1MarchStatement", "65.01");
        verify(1, "REVIEW", "Bank1MarchDifference", "ReconciliationDifference");
    }

    /** Multiple independent input failures survive a blocked cash calculation. */
    @Test void independentFindings()
    {
        values.setProperty("LedgerClearingDate_1", "invalid");
        values.setProperty("LedgerIssueDate_2", "2025-02-01");
        values.setProperty("Split1Expense_3", "Rent");
        values.setProperty("Split1Item_4", "1.5");
        values.setProperty("SupplyCount_1", "bad");
        values.setProperty("SupplyValue_1", "10");
        verify(2, "LedgerClearingDate_1", "LedgerIssueDate_2", "Split1Amount_3",
                "Split1Function_3", "Split1Item_4", "SupplyCount_1", "Calculation incomplete");
    }

    /** A gap and an incompatible class on later splits both require correction. */
    @Test void splitReferences()
    {
        values.setProperty("Split4Expense_1", "Supplies");
        values.setProperty("Split4Amount_1", "4");
        values.setProperty("ItemClass_1", "Regalia");
        values.remove("Split1Quantity_4");
        verify(2, "Split4Amount_1", "Split4Function_1", "ItemClass_1", "Split1Quantity_4");
    }

    /** Opening items cannot be both reversed and cleared. */
    @Test void openingChronology()
    {
        values.setProperty("CarryReversalDate_1", "2026-02-01");
        values.setProperty("CarryReceivedDate_1", "2026-01-20");
        verify(2, "CarryReversalDate_1", "CarryReceivedDate_1", "CarryClearingDate_1");
    }

    /** A repeated budget name is permitted once on each side. */
    @Test void budgetScope()
    {
        values.setProperty("BudgetEventName_1", "Fair");
        values.setProperty("BudgetOfficerName_1", "FAIR");
        verify(0);
        values.setProperty("BudgetGeneralName_1", "fair");
        verify(2, "BudgetGeneralName_1", "BudgetEventName_1");
    }

    /** Conflicting references and invalid names do not hide a mixed transfer. */
    @Test void transferAndNames()
    {
        values.setProperty("AccountName_2", "checking");
        values.setProperty("Split1Expense_1", "InternalOut");
        values.setProperty("LedgerBankTiming_1", "Later");
        values.setProperty("LedgerAccount_2", "Missing");
        verify(2, "AccountName_2", "LedgerAccount_2", "LedgerBankTiming_1", "ExpenseLabelTransferOut");
    }

    /** Unmapped input and invalid periods produce actionable failures. */
    @Test void inputErrors()
    {
        values.setProperty("UnusedField", "abc");
        verify(2, "UnusedField");
        values.remove("UnusedField");
        values.setProperty("ReportingQuarter", "4.5");
        verify(2, "ReportingQuarter");
    }

    /** When funds are declared, ordinary transactions also need a valid fund. */
    @Test void declaredFunds()
    {
        values.setProperty("FundName_1", "General");
        values.setProperty("FundOpening_1", "90");
        values.setProperty("FundClosing_1", "63");
        values.setProperty("LedgerFund_1", "Unknown");
        verify(2, "LedgerFund_1", "LedgerFund_2");
        for (int i = 1; i <= 4; i++)
            values.setProperty("LedgerFund_" + i, "general");
        verify(0);
    }

    /** Malformed dates on zero-net transactions still produce named findings. */
    @Test void offsettingSplits()
    {
        values.setProperty("Split2Amount_3", "8");
        values.setProperty("Split2Expense_3", "Rent");
        values.setProperty("Split2Function_3", "Admin");
        values.setProperty("LedgerIssueDate_3", "2026-02-31");
        verify(2, "LedgerIssueDate_3");
    }
}
