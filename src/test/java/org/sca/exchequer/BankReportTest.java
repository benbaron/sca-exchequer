package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises monthly bank balances, review flags and consolidated cash. */
class BankReportTest
{
    private final Properties inputs = new Properties();

    /**
     * Loads a fresh copy of the example bank properties before each test.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @BeforeEach void loadFixture() throws Exception
    {
        try (var input = Files.newBufferedReader(Path.of("examples/bank.txt")))
        {
            inputs.load(input);
            ExchequerCli.normalizeInputs(inputs);
        }
    }

    /**
     * Recalculates the bank report using the current test inputs.
     *
     * @return bank report calculated from the current fixture
     */
    private BankReport.BankBalances buildReport()
    {
        return BankReport.buildReport(inputs::getProperty);
    }

    /**
     * Compares an Accounts cell numerically so trailing decimal zeros do not affect the
     * assertion.
     *
     * @param cell bank field under test
     * @param amount expected decimal amount as text
     */
    private void assertAmount(String cell, String amount)
    {
        assertEquals(0, buildReport().cells().get(cell).compareTo(new BigDecimal(amount)), cell);
    }

    /**
     * Checks that clearing moves a payment out of pending activity without charging the ledger
     * twice.
     */
    @Test void verifyClearingMovesFromOutstandingToActivity()
    {
        assertAmount("Bank1OpeningPending", "-10");
        assertAmount("Bank1JanuaryPending", "0");
        assertAmount("Bank1FebruaryPending", "-25");
        assertAmount("Bank1FebruaryBook", "65");
        assertAmount("Bank1FebruaryAdjusted", "65");
        assertAmount("Bank1MarchPending", "0");
        assertAmount("Bank1MarchBook", "65");
        assertAmount("Bank1Difference", "0");
        assertAmount("Bank1Review", "0");
        assertTrue(buildReport().warnings().isEmpty());
    }

    /** Keeps the review flag set after a one-cent difference disappears by quarter end. */
    @Test void verifyPriorFailureCannotDisappearAtQuarterEnd()
    {
        inputs.setProperty("Bank1FebruaryStatement", "89.99");
        assertAmount("Bank1FebruaryDifference", "0.01");
        assertAmount("Bank1Difference", "0");
        assertAmount("Bank1Review", "1");
        assertEquals(BigDecimal.ONE, buildReport().cells().get("BankReview_1"));
        assertFalse(buildReport().warnings().isEmpty());
    }

    /** Distinguishes an explicit zero balance from missing input and checks date diagnostics. */
    @Test void verifyZeroIsDistinctFromMissing()
    {
        inputs.remove("Bank1JanuaryStatement");
        assertTrue(assertThrows(IllegalArgumentException.class, this::buildReport)
                           .getMessage()
                           .contains("Bank1JanuaryStatement"));
        inputs.setProperty("Bank1JanuaryStatement", "0");
        assertAmount("Bank1JanuaryDifference", "90");
        inputs.setProperty("LedgerClearingDate_1", "not cashed");
        assertTrue(assertThrows(IllegalArgumentException.class, this::buildReport)
                           .getMessage()
                           .contains("LedgerClearingDate_1"));
    }

    /**
     * Requires a recognized timing label before excluding a movement from current bank
     * activity.
     */
    @Test void verifyRequireExplicitNoncurrentTiming()
    {
        inputs.setProperty("LedgerBankTiming_1", "Future");
        assertThrows(IllegalArgumentException.class, this::buildReport);
        inputs.setProperty("FutureTiming", "Future");
        assertAmount("Bank1FebruaryPending", "0");
    }

    /**
     * Checks that a later bank slot applies an opening reversal once and warns about the
     * template discrepancy.
     */
    @Test void verifySeparateBankAndSingleOpeningReversal()
    {
        inputs.setProperty("AccountName_2", "Reserve");
        inputs.setProperty("Bank2InitialStatement", "500");
        inputs.setProperty("Bank2InitialBook", "490");
        for (String month : WorkbookNames.getMonths().subList(1, 4))
            inputs.setProperty("Bank2" + month + "Statement", "500");
        inputs.setProperty("CarryAccount_2", "Reserve");
        inputs.setProperty("CarryAmount_2", "-10");
        inputs.setProperty("CarryReversalDate_2", "2026-02-01");
        assertAmount("Bank2JanuaryBook", "490");
        assertAmount("Bank2FebruaryBook", "500");
        assertAmount("Bank2Difference", "0");
        assertAmount("Bank1Difference", "0");
        assertTrue(buildReport().warnings().stream().anyMatch(warning -> warning.contains("once")));
    }

    /**
     * Verifies that an issued, cleared payment changes back only when the reversal takes
     * effect.
     */
    @Test void verifyClearedPaymentReversesOnlyOnReversalDate()
    {
        inputs.setProperty("LedgerClearingDate_1", "2026-02-28");
        inputs.setProperty("LedgerReversalDate_1", "2026-03-31");
        inputs.setProperty("Bank1FebruaryStatement", "65");
        inputs.setProperty("Bank1MarchStatement", "90");
        assertAmount("Bank1FebruaryBook", "65");
        assertAmount("Bank1MarchBook", "90");
        assertAmount("Bank1Review", "0");
        inputs.remove("LedgerClearingDate_1");
        assertThrows(IllegalArgumentException.class, this::buildReport);
    }

    /** Checks quarter-specific statement columns and account routing. */
    @Test void verifyEveryQuarterUsesItsOwnMonthAndBank()
    {
        inputs.setProperty("ReportingQuarter", "4");
        for (String month : WorkbookNames.getMonths().subList(4, 13))
            inputs.setProperty("Bank1" + month + "Statement", "65");
        assertAmount("Bank1DecemberDifference", "0");
        inputs.setProperty("LedgerAccount_1", "Unknown");
        assertThrows(IllegalArgumentException.class, this::buildReport);
    }

    /**
     * Ensures equal and opposite discrepancies retain both review flags even when their sum is
     * zero.
     */
    @Test void verifyOffsettingDifferencesKeepBothFlagsAndOriginalBankSlots()
    {
        inputs.setProperty("Bank1MarchStatement", "64");
        inputs.setProperty("AccountName_9", "Savings");
        for (String fieldName : java.util.List.of("Bank9InitialStatement", "Bank9InitialBook",
                                                  "Bank9JanuaryStatement", "Bank9FebruaryStatement"))
            inputs.setProperty(fieldName, "10");
        inputs.setProperty("Bank9MarchStatement", "11");
        var cells = buildReport().cells();
        assertEquals(1, cells.get("BankDifference_1").signum());
        assertEquals(-1, cells.get("BankDifference_9").signum());
        assertEquals(0, cells.get("AllBanksDifference").signum());
        assertEquals(BigDecimal.ONE, cells.get("BankReview_1"));
        assertEquals(BigDecimal.ONE, cells.get("BankReview_9"));
        assertFalse(cells.containsKey("BankClosing_2"));
        assertEquals(0, cells.get("BankClosing_9").compareTo(new BigDecimal("11")));
    }

    /** Checks the adjusted Bank4ReportedBalance link while retaining the original statement amount. */
    @Test void verifyFourthBankShowsTemplateAdjustmentWithoutChangingStatement()
    {
        inputs.setProperty("AccountName_4", inputs.remove("AccountName_1").toString());
        for (String field : java.util.List.of("InitialStatement", "InitialBook", "JanuaryStatement",
                                              "FebruaryStatement", "MarchStatement"))
            inputs.setProperty("Bank4" + field, inputs.remove("Bank1" + field).toString());
        inputs.remove("LedgerClearingDate_1");
        inputs.setProperty("Bank4MarchStatement", "90");
        var report = buildReport();
        assertAmount("Bank4MarchStatement", "90");
        assertAmount("Bank4ReportedBalance", "65");
        assertEquals(report.cells().get("Bank4ReportedBalance"), report.cells().get("BankClosing_4"));
        assertTrue(report.warnings().stream().anyMatch(warning -> warning.contains("Bank4ReportedBalance")));
    }

    /**
     * Verifies that monthly undeposited activity does not overwrite the independent UndepositedReportedBalance
     * literal.
     */
    @Test void verifyUndepositedActivityStaysSeparateFromReportedBalance()
    {
        inputs.setProperty("AccountName_10", "Undeposited");
        inputs.setProperty("CarryAccount_2", "Undeposited");
        inputs.setProperty("CarryAmount_2", "12");
        inputs.setProperty("CarryClearingDate_2", "2026-02-01");
        inputs.setProperty("LedgerAccount_2", "Undeposited");
        inputs.setProperty("LedgerIssueDate_2", "2026-01-31");
        inputs.setProperty("LedgerBankTiming_2", "Now");
        inputs.setProperty("Split1Amount_2", "8");
        inputs.setProperty("LedgerClearingDate_2", "2026-03-31");
        assertAmount("UndepositedJanuaryBook", "20");
        assertAmount("UndepositedJanuaryStatement", "8");
        assertAmount("UndepositedFebruaryStatement", "20");
        assertAmount("UndepositedMarchStatement", "12");
        var cells = buildReport().cells();
        assertEquals(0, cells.get("BankClosing_10").signum());
        assertEquals(0, cells.get("AllBanksClosing").compareTo(new BigDecimal("65")));
        inputs.setProperty("UndepositedReportedBalance", "4");
        assertEquals(0, buildReport().cells().get("AllBanksClosing").compareTo(new BigDecimal("69")));
        assertFalse(buildReport().cells().containsKey("BankDifference_10"));
    }

    /** Checks that a September reversal removes the opening amount through December. */
    @Test void verifyReversalRemovesOpeningFundsInSeptember()
    {
        inputs.clear();
        inputs.setProperty("ReportingYear", "2026");
        inputs.setProperty("ReportingQuarter", "4");
        inputs.setProperty("CurrentTiming", "Now");
        inputs.setProperty("AccountName_10", "Cash");
        inputs.setProperty("CarryAccount_20", "Cash");
        inputs.setProperty("CarryAmount_20", "15");
        inputs.setProperty("CarryReversalDate_20", "2026-09-30");
        assertAmount("UndepositedAugustPending", "15");
        assertAmount("UndepositedSeptemberBook", "0");
        assertAmount("UndepositedDecemberBook", "0");
        var cells = buildReport().cells();
        assertEquals(0, cells.get("UndepositedRemainingSeptember").signum());
        assertEquals(0, cells.get("UndepositedRemainingDecember").signum());
    }

    /** Supplies distinct interest labels and marks the first bank as non-interest bearing. */
    private void configureLabels()
    {
        inputs.setProperty("InterestNo", "No");
        inputs.setProperty("InterestYes", "Yes");
        inputs.setProperty("Bank1InterestFlag", "no");
    }

    /**
     * Verifies opening statement amounts, sparse bank positions, category totals and half-cent
     * rounding.
     */
    @Test void verifyCategoriesUseStatementOpeningAndPreserveSparseSlots()
    {
        configureLabels();
        inputs.setProperty("AccountName_3", "Savings");
        inputs.setProperty("Bank3InterestFlag", "YES");
        for (String fieldName : java.util.List.of("Bank3InitialStatement", "Bank3InitialBook",
                                                  "Bank3JanuaryStatement", "Bank3FebruaryStatement"))
            inputs.setProperty(fieldName, "30");
        inputs.setProperty("Bank3MarchStatement", "32.125");
        inputs.setProperty("AccountOpening_10", "5");
        inputs.setProperty("UndepositedReportedBalance", "3");
        inputs.setProperty("UndepositedInterestFlag", "No");
        var cells = buildReport().cells();
        var expected = java.util.Map.of("OpeningNonInterestCash", "105", "ClosingNonInterestCash", "68",
                                        "ChangeNonInterestCash", "-37", "OpeningInterestBearingCash", "30",
                                        "ClosingInterestBearingCash", "32.125", "ChangeInterestBearingCash",
                                        "2.13", "AllBanksOpening", "135", "AllBanksClosing", "100.125");
        expected.forEach(
                (fieldName,
                 value) -> assertEquals(0, cells.get(fieldName).compareTo(new BigDecimal(value)), fieldName));
        assertEquals(cells.get("AllBanksOpening"), cells.get("OpeningBankTotal"));
        assertEquals(cells.get("AllBanksClosing"), cells.get("ClosingBankTotal"));
    }

    /** Rejects duplicate labels and unclassified nonzero amounts, including the tenth slot. */
    @Test void verifyClassificationRequiresDistinctLabelsAndMappedBalances()
    {
        assertFalse(buildReport().cells().containsKey("OpeningBankTotal"));
        configureLabels();
        inputs.setProperty("InterestYes", "NO");
        assertThrows(IllegalArgumentException.class, this::buildReport);
        configureLabels();
        inputs.setProperty("Bank1InterestFlag", "unknown");
        assertTrue(assertThrows(IllegalArgumentException.class, this::buildReport)
                           .getMessage()
                           .contains("Bank1InterestFlag"));
        configureLabels();
        inputs.setProperty("AccountOpening_10", "1");
        assertTrue(assertThrows(IllegalArgumentException.class, this::buildReport)
                           .getMessage()
                           .contains("UndepositedInterestFlag"));
    }

    /**
     * Replaces the basic bank fixture with the consolidated cash example.
     *
     * @throws Exception if the example input cannot be loaded
     */
    private void loadCashExample() throws Exception
    {
        inputs.clear();
        try (var input = Files.newBufferedReader(Path.of("examples/cash.txt")))
        {
            inputs.load(input);
            ExchequerCli.normalizeInputs(inputs);
        }
    }

    /**
     * Checks the cash bridge from opening to closing and the effect of clearing on the final
     * reporting day.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @Test void verifyConsolidatedCashIncludesOnlyPendingMovementsAtCutoff() throws Exception
    {
        loadCashExample();
        var cells = buildReport().cells();
        var expected = java.util.Map.of("OpeningCash", "90", "ClosingOutstandingPayments", "-15",
                                        "ClosingPendingChecks", "8", "ClosingPendingCash", "5",
                                        "ClosingNonInterestCash", "65", "ClosingCashSubtotal", "63",
                                        "ClosingCash", "63", "ChangeCash", "-27");
        expected.forEach(
                (fieldName,
                 value) -> assertEquals(0, cells.get(fieldName).compareTo(new BigDecimal(value)), fieldName));
        assertEquals(0, cells.get("Bank1MarchBook").compareTo(cells.get("ClosingCash")));
        inputs.setProperty("LedgerClearingDate_2", "2026-03-31");
        assertEquals(0, buildReport().cells().get("ClosingOutstandingPayments").signum());
    }

    /**
     * Verifies transfer and bad-debt exclusions and checks that incomplete classification
     * settings fail.
     *
     * @throws Exception if the example input cannot be loaded
     */
    @Test void verifyExcludedMovementsStayOutOfTheCashRegister() throws Exception
    {
        loadCashExample();
        inputs.setProperty("Split1Expense_2", "InternalOut");
        inputs.setProperty("Split1Revenue_3", "InternalIn");
        inputs.setProperty("Split1Expense_4", "BadDebt");
        var cells = buildReport().cells();
        assertFalse(cells.containsKey("RegisterSourceRow_1"));
        assertEquals(0, cells.get("ClosingCash").compareTo(new BigDecimal("65")));
        inputs.remove("ExpenseLabelBadDebt");
        assertTrue(assertThrows(IllegalArgumentException.class, this::buildReport)
                           .getMessage()
                           .contains("ExpenseLabelBadDebt"));
    }

    /** Verifies that both posting paths resolve account names consistently. */
    @Test void verifyAccountResolutionForOpeningAndLedgerEntries()
    {
        var expectedBalances = buildReport().cells();
        inputs.setProperty("CarryAccount_1", "  CHECKING ");
        inputs.setProperty("LedgerAccount_1", " checking  ");
        assertEquals(expectedBalances, buildReport().cells());
    }
}
