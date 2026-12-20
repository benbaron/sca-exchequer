package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks liability classification and the independent change column. */
class NetWorthTest
{
    private final Properties inputs = new Properties();

    /**
     * Restores opening balances and six transactions for each scenario.
     * @throws IOException if the example cannot be read
     */
    @BeforeEach void setup() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/net-worth.txt")))
        {
            inputs.load(reader);
        }
    }

    /**
     * Compares named report lines without relying on the scale of decimal inputs.
     * @param expected signed amounts by symbolic name
     */
    private void expect(Map<String, String> expected)
    {
        var report = AssetReport.netWorth(inputs::getProperty);
        expected.forEach((field, amount) ->
        {
            var actual = report.amounts().get(field);
            assertEquals(0, actual.compareTo(new BigDecimal(amount)), field + " was " + actual);
        });
    }

    /** Follows opening balances and current transactions through ChangeNetWorth. */
    @Test void totals()
    {
        expect(Map.of("OpeningTotalLiabilities", "29", "ClosingDeferredRevenue", "50",
                      "ClosingPayables", "20", "ClosingOtherLiabilities", "3",
                      "ClosingTotalLiabilities", "75", "OpeningNetWorth", "171",
                      "ClosingNetWorth", "163", "ChangeNetWorth", "-8"));
    }

    /** Excludes activity after cutoff and prevents a merchant payment creating a new payable. */
    @Test void merchantAndCutoff()
    {
        inputs.setProperty("LedgerIssueDate_6", "2026-10-01");
        inputs.setProperty("LedgerCardMerchant_3", "Processor");
        expect(Map.of("ClosingOtherLiabilities", "0", "ClosingPayables", "0"));
        inputs.setProperty("LedgerRecognitionTiming_3", "Previous");
        expect(Map.of("PayableActivity_3", "-20"));
    }

    /** A settlement reference redirects a prior payment exactly once even when repeated. */
    @Test void linkedSettlement()
    {
        inputs.setProperty("OtherLiabilitySettlement_9", "5");
        expect(Map.of("PayableActivity_5", "0", "OtherLiabilityActivity_5", "-5"));
        inputs.remove("OtherLiabilitySettlement_1");
        inputs.remove("OtherLiabilitySettlement_9");
        expect(Map.of("PayableActivity_5", "-5", "OtherLiabilityActivity_5", "0"));
    }

    /** Pins the template's per-split tax comparison on linked mixed payments for review. */
    @Test void linkedTax()
    {
        inputs.setProperty("ExpenseLabelTaxRemitted", "TaxPayment");
        inputs.setProperty("Split1Expense_5", "TaxPayment");
        expect(Map.of("OtherLiabilityActivity_5", "-5"));
        assertTrue(AssetReport.netWorth(inputs::getProperty).warnings().isEmpty());
        inputs.setProperty("Split2Expense_5", "Settlement");
        inputs.setProperty("Split2Amount_5", "2");
        assertTrue(AssetReport.netWorth(inputs::getProperty).warnings().getFirst().contains("OtherLiabilityActivity_5"));
        expect(Map.of("OtherLiabilityActivity_5", "-12", "PayableActivity_5", "0"));
    }

    /** Preserves newsletter precision while rounding the other three changes independently. */
    @Test void changeRounding()
    {
        inputs.setProperty("ClosingNewsletterLiability", "2.004");
        inputs.setProperty("Split1Amount_1", "50.004");
        inputs.setProperty("Split1Amount_3", "20.004");
        expect(Map.of("ChangeNewsletterLiability", "-1.996", "ChangeTotalLiabilities", "46.004",
                      "ClosingNetWorth", "162.99", "ChangeNetWorth", "-8.00"));
    }

    /** Rejects settlement identifiers that cannot refer to a ledger transaction. */
    @Test void invalidReference()
    {
        for (String id : java.util.List.of("0", "1.5", "601"))
        {
            inputs.setProperty("OtherLiabilitySettlement_1", id);
            assertThrows(IllegalArgumentException.class, () -> AssetReport.netWorth(inputs::getProperty));
        }
    }
}
