package org.sca.exchequer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.sca.exchequer.WorkbookNames.*;

/** Verifies the translation between accounting names and the reference workbook. */
class WorkbookNamesTest
{
    /** Checks both directions for every field, including the members of each range. */
    @Test void verifyNameRoundTrip()
    {
        for (var binding : getBindings().entrySet())
        {
            assertEquals(binding.getKey(), resolveName(binding.getValue()));
            assertEquals(binding.getValue(), resolveCell(binding.getKey().toLowerCase(Locale.ROOT)));
        }
        for (String group : getRanges())
        {
            assertFalse(getBindings().containsKey(group));
            var members = resolveRange(group);
            assertEquals(getFields(group), members.stream().map(WorkbookNames::resolveName).toList());
            assertFalse(members.isEmpty());
            assertEquals(members.size(), new HashSet<>(members).size(), group);
            for (String member : members)
                assertEquals(member, resolveCell(resolveName(member)));
        }
    }

    /** Checks one-based names at both ends of the ledger and the asset subtotal boundary. */
    @Test void verifyBoundaries()
    {
        assertEquals("ClosingCash", getFields("ClosingAssets").getFirst());
        assertEquals("ClosingOtherAssets", getFields("ClosingAssets").getLast());
        assertEquals("Ledger!D9", resolveCell("LedgerIssueDate_1"));
        assertEquals("Ledger!D608", resolveCell("LedgerIssueDate_600"));
        assertThrows(IllegalArgumentException.class, () -> resolveCell("LedgerIssueDate_601"));
        assertEquals("BalanceStmt!I15", resolveRange("ClosingAssets").getFirst());
        assertEquals("BalanceStmt!I23", resolveRange("ClosingAssets").getLast());
        assertEquals("BalanceStmt!J37", resolveCell("ReconciliationDifference"));
        assertThrows(UnsupportedOperationException.class, () -> resolveRange("ClosingAssets").clear());
    }

    /** A conflicting alias must never silently replace an amount in a mixed file. */
    @Test void verifyDuplicateAliases()
    {
        var inputs = new Properties();
        inputs.setProperty("ReportingYear", "2026");
        inputs.setProperty("Summary!H6", "2025");
        assertThrows(IllegalArgumentException.class, () -> ExchequerCli.normalizeInputs(inputs));
        assertThrows(IllegalArgumentException.class, () -> resolveCell("ReportingYaer"));
    }

    /**
     * Checks the named example against its original input and verifies every output has a name.
     * @throws IOException if either example cannot be read
     */
    @Test void verifyNamedCashReport() throws IOException
    {
        var named = new Properties();
        var legacy = new Properties();
        try (var input = Files.newBufferedReader(Path.of("examples/cash-named.txt"));
             var original = Files.newBufferedReader(Path.of("examples/cash.txt")))
        {
            named.load(input);
            legacy.load(original);
        }
        assertTrue(ExchequerCli.usesSymbolicNames(named));
        assertFalse(ExchequerCli.usesSymbolicNames(legacy));
        ExchequerCli.normalizeInputs(named);
        ExchequerCli.normalizeInputs(legacy);
        assertEquals(legacy, named);
        assertEquals("2026", named.getProperty("ReportingYear"));
        var report = BankReport.buildReport(named::getProperty);
        for (String field : report.cells().keySet())
            assertEquals(field, resolveName(resolveCell(field)));
        assertEquals(63, report.cells().get("ClosingCash").intValueExact());
    }
}
