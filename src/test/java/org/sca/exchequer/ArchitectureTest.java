package org.sca.exchequer;

import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks the worksheet responsibility index. */
class ArchitectureTest
{
    /**
     * Checks sheet coverage and counts inventory cells using ordered, nonoverlapping row spans.
     *
     * @throws IOException if the architecture catalog cannot be read
     */
    @Test void coverage() throws IOException
    {
        var sheets = new HashSet<String>();
        var ends = new HashMap<String, Integer>();
        int cells = 0, formulas = 0, broken = 0;
        try (var reader = Architecture.open())
        {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null)
            {
                var a = Architecture.parse(line);
                sheets.add(a.sheet());
                var col = a.sheet() + "!" + a.column();
                assertTrue(a.first() > ends.getOrDefault(col, 0), col);
                ends.put(col, a.last());
                int count = a.last() - a.first() + 1;
                assertTrue(count > 0);
                cells += count;
                if (a.kind().equals("formula"))
                    formulas += count;
                if (a.evidence().contains("broken"))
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
    @Test void mixedResponsibilities() throws IOException
    {
        assertEquals("settlement", Architecture.lookup("ledger!e103").owner());
        assertTrue(Architecture.lookup("Ledger!FP103").roles().contains("controller-candidate"));
        assertTrue(Architecture.lookup("Ledger!U9").roles().contains("rule"));
        assertTrue(Architecture.lookup("Summary!H7").roles().contains("parameter"));
        assertTrue(Architecture.lookup("Summary!T10").roles().contains("policy"));
        assertEquals("period", Architecture.lookup("Summary!S10").owner());
        assertTrue(Architecture.lookup("BalanceStmt!J37").roles().contains("validation"));
        assertThrows(IllegalArgumentException.class, () -> Architecture.lookup("Ledger!XFD90000"));
    }
}
