package org.sca.exchequer;

import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks the worksheet responsibility index. */
class CellResponsibilitySpanTest
{
    /**
     * Checks sheet coverage and counts inventory cells using ordered, nonoverlapping row spans.
     *
     * @throws IOException if the architecture catalog cannot be read
     */
    @Test void verifySpanCoverage() throws IOException
    {
        var sheets = new HashSet<String>();
        var ends = new HashMap<String, Integer>();
        int cells = 0, formulas = 0, broken = 0;
        try (var reader = CellResponsibilitySpan.openInventory())
        {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null)
            {
                var span = CellResponsibilitySpan.parseSpan(line);
                sheets.add(span.sheet());
                var columnKey = span.sheet() + "!" + span.column();
                assertTrue(span.first() > ends.getOrDefault(columnKey, 0), columnKey);
                ends.put(columnKey, span.last());
                int count = span.last() - span.first() + 1;
                assertTrue(count > 0);
                cells += count;
                if (span.kind().equals("formula"))
                    formulas += count;
                if (span.evidence().contains("broken"))
                    broken += count;
            }
        }
        assertEquals(20, sheets.size());
        assertEquals(1870095, cells);
        assertEquals(736705, formulas);
        assertEquals(7, broken);
    }

    /**
     * Checks that the same workbook can contain input, calculation and presentation roles and
     * rejects missing addresses.
     *
     * @throws IOException if the architecture catalog cannot be read
     */
    @Test void verifyMixedResponsibilities() throws IOException
    {
        var role = CellResponsibilitySpan.findSpan(WorkbookNames.resolveCell("ClosingCash"));
        assertTrue(role.formatRole().startsWith("Architecture["));
        assertEquals("settlement", CellResponsibilitySpan.findSpan("ledger!e103").owner());
        assertTrue(CellResponsibilitySpan.findSpan("Ledger!FP103").roles().contains("controller-candidate"));
        assertTrue(CellResponsibilitySpan.findSpan("Ledger!U9").roles().contains("rule"));
        assertTrue(CellResponsibilitySpan.findSpan("Summary!H7").roles().contains("parameter"));
        assertTrue(CellResponsibilitySpan.findSpan("Summary!T10").roles().contains("policy"));
        assertEquals("period", CellResponsibilitySpan.findSpan("Summary!S10").owner());
        assertTrue(CellResponsibilitySpan.findSpan("BalanceStmt!J37").roles().contains("validation"));
        assertThrows(IllegalArgumentException.class,
                     () -> CellResponsibilitySpan.findSpan("Ledger!XFD90000"));
    }
}
