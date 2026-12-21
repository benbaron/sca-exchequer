package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks sparse lot selection and the distinction between blank and zero. */
class PropertySchedulesTest
{
    private final Properties input = new Properties();

    /**
     * Loads both stock and equipment with gaps between source identifiers.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/property.txt")))
        {
            input.load(reader);
        }
        ExchequerCli.normalizeInputs(input);
    }

    /** Checks the retired share of prior depreciation and the retained cost basis. */
    @Test void verifyPartialRetirement()
    {
        var report = AssetReport.buildPropertySchedules(input::getProperty);
        var values = report.amounts();
        assertEquals(20, values.get("EquipmentRetiredDepreciation_1").intValueExact());
        assertEquals(300, values.get("EquipmentClosingCost_1").intValueExact());
        assertEquals(96, values.get("EquipmentChargeTotal").intValueExact());
        assertEquals(156, values.get("EquipmentClosingDepreciation_1").intValueExact());
        assertEquals(0, values.get("EquipmentCharge_2").compareTo(BigDecimal.ZERO));
        assertEquals(126, values.get("StockClosingCostTotal").intValueExact());
        assertTrue(report.lines().get(1).startsWith("Stock\t3\tInventory\t"));
        assertTrue(report.lines().get(5).startsWith("Equipment\t6\tSevenYear\t"));
    }

    /** Preserves interim cost and retirements while suppressing year-end amounts. */
    @Test void verifyInterim()
    {
        input.setProperty("ReportingQuarter", "3");
        var values = AssetReport.buildPropertySchedules(input::getProperty).amounts();
        assertEquals(300, values.get("EquipmentClosingCost_1").intValueExact());
        assertEquals(20, values.get("EquipmentRetiredDepreciationTotal").intValueExact());
        assertFalse(values.containsKey("EquipmentCharge_2"));
        assertFalse(values.containsKey("EquipmentClosingDepreciationTotal"));
        assertFalse(values.containsKey("StockClosingUnits_1"));
        assertFalse(values.containsKey("StockClosingCostTotal"));
    }

    /** A later retirement cannot reduce an earlier period's cost or unit count. */
    @Test void verifyBeforeRetirement()
    {
        input.setProperty("ReportingQuarter", "2");
        var values = AssetReport.buildPropertySchedules(input::getProperty).amounts();
        assertEquals(400, values.get("EquipmentClosingCost_1").intValueExact());
        assertEquals(4, values.get("EquipmentUnits_1").intValueExact());
        assertEquals(0, values.get("EquipmentRetiredDepreciationTotal").signum());
    }
}
