package org.sca.exchequer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;

import static org.sca.exchequer.Validation.Level.ERROR;
import static org.sca.exchequer.Validation.Level.REVIEW;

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
    private static final Map<String, String> ENTITIES = entities();
    private final Schedules input;
    private final LocalDate cutoff;
    private final Set<Validation.Finding> findings = new LinkedHashSet<>();
    private final List<String> lines = new ArrayList<>();
    private final Map<String, String> derived = new LinkedHashMap<>();

    /**
     * Captures the report period used for membership review.
     * @param source named officer inputs
     */
    private Officers(Function<String, String> source)
    {
        input = new Schedules(source);
        cutoff = YearMonth.of(input.year, input.quarter * 3).atEndOfMonth();
    }

    /**
     * Resolves the template's location lookup with ordinary or nonbreaking spaces.
     * @return case-insensitive reporting entity names by location
     */
    private static Map<String, String> entities()
    {
        var result = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(Officers.class.getResourceAsStream("/entities.tsv")), StandardCharsets.UTF_8)))
        {
            String line;
            while ((line = reader.readLine()) != null)
            {
                String[] pair = line.split("\t", 2);
                result.put(pair[0].replace('\u00a0', ' '), pair[1].toUpperCase(Locale.ROOT));
            }
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Keeps contact data separate from findings that can appear in validation logs.
     * @param headings named values derived from the branch and officer records
     * @param roster tab-separated officer and committee records
     * @param findings field-level checks, excluding actual signature and contact values
     */
    record Result(Map<String, String> headings, List<String> roster, List<Validation.Finding> findings)
    {
    }

    /**
     * Builds both officer lists and the signature captions from one Exchequer record.
     * @param source named branch and personnel fields
     * @return roster, derived captions and review findings
     */
    static Result read(Function<String, String> source)
    {
        var report = new Officers(source);
        report.branch();
        report.people();
        report.certification("Exchequer");
        report.certification("Seneschal");
        return new Result(Collections.unmodifiableMap(report.derived), List.copyOf(report.lines),
                          List.copyOf(report.findings));
    }

    /**
     * Checks a named field without including its contents in the finding.
     * @param key source field
     * @param level consequence of a missing entry
     */
    private void require(String key, Validation.Level level)
    {
        if (input.text(key).isBlank())
            findings.add(new Validation.Finding(level, key, "Missing entry"));
    }

    /**
     * Parses a supplied date without treating a malformed entry as evidence of signing.
     * @param key date field
     * @return date or null when absent or invalid
     */
    private LocalDate date(String key)
    {
        try
        {
            return input.checkedDate(key);
        }
        catch (IllegalArgumentException e)
        {
            findings.add(new Validation.Finding(ERROR, key, "Expected a valid date"));
            return null;
        }
    }

    /** Derives the shared statement headers and checks the committee policy selection. */
    private void branch()
    {
        for (String key : List.of("BranchType", "BranchKingdom", "BranchLocation", "BranchName", "BranchCurrency",
                                  "CommitteeSetup"))
            require(key, ERROR);
        String location = input.text("BranchLocation").replace('\u00a0', ' ').strip();
        String entity = ENTITIES.get(location);
        if (!location.isEmpty() && entity == null)
            findings.add(new Validation.Finding(ERROR, "BranchLocation", "Unknown reporting location"));
        derived.put("ReportingEntity", Objects.requireNonNullElse(entity, ""));
        derived.put("BranchHeading", "The " + input.text("BranchType") + " of " + input.text("BranchName"));
        derived.put("OfficerHeading", input.year + " Q" + input.quarter + " EXCHEQUER & DEPUTY EXCHEQUERS");
        derived.put("CommitteeHeading", "FINANCIAL COMMITTEE MEMBERSHIP AS OF Q" + input.quarter + ", " + input.year);
        String setup = input.text("CommitteeSetup");
        if (!setup.isBlank() && !setup.equalsIgnoreCase("Open") && !setup.equalsIgnoreCase("Listed")
                && !setup.equalsIgnoreCase(OPEN) && !setup.equalsIgnoreCase(LISTED))
            findings.add(new Validation.Finding(REVIEW, "CommitteeSetup", "Confirm the branch financial policy"));
    }

    /** Includes all entered slots even when earlier optional slots are empty. */
    private void people()
    {
        lines.add(Registers.row("BranchKingdom", input.text("BranchKingdom")));
        lines.add(Registers.row("BranchCurrency", input.text("BranchCurrency")));
        lines.add(Registers.row("CommitteeSetup", input.text("CommitteeSetup")));
        lines.add(Registers.row("Group", "Title", "LegalName", "SocietyName", "Membership", "Expiry",
                "Address", "City", "Region", "PostalCode", "Country", "Phone", "PersonalEmail", "OfficeEmail"));
        person("Exchequer", true, false);
        for (int i = 1; i <= 3; i++)
            person("Deputy" + i, true, true);
        person("Seneschal", false, false);
        for (String field : IDENTITY)
        {
            String name = field.equals("LegalName") ? "Name" : field;
            derived.put("CommitteeExchequer" + name, input.text("Exchequer" + field));
        }
        lines.add(Registers.row("Committee", "Exchequer", derived.get("CommitteeExchequerName"),
                derived.get("CommitteeExchequerSocietyName"), derived.get("CommitteeExchequerMembership"),
                date("ExchequerExpiry"), "", "", "", "", "", "", "", ""));
        boolean listed = false;
        for (int i = 1; i <= 18; i++)
            listed |= person("CommitteeMember" + i, false, true);
        String setup = input.text("CommitteeSetup");
        if (!listed && (setup.equalsIgnoreCase("Listed") || setup.equalsIgnoreCase(LISTED)))
            findings.add(new Validation.Finding(REVIEW, "CommitteeSetup", "Confirm the list of additional officers"));
    }

    /**
     * Adds one officer record and checks membership as of the end of the reporting quarter.
     * @param prefix source role or numbered slot
     * @param contact include the Exchequers contact columns
     * @param optional skip a completely blank slot
     * @return true for a populated or mandatory role
     */
    private boolean person(String prefix, boolean contact, boolean optional)
    {
        var fields = new ArrayList<>(IDENTITY);
        if (contact)
            fields.addAll(CONTACT);
        String title = optional ? input.text(prefix + "Title") : prefix;
        if (optional && title.isBlank() && fields.stream().allMatch(f -> input.text(prefix + f).isBlank()))
            return false;
        if (optional)
            require(prefix + "Title", REVIEW);
        require(prefix + "LegalName", ERROR);
        require(prefix + "Membership", REVIEW);
        require(prefix + "Expiry", REVIEW);
        if (contact)
            require(prefix + "OfficeEmail", REVIEW);
        var expiry = date(prefix + "Expiry");
        if (expiry != null && expiry.isBefore(cutoff))
            findings.add(new Validation.Finding(REVIEW, prefix + "Expiry", "Membership expires before quarter end"));
        var row = new ArrayList<Object>();
        row.add(contact ? "Exchequers" : "Committee");
        row.add(title);
        row.add(input.text(prefix + "LegalName"));
        row.add(input.text(prefix + "SocietyName"));
        row.add(input.text(prefix + "Membership"));
        row.add(expiry);
        for (String key : CONTACT)
            row.add(contact ? input.text(prefix + key) : "");
        lines.add(Registers.row(row.toArray()));
        return true;
    }

    /**
     * Checks for recorded evidence only. Signature authenticity requires human review.
     * @param role signing office
     */
    private void certification(String role)
    {
        String name = role.equals("Exchequer") ? derived.get("CommitteeExchequerName")
                : input.text("SeneschalLegalName");
        derived.put(role + "Caption", role + ": " + name);
        require(role + "Signature", ERROR);
        String key = role + "SignedDate";
        require(key, ERROR);
        var signed = date(key);
        if (signed != null && signed.isBefore(cutoff))
            findings.add(new Validation.Finding(REVIEW, key, "Signature predates quarter end"));
    }
}
