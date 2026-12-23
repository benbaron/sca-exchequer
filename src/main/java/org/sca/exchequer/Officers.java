package org.sca.exchequer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;

import static org.sca.exchequer.ReturnValidation.FindingLevel.ERROR;
import static org.sca.exchequer.ReturnValidation.FindingLevel.REVIEW;

/** Branch identity and officer records shared by the roster and submission review. */
final class Officers
{
    private static final String OPEN = "The Financial Committee consists of the Seneschal, Exchequer, "
            + "and all paid members in good standing present at a business meeting.";
    private static final String LISTED = "The Financial Committee consists of the Seneschal, Exchequer, "
            + "and other officers specified below.";
    private static final List<String> IDENTITY = List.of("LegalName", "SocietyName", "Membership", "Expiry");
    private static final List<String> CONTACT = List.of("Address", "City", "Region", "PostalCode", "Country",
            "Phone", "PersonalEmail", "OfficeEmail");
    private static final Map<String, String> ENTITIES = loadEntities();
    private final AccountingSchedules input;
    private final LocalDate cutoff;
    private final Set<ReturnValidation.ValidationFinding> findings = new LinkedHashSet<>();
    private final List<String> lines = new ArrayList<>();
    private final Map<String, String> derived = new LinkedHashMap<>();

    /**
     * Captures the report period used for membership review.
     * @param source named officer inputs
     */
    private Officers(Function<String, String> source)
    {
        input = new AccountingSchedules(source);
        cutoff = YearMonth.of(input.reportingYear, input.reportingQuarter * 3).atEndOfMonth();
    }

    /**
     * Resolves the template's location lookup with ordinary or nonbreaking spaces.
     * @return case-insensitive reporting entity names by location
     */
    private static Map<String, String> loadEntities()
    {
        var result = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        try (var reader = new BufferedReader(new InputStreamReader(
                     Objects.requireNonNull(Officers.class.getResourceAsStream("/entities.tsv")),
                     StandardCharsets.UTF_8)))
        {
            String line;
            while ((line = reader.readLine()) != null)
            {
                String[] pair = line.split("\t", 2);
                result.put(pair[0].replace('\u00a0', ' '), pair[1].toUpperCase(Locale.ROOT));
            }
        }
        catch (IOException exception)
        {
            throw new UncheckedIOException(exception);
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Keeps contact data separate from findings that can appear in validation logs.
     * @param headings named values derived from the branch and officer records
     * @param roster tab-separated officer and committee records
     * @param findings field-level checks, excluding actual signature and contact values
     */
    record OfficerRoster(Map<String, String> headings, List<String> roster,
                         List<ReturnValidation.ValidationFinding> findings)
    {
    }

    /**
     * Builds both officer lists and the signature captions from one Exchequer record.
     * @param source named branch and personnel fields
     * @return roster, derived captions and review findings
     */
    static OfficerRoster buildRoster(Function<String, String> source)
    {
        var report = new Officers(source);
        report.validateBranch();
        report.collectOfficers();
        report.validateCertification("Exchequer");
        report.validateCertification("Seneschal");
        return new OfficerRoster(Collections.unmodifiableMap(report.derived), List.copyOf(report.lines),
                          List.copyOf(report.findings));
    }

    /**
     * Checks a named field without including its contents in the finding.
     * @param fieldName source field
     * @param level consequence of a missing entry
     */
    private void requireField(String fieldName, ReturnValidation.FindingLevel level)
    {
        if (input.readText(fieldName).isBlank())
            findings.add(new ReturnValidation.ValidationFinding(level, fieldName, "Missing entry"));
    }

    /**
     * Parses a supplied date without treating a malformed entry as evidence of signing.
     * @param fieldName date field
     * @return date or null when absent or invalid
     */
    private LocalDate readDate(String fieldName)
    {
        try
        {
            return input.readDate(fieldName);
        }
        catch (IllegalArgumentException exception)
        {
            findings.add(new ReturnValidation.ValidationFinding(ERROR, fieldName, "Expected a valid date"));
            return null;
        }
    }

    /** Derives the shared statement headers and checks the committee policy selection. */
    private void validateBranch()
    {
        for (String fieldName : List.of("BranchType", "BranchKingdom", "BranchLocation", "BranchName",
                                        "BranchCurrency", "CommitteeSetup"))
            requireField(fieldName, ERROR);
        String location = input.readText("BranchLocation").replace('\u00a0', ' ').strip();
        String entity = ENTITIES.get(location);
        if (!location.isEmpty() && entity == null)
            findings.add(new ReturnValidation.ValidationFinding(ERROR, "BranchLocation",
                                                                "Unknown reporting location"));
        derived.put("ReportingEntity", Objects.requireNonNullElse(entity, ""));
        derived.put("BranchHeading",
                    "The " + input.readText("BranchType") + " of " + input.readText("BranchName"));
        derived.put("OfficerHeading",
                    input.reportingYear + " Q" + input.reportingQuarter + " EXCHEQUER & DEPUTY EXCHEQUERS");
        derived.put("CommitteeHeading", "FINANCIAL COMMITTEE MEMBERSHIP AS OF Q" + input.reportingQuarter +
                                                ", " + input.reportingYear);
        String setup = input.readText("CommitteeSetup");
        if (!setup.isBlank() && !setup.equalsIgnoreCase("Open") && !setup.equalsIgnoreCase("Listed")
                && !setup.equalsIgnoreCase(OPEN) && !setup.equalsIgnoreCase(LISTED))
            findings.add(new ReturnValidation.ValidationFinding(REVIEW, "CommitteeSetup",
                                                                "Confirm the branch financial policy"));
    }

    /** Includes all entered slots even when earlier optional slots are empty. */
    private void collectOfficers()
    {
        lines.add(AccountingRegisters.formatRow("BranchKingdom", input.readText("BranchKingdom")));
        lines.add(AccountingRegisters.formatRow("BranchCurrency", input.readText("BranchCurrency")));
        lines.add(AccountingRegisters.formatRow("CommitteeSetup", input.readText("CommitteeSetup")));
        lines.add(AccountingRegisters.formatRow("Group", "Title", "LegalName", "SocietyName", "Membership",
                                                "Expiry", "Address", "City", "Region", "PostalCode",
                                                "Country", "Phone", "PersonalEmail", "OfficeEmail"));
        validateAndAppendOfficer("Exchequer", true, false);
        for (int deputyNumber = 1; deputyNumber <= 3; deputyNumber++)
        {
            String deputy = "Deputy" + deputyNumber;
            if (hasOfficerData(deputy, true))
                validateAndAppendOfficer(deputy, true, true);
        }
        validateAndAppendOfficer("Seneschal", false, false);
        for (String field : IDENTITY)
        {
            String name = field.equals("LegalName") ? "Name" : field;
            derived.put("CommitteeExchequer" + name, input.readText("Exchequer" + field));
        }
        lines.add(AccountingRegisters.formatRow(
                "Committee", "Exchequer", derived.get("CommitteeExchequerName"),
                derived.get("CommitteeExchequerSocietyName"), derived.get("CommitteeExchequerMembership"),
                readDate("ExchequerExpiry"), "", "", "", "", "", "", "", ""));
        boolean hasListedMembers = false;
        for (int memberNumber = 1; memberNumber <= 18; memberNumber++)
        {
            String member = "CommitteeMember" + memberNumber;
            if (hasOfficerData(member, false))
            {
                validateAndAppendOfficer(member, false, true);
                hasListedMembers = true;
            }
        }
        String setup = input.readText("CommitteeSetup");
        if (!hasListedMembers && (setup.equalsIgnoreCase("Listed") || setup.equalsIgnoreCase(LISTED)))
            findings.add(new ReturnValidation.ValidationFinding(REVIEW, "CommitteeSetup",
                                                                "Confirm the list of additional officers"));
    }

    /**
     * Checks for even partially completed optional roles.
     * @param prefix numbered role
     * @param contact whether the role includes contact fields
     * @return true if any applicable field has a value
     */
    private boolean hasOfficerData(String prefix, boolean contact)
    {
        return !input.readText(prefix + "Title").isBlank() ||
               IDENTITY.stream().anyMatch(field -> !input.readText(prefix + field).isBlank()) ||
               (contact && CONTACT.stream().anyMatch(field -> !input.readText(prefix + field).isBlank()));
    }

    /**
     * Adds one officer record and checks membership as of the end of the reporting quarter.
     * @param prefix source role or numbered slot
     * @param contact include the Exchequers contact columns
     * @param optional whether the slot requires an entered title
     */
    private void validateAndAppendOfficer(String prefix, boolean contact, boolean optional)
    {
        String title = optional ? input.readText(prefix + "Title") : prefix;
        if (optional)
            requireField(prefix + "Title", REVIEW);
        requireField(prefix + "LegalName", ERROR);
        requireField(prefix + "Membership", REVIEW);
        requireField(prefix + "Expiry", REVIEW);
        if (contact)
            requireField(prefix + "OfficeEmail", REVIEW);
        var expiry = readDate(prefix + "Expiry");
        if (expiry != null && expiry.isBefore(cutoff))
            findings.add(new ReturnValidation.ValidationFinding(REVIEW, prefix + "Expiry",
                                                                "Membership expires before quarter end"));
        var rosterRow = new ArrayList<Object>();
        rosterRow.add(contact ? "Exchequers" : "Committee");
        rosterRow.add(title);
        rosterRow.add(input.readText(prefix + "LegalName"));
        rosterRow.add(input.readText(prefix + "SocietyName"));
        rosterRow.add(input.readText(prefix + "Membership"));
        rosterRow.add(expiry);
        for (String fieldName : CONTACT)
            rosterRow.add(contact ? input.readText(prefix + fieldName) : "");
        lines.add(AccountingRegisters.formatRow(rosterRow.toArray()));
    }

    /**
     * Checks for recorded evidence only. Signature authenticity requires human review.
     * @param role signing office
     */
    private void validateCertification(String role)
    {
        String name = role.equals("Exchequer") ? derived.get("CommitteeExchequerName")
                : input.readText("SeneschalLegalName");
        derived.put(role + "Caption", role + ": " + name);
        requireField(role + "Signature", ERROR);
        String fieldName = role + "SignedDate";
        requireField(fieldName, ERROR);
        var signed = readDate(fieldName);
        if (signed != null && signed.isBefore(cutoff))
            findings.add(new ReturnValidation.ValidationFinding(REVIEW, fieldName,
                                                                "Signature predates quarter end"));
    }
}
