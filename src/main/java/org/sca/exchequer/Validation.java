package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.sca.exchequer.WorkbookNames.*;

/** Collects independent accounting findings without correcting source values. */
final class Validation
{
    /** Errors block validation. Reviews identify discrepancies or missing context. */
    enum Level
    {
        ERROR, REVIEW
    }

    /**
     * A finding suitable for the command line or a Jakarta validation view.
     * @param level impact of the finding
     * @param field symbolic input or calculation being checked
     * @param message reason for review
     */
    record Finding(Level level, String field, String message)
    {
    }

    private static final List<String> EXPENSES = expenseCategories().stream()
            .map(name -> "ExpenseLabel" + name).toList();
    private static final List<String> REVENUES = revenueCategories().stream()
            .map(name -> "RevenueLabel" + name).toList();
    private static final List<String> FUNCTIONS = functions().stream().map(name -> name + "Label").toList();
    private static final List<String> TIMINGS = List.of("PreviousTiming", "AlternateTiming", "CurrentTiming",
                                                        "FutureTiming");
    private final Schedules input;
    private final boolean namedFunds;
    private final Set<Finding> findings = new LinkedHashSet<>();

    /**
     * Binds one reporting period for all independent passes.
     * @param source reader of named inputs
     */
    private Validation(Function<String, String> source)
    {
        input = new Schedules(source);
        namedFunds = fields("FundName").stream().anyMatch(key -> !input.text(key).isBlank());
    }

    /**
     * Checks source records before attempting dependent reports. A failed calculation
     * leaves its own finding and does not suppress checks in the remaining schedules.
     * @param source reader of named inputs
     * @return unique findings in check order
     * @see Schedules#report
     */
    static List<Finding> check(Function<String, String> source)
    {
        return check(source, () -> Schedules.report(source));
    }

    /**
     * Reuses an existing report when validating the consolidated view.
     * @param source named inputs for the same reporting period
     * @param report calculated statement supplier, evaluated inside the report check
     * @return source errors and calculation warnings in check order
     */
    static List<Finding> check(Function<String, String> source, Supplier<AssetReport.Balance> report)
    {
        Validation audit;
        try
        {
            audit = new Validation(source);
        }
        catch (IllegalArgumentException | ArithmeticException e)
        {
            return List.of(new Finding(Level.ERROR, "ReportingPeriod",
                    "Check ReportingYear and ReportingQuarter. " + e.getMessage()));
        }
        audit.names("AccountName");
        audit.names("FundName");
        audit.names("BudgetRestrictedName", "BudgetEventName", "BudgetGeneralName");
        audit.names("BudgetOfficerName", "BudgetAdministrationName", "BudgetEquipmentName",
                    "BudgetMarketingName", "BudgetOverheadName");
        audit.opening();
        audit.ledger();
        audit.run("Payments", () -> new Registers(audit.input).payments(false).warnings());
        audit.run("OpenItems", () -> AssetReport.openItems(source).warnings());
        audit.run("Inventory", () -> AssetReport.inventoryRegister(source).warnings());
        audit.run("Supplies", () -> new Registers(audit.input).supplies().warnings());
        if (!audit.run("Report", () -> report.get().warnings()))
            audit.run("Bank", () -> BankReport.read(source).warnings());
        return List.copyOf(audit.findings);
    }

    /**
     * Interprets expected input exceptions as failures of the affected calculation.
     * @param section calculation requiring attention
     * @param check calculation returning advisory messages
     * @return true if the calculation completed
     */
    private boolean run(String section, Supplier<List<String>> check)
    {
        try
        {
            for (String warning : check.get())
                findings.add(new Finding(Level.REVIEW, section, warning));
            return true;
        }
        catch (IllegalArgumentException | ArithmeticException e)
        {
            error(section, "Calculation incomplete. " + e.getMessage());
            return false;
        }
    }

    /**
     * Records a problem at its source.
     * @param key accounting field
     * @param reason failed condition
     */
    private void error(String key, String reason)
    {
        findings.add(new Finding(Level.ERROR, key, reason));
    }

    /**
     * Finds ambiguous labels within a single lookup domain.
     * @param groups ranges that must share unique names
     */
    private void names(String... groups)
    {
        var seen = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (String group : groups)
        {
            for (String key : fields(group))
            {
                String label = input.text(key).strip();
                if (label.isEmpty() || label.equals("-"))
                    continue;
                String first = seen.putIfAbsent(label, key);
                if (first != null)
                    error(key, "Duplicates " + first);
            }
        }
    }

    /**
     * Reports malformed dates while retaining other checks on the record.
     * @param key named date field
     * @return parsed date or null for blank or invalid input
     */
    private LocalDate date(String key)
    {
        try
        {
            return input.checkedDate(key);
        }
        catch (IllegalArgumentException e)
        {
            error(key, "Expected a valid date");
            return null;
        }
    }

    /**
     * Checks a required source without substituting a default.
     * @param key named input
     */
    private void require(String key)
    {
        if (input.text(key).isBlank())
            error(key, "Required");
    }

    /**
     * Reads an optional decimal and records a malformed entry separately.
     * @param key named amount
     * @return amount or null for invalid input
     */
    private BigDecimal amount(String key)
    {
        try
        {
            return input.number(key);
        }
        catch (IllegalArgumentException e)
        {
            error(key, "Expected a decimal amount");
            return null;
        }
    }

    /** Checks unresolved prior-year items independently of the bank register. */
    private void opening()
    {
        for (int i = 0; i < fields("CarryAmount").size(); i++)
        {
            var value = amount(fields("CarryAmount").get(i));
            if (value == null || value.signum() == 0)
                continue;
            String receivedKey = fields("CarryReceivedDate").get(i);
            String clearedKey = fields("CarryClearingDate").get(i);
            String reversalKey = fields("CarryReversalDate").get(i);
            var received = date(receivedKey);
            var issued = date(fields("CarryIssueDate").get(i));
            var cleared = date(clearedKey);
            var reversed = date(reversalKey);
            require(receivedKey);
            require(fields("CarryPayee").get(i));
            require(fields("CarryNotes").get(i));
            require(fields("CarryAccount").get(i));
            classification(fields("CarryAccount").get(i), fields("AccountName"));
            if (received != null && received.getYear() >= input.year)
                error(receivedKey, "Opening items must predate ReportingYear");
            if (received != null && issued != null && received.isBefore(issued))
                error(receivedKey, "Received before issue");
            if (received != null && cleared != null && cleared.isBefore(received))
                error(clearedKey, "Cleared before receipt");
            if (reversed != null && cleared != null)
                error(reversalKey, "Opening item also has " + clearedKey);
            if (reversed != null && reversed.getYear() != input.year)
                error(reversalKey, "Outside ReportingYear");
        }
    }

    /**
     * Checks an entered classification against its declared labels.
     * @param field source name
     * @param labels symbolic settings defining permitted values
     */
    private void classification(String field, List<String> labels)
    {
        String entered = input.text(field).strip();
        if (!entered.isEmpty() && labels.stream().noneMatch(label -> entered.equalsIgnoreCase(input.text(label).strip())))
            error(field, "Unknown classification");
    }

    /**
     * Rejects mixed transfers and write-offs before a signed total can obscure them.
     * @param i zero-based ledger entry
     * @param categories distinct classifications used by nonzero splits
     */
    private void combination(int i, Set<String> categories)
    {
        String first = fields("Split1Amount").get(i);
        if (categories.size() > 1)
        {
            for (String label : List.of("ExpenseLabelBadDebt", "ExpenseLabelTransferOut",
                                        "RevenueLabelTransferIn", "RevenueLabelKingdomTransfers",
                                        "RevenueLabelOtherTransfers", "ExpenseLabelKingdomTransfers",
                                        "ExpenseLabelOtherTransfers", "ExpenseLabelCorporateTransfers"))
            {
                if (!input.text(label).isBlank() && categories.contains(input.text(label)))
                {
                    error(first, "Keep " + label + " separate from other categories");
                    break;
                }
            }
        }
        if (!input.text("ExpenseLabelBadDebt").isBlank() && categories.contains(input.text("ExpenseLabelBadDebt"))
                && !input.text(fields("LedgerReversalDate").get(i)).isBlank())
            error(fields("LedgerReversalDate").get(i), "A bad-debt entry cannot be reversed");
    }

    /** Visits every split, including entries following a blank or invalid amount. */
    private void ledger()
    {
        for (int i = 0; i < fields("LedgerIssueDate").size(); i++)
        {
            var categories = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            boolean gap = false;
            for (int n = 1; n <= 4; n++)
            {
                String part = "Split" + n;
                String key = fields(part + "Amount").get(i);
                var value = amount(key);
                if (value == null || value.signum() == 0)
                {
                    if (value != null && (!input.text(fields(part + "Expense").get(i)).isBlank()
                            || !input.text(fields(part + "Revenue").get(i)).isBlank()))
                        error(key, "Category without an amount");
                    gap = true;
                    continue;
                }
                if (gap)
                    error(key, "Fill earlier splits first");
                categories.add(input.text(fields(part + "Revenue").get(i))
                        + input.text(fields(part + "Expense").get(i)));
                split(part, i);
            }
            if (!categories.isEmpty())
            {
                transaction(i);
                combination(i, categories);
            }
        }
    }

    /**
     * Checks transaction identity, timing and event order.
     * @param i zero-based ledger entry
     */
    private void transaction(int i)
    {
        for (String field : List.of("LedgerAccount", "LedgerIssueDate", "LedgerPayee", "LedgerNotes",
                                    "LedgerBankTiming", "LedgerRecognitionTiming"))
            require(fields(field).get(i));
        String issueKey = fields("LedgerIssueDate").get(i);
        String clearKey = fields("LedgerClearingDate").get(i);
        String reverseKey = fields("LedgerReversalDate").get(i);
        var issued = date(issueKey);
        var cleared = date(clearKey);
        var reversed = date(reverseKey);
        var transfer = date(fields("LedgerParty").get(i));
        if (issued != null && issued.getYear() != input.year)
            error(issueKey, "Outside ReportingYear");
        if (cleared != null && cleared.getYear() != input.year)
            error(clearKey, "Outside ReportingYear");
        if (cleared != null && issued != null && cleared.isBefore(issued))
            error(clearKey, "Precedes " + issueKey);
        if (transfer != null && cleared != null && transfer.isAfter(cleared))
            error(clearKey, "Precedes check or transfer date");
        if (reversed != null && (reversed.getYear() != input.year
                || issued != null && reversed.isBefore(issued) || cleared != null && reversed.isBefore(cleared)))
            error(reverseKey, "Check reporting year, issue and clearing dates");
        String bank = fields("LedgerBankTiming").get(i);
        String recognition = fields("LedgerRecognitionTiming").get(i);
        classification(bank, TIMINGS);
        classification(recognition, TIMINGS);
        classification(fields("LedgerAccount").get(i), fields("AccountName"));
        if (namedFunds)
        {
            String fund = fields("LedgerFund").get(i);
            require(fund);
            classification(fund, fields("FundName"));
        }
        if (!input.matches(bank, "CurrentTiming") && !input.matches(recognition, "CurrentTiming")
                && input.text(fields("LedgerCardMerchant").get(i)).isBlank())
            error(bank, "Either bank or budget timing must be current without a merchant");
    }

    /**
     * Checks classification and required references before totals obscure individual splits.
     * @param part split prefix
     * @param i zero-based ledger entry
     */
    private void split(String part, int i)
    {
        String expense = fields(part + "Expense").get(i);
        String revenue = fields(part + "Revenue").get(i);
        String function = fields(part + "Function").get(i);
        boolean spending = !input.text(expense).isBlank();
        classification(expense, EXPENSES);
        classification(revenue, REVENUES);
        classification(function, FUNCTIONS);
        if (input.text(expense).isBlank() == input.text(revenue).isBlank())
            error(fields(part + "Amount").get(i), "Select exactly one of " + revenue + " and " + expense);
        if (spending)
            require(function);
        boolean advance = input.matches(expense, "ExpenseLabelAdvance")
                || input.matches(expense, "ExpenseLabelSecurityDeposit")
                || input.matches(revenue, "RevenueLabelAdvanceReturned")
                || input.matches(revenue, "RevenueLabelDepositReturned");
        if (advance && !input.matches(function, "ActivityLabel"))
            error(function, "Advances and security deposits require ActivityLabel");
        String bank = fields("LedgerBankTiming").get(i);
        if (input.matches(expense, "ExpenseLabelTaxRemitted") && !input.matches(bank, "CurrentTiming"))
            error(bank, "Tax remittance requires CurrentTiming");
        if (input.matches(revenue, "RevenueLabelTaxCollected")
                && !input.matches(fields("LedgerRecognitionTiming").get(i), "CurrentTiming"))
            error(fields("LedgerRecognitionTiming").get(i), "Tax collection requires CurrentTiming");
        if ((advance && spending || input.matches(expense, "ExpenseLabelTransferOut")
                || input.matches(revenue, "RevenueLabelTransferIn")) && !input.matches(bank, "CurrentTiming"))
            error(bank, "Transfer, advance or deposit requires CurrentTiming");
        if (advance || input.matches(expense, "ExpenseLabelTaxRemitted")
                || input.matches(expense, "ExpenseLabelInsurance")
                || input.matches(revenue, "RevenueLabelEvents")
                || input.matches(revenue, "RevenueLabelDemonstrations")
                || input.matches(expense, "ExpenseLabelEventRefunds"))
            require(fields("LedgerBudgetItem").get(i));
        if (input.matches(expense, "ExpenseLabelMerchantFees")
                || input.matches(expense, "ExpenseLabelMerchantRemittance"))
            require(fields("LedgerCardMerchant").get(i));
        boolean inventory = input.matches(expense, "ExpenseLabelInventory")
                || input.matches(revenue, "RevenueLabelInventorySales");
        if (inventory || input.matches(expense, "ExpenseLabelEquipment")
                || input.matches(revenue, "RevenueLabelAssetSales"))
            item(part, i, inventory);
    }

    /**
     * Resolves item references against declared asset classes.
     * @param part split prefix
     * @param i zero-based ledger entry
     * @param inventory whether the classification requires inventory
     */
    private void item(String part, int i, boolean inventory)
    {
        String key = fields(part + "Item").get(i);
        String quantity = fields(part + "Quantity").get(i);
        require(quantity);
        amount(quantity);
        var id = amount(key);
        if (id == null)
            return;
        if (id.signum() <= 0 || id.stripTrailingZeros().scale() > 0
                || id.compareTo(BigDecimal.valueOf(fields("ItemClass").size())) > 0)
        {
            error(key, "Expected a valid item number");
            return;
        }
        String type = fields("ItemClass").get(id.intValueExact() - 1);
        var allowed = inventory ? List.of("Inventory") : List.of("FiveYear", "SevenYear", "Regalia");
        if (allowed.stream().noneMatch(t -> input.text(type).equalsIgnoreCase(t)
                || input.matches(type, "AssetLabel" + t)))
            error(key, "Category conflicts with " + type);
    }
}
