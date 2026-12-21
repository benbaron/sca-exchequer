package org.sca.exchequer;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.util.CellReference;
import java.nio.file.*;

/** Checks reconciliation against synthetic inputs and optional workbook data. */
public class StatementCalculationsTest
{
    /**
     * Fails the test with a cell address or rule label when a comparison fails.
     *
     * @param ok condition required by the test
     * @param label diagnostic identifying the failed check
     * @throws AssertionError if the condition is false
     */
    static void assertCondition(boolean ok, String label)
    {
        if (!ok)
            throw new AssertionError(label);
    }
    /**
     * Checks a balanced synthetic statement and the zero sentinel for dates outside current
     * bank timing.
     */
    @Test void verifySyntheticCalculations()
    {
        var inputs = new HashMap<String, BigDecimal>();
        inputs.put("ChangeCash", new BigDecimal("12.75"));
        inputs.put("ChangeNewsletterLiability", new BigDecimal("2.00"));
        inputs.put("IncomeFundraising", new BigDecimal("14.00"));
        inputs.put("OperatingExpenses", new BigDecimal("3.25"));
        var result =
                StatementCalculations.calculateStatementTotals(k -> inputs.getOrDefault(k, BigDecimal.ZERO));
        assertCondition(result.size() == 17 && result.get("ReconciliationDifference").signum() == 0,
                        "reconciliation");
        var date = LocalDate.of(2026, 9, 30);
        assertCondition(StatementCalculations.determineStatementMonth(date, 2026, true) == 9 &&
                                StatementCalculations.determineStatementMonth(date, 2025, true) == 0 &&
                                StatementCalculations.determineStatementMonth(date, 2026, false) == 0 &&
                                StatementCalculations.determineStatementMonth(null, 2026, true) == 0,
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
    @Test void verifyPrivateWorkbook() throws Exception
    {
        String path = System.getProperty("workbook");
        org.junit.jupiter.api.Assumptions.assumeTrue(path != null);
        try (var stream = Files.newInputStream(Path.of(path)); var wb = new XSSFWorkbook(stream))
        {
            var blanks = new java.util.concurrent.atomic.AtomicInteger();
            java.util.function.Function<String, BigDecimal> read = field ->
            {
                String key = WorkbookNames.resolveCell(field);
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
                String key = WorkbookNames.resolveCell(field);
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
            var officers = Officers.buildRoster(source);
            officers.headings().forEach((field, value) ->
            {
                // Excel can store a numeric identifier or date with a different decimal scale in its cache.
                if (field.equals("CommitteeExchequerMembership") || field.equals("CommitteeExchequerExpiry"))
                    assertCondition(new BigDecimal(value).compareTo(read.apply(field)) == 0, field);
                else
                    assertCondition(value.equals(source.apply(field)), field);
            });
            ConsolidatedReport.consolidateStatements(field ->
            {
                String raw = source.apply(field);
                return raw == null || raw.isBlank() ? BigDecimal.ZERO : new BigDecimal(raw);
            }).forEach((field, value) -> assertCondition(value.compareTo(read.apply(field)) == 0, field));
            var openItems = AssetReport.buildOpenItemSchedules(source);
            openItems.amounts().forEach((field, value) ->
            {
                if (!field.endsWith("OpenDifference"))
                    assertCondition(value.compareTo(read.apply(field)) == 0, field);
            });
            var registers = new AccountingRegisters(new AccountingSchedules(source));
            new AccountingSchedules(source).buildTransferSchedules().amounts().forEach((field, amount) ->
                    assertCondition(amount.compareTo(read.apply(field)) == 0, field));
            new AccountingSchedules(source).buildCategorySchedules().amounts().forEach((field, amount) ->
                    assertCondition(amount.compareTo(read.apply(field)) == 0, field));
            new AccountingSchedules(source).buildEventSchedules().amounts().forEach((field, amount) ->
                    assertCondition(amount.compareTo(read.apply(field)) == 0, field));
            AssetReport.buildPropertySchedules(source).amounts().forEach((field, amount) ->
                    assertCondition(amount.compareTo(read.apply(field)) == 0, field));
            AssetReport.buildInventoryRegister(source).amounts().forEach((field, amount) ->
                    assertCondition(amount.compareTo(read.apply(field)) == 0, field));
            registers.buildTransactionRegister().amounts().forEach((field, amount) ->
                    assertCondition(amount.compareTo(read.apply(field)) == 0, field));
            var balances = AssetReport.calculateNetWorth(source).amounts();
            balances.forEach((field, amount) ->
            {
                // The newsletter balances are direct inputs and may be blank in the fixture.
                if (field.equals("OpeningNewsletterLiability") || field.equals("ClosingNewsletterLiability"))
                    return;
                var expected = read.apply(field);
                assertCondition(amount.compareTo(expected) == 0, field);
            });
            var actual = AccountingSchedules.calculateSchedules(source);
            if (Boolean.getBoolean("scenario"))
            {
                assertCondition(ReturnValidation.validateReturn(source).stream().anyMatch(
                                        finding
                                        -> finding.level() == ReturnValidation.FindingLevel.ERROR &&
                                                   finding.field().equals("LedgerClearingDate_95")),
                                "Validation should identify LedgerClearingDate_95");
                var error = org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalArgumentException.class,
                        () -> AccountingSchedules.reconcileStatements(source));
                assertCondition(error.getMessage().contains("LedgerClearingDate_95"), error.getMessage());
                var payments =
                        new AccountingRegisters(
                                new AccountingSchedules(
                                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key)))
                                .buildPaymentRegister(false);
                payments.amounts().forEach(
                        (field, amount) -> assertCondition(amount.compareTo(read.apply(field)) == 0, field));
                var simulated = AccountingSchedules.reconcileStatements(
                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key));
                var integrated = AccountingSchedules.buildReport(
                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key));
                for (String field : java.util.List.of(
                             "BudgetEventActual", "BudgetRevenueActual", "BudgetExpenseActual",
                             "BudgetNetPlan", "BudgetNetActual", "BudgetNetVariance", "BudgetUnassigned",
                             "BudgetBeforeAdjustments", "BudgetAdjustments", "BudgetAdjustedNet"))
                    assertCondition(integrated.amounts().get(field).compareTo(read.apply(field)) == 0, field);
                for (String field : java.util.List.of("GrossIncome", "TotalExpenses", "NetIncome",
                                                      "ChangeNetWorth", "ReconciliationDifference"))
                    assertCondition(integrated.amounts().get(field).compareTo(simulated.get(field)) == 0,
                                    field);
                for (String field :
                     java.util.List.of("OpeningFundTotal", "ClosingFundTotal", "FundTotalChange",
                                       "OpeningFundBasis", "FundTransferDifference"))
                    assertCondition(integrated.amounts().get(field).compareTo(
                                            StatementCalculations.roundToCents(read.apply(field))) == 0,
                                    field);
                // The simulated outstanding payment also changes cash available to named funds.
                assertCondition(integrated.amounts()
                                                .get("ClosingFundBasis")
                                                .compareTo(StatementCalculations.roundToCents(
                                                        read.apply("ClosingFundBasis")
                                                                .add(read.apply("LedgerNetAmount_95")))) == 0,
                                "ClosingFundBasis");
                assertCondition(simulated.get("RegisterSourceRow_3").intValueExact() == 103,
                                "third outstanding item");
                assertCondition(simulated.get("ReconciliationDifference").signum() == 0, "reconciliation");
                assertCondition(simulated.get("NetIncome").compareTo(actual.get("NetIncome")) == 0, "income");
                assertCondition(simulated.get("ClosingOutstandingPayments")
                                      .subtract(actual.get("ClosingOutstandingPayments"))
                                      .compareTo(read.apply("LedgerNetAmount_95")) == 0,
                      "cash difference");
                var bank = BankReport.buildReport(
                        key -> key.equals("LedgerClearingDate_95") ? "" : source.apply(key));
                bank.cells().forEach((key, value) ->
                {
                    // The simulated clearing date changes the outstanding register and cash rows.
                    String address = WorkbookNames.resolveCell(key);
                    if (address.startsWith("Outstanding!") &&
                                !address.matches("Outstanding!A[R-Z]47|Outstanding!B[A-D]47") ||
                        address.matches("Summary![GH]1[3-6]|BalanceStmt![HIJ](8|9|10|12|15)"))
                    {
                        assertCondition(value.compareTo(simulated.get(key)) == 0, key);
                        return;
                    }
                    var expected = read.apply(key);
                    if (key.equals("Bank1SeptemberBook") || key.equals("Bank1SeptemberPending") ||
                        key.equals("Bank1SeptemberAdjusted"))
                        expected = expected.add(read.apply("LedgerNetAmount_95"));
                    assertCondition(value.compareTo(expected) == 0, key);
                });
                System.out.println("In-memory outstanding scenario passed");
            }
            actual.forEach((k, v) -> assertCondition(v.compareTo(read.apply(k)) == 0, k));
            System.out.println(actual.size() +
                               " cached outputs matched, blank amounts normalized: " + blanks + "");
        }
    }
}
