package org.sca.exchequer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises synthetic contact, membership and certification records. */
class OfficersTest
{
    private final Properties inputs = new Properties();

    /**
     * Reads the unsigned sample and adds test-only signature markers.
     * @throws IOException if the example is unavailable
     */
    @BeforeEach void load() throws IOException
    {
        try (var reader = Files.newBufferedReader(Path.of("examples/submission.txt")))
        {
            inputs.load(reader);
        }
        for (String role : new String[]{"Exchequer", "Seneschal"})
        {
            inputs.setProperty(role + "Signature", "test-only-marker");
            inputs.setProperty(role + "SignedDate", "2026-04-01");
        }
    }

    /**
     * Runs the full submission review without disclosing contact or signature values.
     * @param expected expected command exit code
     * @return captured diagnostics
     */
    private String submission(int expected)
    {
        var bytes = new ByteArrayOutputStream();
        var status = Main.validate(inputs, new PrintStream(bytes), true);
        var text = bytes.toString();
        assertEquals(expected, status, text);
        for (String value : new String[]{"test-only-marker", "Example Treasurer", "00123", "@example.org"})
            assertFalse(text.contains(value));
        return text;
    }

    /** Verifies the Exchequer record feeds the committee and balance statement. */
    @Test void sharedRecord()
    {
        inputs.setProperty("ExchequerLegalName", "New Officer");
        var result = Officers.read(inputs::getProperty);
        assertEquals("Exchequer: New Officer", result.headings().get("ExchequerCaption"));
        assertEquals("New Officer", result.headings().get("CommitteeExchequerName"));
        assertEquals("00123", result.headings().get("CommitteeExchequerMembership"));
        assertEquals("The Shire of Example Vale", result.headings().get("BranchHeading"));
        assertEquals(2, result.roster().stream().filter(line -> line.contains("New Officer")).count());
        assertTrue(submission(0).contains("Manual review"));
    }

    /** Signature omissions and a financial discrepancy must appear in the same review. */
    @Test void combinedFindings()
    {
        inputs.remove("ExchequerSignature");
        inputs.remove("SeneschalSignedDate");
        inputs.setProperty("Bank1MarchStatement", "65.01");
        var messages = submission(2);
        assertTrue(messages.contains("ExchequerSignature"));
        assertTrue(messages.contains("SeneschalSignedDate"));
        assertTrue(messages.contains("ReconciliationDifference"));
    }

    /** Open membership has no required extra slots. Listed officers prompt a roster review. */
    @Test void policy()
    {
        inputs.keySet().removeIf(key -> key.toString().startsWith("CommitteeMember"));
        assertTrue(submission(1).contains("CommitteeSetup"));
        inputs.setProperty("CommitteeSetup", "Open");
        submission(0);
        inputs.setProperty("CommitteeMember18LegalName", "Last Officer");
        assertTrue(submission(1).contains("CommitteeMember18Title"));
    }

    /** The inclusive cutoff handles membership expiry and signing dates separately. */
    @Test void dates()
    {
        inputs.setProperty("ExchequerExpiry", "2026-03-31");
        submission(0);
        inputs.setProperty("ExchequerExpiry", "2026-03-30");
        inputs.setProperty("SeneschalSignedDate", "2026-03-01");
        var messages = submission(1);
        assertTrue(messages.contains("ExchequerExpiry"));
        assertTrue(messages.contains("SeneschalSignedDate"));
        inputs.setProperty("Deputy1Expiry", "2026-02-30");
        assertTrue(submission(2).contains("Deputy1Expiry"));
    }

    /** Branch location selects the correct corporate entity across spelling variants. */
    @Test void locations()
    {
        inputs.setProperty("BranchLocation", "new york");
        assertTrue(Officers.read(inputs::getProperty).headings().get("ReportingEntity").contains("NEW YORK"));
        inputs.setProperty("BranchLocation", "British Columbia");
        submission(0);
        inputs.setProperty("BranchLocation", "Unknown");
        assertTrue(submission(2).contains("BranchLocation"));
    }
}
