package org.sca.exchequer;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class BankReportTest {
    private final Properties p=new Properties();

    @BeforeEach void setup() throws Exception {
        try (var input=Files.newBufferedReader(Path.of("examples/bank.txt"))) {
            p.load(input);
        }
    }

    private BankReport.Report run() { return BankReport.read(p::getProperty); }

    private void expect(String cell, String amount) {
        assertEquals(0,run().cells().get("Accounts!"+cell).compareTo(new BigDecimal(amount)),cell);
    }

    @Test void clearingMovesFromOutstandingToActivity() {
        expect("E10","-10");
        expect("F10","0");
        expect("G10","-25");
        expect("G8","65");
        expect("G11","65");
        expect("H10","0");
        expect("H8","65");
        expect("X12","0");
        expect("X13","0");
        assertTrue(run().warnings().isEmpty());
    }

    @Test void priorFailureCannotDisappearAtQuarterEnd() {
        p.setProperty("Accounts!G9","89.99");
        expect("G12","0.01");
        expect("X12","0");
        expect("X13","1");
        assertFalse(run().warnings().isEmpty());
    }

    @Test void zeroIsDistinctFromMissing() {
        p.remove("Accounts!F9");
        assertTrue(assertThrows(IllegalArgumentException.class,this::run).getMessage().contains("F9"));
        p.setProperty("Accounts!F9","0");
        expect("F12","90");
        p.setProperty("Ledger!E9","not cashed");
        assertTrue(assertThrows(IllegalArgumentException.class,this::run).getMessage().contains("E9"));
    }

    @Test void requireExplicitNoncurrentTiming() {
        p.setProperty("Ledger!K9","Future");
        assertThrows(IllegalArgumentException.class,this::run);
        p.setProperty("Summary!AE26","Future");
        expect("G10","0");
    }

    @Test void separateBankAndSingleOpeningReversal() {
        p.setProperty("Summary!B20","Reserve");
        p.setProperty("Accounts!C31","500");
        p.setProperty("Accounts!C32","490");
        for (String col : new String[]{"F","G","H"}) p.setProperty("Accounts!"+col+"24","500");
        p.setProperty("Outstanding!J15","Reserve");
        p.setProperty("Outstanding!K15","-10");
        p.setProperty("Outstanding!L15","2026-02-01");
        expect("F23","490");
        expect("G23","500");
        expect("X27","0");
        expect("X12","0");
        assertTrue(run().warnings().stream().anyMatch(s -> s.contains("once")));
    }

    @Test void clearedPaymentReversesOnlyOnReversalDate() {
        p.setProperty("Ledger!E9","2026-02-28");
        p.setProperty("Ledger!Q9","2026-03-31");
        p.setProperty("Accounts!G9","65");
        p.setProperty("Accounts!H9","90");
        expect("G8","65");
        expect("H8","90");
        expect("X13","0");
        p.remove("Ledger!E9");
        assertThrows(IllegalArgumentException.class,this::run);
    }

    @Test void everyQuarterUsesItsOwnMonthAndBank() {
        p.setProperty("Summary!H7","4");
        for (char c='I';c<='Q';c++) p.setProperty("Accounts!"+c+"9","65");
        expect("Q12","0");
        p.setProperty("Ledger!J9","Unknown");
        assertThrows(IllegalArgumentException.class,this::run);
    }
}
