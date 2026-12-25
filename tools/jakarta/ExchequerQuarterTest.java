package org.nonprofitbookkeeping.service;

import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nonprofitbookkeeping.model.*;
import org.nonprofitbookkeeping.persistence.Jpa;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

import static java.math.BigDecimal.ZERO;
import static org.junit.jupiter.api.Assertions.*;

/** Executes the public Q1 fixture in an isolated copy of the Jakarta test project. */
class ExchequerQuarterTest
{
    private static final String COMPANY = "DEFAULT";
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 3, 31);
    private final Properties inputs = new Properties();
    private final Properties expected = new Properties();
    private final Map<String, Long> accounts = new HashMap<>();
    private Long fundId;

    /**
     * Reads source facts separately from the calculated Exchequer output.
     * @param directory temporary database directory
     * @throws IOException if the runner did not supply the two fixture files
     */
    @Test void compareQuarter(@TempDir Path directory) throws IOException
    {
        try (var source = Files.newBufferedReader(Path.of("quarter-input.txt"));
             var reference = Files.newBufferedReader(Path.of("quarter-reference.txt")))
        {
            inputs.load(source);
            expected.load(reference);
        }
        assertEquals("2026", inputs.getProperty("ReportingYear"));
        assertEquals("1", inputs.getProperty("ReportingQuarter"));
        Path database = directory.resolve("quarter");
        Flyway.configure().dataSource("jdbc:h2:file:" + database +
                ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH", "sa", "").load().migrate();
        try (var persistence = new Jpa(database))
        {
            createChart(persistence);
            postQuarter(persistence);
            compareStatements(new FinancialReportService(persistence, () -> COMPANY));
        }
    }

    /**
     * Reads a required raw numeric fact.
     * @param name symbolic input field
     * @return entered amount or quantity
     */
    private BigDecimal readAmount(String name)
    {
        return new BigDecimal(Objects.requireNonNull(inputs.getProperty(name), name));
    }

    /**
     * Sets the opening book position once, including the already outstanding check.
     * @param persistence isolated Jakarta database
     */
    private void createChart(Jpa persistence)
    {
        try (var manager = persistence.em())
        {
            manager.getTransaction().begin();
            var company = manager.createQuery("select c from Company c where c.code = :code", Company.class)
                    .setParameter("code", COMPANY).getSingleResult();
            var chart = new ChartOfAccounts();
            chart.setCompany(company);
            chart.setName("Quarter comparison");
            chart.setVersion("1");
            chart.setStatus(ChartStatus.ACTIVE);
            manager.persist(chart);
            company.setActiveChartOfAccounts(chart);
            var fund = new Fund();
            fund.setCompany(company);
            fund.setCode("GEN");
            fund.setName("General");
            fund.setFundType(FundType.UNRESTRICTED);
            fund.setActive(true);
            manager.persist(fund);
            fundId = fund.getId();
            var cash = readAmount("Bank1InitialBook");
            addAccount(manager, chart, "Checking", AccountType.ASSET, cash);
            addAccount(manager, chart, "Inventory", AccountType.ASSET, ZERO);
            addAccount(manager, chart, "Capital", AccountType.EQUITY, cash);
            addAccount(manager, chart, "Gift", AccountType.INCOME, ZERO);
            addAccount(manager, chart, "Sale", AccountType.INCOME, ZERO);
            for (String category : List.of("Rent", "Supplies", "Cost"))
                addAccount(manager, chart, category, AccountType.EXPENSE, ZERO);
            manager.getTransaction().commit();
        }
    }

    /**
     * Creates a posting account with its natural sign.
     * @param manager active fixture transaction
     * @param chart selected company chart
     * @param code fixture account key
     * @param type financial statement class
     * @param opening opening natural balance
     */
    private void addAccount(EntityManager manager, ChartOfAccounts chart, String code,
                            AccountType type, BigDecimal opening)
    {
        var account = new Account();
        account.setChart(chart);
        account.setName(code);
        account.setCode(code);
        account.setAccountType(type);
        account.setNormalBalance(type == AccountType.ASSET || type == AccountType.EXPENSE
                ? NormalBalance.DEBIT : NormalBalance.CREDIT);
        account.setOpeningBalance(opening);
        if (code.equals("Checking"))
        {
            account.setAccountFunction(AccountFunction.BANK);
            account.setSubtype(AccountSubtype.CASH);
        }
        if (code.equals("Inventory"))
            account.setSubtype(AccountSubtype.INVENTORY);
        manager.persist(account);
        accounts.put(code, account.getId());
    }

    /**
     * Builds a single one-sided posting.
     * @param code fixture account key
     * @param debitLessCredit positive debit or negative credit
     * @param function expense purpose when applicable
     * @return posting command for the fixture fund
     */
    private TransactionLineCommand createLine(String code, BigDecimal debitLessCredit, ExpenseFunction function)
    {
        return new TransactionLineCommand(Objects.requireNonNull(accounts.get(code), code), fundId,
                null, null, null, debitLessCredit.max(ZERO), debitLessCredit.negate().max(ZERO),
                false, code, null, function);
    }

    /**
     * Posts the four cash entries and lets the inventory service generate the cost journal.
     * @param persistence isolated Jakarta database
     * @see InventoryService#recordMovement(long, InventoryMovementCommand)
     */
    private void postQuarter(Jpa persistence)
    {
        var journal = new TransactionEntryService(persistence, () -> COMPANY);
        var inventory = new InventoryService(persistence, journal, () -> COMPANY);
        var units = readAmount("ItemOpeningUnits_1");
        var item = inventory.create(new InventoryItemCommand(COMPANY, accounts.get("Inventory"), fundId,
                "Stock", "Merchandise", ZERO, "each", readAmount("ItemOpeningCost_1").divide(units),
                LocalDate.parse(inputs.getProperty("ItemAcquired_1")), "Custodian", "Store",
                InventoryItem.Condition.GOOD, InventoryItem.Status.ACTIVE, "Opening stock"));
        var receipt = inventory.recordMovement(item.id(), new InventoryMovementCommand(
                InventoryMovement.MovementType.RECEIPT, units, LocalDate.parse(inputs.getProperty("ItemAcquired_1")),
                accounts.get("Capital"), false, "Opening stock", null, null, true,
                readAmount("ItemOpeningCost_1").divide(units)));
        assertNotNull(receipt.transactionId());
        var functions = Map.of("Activity", ExpenseFunction.AR, "Admin", ExpenseFunction.OA,
                               "Fundraising", ExpenseFunction.FR);
        for (int entry = 1; entry <= 4; entry++)
        {
            var lines = new ArrayList<TransactionLineCommand>();
            var cashMovement = ZERO;
            for (int split = 1; split <= 4; split++)
            {
                String prefix = "Split" + split;
                String suffix = "_" + entry;
                String amountField = prefix + "Amount" + suffix;
                if (!inputs.containsKey(amountField))
                    continue;
                String expense = inputs.getProperty(prefix + "Expense" + suffix);
                String revenue = inputs.getProperty(prefix + "Revenue" + suffix);
                assertTrue((expense == null) != (revenue == null), amountField);
                var amount = readAmount(amountField);
                var debit = expense == null ? amount.negate() : amount;
                var function = expense == null ? null :
                        Objects.requireNonNull(functions.get(inputs.getProperty(prefix + "Function" + suffix)));
                lines.add(createLine(expense == null ? revenue : expense, debit, function));
                cashMovement = cashMovement.subtract(debit);
            }
            String bank = inputs.getProperty("LedgerAccount_" + entry);
            lines.add(createLine(bank, cashMovement, null));
            var date = LocalDate.parse(inputs.getProperty("LedgerIssueDate_" + entry));
            journal.enter(new TransactionCommand(date, null, "Entry " + entry, accounts.get(bank), lines));
        }
        assertEquals("1", inputs.getProperty("Split1Item_4"));
        var issue = inventory.recordMovement(item.id(), new InventoryMovementCommand(
                InventoryMovement.MovementType.ISSUE, readAmount("Split1Quantity_4"),
                LocalDate.parse(inputs.getProperty("LedgerIssueDate_4")), accounts.get("Cost"),
                false, "Sale of stock", null, null, true));
        assertNotNull(issue.transactionId());
        compareAmount("ClosingInventory", inventory.load(item.id()).totalValue());
    }

    /**
     * Finds the single posting account in a statement section.
     * @param rows statement section
     * @param code account key
     * @return natural statement amount
     */
    private BigDecimal findAmount(List<FinancialReportService.StatementRow> rows, String code)
    {
        var matches = rows.stream().filter(row -> code.equals(row.accountCode())).toList();
        assertEquals(1, matches.size(), code);
        return matches.get(0).amount();
    }

    /**
     * Compares a native or reclassified control without rounding away differences.
     * @param field symbolic reference result
     * @param actual Jakarta amount
     */
    private void compareAmount(String field, BigDecimal actual)
    {
        var reference = new BigDecimal(Objects.requireNonNull(expected.getProperty(field), field));
        System.out.println("COMPARE " + field + " " + reference + " " + actual);
        assertEquals(0, reference.compareTo(actual), field + " expected " + reference + " got " + actual);
    }

    /**
     * Reclassifies the posted cost only for the SCA gross and expense presentation.
     * Native net income and balance sheet values remain unchanged.
     * @param reports company-scoped Jakarta statement reader
     */
    private void compareStatements(FinancialReportService reports)
    {
        var opening = reports.balanceSheet(START.minusDays(1), null);
        var closing = reports.balanceSheet(END, null);
        var income = reports.incomeStatement(START, END, null);
        assertTrue(opening.isBalanced());
        assertTrue(closing.isBalanced());
        assertTrue(reports.trialBalance(END, null).isBalanced());
        compareAmount("OpeningCash", findAmount(opening.assets(), "Checking"));
        compareAmount("ClosingCash", findAmount(closing.assets(), "Checking"));
        compareAmount("OpeningInventory", findAmount(opening.assets(), "Inventory"));
        compareAmount("ClosingInventory", findAmount(closing.assets(), "Inventory"));
        compareAmount("OpeningNetWorth", opening.totalEquity());
        compareAmount("ClosingNetWorth", closing.totalEquity());
        var change = closing.totalEquity().subtract(opening.totalEquity());
        compareAmount("ChangeNetWorth", change);
        var cost = findAmount(income.expenses(), "Cost");
        var proceeds = findAmount(income.income(), "Sale");
        compareAmount("RevenueDonations", findAmount(income.income(), "Gift"));
        compareAmount("IncomeInventorySalesGross", proceeds);
        compareAmount("IncomeInventorySalesCost", cost);
        compareAmount("IncomeInventorySales", proceeds.subtract(cost));
        var functional = reports.functionalExpenses(START, END, null, null);
        compareAmount("CategoryActivityOccupancy", functional.totals().get(ExpenseFunction.AR));
        compareAmount("CategoryAdministrationSupplies", functional.totals().get(ExpenseFunction.OA));
        compareAmount("CategoryFundraisingSupplies", functional.totals().get(ExpenseFunction.FR));
        assertEquals(0, functional.unclassified().compareTo(cost), "Unclassified cost of sales");
        assertEquals(0, functional.gl().compareTo(income.totalExpense()), "Functional expense control");
        System.out.println("FUNCTIONAL unclassified " + functional.unclassified());
        System.out.println("NATIVE income " + income.totalIncome() + " expenses " + income.totalExpense());
        compareAmount("GrossIncome", income.totalIncome().subtract(cost));
        compareAmount("TotalExpenses", income.totalExpense().subtract(cost));
        compareAmount("NetIncome", income.netIncome());
        compareAmount("ReconciliationDifference", change.subtract(income.netIncome()));
    }
}
