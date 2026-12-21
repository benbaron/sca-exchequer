package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Separates custody estimates from financial asset movements. */
class HoldingsTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads the sparse example through the command-line name resolver.
     * @throws IOException if the fixture is unavailable
     */
    @BeforeEach void loadFixture() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/holdings.txt")))
        {
            inputs.load(reader);
        }
        ExchequerCli.normalizeInputs(inputs);
    }

    /** Blank operands suppress the price, while an explicit zero count returns zero. */
    @Test void verifySupplyValues()
    {
        inputs.setProperty("SupplyCount_3", "0");
        inputs.setProperty("SupplyValue_3", "45");
        inputs.setProperty("SupplyValue_4", "10");
        inputs.setProperty("SupplyCount_2000", "8");
        inputs.setProperty("SupplyValue_2000", "1");
        inputs.setProperty("SupplyRemoved_2000", "3");
        var result =
                new AccountingRegisters(new AccountingSchedules(inputs::getProperty)).buildSupplyRegister();
        assertEquals(6, result.lines().size());
        assertEquals(new BigDecimal("3.33"), result.amounts().get("SupplyUnitValue_1"));
        assertFalse(result.amounts().containsKey("SupplyUnitValue_2"));
        assertFalse(result.amounts().containsKey("SupplyUnitValue_4"));
        assertEquals(BigDecimal.ZERO, result.amounts().get("SupplyUnitValue_3"));
        assertEquals(new BigDecimal("0.13"), result.amounts().get("SupplyUnitValue_2000"));
    }

    /** Purchases and sales use the actual item identifier through the last inventory entry. */
    @Test void verifyItemMovements()
    {
        var result = AssetReport.buildInventoryRegister(inputs::getProperty);
        assertEquals(3, result.lines().size());
        var values = result.amounts();
        assertEquals(new BigDecimal("21.00"), values.get("ItemClosingValue_1"));
        assertEquals(new BigDecimal("7"), values.get("ItemClosingUnits_1"));
        assertEquals(new BigDecimal("18.00"), values.get("ItemClosingValue_509"));
        assertEquals(new BigDecimal("9"), values.get("ItemClosingUnits_509"));
        assertEquals(0, new BigDecimal("9").compareTo(values.get("ItemSaleGain_509")));
        assertFalse(values.containsKey("ItemClosingValue_34"));
    }

    /** A reversal on the cutoff cancels both sales but leaves a later release pending. */
    @Test void verifyCutoff()
    {
        inputs.setProperty("LedgerReversalDate_2", "2026-03-31");
        inputs.setProperty("ItemReleased_1", "2026-04-01");
        var values = AssetReport.buildInventoryRegister(inputs::getProperty).amounts();
        assertEquals(new BigDecimal("30.00"), values.get("ItemClosingValue_1"));
        assertEquals(new BigDecimal("24.00"), values.get("ItemClosingValue_509"));
    }

    /** An effective appraisal changes closing value while sale cost retains its original basis. */
    @Test void verifyAppraisal()
    {
        inputs.setProperty("ItemAppraisalDate_1", "2026-03-31");
        inputs.setProperty("ItemAppraisedUnitValue_1", "4");
        var values = AssetReport.buildInventoryRegister(inputs::getProperty).amounts();
        assertEquals(new BigDecimal("28.00"), values.get("ItemClosingValue_1"));
        assertEquals(new BigDecimal("6.00"), values.get("ItemCostSold_1"));
    }
}
