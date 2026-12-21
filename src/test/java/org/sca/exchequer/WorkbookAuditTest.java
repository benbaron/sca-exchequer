package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static java.math.BigDecimal.ZERO;
import static org.junit.jupiter.api.Assertions.*;
import static org.sca.exchequer.WorkbookNames.*;

/** Executable checks for the sheet inventory and the independent consolidation calculation. */
class WorkbookAuditTest
{
    /**
     * Requires one review row per sheet, including sheets without formulas.
     * @throws IOException if the audit document or responsibility index cannot be read
     */
    @Test void verifySheetCoverage() throws IOException
    {
        var sheets = new LinkedHashSet<String>();
        try (var reader = CellResponsibilitySpan.openInventory())
        {
            reader.readLine();
            String row;
            while ((row = reader.readLine()) != null)
                sheets.add(CellResponsibilitySpan.parseSpan(row).sheet());
        }
        var reviewed = new LinkedHashSet<String>();
        for (String line : Files.readAllLines(Path.of("docs/COVERAGE.md")))
        {
            if (!line.startsWith("| `"))
                continue;
            String[] cells = line.split("\\|");
            assertEquals(5, cells.length, line);
            String name = cells[1].replace("`", "").strip();
            assertTrue(reviewed.add(name), name);
            for (int columnIndex = 2; columnIndex < cells.length; columnIndex++)
                assertFalse(cells[columnIndex].isBlank(), name);
        }
        assertEquals(sheets, reviewed);
    }

    /** Two sub-cent changes can survive consolidation even when each line rounds to zero. */
    @Test void verifyIndependentRounding()
    {
        var input = Map.of("ClosingCash", new BigDecimal("0.004"),
                           "ClosingOtherAssets", new BigDecimal("0.004"));
        Function<String, BigDecimal> readAmount = fieldName -> input.getOrDefault(fieldName, ZERO);
        assertEquals(new BigDecimal("0.01"),
                     ConsolidatedReport.consolidateStatements(readAmount).get("ConsolidatedDifference"));
        assertEquals(
                new BigDecimal("0.00"),
                StatementCalculations.calculateStatementTotals(readAmount).get("ReconciliationDifference"));
    }

    /** Gross and cost components replace their net line exactly once. */
    @Test void verifySignedSales()
    {
        var input = Map.of("IncomeAdvertisingGross", BigDecimal.TEN, "IncomeAdvertisingCost", BigDecimal.ONE,
                           "IncomeAdvertising", BigDecimal.valueOf(9), "IncomeInventorySalesGross",
                           BigDecimal.valueOf(5), "IncomeInventorySalesCost", BigDecimal.valueOf(2),
                           "ActivityExpenseSupplies", BigDecimal.valueOf(2), "Donations", BigDecimal.ONE);
        var actual =
                ConsolidatedReport.consolidateStatements(fieldName -> input.getOrDefault(fieldName, ZERO));
        assertEquals(BigDecimal.valueOf(9), actual.get("ConsolidatedNetIncome"));
        assertEquals(BigDecimal.valueOf(2).negate(), actual.get("ConsolidatedIncomeInventorySalesCost"));
        actual.keySet().forEach(WorkbookNames::resolveCell);
    }

    /**
     * Checks the same projection from calculated ledger inputs, without any cached workbook amounts.
     * @throws IOException if the named example cannot be read
     */
    @Test void verifyConsolidationFromLedger() throws IOException
    {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("examples/report.txt")))
        {
            properties.load(reader);
        }
        var amounts = AccountingSchedules.buildReport(properties::getProperty).amounts();
        var consolidated = ConsolidatedReport.consolidateStatements(
                field -> Objects.requireNonNull(amounts.get(field), field));
        assertEquals(0, consolidated.get("ConsolidatedNetIncome").compareTo(BigDecimal.valueOf(-29)));
        assertEquals(0, consolidated.get("ConsolidatedChangeNetWorth").compareTo(BigDecimal.valueOf(-29)));
        assertEquals(0, consolidated.get("ConsolidatedDifference").signum());
        var expected = new HashSet<>(getBindings().keySet());
        expected.removeIf(name -> !name.startsWith("Consolidated"));
        assertEquals(expected, consolidated.keySet());
    }
}
