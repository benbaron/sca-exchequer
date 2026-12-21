package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks statement classifications and monetary rounding. */
class FinancialStatementsTest
{
    /** Verifies that changing the merchant entity moves the expense without changing the total. */
    @Test void verifyMerchantRemittanceChangesClassificationOnly()
    {
        for (int flag : java.util.List.of(0, 1))
        {
            var inputs = Map.of("MerchantSameEntity", BigDecimal.valueOf(flag),
                                "CategoryActivityMerchantRemittance", BigDecimal.TEN);
            var result =
                    FinancialStatements.calculateStatements(k -> inputs.getOrDefault(k, BigDecimal.ZERO));
            assertEquals(191, result.size());
            assertEquals(BigDecimal.valueOf(10 * (1 - flag)), result.get("Donations"));
            assertEquals(BigDecimal.valueOf(10 * flag), result.get("OtherRemittances"));
            assertEquals(BigDecimal.TEN, result.get("TotalExpenses"));
        }
    }

    /** Checks depreciation eligibility and rounding of statement amounts. */
    @Test void verifyDepreciationAndRounding()
    {
        var result = FinancialStatements.calculateStatements(k -> switch (k)
        {
            case "DepreciationEnabled" -> BigDecimal.ONE;
            case "AssetTotalActivityDepreciation" -> BigDecimal.TEN;
            case "SummaryClosingReceivables", "SummaryClosingPrepaidExpenses" -> new BigDecimal("-0.005");
            case "ClosingNewsletterLiability" -> new BigDecimal("0.004");
            default -> BigDecimal.ZERO;
        });
        assertEquals(BigDecimal.TEN, result.get("ActivityExpenseTotal"));
        assertEquals(new BigDecimal("-0.02"), result.get("ChangeTotalAssets"));
        assertEquals(new BigDecimal("0.004"), result.get("ChangeNewsletterLiability"));
    }
}
