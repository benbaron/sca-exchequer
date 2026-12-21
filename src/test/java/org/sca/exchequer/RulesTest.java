package org.sca.exchequer;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.util.CellReference;
import java.nio.file.*;

/** Checks reconciliation against synthetic inputs and optional workbook data. */
public class RulesTest
{
    /**
     * Fails the test with a cell address or rule label when a comparison fails.
     *
     * @param ok condition required by the test
     * @param label diagnostic identifying the failed check
     * @throws AssertionError if the condition is false
     */
    static void check(boolean ok, String label)
    {
        if (!ok)
            throw new AssertionError(label);
    }
    /**
     * Checks a balanced synthetic statement and the zero sentinel for dates outside current
     * bank timing.
     */
    @Test void synthetic()
    {
        var inputs = new HashMap<String, BigDecimal>();
        inputs.put("ChangeCash", new BigDecimal("12.75"));
        inputs.put("ChangeNewsletterLiability", new BigDecimal("2.00"));
        inputs.put("IncomeFundraising", new BigDecimal("14.00"));
        inputs.put("OperatingExpenses", new BigDecimal("3.25"));
        var result = Rules.calculate(k -> inputs.getOrDefault(k, BigDecimal.ZERO));
        check(result.size() == 17 && result.get("ReconciliationDifference").signum() == 0, "reconciliation");
        var date = LocalDate.of(2026, 9, 30);
        check(Rules.statementMonth(date, 2026, true) == 9 && Rules.statementMonth(date, 2025, true) == 0 &&
                      Rules.statementMonth(date, 2026, false) == 0 &&
                      Rules.statementMonth(null, 2026, true) == 0,
              "Ledger U");
        System.out.println("Synthetic tests passed");
    }
    /**
     * Compares calculated cells with cached values when a private workbook is supplied.
     * <p>The optional scenario treats the malformed statement date in LedgerClearingDate_95 as blank in
     * memory. Affected cash lines are compared with the reconstructed register while
     * unaffected cells retain the workbook baseline.
     *
     * @throws Exception if the supplied workbook cannot be loaded or inspected
     */
    @Test void privateWorkbook() throws Exception
    {
        String path = System.getProperty("workbook");
        org.junit.jupiter.api.Assumptions.assumeTrue(path != null);
        try (var stream = Files.newInputStream(Path.of(path)); var wb = new XSSFWorkbook(stream))
        {
            var blanks = new java.util.concurrent.atomic.AtomicInteger();
            java.util.function.Function<String, BigDecimal> read = field ->
            {
                String key = WorkbookNames.cell(field);
                var ref = new CellReference(key);
                var cell = wb.getSheet(ref.getSheetName()).getRow(ref.getRow()).getCell(ref.getCol());
                if ("".equals(cell.getRawValue()) &&
                    key.matches("(Ledger![A-D][OR]|BalanceStmt![UV]|Accounts!X)[0-9]+"))
                {
                    blanks.incrementAndGet();
                    return BigDecimal.ZERO;
                }
                return new BigDecimal(cell.getRawValue());
            };
            java.util.function.Function<String, String> source = field ->
            {
                String key = WorkbookNames.cell(field);
                var ref = new CellReference(key);
                var row = wb.getSheet(ref.getSheetName()).getRow(ref.getRow());
                var cell = row == null ? null : row.getCell(ref.getCol());
                if (cell == null)
                    return "";
                var type = cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA
                                   ? cell.getCachedFormulaResultType()
                                   : cell.getCellType();
                return type == org.apache.poi.ss.usermodel.CellType.STRING ? cell.getStringCellValue()
                                                                           : cell.getRawValue();
            };
            var officers = Officers.read(source);
            officers.headings().forEach((field, value) ->
            {
                // Excel can store a numeric identifier or date with a different decimal scale in its cache.
                if (field.equals("CommitteeExchequerMembership") || field.equals("CommitteeExchequerExpiry"))
                    check(new BigDecimal(value).compareTo(read.apply(field)) == 0, field);
                else
                    check(value.equals(source.apply(field)), field);
            });
            ConsolidatedReport.consolidate(field ->
            {
                String raw = source.apply(field);
                return raw == null || raw.isBlank() ? BigDecimal.ZERO : new BigDecimal(raw);
            }).forEach((field, value) -> check(value.compareTo(read.apply(field)) == 0, field));
            var openItems = AssetReport.openItems(source);
            openItems.amounts().forEach((field, value) ->
            {
                if (!field.endsWith("OpenDifference"))
                    check(value.compareTo(read.apply(field)) == 0, field);
            });
            var registers = new Registers(new Schedules(source));
            new Schedules(source).transferSchedules().amounts().forEach((field, amount) ->
                    check(amount.compareTo(read.apply(field)) == 0, field));
            new Schedules(source).categorySchedules().amounts().forEach((field, amount) ->
                    check(amount.compareTo(read.apply(field)) == 0, field));
            new Schedules(source).eventSchedules().amounts().forEach((field, amount) ->
                    check(amount.compareTo(read.apply(field)) == 0, field));
            AssetReport.property(source).amounts().forEach((field, amount) ->
                    check(amount.compareTo(read.apply(field)) == 0, field));
            AssetReport.inventoryRegister(source).amounts().forEach((field, amount) ->
                    check(amount.compareTo(read.apply(field)) == 0, field));
            registers.transactions().amounts().forEach((field, amount) ->
                    check(amount.compareTo(read.apply(field)) == 0, field));
            var balances = AssetReport.netWorth(source).amounts();
            balances.forEach((field, amount) ->
            {
                // The newsletter balances are direct inputs and may be blank in the fixture.
                if (field.equals("OpeningNewsletterLiability") || field.equals("ClosingNewsletterLiability"))
                    return;
                var expected = read.apply(field);
                check(amount.compareTo(expected) == 0, field);
            });
            var actual = Schedules.calculate(source);
            if (Boolean.getBoolean("scenario"))
            {
                check(Validation.check(source).stream().anyMatch(finding ->
                        finding.level() == Validation.Level.ERROR && finding.field().equals("LedgerClearingDate_95")),
                      "Validation should identify LedgerClearingDate_95");
                var error = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                                                                          () -> Schedules.reconcile(source));
                check(error.getMessage().contains("LedgerClearingDate_95"), error.getMessage());
                var payments = new Registers(new Schedules(
                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key))).payments(false);
                payments.amounts().forEach((field, amount) -> check(amount.compareTo(read.apply(field)) == 0, field));
                var simulated = Schedules.reconcile(
                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key));
                var integrated = Schedules.report(
                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key));
                for (String field : java.util.List.of("BudgetEventActual", "BudgetRevenueActual", "BudgetExpenseActual",
                        "BudgetNetPlan", "BudgetNetActual", "BudgetNetVariance", "BudgetUnassigned",
                        "BudgetBeforeAdjustments", "BudgetAdjustments", "BudgetAdjustedNet"))
                    check(integrated.amounts().get(field).compareTo(read.apply(field)) == 0, field);
                for (String field : java.util.List.of("GrossIncome", "TotalExpenses", "NetIncome",
                                                      "ChangeNetWorth", "ReconciliationDifference"))
                    check(integrated.amounts().get(field).compareTo(simulated.get(field)) == 0, field);
                for (String field : java.util.List.of("OpeningFundTotal", "ClosingFundTotal", "FundTotalChange",
                                                      "OpeningFundBasis", "FundTransferDifference"))
                    check(integrated.amounts().get(field).compareTo(Rules.round(read.apply(field))) == 0, field);
                // The simulated outstanding payment also changes cash available to named funds.
                check(integrated.amounts().get("ClosingFundBasis").compareTo(
                        Rules.round(read.apply("ClosingFundBasis").add(read.apply("LedgerNetAmount_95")))) == 0,
                      "ClosingFundBasis");
                check(simulated.get("RegisterSourceRow_3").intValueExact() == 103, "third outstanding item");
                check(simulated.get("ReconciliationDifference").signum() == 0, "reconciliation");
                check(simulated.get("NetIncome").compareTo(actual.get("NetIncome")) == 0, "income");
                check(simulated.get("ClosingOutstandingPayments")
                                      .subtract(actual.get("ClosingOutstandingPayments"))
                                      .compareTo(read.apply("LedgerNetAmount_95")) == 0,
                      "cash difference");
                var bank =
                        BankReport.read(key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key));
                bank.cells().forEach((key, value) ->
                {
                    // The simulated clearing date changes the outstanding register and cash rows.
                    String address = WorkbookNames.cell(key);
                    if (address.startsWith("Outstanding!") &&
                                !address.matches("Outstanding!A[R-Z]47|Outstanding!B[A-D]47") ||
                        address.matches("Summary![GH]1[3-6]|BalanceStmt![HIJ](8|9|10|12|15)"))
                    {
                        check(value.compareTo(simulated.get(key)) == 0, key);
                        return;
                    }
                    var expected = read.apply(key);
                    if (key.equals("Bank1SeptemberBook") || key.equals("Bank1SeptemberPending") ||
                        key.equals("Bank1SeptemberAdjusted"))
                        expected = expected.add(read.apply("LedgerNetAmount_95"));
                    check(value.compareTo(expected) == 0, key);
                });
                System.out.println("In-memory outstanding scenario passed");
            }
            actual.forEach((k, v) -> check(v.compareTo(read.apply(k)) == 0, k));
            System.out.println(actual.size() +
                               " cached outputs matched, blank amounts normalized: " + blanks + "");
        }
    }
}
