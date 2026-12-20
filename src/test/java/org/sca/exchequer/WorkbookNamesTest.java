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
    @Test void roundTrip()
    {
        for (var binding : bindings().entrySet())
        {
            assertEquals(binding.getKey(), name(binding.getValue()));
            assertEquals(binding.getValue(), cell(binding.getKey().toLowerCase(Locale.ROOT)));
        }
        for (String group : ranges())
        {
            assertFalse(bindings().containsKey(group));
            var members = range(group);
            assertEquals(fields(group), members.stream().map(WorkbookNames::name).toList());
            assertFalse(members.isEmpty());
            assertEquals(members.size(), new HashSet<>(members).size(), group);
            for (String member : members)
                assertEquals(member, cell(name(member)));
        }
    }

    /** Checks one-based names at both ends of the ledger and the asset subtotal boundary. */
    @Test void boundaries()
    {
        assertEquals("ClosingCash", fields("ClosingAssets").getFirst());
        assertEquals("ClosingOtherAssets", fields("ClosingAssets").getLast());
        assertEquals("Ledger!D9", cell("LedgerIssueDate_1"));
        assertEquals("Ledger!D608", cell("LedgerIssueDate_600"));
        assertThrows(IllegalArgumentException.class, () -> cell("LedgerIssueDate_601"));
        assertEquals("BalanceStmt!I15", range("ClosingAssets").getFirst());
        assertEquals("BalanceStmt!I23", range("ClosingAssets").getLast());
        assertEquals("BalanceStmt!J37", cell("ReconciliationDifference"));
        assertThrows(UnsupportedOperationException.class, () -> range("ClosingAssets").clear());
    }

    /** A conflicting alias must never silently replace an amount in a mixed file. */
    @Test void duplicateAliases()
    {
        var inputs = new Properties();
        inputs.setProperty("ReportingYear", "2026");
        inputs.setProperty("Summary!H6", "2025");
        assertThrows(IllegalArgumentException.class, () -> Main.normalize(inputs));
        assertThrows(IllegalArgumentException.class, () -> cell("ReportingYaer"));
    }

    /**
     * Checks the named example against its original input and verifies every output has a name.
     * @throws IOException if either example cannot be read
     */
    @Test void namedCashReport() throws IOException
    {
        var named = new Properties();
        var legacy = new Properties();
        try (var input = Files.newBufferedReader(Path.of("examples/cash-named.txt"));
             var original = Files.newBufferedReader(Path.of("examples/cash.txt")))
        {
            named.load(input);
            legacy.load(original);
        }
        assertTrue(Main.normalize(named));
        assertFalse(Main.normalize(legacy));
        assertEquals(legacy, named);
        assertEquals("2026", named.getProperty("ReportingYear"));
        var report = BankReport.read(named::getProperty);
        for (String field : report.cells().keySet())
            assertEquals(field, name(cell(field)));
        assertEquals(63, report.cells().get("ClosingCash").intValueExact());
    }
}
