package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks statement classifications and monetary rounding. */
class StatementsTest
{
    /** Verifies that changing the merchant entity moves the expense without changing the total. */
    @Test void merchantRemittanceChangesClassificationOnly()
    {
        for (int flag : java.util.List.of(0, 1))
        {
            var inputs = Map.of("Summary!AB10", BigDecimal.valueOf(flag), "IncomeStmt!M33", BigDecimal.TEN);
            var result = Statements.calculate(k -> inputs.getOrDefault(k, BigDecimal.ZERO));
            assertEquals(191, result.size());
            assertEquals(BigDecimal.valueOf(10 * (1 - flag)), result.get("IncomeStmt!H41"));
            assertEquals(BigDecimal.valueOf(10 * flag), result.get("IncomeStmt!H43"));
            assertEquals(BigDecimal.TEN, result.get("IncomeStmt!H44"));
        }
    }

    /** Checks depreciation eligibility and rounding of statement amounts. */
    @Test void depreciationAndRounding()
    {
        var result = Statements.calculate(k -> switch (k)
        {
            case "Assets&Inventory!BD2" -> BigDecimal.ONE;
            case "Assets&Inventory!AY10" -> BigDecimal.TEN;
            case "Summary!H32", "Summary!H33" -> new BigDecimal("-0.005");
            case "BalanceStmt!I27" -> new BigDecimal("0.004");
            default -> BigDecimal.ZERO;
        });
        assertEquals(BigDecimal.TEN, result.get("IncomeStmt!F39"));
        assertEquals(new BigDecimal("-0.02"), result.get("BalanceStmt!J24"));
        assertEquals(new BigDecimal("0.004"), result.get("BalanceStmt!J27"));
    }
}
