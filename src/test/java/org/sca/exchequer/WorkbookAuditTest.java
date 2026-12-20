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
    @Test void everySheetHasADisposition() throws IOException
    {
        var sheets = new LinkedHashSet<String>();
        try (var reader = Architecture.open())
        {
            reader.readLine();
            String row;
            while ((row = reader.readLine()) != null)
                sheets.add(Architecture.parse(row).sheet());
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
            for (int i = 2; i < cells.length; i++)
                assertFalse(cells[i].isBlank(), name);
        }
        assertEquals(sheets, reviewed);
    }

    /**
     * Projects a detail range from the statements and returns its signed subtotal.
     * @param read statement value reader
     * @param result consolidated lines
     * @param group symbolic range in presentation order
     * @return sum after deducting separately presented sales costs
     */
    private static BigDecimal detail(Function<String, BigDecimal> read, Map<String, BigDecimal> result,
                                     String group)
    {
        var total = ZERO;
        for (String field : fields(group))
        {
            var value = read.apply(field);
            if (field.equals("IncomeInventorySalesCost") || field.equals("IncomeAdvertisingCost"))
                value = value.negate();
            result.put("Consolidated" + field, value);
            total = total.add(value);
        }
        return total;
    }

    /**
     * Rebuilds the consolidation directly from statement detail. The summary
     * subtracts the two period positions before rounding the final difference.
     * @param read source of balance and income detail, excluding calculated totals
     * @return named numeric projection for comparison with workbook caches
     */
    static Map<String, BigDecimal> consolidate(Function<String, BigDecimal> read)
    {
        var result = new LinkedHashMap<String, BigDecimal>();
        for (String period : List.of("Opening", "Closing"))
        {
            var assets = detail(read, result, period + "Assets");
            var liabilities = detail(read, result, period + "Liabilities");
            result.put("Consolidated" + period + "TotalAssets", assets);
            result.put("Consolidated" + period + "TotalLiabilities", liabilities);
            result.put("Consolidated" + period + "NetWorth", assets.subtract(liabilities));
        }
        var change = result.get("ConsolidatedClosingNetWorth").subtract(result.get("ConsolidatedOpeningNetWorth"));
        var revenue = detail(read, result, "ConsolidatedRevenueLines");
        var expenses = ZERO;
        for (String function : functions())
        {
            var amount = detail(read, result, function + "ExpenseLines");
            result.put("Consolidated" + function + "ExpenseTotal", amount);
            expenses = expenses.add(amount);
        }
        result.put("ConsolidatedOperatingExpenses", expenses);
        for (String field : fields("ExpenseLines"))
        {
            if (field.equals("OperatingExpenses"))
                continue;
            var amount = read.apply(field);
            result.put("Consolidated" + field, amount);
            expenses = expenses.add(amount);
        }
        var income = revenue.subtract(expenses);
        result.put("ConsolidatedGrossIncome", revenue);
        result.put("ConsolidatedTotalExpenses", expenses);
        result.put("ConsolidatedNetIncome", income);
        result.put("ConsolidatedChangeNetWorth", change);
        result.put("ConsolidatedReportedIncome", income);
        result.put("ConsolidatedDifference", Rules.round(change.subtract(income)));
        return result;
    }

    /** Two sub-cent changes can survive consolidation even when each line rounds to zero. */
    @Test void independentRounding()
    {
        var input = Map.of("ClosingCash", new BigDecimal("0.004"),
                           "ClosingOtherAssets", new BigDecimal("0.004"));
        Function<String, BigDecimal> read = key -> input.getOrDefault(key, ZERO);
        assertEquals(new BigDecimal("0.01"), consolidate(read).get("ConsolidatedDifference"));
        assertEquals(new BigDecimal("0.00"), Rules.calculate(read).get("ReconciliationDifference"));
    }

    /** Gross and cost components replace their net line exactly once. */
    @Test void signedSales()
    {
        var input = Map.of("IncomeAdvertisingGross", BigDecimal.TEN, "IncomeAdvertisingCost", BigDecimal.ONE,
                           "IncomeAdvertising", BigDecimal.valueOf(9),
                           "IncomeInventorySalesGross", BigDecimal.valueOf(5), "IncomeInventorySalesCost", BigDecimal.valueOf(2),
                           "ActivityExpenseSupplies", BigDecimal.valueOf(2), "Donations", BigDecimal.ONE);
        var actual = consolidate(key -> input.getOrDefault(key, ZERO));
        assertEquals(BigDecimal.valueOf(9), actual.get("ConsolidatedNetIncome"));
        assertEquals(BigDecimal.valueOf(2).negate(), actual.get("ConsolidatedIncomeInventorySalesCost"));
        actual.keySet().forEach(WorkbookNames::cell);
    }

    /**
     * Checks the same projection from calculated ledger inputs, without any cached workbook amounts.
     * @throws IOException if the named example cannot be read
     */
    @Test void fromLedger() throws IOException
    {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("examples/report.txt")))
        {
            properties.load(reader);
        }
        var amounts = Schedules.report(properties::getProperty).amounts();
        var consolidated = consolidate(field -> Objects.requireNonNull(amounts.get(field), field));
        assertEquals(0, consolidated.get("ConsolidatedNetIncome").compareTo(BigDecimal.valueOf(-29)));
        assertEquals(0, consolidated.get("ConsolidatedChangeNetWorth").compareTo(BigDecimal.valueOf(-29)));
        assertEquals(0, consolidated.get("ConsolidatedDifference").signum());
        var expected = new HashSet<>(bindings().keySet());
        expected.removeIf(name -> !name.startsWith("Consolidated"));
        assertEquals(expected, consolidated.keySet());
    }
}
