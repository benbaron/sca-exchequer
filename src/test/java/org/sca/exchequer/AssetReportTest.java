package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises asset activity, item valuation and statement totals from named inputs. */
class AssetReportTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads the third-quarter example.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void setup() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/assets.txt")))
        {
            inputs.load(reader);
        }
    }

    /**
     * Compares a calculated asset line without requiring a particular decimal scale.
     * @param field symbolic asset field
     * @param expected signed amount in decimal notation
     */
    private void expect(String field, String expected)
    {
        var amount = AssetReport.calculate(inputs::getProperty).get(field);
        assertEquals(0, amount.compareTo(new BigDecimal(expected)), field + " was " + amount);
    }

    /** Verifies split classification and the effect of a sale at cost rather than proceeds. */
    @Test void totals()
    {
        expect("ClosingReceivables", "30");
        expect("ClosingPrepaidExpenses", "19");
        expect("ClosingOtherAssets", "8");
        expect("ClosingInventory", "40");
        expect("OpeningTotalAssets", "287");
        expect("ClosingTotalAssets", "282");
        expect("ChangeTotalAssets", "-5");
    }

    /** Settlement of previous activity reduces balances, and future issues remain outside the period. */
    @Test void settlementAndCutoff()
    {
        inputs.setProperty("LedgerBankTiming_1", "Now");
        inputs.setProperty("LedgerRecognitionTiming_1", "Previous");
        inputs.setProperty("LedgerBankTiming_2", "Previous");
        inputs.setProperty("LedgerRecognitionTiming_2", "Now");
        inputs.setProperty("LedgerIssueDate_3", "2026-10-01");
        expect("ClosingReceivables", "-10");
        expect("ClosingPrepaidExpenses", "5");
        expect("ClosingOtherAssets", "8");
        expect("ClosingInventory", "50");
    }

    /** Applies the second annual charge only at year-end and caps fully depreciated assets. */
    @Test void depreciation()
    {
        expect("ClosingAccumulatedDepreciation", "-20");
        inputs.setProperty("ReportingQuarter", "4");
        expect("ClosingAccumulatedDepreciation", "-52");
        inputs.setProperty("ItemClass_2", "SevenYear");
        expect("ClosingAccumulatedDepreciation", "-38.78");
        inputs.setProperty("ItemAcquired_2", "2001-01-01");
        expect("ClosingAccumulatedDepreciation", "-100");
    }

    /** An appraisal overrides unit cost only after its effective date. */
    @Test void valuation()
    {
        inputs.setProperty("ItemReleased_1", "2026-09-30");
        inputs.setProperty("ItemReleasedUnits_1", "1");
        inputs.setProperty("ItemAppraisalDate_1", "2026-10-01");
        inputs.setProperty("ItemAppraisedUnitValue_1", "4");
        expect("ClosingInventory", "35");
        inputs.setProperty("ReportingQuarter", "4");
        expect("ClosingInventory", "28");
    }

    /** A purchase in the last slot must not change the item at the template's repeated link. */
    @Test void finalSlotUsesItsOwnIdentifier()
    {
        inputs.setProperty("ItemClass_509", "Regalia");
        inputs.setProperty("ItemAcquired_509", "2026-04-01");
        inputs.setProperty("ExpenseLabelEquipment", "Equipment");
        inputs.setProperty("Split2Expense_3", "Equipment");
        inputs.setProperty("Split2Amount_3", "60");
        inputs.setProperty("Split2Item_3", "509");
        inputs.setProperty("Split2Quantity_3", "1");
        expect("ClosingRegalia", "60");
        inputs.setProperty("LedgerReversalDate_3", "2026-09-30");
        expect("ClosingRegalia", "0");
        expect("ClosingInventory", "50");
    }

    /** Rejects ambiguous asset classifications and transaction timing. */
    @Test void invalidInputs()
    {
        inputs.setProperty("ItemClass_1", "Unknown");
        assertThrows(IllegalArgumentException.class, () -> AssetReport.calculate(inputs::getProperty));
        inputs.setProperty("ItemClass_1", "Inventory");
        inputs.setProperty("LedgerBankTiming_1", "Unknown");
        assertThrows(IllegalArgumentException.class, () -> AssetReport.calculate(inputs::getProperty));
    }
}
