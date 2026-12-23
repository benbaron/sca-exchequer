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
        namedFunds =
                getFields("FundName").stream().anyMatch(fieldName -> !input.readText(fieldName).isBlank());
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
        catch (IllegalArgumentException | ArithmeticException exception)
        {
            return List.of(new ValidationFinding(FindingLevel.ERROR, "ReportingPeriod",
                    "Check ReportingYear and ReportingQuarter. " + exception.getMessage()));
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
        var reportFindings = evaluateCheck("Report", () -> report.get().warnings());
        audit.findings.addAll(reportFindings);
        if (reportFindings.stream().anyMatch(finding -> finding.level() == FindingLevel.ERROR))
            audit.runCheck("Bank", () -> BankReport.buildReport(source).warnings());
        return List.copyOf(audit.findings);
    }

    /**
     * Interprets expected input exceptions as failures of the affected calculation.
     * @param section calculation requiring attention
     * @param check calculation returning advisory messages
     */
    private void runCheck(String section, Supplier<List<String>> check)
    {
        findings.addAll(evaluateCheck(section, check));
    }

    /**
     * Evaluates one calculation so its failure can trigger an independent bank check.
     * @param section calculation requiring attention
     * @param check calculation returning advisory messages
     * @return reviews on success or an error when the calculation fails
     */
    private static List<ValidationFinding> evaluateCheck(String section, Supplier<List<String>> check)
    {
        try
        {
            return check.get().stream()
                    .map(warning -> new ValidationFinding(FindingLevel.REVIEW, section, warning))
                    .toList();
        }
        catch (IllegalArgumentException | ArithmeticException exception)
        {
            return List.of(new ValidationFinding(FindingLevel.ERROR, section,
                                                 "Calculation incomplete. " + exception.getMessage()));
        }
    }

    /**
     * Records a problem at its source.
     * @param fieldName accounting field
     * @param reason failed condition
     */
    private void recordError(String fieldName, String reason)
    {
        findings.add(new ValidationFinding(FindingLevel.ERROR, fieldName, reason));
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
            for (String fieldName : getFields(group))
            {
                String label = input.readText(fieldName).strip();
                if (label.isEmpty() || label.equals("-"))
                    continue;
                String first = seen.putIfAbsent(label, fieldName);
                if (first != null)
                    recordError(fieldName, "Duplicates " + first);
            }
        }
    }

    /**
     * Reports malformed dates while retaining other checks on the record.
     * @param fieldName named date field
     * @return parsed date or null for blank or invalid input
     */
    private LocalDate validateDate(String fieldName)
    {
        try
        {
            return input.readDate(fieldName);
        }
        catch (IllegalArgumentException exception)
        {
            recordError(fieldName, "Expected a valid date");
            return null;
        }
    }

    /**
     * Checks a required source without substituting a default.
     * @param fieldName named input
     */
    private void requireField(String fieldName)
    {
        if (input.readText(fieldName).isBlank())
            recordError(fieldName, "Required");
    }

    /**
     * Reads an optional decimal without changing the validation findings.
     * @param fieldName named amount
     * @return amount or null for invalid input
     */
    private BigDecimal parseAmount(String fieldName)
    {
        try
        {
            return input.readNumber(fieldName);
        }
        catch (IllegalArgumentException exception)
        {
            return null;
        }
    }

    /**
     * Reports a malformed decimal at its original field.
     * @param fieldName named amount or quantity
     */
    private void recordInvalidAmount(String fieldName)
    {
        recordError(fieldName, "Expected a decimal amount");
    }

    /** Checks unresolved prior-year items independently of the bank register. */
    private void validateOpeningItems()
    {
        for (int openingItemIndex = 0; openingItemIndex < getFields("CarryAmount").size(); openingItemIndex++)
        {
            String amountField = getFields("CarryAmount").get(openingItemIndex);
            var value = parseAmount(amountField);
            if (value == null)
                recordInvalidAmount(amountField);
            if (value == null || value.signum() == 0)
                continue;
            String receivedDateField = getFields("CarryReceivedDate").get(openingItemIndex);
            String clearingDateField = getFields("CarryClearingDate").get(openingItemIndex);
            String reversalDateField = getFields("CarryReversalDate").get(openingItemIndex);
            var received = validateDate(receivedDateField);
            var issued = validateDate(getFields("CarryIssueDate").get(openingItemIndex));
            var cleared = validateDate(clearingDateField);
            var reversed = validateDate(reversalDateField);
            requireField(receivedDateField);
            requireField(getFields("CarryPayee").get(openingItemIndex));
            requireField(getFields("CarryNotes").get(openingItemIndex));
            requireField(getFields("CarryAccount").get(openingItemIndex));
            validateClassification(getFields("CarryAccount").get(openingItemIndex), getFields("AccountName"));
            if (received != null && received.getYear() >= input.reportingYear)
                recordError(receivedDateField, "Opening items must predate ReportingYear");
            if (received != null && issued != null && received.isBefore(issued))
                recordError(receivedDateField, "Received before issue");
            if (received != null && cleared != null && cleared.isBefore(received))
                recordError(clearingDateField, "Cleared before receipt");
            if (reversed != null && cleared != null)
                recordError(reversalDateField, "Opening item also has " + clearingDateField);
            if (reversed != null && reversed.getYear() != input.reportingYear)
                recordError(reversalDateField, "Outside ReportingYear");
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
     * @param transactionIndex zero-based ledger entry
     * @param categories distinct classifications used by nonzero splits
     */
    private void validateCombination(int transactionIndex, Set<String> categories)
    {
        String first = getFields("Split1Amount").get(transactionIndex);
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
            !input.readText(getFields("LedgerReversalDate").get(transactionIndex)).isBlank())
            recordError(getFields("LedgerReversalDate").get(transactionIndex),
                        "A bad-debt entry cannot be reversed");
    }

    /** Visits every split, including entries following a blank or invalid amount. */
    private void validateLedger()
    {
        for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
             transactionIndex++)
        {
            var categories = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            boolean hasSplitGap = false;
            for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
            {
                String splitPrefix = "Split" + splitNumber;
                String fieldName = getFields(splitPrefix + "Amount").get(transactionIndex);
                var value = parseAmount(fieldName);
                if (value == null)
                    recordInvalidAmount(fieldName);
                if (value == null || value.signum() == 0)
                {
                    if (value != null &&
                        (!input.readText(getFields(splitPrefix + "Expense").get(transactionIndex))
                                  .isBlank() ||
                         !input.readText(getFields(splitPrefix + "Revenue").get(transactionIndex))
                                  .isBlank()))
                        recordError(fieldName, "Category without an amount");
                    hasSplitGap = true;
                    continue;
                }
                if (hasSplitGap)
                    recordError(fieldName, "Fill earlier splits first");
                categories.add(input.readText(getFields(splitPrefix + "Revenue").get(transactionIndex))
                        + input.readText(getFields(splitPrefix + "Expense").get(transactionIndex)));
                validateSplit(splitPrefix, transactionIndex);
            }
            if (!categories.isEmpty())
            {
                validateTransaction(transactionIndex);
                validateCombination(transactionIndex, categories);
            }
        }
    }

    /**
     * Checks transaction identity, timing and event order.
     * @param transactionIndex zero-based ledger entry
     */
    private void validateTransaction(int transactionIndex)
    {
        for (String field : List.of("LedgerAccount", "LedgerIssueDate", "LedgerPayee", "LedgerNotes",
                                    "LedgerBankTiming", "LedgerRecognitionTiming"))
            requireField(getFields(field).get(transactionIndex));
        String issueDateField = getFields("LedgerIssueDate").get(transactionIndex);
        String clearingDateField = getFields("LedgerClearingDate").get(transactionIndex);
        String reversalDateField = getFields("LedgerReversalDate").get(transactionIndex);
        var issued = validateDate(issueDateField);
        var cleared = validateDate(clearingDateField);
        var reversed = validateDate(reversalDateField);
        var transfer = validateDate(getFields("LedgerParty").get(transactionIndex));
        if (issued != null && issued.getYear() != input.reportingYear)
            recordError(issueDateField, "Outside ReportingYear");
        if (cleared != null && cleared.getYear() != input.reportingYear)
            recordError(clearingDateField, "Outside ReportingYear");
        if (cleared != null && issued != null && cleared.isBefore(issued))
            recordError(clearingDateField, "Precedes " + issueDateField);
        if (transfer != null && cleared != null && transfer.isAfter(cleared))
            recordError(clearingDateField, "Precedes check or transfer date");
        if (reversed != null &&
            (reversed.getYear() != input.reportingYear || issued != null && reversed.isBefore(issued) ||
             cleared != null && reversed.isBefore(cleared)))
            recordError(reversalDateField, "Check reporting year, issue and clearing dates");
        String bank = getFields("LedgerBankTiming").get(transactionIndex);
        String recognition = getFields("LedgerRecognitionTiming").get(transactionIndex);
        validateClassification(bank, TIMINGS);
        validateClassification(recognition, TIMINGS);
        validateClassification(getFields("LedgerAccount").get(transactionIndex), getFields("AccountName"));
        if (namedFunds)
        {
            String fund = getFields("LedgerFund").get(transactionIndex);
            requireField(fund);
            validateClassification(fund, getFields("FundName"));
        }
        if (!input.matchesSetting(bank, "CurrentTiming") &&
            !input.matchesSetting(recognition, "CurrentTiming") &&
            input.readText(getFields("LedgerCardMerchant").get(transactionIndex)).isBlank())
            recordError(bank, "Either bank or budget timing must be current without a merchant");
    }

    /**
     * Checks classification and required references before totals obscure individual splits.
     * @param splitPrefix split prefix
     * @param transactionIndex zero-based ledger entry
     */
    private void validateSplit(String splitPrefix, int transactionIndex)
    {
        String expense = getFields(splitPrefix + "Expense").get(transactionIndex);
        String revenue = getFields(splitPrefix + "Revenue").get(transactionIndex);
        String function = getFields(splitPrefix + "Function").get(transactionIndex);
        boolean spending = !input.readText(expense).isBlank();
        validateClassification(expense, EXPENSES);
        validateClassification(revenue, REVENUES);
        validateClassification(function, FUNCTIONS);
        if (input.readText(expense).isBlank() == input.readText(revenue).isBlank())
            recordError(getFields(splitPrefix + "Amount").get(transactionIndex),
                        "Select exactly one of " + revenue + " and " + expense);
        if (spending)
            requireField(function);
        boolean advance = input.matchesSetting(expense, "ExpenseLabelAdvance")
                || input.matchesSetting(expense, "ExpenseLabelSecurityDeposit")
                || input.matchesSetting(revenue, "RevenueLabelAdvanceReturned")
                || input.matchesSetting(revenue, "RevenueLabelDepositReturned");
        if (advance && !input.matchesSetting(function, "ActivityLabel"))
            recordError(function, "Advances and security deposits require ActivityLabel");
        String bank = getFields("LedgerBankTiming").get(transactionIndex);
        if (input.matchesSetting(expense, "ExpenseLabelTaxRemitted") &&
            !input.matchesSetting(bank, "CurrentTiming"))
            recordError(bank, "Tax remittance requires CurrentTiming");
        if (input.matchesSetting(revenue, "RevenueLabelTaxCollected") &&
            !input.matchesSetting(getFields("LedgerRecognitionTiming").get(transactionIndex),
                                  "CurrentTiming"))
            recordError(getFields("LedgerRecognitionTiming").get(transactionIndex),
                        "Tax collection requires CurrentTiming");
        if ((advance && spending || input.matchesSetting(expense, "ExpenseLabelTransferOut") ||
             input.matchesSetting(revenue, "RevenueLabelTransferIn")) &&
            !input.matchesSetting(bank, "CurrentTiming"))
            recordError(bank, "Transfer, advance or deposit requires CurrentTiming");
        if (advance || input.matchesSetting(expense, "ExpenseLabelTaxRemitted")
                || input.matchesSetting(expense, "ExpenseLabelInsurance")
                || input.matchesSetting(revenue, "RevenueLabelEvents")
                || input.matchesSetting(revenue, "RevenueLabelDemonstrations")
                || input.matchesSetting(expense, "ExpenseLabelEventRefunds"))
            requireField(getFields("LedgerBudgetItem").get(transactionIndex));
        if (input.matchesSetting(expense, "ExpenseLabelMerchantFees")
                || input.matchesSetting(expense, "ExpenseLabelMerchantRemittance"))
            requireField(getFields("LedgerCardMerchant").get(transactionIndex));
        boolean inventory = input.matchesSetting(expense, "ExpenseLabelInventory")
                || input.matchesSetting(revenue, "RevenueLabelInventorySales");
        if (inventory || input.matchesSetting(expense, "ExpenseLabelEquipment")
                || input.matchesSetting(revenue, "RevenueLabelAssetSales"))
            validateItem(splitPrefix, transactionIndex, inventory);
    }

    /**
     * Resolves item references against declared asset classes.
     * @param splitPrefix split prefix
     * @param transactionIndex zero-based ledger entry
     * @param inventory whether the classification requires inventory
     */
    private void validateItem(String splitPrefix, int transactionIndex, boolean inventory)
    {
        String fieldName = getFields(splitPrefix + "Item").get(transactionIndex);
        String quantity = getFields(splitPrefix + "Quantity").get(transactionIndex);
        requireField(quantity);
        if (parseAmount(quantity) == null)
            recordInvalidAmount(quantity);
        var itemId = parseAmount(fieldName);
        if (itemId == null)
        {
            recordInvalidAmount(fieldName);
            return;
        }
        if (itemId.signum() <= 0 || itemId.stripTrailingZeros().scale() > 0
                || itemId.compareTo(BigDecimal.valueOf(getFields("ItemClass").size())) > 0)
        {
            recordError(fieldName, "Expected a valid item number");
            return;
        }
        String type = getFields("ItemClass").get(itemId.intValueExact() - 1);
        var allowed = inventory ? List.of("Inventory") : List.of("FiveYear", "SevenYear", "Regalia");
        if (allowed.stream().noneMatch(assetClass -> input.readText(type).equalsIgnoreCase(assetClass)
                || input.matchesSetting(type, "AssetLabel" + assetClass)))
            recordError(fieldName, "Category conflicts with " + type);
    }
}
