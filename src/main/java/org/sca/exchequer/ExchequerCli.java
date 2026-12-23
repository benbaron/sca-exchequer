package org.sca.exchequer;

import static org.sca.exchequer.WorkbookNames.*;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Command-line access to workbook catalogs and accounting calculations. */
public final class ExchequerCli
{
    /**
     * Determines the output naming convention before input aliases are resolved.
     * @param values original input properties
     * @return true if any input uses a symbolic name
     */
    static boolean usesSymbolicNames(Properties values)
    {
        return values.stringPropertyNames().stream().anyMatch(fieldName -> !fieldName.contains("!"));
    }

    /**
     * Resolves named inputs once and rejects aliases that would overwrite the same amount.
     * @param values properties to normalize to symbolic keys
     * @throws IllegalArgumentException if two keys identify one field or a name is unknown
     */
    static void normalizeInputs(Properties values)
    {
        var normalized = new Properties();
        for (String fieldName : values.stringPropertyNames())
        {
            boolean address = fieldName.contains("!");
            String field = address ? resolveName(fieldName) : resolveName(resolveCell(fieldName));
            if (normalized.putIfAbsent(field, values.getProperty(fieldName)) != null)
                throw new IllegalArgumentException("Duplicate input for " + field);
        }
        values.clear();
        values.putAll(normalized);
    }

    /**
     * Prints amounts using the same vocabulary as the input file.
     * @param results calculated amounts keyed by accounting name
     * @param useSymbolicNames whether to retain symbolic keys in the output
     */
    private static void printAmounts(Map<String, BigDecimal> results, boolean useSymbolicNames)
    {
        results.forEach(
                (fieldName, amount)
                        -> System.out.println((useSymbolicNames ? fieldName : resolveCell(fieldName)) + "=" +
                                              amount.toPlainString()));
    }

    /**
     * Prints all available findings in check order. A failed input mapping blocks
     * calculation because aliases could otherwise overwrite financial data.
     * @param values unmodified file properties
     * @param output destination for findings
     * @return zero for clean input, one for review, two for errors
     * @see ReturnValidation#validateReturn
     */
    static int validateReturn(Properties values, PrintStream output)
    {
        return validateReturn(values, output, false);
    }

    /**
     * Combines financial validation with an optional check of the submission records.
     * @param values original report inputs
     * @param output destination for findings without personnel details
     * @param submission include officer, committee and certification checks
     * @return highest finding status
     */
    static int validateReturn(Properties values, PrintStream output, boolean submission)
    {
        var normalizedInputs = new Properties();
        normalizedInputs.putAll(values);
        try
        {
            normalizeInputs(normalizedInputs);
        }
        catch (IllegalArgumentException exception)
        {
            output.println(AccountingRegisters.formatRow("ERROR", "Input", exception.getMessage()));
            return 2;
        }
        var findings = new ArrayList<>(ReturnValidation.validateReturn(normalizedInputs::getProperty));
        if (submission && findings.stream().noneMatch(finding -> finding.field().equals("ReportingPeriod")))
        {
            findings.addAll(Officers.buildRoster(normalizedInputs::getProperty).findings());
            output.println("Manual review required. Verify both signatures on all reports and confirm Kingdom filing instructions.");
        }
        if (findings.isEmpty())
        {
            output.println("No findings in the implemented checks.");
            return 0;
        }
        int status = 1;
        for (var finding : findings)
        {
            output.println(
                    AccountingRegisters.formatRow(finding.level(), finding.field(), finding.message()));
            if (finding.level() == ReturnValidation.FindingLevel.ERROR)
                status = 2;
        }
        return status;
    }

    /**
     * Dispatches a worksheet query or reporting command and writes results to standard output.
     * <p>Bank reports send review warnings to standard error. A successful calculation can
     * still contain discrepancies.
     *
     * @param args command name followed by its address, dates or input file, as applicable
     * @throws IOException if a requested file or catalog cannot be read
     * @see BankReport#buildReport
     * @see AccountingSchedules#reconcileStatements
     */
    public static void main(String[] args) throws IOException
    {
        String command = args.length == 0 ? "summary" : args[0];
        if (command.equals("names") && args.length == 1)
        {
            getBindings().forEach((name, address) -> System.out.println(name + "=" + address));
            return;
        }
        if (command.equals("ranges") && args.length == 1)
        {
            getRanges().forEach(System.out::println);
            return;
        }
        if (command.equals("range") && args.length == 2)
        {
            for (String member : resolveRange(args[1]))
                System.out.println(resolveName(member) + "=" + member);
            return;
        }
        if (args.length == 2 && Set.of("lookup", "role", "family").contains(command) &&
            !args[1].contains("!"))
            args[1] = resolveCell(args[1]);
        if (command.equals("bank") && args.length == 2)
        {
            var values = new Properties();
            try (var reader = Files.newBufferedReader(Path.of(args[1])))
            {
                values.load(reader);
            }
            boolean useSymbolicNames = usesSymbolicNames(values);
            normalizeInputs(values);
            var unused = new TreeSet<>(values.stringPropertyNames());
            var report = BankReport.buildReport(fieldName ->
            {
                unused.remove(fieldName);
                return values.getProperty(fieldName);
            });
            if (!unused.isEmpty())
                throw new IllegalArgumentException("Unexpected bank inputs: " + unused);
            printAmounts(report.cells(), useSymbolicNames);
            report.warnings().forEach(System.err::println);
            return;
        }
        if (command.equals("family") && args.length == 2)
        {
            System.out.println(FormulaFamily.findFamily(args[1]));
            return;
        }
        if (command.equals("clearing") && args.length == 4)
        {
            var decision = ClearingReview.reviewPayment(args[1], args[2], java.time.LocalDate.parse(args[3]));
            System.out.println(decision.status().map(Enum::name).orElse(decision.action().name()));
            return;
        }
        if (command.equals("role") && args.length == 2)
        {
            System.out.println(CellResponsibilitySpan.findSpan(args[1]).formatRole());
            return;
        }
        boolean register = Set.of("transfers", "categories", "events", "property", "open-items",
                                  "transactions", "payments", "outstanding", "supplies", "inventory")
                                   .contains(command);
        boolean schedule = register || Set.of("submission", "officers", "validate", "report", "assets",
                                              "net-worth", "schedules", "reconcile")
                                               .contains(command);
        boolean consolidated = command.equals("consolidated");
        if ((schedule || consolidated || command.equals("calculate") || command.equals("statements")) &&
            args.length == 2)
        {
            var values = new Properties();
            try (var reader = Files.newBufferedReader(Path.of(args[1])))
            {
                values.load(reader);
            }
            if (command.equals("validate") || command.equals("submission"))
            {
                int status = validateReturn(values, System.out, command.equals("submission"));
                if (status != 0)
                    System.exit(status);
                return;
            }
            boolean useSymbolicNames = usesSymbolicNames(values);
            normalizeInputs(values);
            if (command.equals("officers"))
            {
                var officers = Officers.buildRoster(values::getProperty);
                officers.headings().forEach(
                        (fieldName,
                         value) -> System.out.println(AccountingRegisters.formatRow(fieldName, value)));
                officers.roster().forEach(System.out::println);
                return;
            }
            if (register || consolidated)
            {
                var registers = new AccountingRegisters(new AccountingSchedules(values::getProperty));
                var result = switch (command)
                {
                    case "transfers" -> new AccountingSchedules(values::getProperty).buildTransferSchedules();
                    case "categories" ->
                        new AccountingSchedules(values::getProperty).buildCategorySchedules();
                    case "events" -> new AccountingSchedules(values::getProperty).buildEventSchedules();
                    case "property" -> AssetReport.buildPropertySchedules(values::getProperty);
                    case "open-items" -> AssetReport.buildOpenItemSchedules(values::getProperty);
                    case "supplies" -> registers.buildSupplyRegister();
                    case "inventory" -> AssetReport.buildInventoryRegister(values::getProperty);
                    case "consolidated" -> ConsolidatedReport.buildReport(values::getProperty);
                    case "transactions" -> registers.buildTransactionRegister();
                    default -> registers.buildPaymentRegister(command.equals("outstanding"));
                };
                result.lines().forEach(System.out::println);
                result.warnings().forEach(System.err::println);
                return;
            }
            if (schedule)
            {
                var unused = new TreeSet<>(values.stringPropertyNames());
                java.util.function.Function<String, String> source = fieldName ->
                {
                    unused.remove(fieldName);
                    return values.getProperty(fieldName);
                };
                var results = switch (command)
                {
                    case "report", "net-worth" ->
                    {
                        var report = command.equals("report") ? AccountingSchedules.buildReport(source)
                                                              : AssetReport.calculateNetWorth(source);
                        report.warnings().forEach(System.err::println);
                        yield report.amounts();
                    }
                    case "assets" -> AssetReport.calculateAssets(source);
                    case "reconcile" -> AccountingSchedules.reconcileStatements(source);
                    default -> AccountingSchedules.calculateSchedules(source);
                };
                if (!unused.isEmpty())
                    throw new IllegalArgumentException("Unexpected or inactive inputs: " + unused);
                printAmounts(results, useSymbolicNames);
                return;
            }
            java.util.function.Function<String, BigDecimal> read = fieldName ->
            {
                String text = values.getProperty(fieldName);
                if (text == null)
                    throw new IllegalArgumentException("Missing input " + fieldName);
                return new BigDecimal(text.trim());
            };
            printAmounts(command.equals("statements") ? FinancialStatements.calculateStatements(read)
                                                      : StatementCalculations.calculateStatementTotals(read),
                         useSymbolicNames);
            return;
        }
        if (!Set.of("summary", "lookup", "errors").contains(command) ||
            (command.equals("lookup") ? args.length != 2 : args.length > 1))
        {
            throw new IllegalArgumentException(
                    "Use names, ranges, range NAME, transfers FILE, categories FILE, events FILE, property FILE, open-items FILE, submission FILE, officers FILE, validate FILE, supplies FILE, inventory FILE, transactions FILE, payments FILE, outstanding FILE, report FILE, assets FILE, net-worth FILE, bank FILE, family Sheet!A1, clearing ISSUED CLEARED "
                    + "CUTOFF, summary, role Sheet!A1, lookup Sheet!A1, errors, reconcile FILE, schedules "
                    + "FILE, consolidated FILE, statements FILE or calculate FILE");
        }
        var formulaCounts = new LinkedHashMap<String, Integer>();
        int total = 0, errors = 0;
        try (var reader = new BufferedReader(new InputStreamReader(
                     ExchequerCli.class.getResourceAsStream("/formulas.tsv"), StandardCharsets.UTF_8)))
        {
            String line;
            while ((line = reader.readLine()) != null)
            {
                int tabIndex = line.indexOf('\t');
                if (command.equals("lookup"))
                {
                    if (line.substring(0, tabIndex).equalsIgnoreCase(args[1]))
                    {
                        System.out.println(line);
                        return;
                    }
                    continue;
                }
                total++;
                formulaCounts.merge(line.substring(0, line.indexOf('!')), 1, Integer::sum);
                if (line.contains("#REF!"))
                {
                    errors++;
                    if (command.equals("errors"))
                        System.out.println(line);
                }
            }
        }
        if (command.equals("lookup"))
            throw new IllegalArgumentException("No formula at " + args[1]);
        if (command.equals("summary"))
        {
            formulaCounts.putIfAbsent("Notes", 0);
            formulaCounts.forEach((name, formulaCount) -> System.out.println(name + " " + formulaCount));
            System.out.println("Formula cells: " + total);
        }
        System.out.println("Formulas containing #REF!: " + errors);
    }
}
