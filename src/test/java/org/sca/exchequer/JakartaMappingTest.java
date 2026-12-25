package org.sca.exchequer;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Checks the source review against the current template bindings and synthetic journal facts. */
class JakartaMappingTest
{
    private static final Pattern ROW = Pattern.compile("_\\d+$");
    private static final Pattern SLOT = Pattern.compile("\\d+");
    private static final Pattern MONTH = Pattern.compile(String.join("|", WorkbookNames.getMonths().subList(1, 13)));

    /**
     * Collapses repeated positions while retaining the purpose and sheet of each binding.
     * @param fieldName exact symbolic field name
     * @return family identifier used by the mapping table
     */
    private static String identifyFamily(String fieldName)
    {
        String series = ROW.matcher(fieldName).replaceFirst("_n");
        String slots = SLOT.matcher(series).replaceAll("#");
        return MONTH.matcher(slots).replaceAll("Month");
    }

    /**
     * Requires one reviewed disposition for every bound family, including known gaps.
     * @throws IOException if the mapping cannot be read
     * @see WorkbookNames#getBindings()
     */
    @Test void verifyMappingCoverage() throws IOException
    {
        var expected = new TreeSet<String>();
        WorkbookNames.getBindings().forEach((fieldName, binding) ->
        {
            String sheet = binding.substring(0, binding.indexOf('!'));
            expected.add(sheet + "/" + identifyFamily(fieldName));
        });
        var statuses = Set.of("Config", "Request", "Gap", "Review", "Source", "Rule");
        var references = new HashSet<String>();
        var rows = Files.readAllLines(Path.of("docs/jakarta-fields.tsv"));
        for (String row : rows.subList(1, rows.size()))
        {
            String[] columns = row.split("\\t", -1);
            assertEquals(6, columns.length, row);
            for (String column : columns)
                assertFalse(column.isBlank(), row);
            assertTrue(statuses.contains(columns[2]), row);
            assertTrue(expected.remove(columns[0] + "/" + columns[1]), "Duplicate or obsolete row " + row);
            references.add(columns[4]);
        }
        assertTrue(expected.isEmpty(), () -> "Missing mappings " + expected);
        for (String reference : references)
            assertTrue(Files.isRegularFile(Path.of("src/main/java/org/sca/exchequer", reference + ".java")), reference);
    }

    /**
     * Checks the ordinary cash posting convention against the reference ledger.
     * The two positive debit-normal expenses offset a negative bank movement.
     * The credit-normal gift offsets a positive bank movement.
     * @throws IOException if the synthetic report cannot be read
     * @see AccountingSchedules#buildReport
     */
    @Test void verifySingleEconomicSide() throws IOException
    {
        var inputs = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("examples/report.txt")))
        {
            inputs.load(reader);
        }
        var report = AccountingSchedules.buildReport(inputs::getProperty).amounts();
        var rentDebit = new BigDecimal("20");
        var suppliesDebit = new BigDecimal("5");
        var checkingPayment = new BigDecimal("-25");
        var giftCredit = new BigDecimal("8");
        var checkingDeposit = new BigDecimal("8");
        var payment = report.get("Split1Signed_1").add(report.get("Split2Signed_1"));
        assertEquals(0, rentDebit.add(suppliesDebit).negate().compareTo(payment));
        assertEquals(0, checkingPayment.compareTo(payment));
        assertEquals(0, giftCredit.compareTo(report.get("Split1Signed_3")));
        assertEquals(0, checkingDeposit.compareTo(report.get("RevenueDonations")));
        assertEquals(0, new BigDecimal("40").compareTo(report.get("TotalExpenses")));
        assertEquals(0, new BigDecimal("63").compareTo(report.get("ClosingCash")));
        assertEquals(0, new BigDecimal("-29").compareTo(report.get("NetIncome")));
        assertEquals(0, report.get("ReconciliationDifference").signum());
    }
}
