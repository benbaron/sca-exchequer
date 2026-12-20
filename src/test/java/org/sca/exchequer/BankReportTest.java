package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises monthly bank balances, review flags and consolidated cash. */
class BankReportTest
{
    private final Properties p = new Properties();

    /**
     * Loads a fresh copy of the example bank properties before each test.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void setup() throws Exception
    {
        try (var input = Files.newBufferedReader(Path.of("examples/bank.txt")))
        {
            p.load(input);
        }
    }

    /**
     * Recalculates the bank report using the current test inputs.
     *
     * @return bank report calculated from the current fixture
     */
    private BankReport.Report run()
    {
        return BankReport.read(p::getProperty);
    }

    /**
     * Compares an Accounts cell numerically so trailing decimal zeros do not affect the
     * assertion.
     *
     * @param cell local Accounts address under test
     * @param amount expected decimal amount as text
     */
    private void expect(String cell, String amount)
    {
        assertEquals(0, run().cells().get("Accounts!" + cell).compareTo(new BigDecimal(amount)), cell);
    }

    /**
     * Checks that clearing moves a payment out of pending activity without charging the ledger
     * twice.
     */
    @Test void clearingMovesFromOutstandingToActivity()
    {
        expect("E10", "-10");
        expect("F10", "0");
        expect("G10", "-25");
        expect("G8", "65");
        expect("G11", "65");
        expect("H10", "0");
        expect("H8", "65");
        expect("X12", "0");
        expect("X13", "0");
        assertTrue(run().warnings().isEmpty());
    }

    /** Keeps the review flag set after a one-cent difference disappears by quarter end. */
    @Test void priorFailureCannotDisappearAtQuarterEnd()
    {
        p.setProperty("Accounts!G9", "89.99");
        expect("G12", "0.01");
        expect("X12", "0");
        expect("X13", "1");
        assertEquals(BigDecimal.ONE, run().cells().get("BalanceStmt!Z9"));
        assertFalse(run().warnings().isEmpty());
    }

    /** Distinguishes an explicit zero balance from missing input and checks date diagnostics. */
    @Test void zeroIsDistinctFromMissing()
    {
        p.remove("Accounts!F9");
        assertTrue(assertThrows(IllegalArgumentException.class, this::run).getMessage().contains("F9"));
        p.setProperty("Accounts!F9", "0");
        expect("F12", "90");
        p.setProperty("Ledger!E9", "not cashed");
        assertTrue(assertThrows(IllegalArgumentException.class, this::run).getMessage().contains("E9"));
    }

    /**
     * Requires a recognized timing label before excluding a movement from current bank
     * activity.
     */
    @Test void requireExplicitNoncurrentTiming()
    {
        p.setProperty("Ledger!K9", "Future");
        assertThrows(IllegalArgumentException.class, this::run);
        p.setProperty("Summary!AE26", "Future");
        expect("G10", "0");
    }

    /**
     * Checks that a later bank slot applies an opening reversal once and warns about the
     * template discrepancy.
     */
    @Test void separateBankAndSingleOpeningReversal()
    {
        p.setProperty("Summary!B20", "Reserve");
        p.setProperty("Accounts!C31", "500");
        p.setProperty("Accounts!C32", "490");
        for (String col : java.util.List.of("F", "G", "H"))
            p.setProperty("Accounts!" + col + "24", "500");
        p.setProperty("Outstanding!J15", "Reserve");
        p.setProperty("Outstanding!K15", "-10");
        p.setProperty("Outstanding!L15", "2026-02-01");
        expect("F23", "490");
        expect("G23", "500");
        expect("X27", "0");
        expect("X12", "0");
        assertTrue(run().warnings().stream().anyMatch(s -> s.contains("once")));
    }

    /**
     * Verifies that an issued, cleared payment changes back only when the reversal takes
     * effect.
     */
    @Test void clearedPaymentReversesOnlyOnReversalDate()
    {
        p.setProperty("Ledger!E9", "2026-02-28");
        p.setProperty("Ledger!Q9", "2026-03-31");
        p.setProperty("Accounts!G9", "65");
        p.setProperty("Accounts!H9", "90");
        expect("G8", "65");
        expect("H8", "90");
        expect("X13", "0");
        p.remove("Ledger!E9");
        assertThrows(IllegalArgumentException.class, this::run);
    }

    /** Checks quarter-specific statement columns and account routing. */
    @Test void everyQuarterUsesItsOwnMonthAndBank()
    {
        p.setProperty("Summary!H7", "4");
        for (char c = 'I'; c <= 'Q'; c++)
            p.setProperty("Accounts!" + c + "9", "65");
        expect("Q12", "0");
        p.setProperty("Ledger!J9", "Unknown");
        assertThrows(IllegalArgumentException.class, this::run);
    }

    /**
     * Ensures equal and opposite discrepancies retain both review flags even when their sum is
     * zero.
     */
    @Test void offsettingDifferencesKeepBothFlagsAndOriginalBankSlots()
    {
        p.setProperty("Accounts!H9", "64");
        p.setProperty("Summary!B27", "Savings");
        for (String key : java.util.List.of("C136", "C137", "F129", "G129"))
            p.setProperty("Accounts!" + key, "10");
        p.setProperty("Accounts!H129", "11");
        var cells = run().cells();
        assertEquals(1, cells.get("BalanceStmt!X9").signum());
        assertEquals(-1, cells.get("BalanceStmt!X17").signum());
        assertEquals(0, cells.get("BalanceStmt!X19").signum());
        assertEquals(BigDecimal.ONE, cells.get("BalanceStmt!Z9"));
        assertEquals(BigDecimal.ONE, cells.get("BalanceStmt!Z17"));
        assertFalse(cells.containsKey("BalanceStmt!V10"));
        assertEquals(0, cells.get("BalanceStmt!V17").compareTo(new BigDecimal("11")));
    }

    /** Checks the fourth slot's adjusted X55 link while retaining the original statement amount. */
    @Test void fourthBankShowsTemplateAdjustmentWithoutChangingStatement()
    {
        p.setProperty("Summary!B22", p.remove("Summary!B19").toString());
        for (String key : java.util.List.of("C16", "C17", "F9", "G9", "H9"))
            p.setProperty("Accounts!" + key.charAt(0) + (45 + Integer.parseInt(key.substring(1))),
                          p.remove("Accounts!" + key).toString());
        p.remove("Ledger!E9");
        p.setProperty("Accounts!H54", "90");
        var report = run();
        expect("H54", "90");
        expect("X55", "65");
        assertEquals(report.cells().get("Accounts!X55"), report.cells().get("BalanceStmt!V12"));
        assertTrue(report.warnings().stream().anyMatch(w -> w.contains("X55")));
    }

    /**
     * Verifies that monthly undeposited activity does not overwrite the independent X145
     * literal.
     */
    @Test void undepositedActivityStaysSeparateFromReportedBalance()
    {
        p.setProperty("Summary!B28", "Undeposited");
        p.setProperty("Outstanding!J15", "Undeposited");
        p.setProperty("Outstanding!K15", "12");
        p.setProperty("Outstanding!F15", "2026-02-01");
        p.setProperty("Ledger!J10", "Undeposited");
        p.setProperty("Ledger!D10", "2026-01-31");
        p.setProperty("Ledger!K10", "Now");
        p.setProperty("Ledger!AH10", "8");
        p.setProperty("Ledger!E10", "2026-03-31");
        expect("F143", "20");
        expect("F144", "8");
        expect("G144", "20");
        expect("H144", "12");
        var cells = run().cells();
        assertEquals(0, cells.get("BalanceStmt!V18").signum());
        assertEquals(0, cells.get("BalanceStmt!V19").compareTo(new BigDecimal("65")));
        p.setProperty("Accounts!X145", "4");
        assertEquals(0, run().cells().get("BalanceStmt!V19").compareTo(new BigDecimal("69")));
        assertFalse(run().cells().containsKey("BalanceStmt!X18"));
    }

    /** Checks that a September reversal removes the opening amount through December. */
    @Test void reversalRemovesOpeningFundsInSeptember()
    {
        p.clear();
        p.setProperty("Summary!H6", "2026");
        p.setProperty("Summary!H7", "4");
        p.setProperty("Summary!AE25", "Now");
        p.setProperty("Summary!B28", "Cash");
        p.setProperty("Outstanding!J33", "Cash");
        p.setProperty("Outstanding!K33", "15");
        p.setProperty("Outstanding!L33", "2026-09-30");
        expect("M145", "15");
        expect("N143", "0");
        expect("Q143", "0");
        var cells = run().cells();
        assertEquals(0, cells.get("Outstanding!BA47").signum());
        assertEquals(0, cells.get("Outstanding!BD47").signum());
    }

    /** Supplies distinct interest labels and marks the first bank as non-interest bearing. */
    private void labels()
    {
        p.setProperty("Summary!AH17", "No");
        p.setProperty("Summary!AH16", "Yes");
        p.setProperty("Accounts!B14", "no");
    }

    /**
     * Verifies opening statement amounts, sparse bank positions, category totals and half-cent
     * rounding.
     */
    @Test void categoriesUseStatementOpeningAndPreserveSparseSlots()
    {
        labels();
        p.setProperty("Summary!B21", "Savings");
        p.setProperty("Accounts!B44", "YES");
        for (String key : java.util.List.of("C46", "C47", "F39", "G39"))
            p.setProperty("Accounts!" + key, "30");
        p.setProperty("Accounts!H39", "32.125");
        p.setProperty("Summary!G28", "5");
        p.setProperty("Accounts!X145", "3");
        p.setProperty("Accounts!B149", "No");
        var cells = run().cells();
        var expected = java.util.Map.of("H11", "105", "I11", "68", "J11", "-37", "H16", "30", "I16", "32.125",
                                        "J16", "2.13", "U19", "135", "V19", "100.125");
        expected.forEach(
                (key, value)
                        -> assertEquals(0, cells.get("BalanceStmt!" + key).compareTo(new BigDecimal(value)),
                                        key));
        assertEquals(cells.get("BalanceStmt!U19"), cells.get("BalanceStmt!P12"));
        assertEquals(cells.get("BalanceStmt!V19"), cells.get("BalanceStmt!Q12"));
    }

    /** Rejects duplicate labels and unclassified nonzero amounts, including the tenth slot. */
    @Test void classificationRequiresDistinctLabelsAndMappedBalances()
    {
        assertFalse(run().cells().containsKey("BalanceStmt!P12"));
        labels();
        p.setProperty("Summary!AH16", "NO");
        assertThrows(IllegalArgumentException.class, this::run);
        labels();
        p.setProperty("Accounts!B14", "unknown");
        assertTrue(assertThrows(IllegalArgumentException.class, this::run).getMessage().contains("B14"));
        labels();
        p.setProperty("Summary!G28", "1");
        assertTrue(assertThrows(IllegalArgumentException.class, this::run).getMessage().contains("B149"));
    }

    /**
     * Replaces the basic bank fixture with the consolidated cash example.
     *
     * @throws Exception if the example input cannot be loaded
     */
    private void cashExample() throws Exception
    {
        p.clear();
        try (var input = Files.newBufferedReader(Path.of("examples/cash.txt")))
        {
            p.load(input);
        }
    }

    /**
     * Checks the cash bridge from opening to closing and the effect of clearing on the final
     * reporting day.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @Test void consolidatedCashIncludesOnlyPendingMovementsAtCutoff() throws Exception
    {
        cashExample();
        var cells = run().cells();
        var expected = java.util.Map.of("H15", "90", "I8", "-15", "I9", "8", "I10", "5", "I11", "65", "I12",
                                        "63", "I15", "63", "J15", "-27");
        expected.forEach(
                (key, value)
                        -> assertEquals(0, cells.get("BalanceStmt!" + key).compareTo(new BigDecimal(value)),
                                        key));
        assertEquals(0, cells.get("Accounts!H8").compareTo(cells.get("BalanceStmt!I15")));
        p.setProperty("Ledger!E10", "2026-03-31");
        assertEquals(0, run().cells().get("BalanceStmt!I8").signum());
    }

    /**
     * Verifies transfer and bad-debt exclusions and checks that incomplete classification
     * settings fail.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @Test void excludedMovementsStayOutOfTheCashRegister() throws Exception
    {
        cashExample();
        p.setProperty("Ledger!AJ10", "InternalOut");
        p.setProperty("Ledger!AI11", "InternalIn");
        p.setProperty("Ledger!AJ12", "BadDebt");
        var cells = run().cells();
        assertFalse(cells.containsKey("Outstanding!P41"));
        assertEquals(0, cells.get("BalanceStmt!I15").compareTo(new BigDecimal("65")));
        p.remove("Summary!AB42");
        assertTrue(assertThrows(IllegalArgumentException.class, this::run).getMessage().contains("AB42"));
    }
}
