package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.sca.exchequer.WorkbookNames.*;

/** Collects independent accounting findings without correcting source values. */
final class ReturnValidation
{
    /** Errors block validation. Reviews identify discrepancies or missing context. */
    enum FindingLevel
    {
        ERROR, REVIEW
    }

    /**
     * A finding suitable for the command line or a Jakarta validation view.
     * @param level impact of the finding
     * @param field symbolic input or calculation being checked
     * @param message reason for review
     */
    record ValidationFinding(FindingLevel level, String field, String message)
    {
    }

    private static final List<String> EXPENSES = getExpenseCategories().stream()
            .map(name -> "ExpenseLabel" + name).toList();
    private static final List<String> REVENUES = getRevenueCategories().stream()
            .map(name -> "RevenueLabel" + name).toList();
    private static final List<String> FUNCTIONS =
            getFunctions().stream().map(name -> name + "Label").toList();
    private static final List<String> TIMINGS = List.of("PreviousTiming", "AlternateTiming", "CurrentTiming",
                                                        "FutureTiming");
    private final AccountingSchedules input;
    private final boolean namedFunds;
    private final Set<ValidationFinding> findings = new LinkedHashSet<>();

    /**
     * Binds one reporting period for all independent passes.
     * @param source reader of named inputs
     */
    private ReturnValidation(Function<String, String> source)
    {
        input = new AccountingSchedules(source);
        namedFunds = getFields("FundName").stream().anyMatch(key -> !input.readText(key).isBlank());
    }

    /**
     * Checks source records before attempting dependent reports. A failed calculation
     * leaves its own finding and does not suppress checks in the remaining schedules.
     * @param source reader of named inputs
     * @return unique findings in check order
     * @see AccountingSchedules#buildReport
     */
    static List<ValidationFinding> validateReturn(Function<String, String> source)
    {
        return validateReturn(source, () -> AccountingSchedules.buildReport(source));
    }

    /**
     * Reuses an existing report when validating the consolidated view.
     * @param source named inputs for the same reporting period
     * @param report calculated statement supplier, evaluated inside the report check
     * @return source errors and calculation warnings in check order
     */
    static List<ValidationFinding> validateReturn(Function<String, String> source,
                                                  Supplier<AssetReport.ReportBalances> report)
    {
        ReturnValidation audit;
        try
        {
            audit = new ReturnValidation(source);
        }
        catch (IllegalArgumentException | ArithmeticException e)
        {
            return List.of(new ValidationFinding(FindingLevel.ERROR, "ReportingPeriod",
                    "Check ReportingYear and ReportingQuarter. " + e.getMessage()));
        }
        audit.validateNames("AccountName");
        audit.validateNames("FundName");
        audit.validateNames("BudgetRestrictedName", "BudgetEventName", "BudgetGeneralName");
        audit.validateNames("BudgetOfficerName", "BudgetAdministrationName", "BudgetEquipmentName",
                    "BudgetMarketingName", "BudgetOverheadName");
        audit.validateOpeningItems();
        audit.validateLedger();
        audit.runCheck("Payments",
                       () -> new AccountingRegisters(audit.input).buildPaymentRegister(false).warnings());
        audit.runCheck("OpenItems", () -> AssetReport.buildOpenItemSchedules(source).warnings());
        audit.runCheck("Inventory", () -> AssetReport.buildInventoryRegister(source).warnings());
        audit.runCheck("Supplies",
                       () -> new AccountingRegisters(audit.input).buildSupplyRegister().warnings());
        if (!audit.runCheck("Report", () -> report.get().warnings()))
            audit.runCheck("Bank", () -> BankReport.buildReport(source).warnings());
        return List.copyOf(audit.findings);
    }

    /**
     * Interprets expected input exceptions as failures of the affected calculation.
     * @param section calculation requiring attention
     * @param check calculation returning advisory messages
     * @return true if the calculation completed
     */
    private boolean runCheck(String section, Supplier<List<String>> check)
    {
        try
        {
            for (String warning : check.get())
                findings.add(new ValidationFinding(FindingLevel.REVIEW, section, warning));
            return true;
        }
        catch (IllegalArgumentException | ArithmeticException e)
        {
            recordError(section, "Calculation incomplete. " + e.getMessage());
            return false;
        }
    }

    /**
     * Records a problem at its source.
     * @param key accounting field
     * @param reason failed condition
     */
    private void recordError(String key, String reason)
    {
        findings.add(new ValidationFinding(FindingLevel.ERROR, key, reason));
    }

    /**
     * Finds ambiguous labels within a single lookup domain.
     * @param groups ranges that must share unique names
     */
    private void validateNames(String... groups)
    {
        var seen = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (String group : groups)
        {
            for (String key : getFields(group))
            {
                String label = input.readText(key).strip();
                if (label.isEmpty() || label.equals("-"))
                    continue;
                String first = seen.putIfAbsent(label, key);
                if (first != null)
                    recordError(key, "Duplicates " + first);
            }
        }
    }

    /**
     * Reports malformed dates while retaining other checks on the record.
     * @param key named date field
     * @return parsed date or null for blank or invalid input
     */
    private LocalDate validateDate(String key)
    {
        try
        {
            return input.readDate(key);
        }
        catch (IllegalArgumentException e)
        {
            recordError(key, "Expected a valid date");
            return null;
        }
    }

    /**
     * Checks a required source without substituting a default.
     * @param key named input
     */
    private void requireField(String key)
    {
        if (input.readText(key).isBlank())
            recordError(key, "Required");
    }

    /**
     * Reads an optional decimal and records a malformed entry separately.
     * @param key named amount
     * @return amount or null for invalid input
     */
    private BigDecimal validateAmount(String key)
    {
        try
        {
            return input.readNumber(key);
        }
        catch (IllegalArgumentException e)
        {
            recordError(key, "Expected a decimal amount");
            return null;
        }
    }

    /** Checks unresolved prior-year items independently of the bank register. */
    private void validateOpeningItems()
    {
        for (int i = 0; i < getFields("CarryAmount").size(); i++)
        {
            var value = validateAmount(getFields("CarryAmount").get(i));
            if (value == null || value.signum() == 0)
                continue;
            String receivedKey = getFields("CarryReceivedDate").get(i);
            String clearedKey = getFields("CarryClearingDate").get(i);
            String reversalKey = getFields("CarryReversalDate").get(i);
            var received = validateDate(receivedKey);
            var issued = validateDate(getFields("CarryIssueDate").get(i));
            var cleared = validateDate(clearedKey);
            var reversed = validateDate(reversalKey);
            requireField(receivedKey);
            requireField(getFields("CarryPayee").get(i));
            requireField(getFields("CarryNotes").get(i));
            requireField(getFields("CarryAccount").get(i));
            validateClassification(getFields("CarryAccount").get(i), getFields("AccountName"));
            if (received != null && received.getYear() >= input.year)
                recordError(receivedKey, "Opening items must predate ReportingYear");
            if (received != null && issued != null && received.isBefore(issued))
                recordError(receivedKey, "Received before issue");
            if (received != null && cleared != null && cleared.isBefore(received))
                recordError(clearedKey, "Cleared before receipt");
            if (reversed != null && cleared != null)
                recordError(reversalKey, "Opening item also has " + clearedKey);
            if (reversed != null && reversed.getYear() != input.year)
                recordError(reversalKey, "Outside ReportingYear");
        }
    }

    /**
     * Checks an entered classification against its declared labels.
     * @param field source name
     * @param labels symbolic settings defining permitted values
     */
    private void validateClassification(String field, List<String> labels)
    {
        String entered = input.readText(field).strip();
        if (!entered.isEmpty() &&
            labels.stream().noneMatch(label -> entered.equalsIgnoreCase(input.readText(label).strip())))
            recordError(field, "Unknown classification");
    }

    /**
     * Rejects mixed transfers and write-offs before a signed total can obscure them.
     * @param i zero-based ledger entry
     * @param categories distinct classifications used by nonzero splits
     */
    private void validateCombination(int i, Set<String> categories)
    {
        String first = getFields("Split1Amount").get(i);
        if (categories.size() > 1)
        {
            for (String label : List.of("ExpenseLabelBadDebt", "ExpenseLabelTransferOut",
                                        "RevenueLabelTransferIn", "RevenueLabelKingdomTransfers",
                                        "RevenueLabelOtherTransfers", "ExpenseLabelKingdomTransfers",
                                        "ExpenseLabelOtherTransfers", "ExpenseLabelCorporateTransfers"))
            {
                if (!input.readText(label).isBlank() && categories.contains(input.readText(label)))
                {
                    recordError(first, "Keep " + label + " separate from other categories");
                    break;
                }
            }
        }
        if (!input.readText("ExpenseLabelBadDebt").isBlank() &&
            categories.contains(input.readText("ExpenseLabelBadDebt")) &&
            !input.readText(getFields("LedgerReversalDate").get(i)).isBlank())
            recordError(getFields("LedgerReversalDate").get(i), "A bad-debt entry cannot be reversed");
    }

    /** Visits every split, including entries following a blank or invalid amount. */
    private void validateLedger()
    {
        for (int i = 0; i < getFields("LedgerIssueDate").size(); i++)
        {
            var categories = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            boolean gap = false;
            for (int n = 1; n <= 4; n++)
            {
                String part = "Split" + n;
                String key = getFields(part + "Amount").get(i);
                var value = validateAmount(key);
                if (value == null || value.signum() == 0)
                {
                    if (value != null && (!input.readText(getFields(part + "Expense").get(i)).isBlank()
                            || !input.readText(getFields(part + "Revenue").get(i)).isBlank()))
                        recordError(key, "Category without an amount");
                    gap = true;
                    continue;
                }
                if (gap)
                    recordError(key, "Fill earlier splits first");
                categories.add(input.readText(getFields(part + "Revenue").get(i))
                        + input.readText(getFields(part + "Expense").get(i)));
                validateSplit(part, i);
            }
            if (!categories.isEmpty())
            {
                validateTransaction(i);
                validateCombination(i, categories);
            }
        }
    }

    /**
     * Checks transaction identity, timing and event order.
     * @param i zero-based ledger entry
     */
    private void validateTransaction(int i)
    {
        for (String field : List.of("LedgerAccount", "LedgerIssueDate", "LedgerPayee", "LedgerNotes",
                                    "LedgerBankTiming", "LedgerRecognitionTiming"))
            requireField(getFields(field).get(i));
        String issueKey = getFields("LedgerIssueDate").get(i);
        String clearKey = getFields("LedgerClearingDate").get(i);
        String reverseKey = getFields("LedgerReversalDate").get(i);
        var issued = validateDate(issueKey);
        var cleared = validateDate(clearKey);
        var reversed = validateDate(reverseKey);
        var transfer = validateDate(getFields("LedgerParty").get(i));
        if (issued != null && issued.getYear() != input.year)
            recordError(issueKey, "Outside ReportingYear");
        if (cleared != null && cleared.getYear() != input.year)
            recordError(clearKey, "Outside ReportingYear");
        if (cleared != null && issued != null && cleared.isBefore(issued))
            recordError(clearKey, "Precedes " + issueKey);
        if (transfer != null && cleared != null && transfer.isAfter(cleared))
            recordError(clearKey, "Precedes check or transfer date");
        if (reversed != null &&
            (reversed.getYear() != input.year || issued != null && reversed.isBefore(issued) ||
             cleared != null && reversed.isBefore(cleared)))
            recordError(reverseKey, "Check reporting year, issue and clearing dates");
        String bank = getFields("LedgerBankTiming").get(i);
        String recognition = getFields("LedgerRecognitionTiming").get(i);
        validateClassification(bank, TIMINGS);
        validateClassification(recognition, TIMINGS);
        validateClassification(getFields("LedgerAccount").get(i), getFields("AccountName"));
        if (namedFunds)
        {
            String fund = getFields("LedgerFund").get(i);
            requireField(fund);
            validateClassification(fund, getFields("FundName"));
        }
        if (!input.matchesSetting(bank, "CurrentTiming") &&
            !input.matchesSetting(recognition, "CurrentTiming") &&
            input.readText(getFields("LedgerCardMerchant").get(i)).isBlank())
            recordError(bank, "Either bank or budget timing must be current without a merchant");
    }

    /**
     * Checks classification and required references before totals obscure individual splits.
     * @param part split prefix
     * @param i zero-based ledger entry
     */
    private void validateSplit(String part, int i)
    {
        String expense = getFields(part + "Expense").get(i);
        String revenue = getFields(part + "Revenue").get(i);
        String function = getFields(part + "Function").get(i);
        boolean spending = !input.readText(expense).isBlank();
        validateClassification(expense, EXPENSES);
        validateClassification(revenue, REVENUES);
        validateClassification(function, FUNCTIONS);
        if (input.readText(expense).isBlank() == input.readText(revenue).isBlank())
            recordError(getFields(part + "Amount").get(i),
                        "Select exactly one of " + revenue + " and " + expense);
        if (spending)
            requireField(function);
        boolean advance = input.matchesSetting(expense, "ExpenseLabelAdvance")
                || input.matchesSetting(expense, "ExpenseLabelSecurityDeposit")
                || input.matchesSetting(revenue, "RevenueLabelAdvanceReturned")
                || input.matchesSetting(revenue, "RevenueLabelDepositReturned");
        if (advance && !input.matchesSetting(function, "ActivityLabel"))
            recordError(function, "Advances and security deposits require ActivityLabel");
        String bank = getFields("LedgerBankTiming").get(i);
        if (input.matchesSetting(expense, "ExpenseLabelTaxRemitted") &&
            !input.matchesSetting(bank, "CurrentTiming"))
            recordError(bank, "Tax remittance requires CurrentTiming");
        if (input.matchesSetting(revenue, "RevenueLabelTaxCollected")
                && !input.matchesSetting(getFields("LedgerRecognitionTiming").get(i), "CurrentTiming"))
            recordError(getFields("LedgerRecognitionTiming").get(i), "Tax collection requires CurrentTiming");
        if ((advance && spending || input.matchesSetting(expense, "ExpenseLabelTransferOut") ||
             input.matchesSetting(revenue, "RevenueLabelTransferIn")) &&
            !input.matchesSetting(bank, "CurrentTiming"))
            recordError(bank, "Transfer, advance or deposit requires CurrentTiming");
        if (advance || input.matchesSetting(expense, "ExpenseLabelTaxRemitted")
                || input.matchesSetting(expense, "ExpenseLabelInsurance")
                || input.matchesSetting(revenue, "RevenueLabelEvents")
                || input.matchesSetting(revenue, "RevenueLabelDemonstrations")
                || input.matchesSetting(expense, "ExpenseLabelEventRefunds"))
            requireField(getFields("LedgerBudgetItem").get(i));
        if (input.matchesSetting(expense, "ExpenseLabelMerchantFees")
                || input.matchesSetting(expense, "ExpenseLabelMerchantRemittance"))
            requireField(getFields("LedgerCardMerchant").get(i));
        boolean inventory = input.matchesSetting(expense, "ExpenseLabelInventory")
                || input.matchesSetting(revenue, "RevenueLabelInventorySales");
        if (inventory || input.matchesSetting(expense, "ExpenseLabelEquipment")
                || input.matchesSetting(revenue, "RevenueLabelAssetSales"))
            validateItem(part, i, inventory);
    }

    /**
     * Resolves item references against declared asset classes.
     * @param part split prefix
     * @param i zero-based ledger entry
     * @param inventory whether the classification requires inventory
     */
    private void validateItem(String part, int i, boolean inventory)
    {
        String key = getFields(part + "Item").get(i);
        String quantity = getFields(part + "Quantity").get(i);
        requireField(quantity);
        validateAmount(quantity);
        var id = validateAmount(key);
        if (id == null)
            return;
        if (id.signum() <= 0 || id.stripTrailingZeros().scale() > 0
                || id.compareTo(BigDecimal.valueOf(getFields("ItemClass").size())) > 0)
        {
            recordError(key, "Expected a valid item number");
            return;
        }
        String type = getFields("ItemClass").get(id.intValueExact() - 1);
        var allowed = inventory ? List.of("Inventory") : List.of("FiveYear", "SevenYear", "Regalia");
        if (allowed.stream().noneMatch(t -> input.readText(type).equalsIgnoreCase(t)
                || input.matchesSetting(type, "AssetLabel" + t)))
            recordError(key, "Category conflicts with " + type);
    }
}
