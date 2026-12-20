package org.sca.exchequer;

import java.io.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogTest {
    /**
     * Checks the formula export format and the reference template's known broken-reference
     * count.
     */
    @Test void inventory() throws IOException {
        int formulas = 0, broken = 0;
        try (var reader = new BufferedReader(new InputStreamReader(Main.class.getResourceAsStream("/formulas.tsv")))) {
            String row;
            while ((row = reader.readLine()) != null) {
                assertTrue(row.contains("\t="));
                formulas++;
                if (row.contains("#REF!")) broken++;
            }
        }
        assertEquals(736705, formulas);
        assertEquals(7, broken);
    }
}
