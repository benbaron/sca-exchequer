package org.sca.exchequer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks reporting status independently of the financial review. */
class ConsolidatedReportTest
{
    private final Properties input = new Properties();

    /**
     * Extends the first-quarter example through the April clearance of the outstanding payment.
     * @throws IOException if the example is unavailable
     */
    @BeforeEach void load() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/consolidated.txt")))
        {
            input.load(reader);
        }
        Main.normalize(input);
        for (int month = 4; month <= 12; month++)
            input.setProperty("Bank1" + WorkbookNames.months().get(month) + "Statement", "50");
    }

    /** A balanced interim report still needs a year-end calculation. */
    @Test void interim()
    {
        input.setProperty("ReportingQuarter", "3");
        var result = ConsolidatedReport.render(input::getProperty);
        assertTrue(result.lines().contains("WorkbookReportStatus\tIncomplete"));
        assertTrue(result.lines().contains("LastBookReviewDate\t2026-02-14"));
        assertEquals(0, result.amounts().get("ReconciliationDifference").signum());
        assertEquals(0, result.amounts().get("ConsolidatedDifference").signum());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("ReportingQuarter")));
    }

    /** A final period retains both financial differences and the bank finding. */
    @Test void finalWithDifference()
    {
        input.setProperty("ReportingQuarter", "4");
        input.setProperty("Bank1DecemberStatement", "50.01");
        var result = ConsolidatedReport.render(input::getProperty);
        assertTrue(result.lines().contains("WorkbookReportStatus\tFINAL"));
        for (String key : new String[]{"ReconciliationDifference", "ConsolidatedDifference"})
        {
            assertEquals("0.01", result.amounts().get(key).toPlainString());
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains(key)));
        }
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Bank1DecemberDifference")));
    }

    /** A missing review date remains blank and does not inherit a signature date. */
    @Test void missingReview()
    {
        input.remove("LastBookReviewDate");
        input.setProperty("ExchequerSignedDate", "2026-04-01");
        var result = ConsolidatedReport.render(input::getProperty);
        assertTrue(result.lines().contains("LastBookReviewDate\t"));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("LastBookReviewDate")));
    }
}
