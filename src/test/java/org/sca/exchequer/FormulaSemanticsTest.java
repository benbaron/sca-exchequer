package org.sca.exchequer;

import java.time.LocalDate;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.sca.exchequer.ClearingReview.*;

/** Checks formula family membership and historical clearing decisions. */
class FormulaSemanticsTest
{
    /**
     * Checks that each cataloged formula belongs to exactly one family.
     *
     * @throws Exception if the formula catalogs cannot be processed
     */
    @Test void verifyUniqueFormulaCoverage() throws Exception
    {
        var columns = new HashMap<String, BitSet>();
        try (var families = FormulaFamily.streamFamilies())
        {
            families.forEach(f ->
            {
                var rows = columns.computeIfAbsent(f.sheet() + "!" + f.column(), k -> new BitSet());
                int before = rows.cardinality();
                for (var span : f.rows().split(","))
                {
                    var ends = span.split("-");
                    rows.set(Integer.parseInt(ends[0]), Integer.parseInt(ends[ends.length - 1]) + 1);
                }
                assertEquals(f.count(), rows.cardinality() - before);
            });
        }
        try (var reader = new BufferedReader(new InputStreamReader(
                     ExchequerCli.class.getResourceAsStream("/formulas.tsv"), StandardCharsets.UTF_8)))
        {
            String line;
            while ((line = reader.readLine()) != null)
            {
                int end = line.indexOf('\t'), i = end;
                while (Character.isDigit(line.charAt(i - 1)))
                    i--;
                var rows = columns.get(line.substring(0, i));
                int r = Integer.parseInt(line, i, end, 10);
                assertTrue(rows.get(r));
                rows.clear(r);
            }
        }
        assertTrue(columns.values().stream().allMatch(BitSet::isEmpty));
    }

    /** Checks that routing, validation, accounting and anomalous references have distinct roles. */
    @Test void verifyRouteAndValidationAreSeparate()
    {
        assertEquals("message-routing", FormulaFamily.findFamily("Ledger!FE2").role());
        assertEquals("validation", FormulaFamily.findFamily("Ledger!FP103").role());
        assertEquals("accounting-rule", FormulaFamily.findFamily("Ledger!U103").role());
        assertEquals("cross-row-review", FormulaFamily.findFamily("Ledger!U72").role());
        assertEquals("cross-row-review", FormulaFamily.findFamily("Ledger!AC72").role());
        for (var col : List.of("FP", "FU", "GE", "GI", "GK", "GN"))
        {
            assertEquals("cross-row-review", FormulaFamily.findFamily("Ledger!" + col + 72).role());
            assertEquals("broken", FormulaFamily.findFamily("Ledger!" + col + 66).role());
        }
    }

    /** Checks the same payment before issue, while pending and after clearance. */
    @Test void verifyHistoricalCutoff()
    {
        var issued = LocalDate.of(2026, 9, 29);
        var cleared = issued.plusDays(3);
        var payment = new Payment(issued, Optional.of(cleared));
        assertEquals(ClearingStatus.OUTSIDE_PERIOD, payment.determineStatusAt(issued.minusDays(1)));
        assertEquals(ClearingStatus.OUTSTANDING, payment.determineStatusAt(issued.plusDays(1)));
        assertEquals(ClearingStatus.CLEARED, payment.determineStatusAt(cleared));
        assertEquals(ClearingStatus.OUTSTANDING, payment.determineStatusAt(issued.plusDays(1)));
        assertEquals(Optional.of(ClearingStatus.OUTSTANDING),
                     reviewPayment(issued.toString(), "", cleared).status());
        for (var invalid : List.of(" ", "not cashed", "2026-09-28", "2026-02-30"))
            assertEquals(ReviewAction.CORRECT_STATEMENT_DATE,
                         reviewPayment(issued.toString(), invalid, cleared).action());
        assertEquals(ReviewAction.CORRECT_ISSUE_DATE, reviewPayment("invalid", "", cleared).action());
    }
}
