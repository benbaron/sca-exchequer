package org.sca.exchequer;

import java.util.*;

/**
 * Bidirectional bindings for the 2026-03 report. Names identify accounting concepts.
 * One-based suffixes identify positions in a named range, independent of its location.
 */
public final class WorkbookNames
{
    /** External receipts share one row index across the ordinary and event columns. */
    private static void bindTransferSchedules()
    {
        bindField("CorporateRecipient", "WorkbookTables!Q5");
        bindSeries("CorporateAlias", "Summary!AD", 17, 21);
        for (String pair : List.of("JN KingdomIn", "JY KingdomOut", "KK ExternalIn",
                "KL ExternalEventIn", "LC ExternalOut"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            String prefix = "Transfer" + parts[1];
            bindSeries(prefix, column, 13, 612);
            bindField(prefix + "Total", column + 9);
        }
    }

    /** Maps compact lot rows separately from the source inventory identifiers. */
    private static void bindPropertySchedules()
    {
        for (String pair : List.of("AU StockOpeningCost", "AV StockOpeningUnits",
                "AW StockClosingCost", "AX StockClosingUnits", "BG EquipmentUnits",
                "BH EquipmentLife", "BJ EquipmentOpeningCost", "BK EquipmentPriorDepreciation",
                "BL EquipmentClosingCost", "BM EquipmentCharge", "BN EquipmentRetiredDepreciation",
                "BO EquipmentClosingDepreciation"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            bindSeries(parts[1], column, 13, 521);
            if (parts[1].startsWith("Stock"))
                bindField(parts[1] + "Total", column + 9);
            else if (!parts[1].equals("EquipmentUnits") && !parts[1].equals("EquipmentLife"))
                bindField(parts[1] + "Total", column + 8);
        }
    }

    /** All bindings belong to the reference template. */
    private WorkbookNames()
    {
    }

    private static final Map<String, String> addresses = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private static final Map<String, String> names = new HashMap<>();
    private static final Map<String, List<String>> groups = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** Registers a unique workbook binding.
     * @param name stable accounting name
     * @param address template cell
     */
    private static void bindField(String name, String address)
    {
        if (groups.containsKey(name) || addresses.putIfAbsent(name, address) != null ||
            names.putIfAbsent(address, name) != null)
            throw new IllegalStateException("Duplicate binding " + name + " " + address);
    }

    /** Binds consecutive named rows in a single column.
     * @param column sheet-qualified column
     * @param firstRow first worksheet row
     * @param prefix common name prefix
     * @param fields ordered space-separated field names
     */
    private static void bindRows(String column, int firstRow, String prefix, String fields)
    {
        for (String field : fields.split(" "))
            bindField(prefix + field, column + firstRow++);
    }

    /** Registers an indexed range in template order.
     * @param name range name
     * @param column sheet-qualified column
     * @param firstRow first worksheet row
     * @param lastRow last worksheet row, inclusive
     */
    private static void bindSeries(String name, String column, int firstRow, int lastRow)
    {
        List<String> members = new ArrayList<>();
        for (int worksheetRow = firstRow; worksheetRow <= lastRow; worksheetRow++)
        {
            bindField(name + "_" + (worksheetRow - firstRow + 1), column + worksheetRow);
            members.add(name + "_" + (worksheetRow - firstRow + 1));
        }
        registerRange(name, List.copyOf(members));
    }

    /** Defines a financial subtotal over previously named cells.
     * @param name subtotal range
     * @param prefix period or statement prefix
     * @param fields member names in calculation order
     */
    private static void defineGroup(String name, String prefix, String fields)
    {
        registerRange(name,
                      Arrays.stream(fields.split(" ")).map(fieldSuffix -> prefix + fieldSuffix).toList());
    }

    /**
     * Prevents a later declaration from silently replacing an existing range.
     * @param name unique range name
     * @param members ordered symbolic fields
     */
    private static void registerRange(String name, List<String> members)
    {
        if (!addresses.keySet().containsAll(members))
            throw new IllegalStateException("Undefined field in " + name);
        if (addresses.containsKey(name) || groups.putIfAbsent(name, members) != null)
            throw new IllegalStateException("Duplicate range " + name);
    }

    /** Resolves a name without accepting misspelled fields as blanks.
     * @param name case-insensitive field name
     * @return sheet-qualified address
     * @throws IllegalArgumentException if the field is unknown
     */
    public static String resolveCell(String name)
    {
        var result = addresses.get(name);
        if (result == null)
            throw new IllegalArgumentException("Unknown workbook name: " + name);
        return result;
    }

    /** Retrieves a named set of cells in calculation order.
     * @param name range name
     * @return immutable ordered worksheet addresses
     * @throws IllegalArgumentException if the range is unknown
     */
    public static List<String> resolveRange(String name)
    {
        return getFields(name).stream().map(WorkbookNames::resolveCell).toList();
    }

    /**
     * Provides ordered symbolic keys for calculations, independent of worksheet addresses.
     * @param name case-insensitive range name
     * @return immutable list of member names
     * @throws IllegalArgumentException if the range is unknown
     * @see #resolveRange
     */
    public static List<String> getFields(String name)
    {
        var result = groups.get(name);
        if (result == null)
            throw new IllegalArgumentException("Unknown range: " + name);
        return result;
    }

    /** Looks up a result's canonical field name.
     * @param address sheet-qualified address
     * @return the unique accounting field
     * @throws IllegalArgumentException if the template has no binding
     */
    public static String resolveName(String address)
    {
        var result = names.get(address);
        if (result == null)
            throw new IllegalArgumentException("Unmapped worksheet cell: " + address);
        return result;
    }

    /** Lists scalar bindings, including individual range members.
     * @return read-only name-to-address map
     */
    public static Map<String, String> getBindings()
    {
        return Collections.unmodifiableMap(addresses);
    }

    /** Lists available ranges.
     * @return read-only range names
     */
    public static Set<String> getRanges()
    {
        return Collections.unmodifiableSet(groups.keySet());
    }

    private static final int FIRST_LEDGER_ROW = 9;

    /**
     * Preserves source row references in the pending register.
     * @param transactionIndex zero-based transaction position
     * @return one-based row in the original template
     */
    static int getLedgerRow(int transactionIndex)
    {
        return FIRST_LEDGER_ROW + transactionIndex;
    }

    private static final String ASSETS =
            "Cash InterestBearingCash Receivables Inventory Regalia DepreciableEquipment "
            + "AccumulatedDepreciation PrepaidExpenses OtherAssets";
    private static final String DEBTS = "NewsletterLiability DeferredRevenue Payables OtherLiabilities";
    private static final String PENDING = "OutstandingPayments PendingChecks PendingCash";
    private static final String REVENUES =
            "Fundraising ExternalFundraising Donations Demonstrations Events KingdomTransfers "
            + "OtherTransfers Interest InventorySales OtherSales Newsletter Advertising OtherIncome";
    private static final String COSTS =
            "Advertising BadDebt BankFees Depreciation EquipmentRental Honoraria Food Supplies Insurance "
            + "Occupancy Postage Printing AssetDisposals Telephone Travel";
    private static final List<String> COST_LINES = List.of(COSTS.split(" "));
    private static final String EXPENSES =
            "OperatingExpenses OtherExpenses Donations TransfersOut OtherRemittances";
    private static final List<String> PERIODS = List.of("Opening", "Closing", "Change");
    private static final List<String> FUNCTIONS = List.of("Administration", "Activity", "Fundraising");

    private static final String[] EXPENSE_CATEGORIES =
            ("Advertising BankFees MerchantFees MerchantRemittance Advance EquipmentRental Honoraria Food "
             + "Supplies Equipment Inventory Insurance Occupancy SecurityDeposit Postage Printing Telephone "
             + "Travel Donations KingdomTransfers OtherTransfers CorporateTransfers TaxRemitted "
             + "OtherExpenses EventRefunds AdvertisingMaterials BadDebt TransferOut None")
                    .split(" ");
    private static final String[] REVENUE_CATEGORIES =
            ("Events Donations Demonstrations AdvanceReturned Interest AssetSales InventorySales "
             + "DepositReturned OtherSales InternalFundraising ExternalFundraising OtherIncome "
             + "KingdomTransfers OtherTransfers TaxCollected DebtRecovery StaleChecks Newsletter Advertising "
             + "TransferIn None")
                    .split(" ");
    private static final String[] ASSET_FIELDS =
            ("OpeningDepreciation ClosingDepreciation AdministrationDepreciation ActivityDepreciation "
             + "FundraisingDepreciation OpeningInventory OpeningRegalia OpeningFiveYear OpeningSevenYear "
             + "ClosingInventory ClosingRegalia ClosingFiveYear ClosingSevenYear InventorySold RegaliaSold "
             + "FiveYearSold SevenYearSold AdministrationDisposals ActivityDisposals FundraisingDisposals")
                    .split(" ");
    private static final String[] MONTHS =
            "Opening January February March April May June July August September October November December"
                    .split(" ");
    static
    {
        bindStatements();
        bindConsolidation();
        bindSettings();
        bindOfficers();
        bindRegisters();
        bindBudget();
        bindLedger();
        bindAccounts();
        bindInventory();
        bindHoldings();
        bindAssetSources();
        bindLiabilitySources();
        bindOpenItems();
        bindPropertySchedules();
        bindTransferSchedules();
        for (String pair : List.of("GC DonationsReceived", "GQ OtherIncome", "GY Advertising",
                "HN BadDebt", "HW Honoraria", "IE Insurance", "IN OtherExpenses", "IZ DonationsPaid"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            String prefix = "Support" + parts[1];
            bindSeries(prefix, column, 13, 632);
            bindField(prefix + "Total", column + 9);
        }
    }

    /** Binds the eight entry sections and their calculated subtotals. */
    private static void bindBudget()
    {
        bindSeries("LedgerBudgetItem", "Ledger!L", FIRST_LEDGER_ROW, 608);
        bindSeries("EventMerchant", "Summary!AR", 3, 5);
        for (String pair : List.of("FC FundraiserAmount", "FK EventGross", "FL EventFeesSigned",
                "FM EventRefundsSigned", "FN EventProceeds", "FP EventFinalProceeds"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            bindSeries(parts[1], column, 13, parts[0].equals("FC") ? 612 : 72);
            bindField(parts[1] + "Total", column + 9);
        }
        int[] starts = {9, 23, 41, 52, 67, 87, 94, 101};
        int[] totals = {19, 38, 44, 64, 84, 91, 98, 104, 46, 48, 106, 108};
        var sections = List.of("Restricted", "Event", "General", "Officer", "Administration",
                               "Equipment", "Marketing", "Overhead", "Unrestricted", "Revenue",
                               "Expense", "Net");
        for (int sectionIndex = 0; sectionIndex < sections.size(); sectionIndex++)
        {
            String prefix = "Budget" + sections.get(sectionIndex);
            if (sectionIndex < starts.length)
                bindSeries(prefix + "Name", "Budget!F", starts[sectionIndex], totals[sectionIndex] - 1);
            for (String pair : List.of("GPlan", "IActual", "KVariance", "LRate"))
            {
                String column = "Budget!" + pair.charAt(0);
                String fieldName = prefix + pair.substring(1);
                if (sectionIndex < starts.length)
                    bindSeries(fieldName + "Line", column, starts[sectionIndex], totals[sectionIndex] - 1);
                bindField(fieldName, column + totals[sectionIndex]);
            }
        }
        bindField("BudgetUnassigned", "Budget!I110");
        bindField("BudgetBeforeAdjustments", "Budget!I111");
        bindField("BudgetAdjustments", "Budget!I134");
        bindField("BudgetAdjustedNet", "Budget!I136");
        bindField("BudgetDifference", "Budget!I138");
    }

    /** Binds register filters, transaction metadata and cached totals. */
    private static void bindRegisters()
    {
        bindSeries("LedgerPayee", "Ledger!H", FIRST_LEDGER_ROW, 608);
        bindSeries("LedgerNotes", "Ledger!I", FIRST_LEDGER_ROW, 608);
        bindSeries("CarryReceivedDate", "Outstanding!C", 14, 33);
        bindSeries("CarryIssueDate", "Outstanding!D", 14, 33);
        bindSeries("CarryPayee", "Outstanding!G", 14, 33);
        bindSeries("CarryNotes", "Outstanding!H", 14, 33);
        bindRows("TransactionsList!F", 6, "Filter",
                 "Period Revenue Expense Budget Fund Function BalanceType Merchant");
        bindRows("Summary!AE", 5, "BalanceType", "Receivable Deferred Payable Prepaid");
        bindSeries("TransactionBalance", "TransactionsList!O", 16, 2415);
        bindSeries("TransactionAmount", "TransactionsList!L", 16, 2415);
        bindSeries("TransactionBank", "TransactionsList!M", 16, 2415);
        bindSeries("TransactionBudget", "TransactionsList!N", 16, 2415);
        bindField("TransactionTotal", "TransactionsList!L8");
        bindField("TransactionBankTotal", "TransactionsList!M8");
        bindField("TransactionBudgetTotal", "TransactionsList!N8");
        bindSeries("PaymentAmount", "AllChecksTfrs!K", 8, 606);
        bindSeries("GroupedPayment", "AllChecksTfrs!U", 8, 606);
    }

    /** Maps branch identity, officer contacts, committee membership and certification. */
    private static void bindOfficers()
    {
        bindRows("Summary!D", 6, "Branch", "Type Kingdom Location Name");
        bindField("BranchCurrency", "Summary!H8");
        bindField("ReportingEntity", "Summary!B2");
        bindField("BranchHeading", "Summary!B3");
        bindField("OfficerHeading", "Exchequers!B4");
        bindField("CommitteeHeading", "FinancialCommittee!B4");
        bindField("CommitteeSetup", "FinancialCommittee!B7");
        bindField("CommitteeExchequerName", "FinancialCommittee!C13");
        bindField("CommitteeExchequerMembership", "FinancialCommittee!D13");
        bindField("CommitteeExchequerExpiry", "FinancialCommittee!E13");
        bindField("CommitteeExchequerSocietyName", "FinancialCommittee!C14");
        for (int officerIndex = 0; officerIndex <= 3; officerIndex++)
        {
            String prefix = officerIndex == 0 ? "Exchequer" : "Deputy" + officerIndex;
            int start = 8 + 8 * officerIndex;
            if (officerIndex > 0)
                bindField(prefix + "Title", "Exchequers!G" + (start - 1));
            bindRows("Exchequers!C", start, prefix, "LegalName SocietyName");
            bindRows("Exchequers!L", start, prefix, "Membership Expiry");
            bindField(prefix + "Address", "Exchequers!D" + (start + 2));
            bindRows("Exchequers!K", start + 2, prefix, "City Country");
            bindRows("Exchequers!C", start + 3, prefix, "Region Phone");
            bindField(prefix + "PostalCode", "Exchequers!G" + (start + 3));
            bindField(prefix + "PersonalEmail", "Exchequers!H" + (start + 4));
            bindField(prefix + "OfficeEmail",
                      (officerIndex == 0 ? "Exchequers!F" : "Exchequers!G") + (start + 5));
        }
        for (int memberIndex = 0; memberIndex <= 18; memberIndex++)
        {
            String prefix = memberIndex == 0 ? "Seneschal" : "CommitteeMember" + memberIndex;
            int start = memberIndex == 0 ? 11 : 13 + 2 * memberIndex;
            if (memberIndex > 0)
                bindField(prefix + "Title", "FinancialCommittee!B" + start);
            bindRows("FinancialCommittee!C", start, prefix, "LegalName SocietyName");
            bindField(prefix + "Membership", "FinancialCommittee!D" + start);
            bindField(prefix + "Expiry", "FinancialCommittee!E" + start);
        }
        bindRows("BalanceStmt!B", 40, "", "ExchequerCaption SeneschalCaption");
        bindRows("BalanceStmt!G", 40, "", "ExchequerSignature SeneschalSignature");
        bindRows("BalanceStmt!I", 40, "", "ExchequerSignedDate SeneschalSignedDate");
    }

    /** Binds the consolidated financial lines and book review metadata. */
    private static void bindConsolidation()
    {
        String column = "WorkbookSummary!C";
        bindField("LastBookReviewDate", column + 2);
        bindField("WorkbookReportStatus", column + 3);
        bindField("NegativeReportFiled", column + 5);
        for (int periodIndex = 0; periodIndex < 2; periodIndex++)
        {
            String prefix = "Consolidated" + PERIODS.get(periodIndex);
            bindRows(column, 7 + 18 * periodIndex, prefix,
                     ASSETS + " TotalAssets " + DEBTS + " TotalLiabilities");
            bindField(prefix + "NetWorth", column + (23 + 18 * periodIndex));
        }
        bindRows(column, 43, "Consolidated", "ChangeNetWorth ReportedIncome Difference");
        String revenue = REVENUES.replace("InventorySales", "InventorySalesGross InventorySalesCost")
                .replace("Advertising", "AdvertisingGross AdvertisingCost");
        bindRows(column, 47, "ConsolidatedIncome", revenue);
        defineGroup("ConsolidatedRevenueLines", "Income", revenue);
        bindField("ConsolidatedGrossIncome", column + 62);
        for (int functionIndex = 0; functionIndex < FUNCTIONS.size(); functionIndex++)
            bindRows(column, 64 + 17 * functionIndex,
                     "Consolidated" + FUNCTIONS.get(functionIndex) + "Expense", COSTS + " Total");
        bindField("ConsolidatedOperatingExpenses", column + 114);
        bindRows(column, 116, "Consolidated",
                 "OtherExpenses Donations TransfersOut OtherRemittances TotalExpenses");
        bindField("ConsolidatedNetIncome", column + 122);
    }

    /** Binds balance, income and reconciliation lines and their summation ranges. */
    private static void bindStatements()
    {
        for (int periodIndex = 0; periodIndex < 3; periodIndex++)
        {
            String periodName = PERIODS.get(periodIndex), columnPrefix = "BalanceStmt!"
                                             + "HIJ".charAt(periodIndex);
            bindRows(columnPrefix, 8, periodName, PENDING + " NonInterestCash CashSubtotal");
            bindRows(columnPrefix, 15, periodName, ASSETS + " TotalAssets");
            bindRows(columnPrefix, 27, periodName, DEBTS + " TotalLiabilities");
            bindField(periodName + "NetWorth", columnPrefix + 33);
            defineGroup(periodName + "Assets", periodName, ASSETS);
            defineGroup(periodName + "Liabilities", periodName, DEBTS);
            defineGroup(periodName + "CashComponents", periodName, PENDING + " NonInterestCash");
            if (periodIndex == 2)
                continue;
            String summary = "Summary!"
                             + "GH".charAt(periodIndex);
            bindRows(summary, 13, "Summary" + periodName, PENDING + " OutstandingTotal");
            defineGroup(periodName + "OutstandingItems", "Summary" + periodName, PENDING);
            bindRows(summary, 32, "Summary" + periodName, "Receivables PrepaidExpenses OtherAssets");
            bindRows(summary, 38, "Summary" + periodName,
                     "Inventory DepreciableEquipment AccumulatedDepreciation Regalia");
            bindRows(summary, 45, "Summary" + periodName, "DeferredRevenue Payables OtherLiabilities");
            bindRows("BalanceStmt!"
                             + "PQ".charAt(periodIndex),
                     10, periodName + "Bank", "NonInterest Interest Total");
        }
        bindRows("BalanceStmt!J", 35, "",
                 "ReportedNetWorthChange ReportedNetIncome ReconciliationDifference");
        bindRows("IncomeStmt!H", 8, "Income", REVENUES);
        defineGroup("RevenueLines", "Income", REVENUES);
        bindField("GrossIncome", "IncomeStmt!H21");
        bindRows("IncomeStmt!H", 39, "",
             EXPENSES + " TotalExpenses NetIncome IncomeNetWorthChange IncomeDifference");
        defineGroup("ExpenseLines", "", EXPENSES);
        for (int expenseColumnIndex = 0; expenseColumnIndex < 4; expenseColumnIndex++)
        {
            String prefix =
                    expenseColumnIndex == 3 ? "Expense" : FUNCTIONS.get(expenseColumnIndex) + "Expense";
            bindRows("IncomeStmt!"
                             + "EFGH".charAt(expenseColumnIndex),
                     24, prefix, COSTS);
            defineGroup(expenseColumnIndex == 3 ? "ExpenseLinesDetail" : prefix + "Lines", prefix, COSTS);
            if (expenseColumnIndex < 3)
                bindField(prefix + "Total", "IncomeStmt!"
                                                 + "EFG".charAt(expenseColumnIndex) + 39);
        }
        for (int worksheetRow : java.util.List.of(12, 16, 17, 19))
        {
            String purpose = resolveName("IncomeStmt!H" + worksheetRow);
            bindField(purpose + "Gross", "IncomeStmt!F" + worksheetRow);
            bindField(purpose + "Cost", "IncomeStmt!G" + worksheetRow);
        }
        bindRows("IncomeStmt!Q", 6, "", "FiveYearSaleCost SevenYearSaleCost RegaliaSaleCost OtherSaleCosts");
        defineGroup("OtherSaleCostLines", "", "FiveYearSaleCost SevenYearSaleCost RegaliaSaleCost");
        bindField("InventorySaleCost", "IncomeStmt!Q3");
        bindField("PaymentRecovery", "IncomeStmt!Q20");
        bindField("ReceiptReversal", "IncomeStmt!Q22");
        bindField("IncomeSameEntity", "IncomeStmt!Q24");
    }

    /** Maps report configuration, opening items and the selected pending register. */
    private static void bindSettings()
    {
        bindRows("Summary!H", 6, "", "ReportingYear ReportingQuarter");
        bindField("MerchantSameEntity", "Summary!AB10");
        bindRows("Summary!AE", 20, "", "ActivityLabel AdministrationLabel FundraisingLabel");
        bindRows("Summary!AE", 24, "", "AlternateTiming CurrentTiming FutureTiming");
        bindRows("Summary!AH", 16, "", "InterestYes InterestNo");
        bindSeries("FundName", "Summary!B", 59, 88);
        bindSeries("FundOpening", "Summary!G", 59, 88);
        bindSeries("FundClosing", "Summary!H", 59, 88);
        bindSeries("FundChange", "Summary!I", 59, 88);
        bindField("OpeningFundTotal", "Summary!G89");
        bindField("ClosingFundTotal", "Summary!H89");
        bindField("FundTotalChange", "Summary!I89");
        bindField("OpeningFundBasis", "Summary!G96");
        bindField("ClosingFundBasis", "Summary!H96");
        bindRows("FundTransfers!E", 7, "", "FundTransfersOut FundTransfersIn FundTransferDifference");
        bindSeries("LedgerFund", "Ledger!N", FIRST_LEDGER_ROW, 608);
        bindSeries("AccountName", "Summary!B", 19, 28);
        bindSeries("AccountOpening", "Summary!G", 19, 28);
        for (String pair :
             List.of("E Reference", "F ClearingDate", "J Account", "K Amount", "L ReversalDate"))
            bindSeries("Carry" + pair.substring(2), "Outstanding!" + pair.charAt(0), 14, 33);
        bindSeries("RegisterSourceRow", "Outstanding!P", 41, 325);
        bindSeries("RegisterAmount", "Outstanding!K", 41, 325);
        for (String pair : List.of("AG Opening", "AH Resolved", "AI Added", "AJ Closing"))
            bindRows("Outstanding!" + pair.substring(0, 2), 53, "Register" + pair.substring(3), PENDING);
        bindField("ReversedPayments", "Outstanding!AH57");
        bindField("ReversedReceipts", "Outstanding!AH60");
    }

    /** Maps ledger entry ranges and category breakdowns for all four splits. */
    private static void bindLedger()
    {

        bindRows("Summary!Y", 16, "RevenueLabel", String.join(" ", REVENUE_CATEGORIES));
        bindRows("Summary!AB", 16, "ExpenseLabel", String.join(" ", EXPENSE_CATEGORIES));
        bindRows("IncomeStmt!L", 3, "Revenue", String.join(" ", REVENUE_CATEGORIES));
        bindRows("Ledger!TB", 9, "LedgerRevenue", String.join(" ", REVENUE_CATEGORIES));
        bindRows("Ledger!TV", 9, "LedgerExpense", String.join(" ", EXPENSE_CATEGORIES));
        bindRows("IncomeStmt!O", 30, "CategoryTotal", String.join(" ", EXPENSE_CATEGORIES));
        for (int functionIndex = 0; functionIndex < 3; functionIndex++)
        {
            bindRows("Ledger!T"
                             + "STU".charAt(functionIndex),
                     9, "Ledger" + FUNCTIONS.get(functionIndex), String.join(" ", EXPENSE_CATEGORIES));
            bindRows("IncomeStmt!"
                             + "LMN".charAt(functionIndex),
                     30, "Category" + FUNCTIONS.get(functionIndex), String.join(" ", EXPENSE_CATEGORIES));
        }
        for (String pair : List.of("C NetAmount", "D IssueDate", "E ClearingDate", "F Reference", "J Account",
                                   "K BankTiming", "M RecognitionTiming", "Q ReversalDate", "V IssueMonth",
                                   "W InPeriod", "X Active", "HW CurrentRecognition", "FU EarlyClearance"))
        {
            String[] parts = pair.split(" ");
            bindSeries("Ledger" + parts[1], "Ledger!" + parts[0], FIRST_LEDGER_ROW, 608);
        }
        List<String> receipts = List.of("SX", "SY", "SZ", "TA");
        String[] costs = "TG TH TI TJ TK TL TM TN TO TP TQ TR".split(" ");
        for (int splitIndex = 0; splitIndex < 4; splitIndex++)
        {
            String split = "Split" + (splitIndex + 1);
            for (String pair :
                 List.of("H Amount", "I Revenue", "J Expense", "K Function", "O Signed", "R Recognized"))
                bindSeries(split + pair.substring(2),
                           "Ledger!"
                                   + "ABCD".charAt(splitIndex) + pair.charAt(0),
                           FIRST_LEDGER_ROW, 608);
            bindRows("Ledger!" + receipts.get(splitIndex), 9, split + "Revenue",
                     String.join(" ", REVENUE_CATEGORIES));
            for (int functionIndex = 0; functionIndex < 3; functionIndex++)
                bindRows("Ledger!" + costs[3 * splitIndex + functionIndex], 9,
                         split + FUNCTIONS.get(functionIndex), String.join(" ", EXPENSE_CATEGORIES));
        }
    }

    /** Preserves account slots and names each monthly snapshot by cutoff. */
    private static void bindAccounts()
    {
        bindSeries("BankOpening", "BalanceStmt!U", 9, 18);
        bindSeries("BankClosing", "BalanceStmt!V", 9, 18);
        bindSeries("BankDifference", "BalanceStmt!X", 9, 17);
        bindSeries("BankReview", "BalanceStmt!Z", 9, 17);
        bindField("AllBanksOpening", "BalanceStmt!U19");
        bindField("AllBanksClosing", "BalanceStmt!V19");
        bindField("AllBanksDifference", "BalanceStmt!X19");
        String[] columns = "AR AS AT AU AV AW AX AY AZ BA BB BC BD".split(" ");

        for (int monthIndex = 0; monthIndex < MONTHS.length; monthIndex++)
            bindField("UndepositedRemaining" + MONTHS[monthIndex], "Outstanding!" + columns[monthIndex] + 47);
        for (int slot = 1; slot <= 10; slot++)
        {
            int start = 8 + 15 * (slot - 1);
            String prefix = getBankName(slot - 1);
            bindField(prefix + "InterestFlag", "Accounts!B" + (start + 6));
            if (slot < 10)
                bindField(prefix + "InitialStatement", "Accounts!C" + (start + 8));
            bindField(prefix + "InitialBook", "Accounts!C" + (start + 9));
            bindField(prefix + "ReportedBalance", "Accounts!X" + (start + 2));
            if (slot < 10)
                bindRows("Accounts!X", start + 4, prefix, "Difference Review");
            for (int monthIndex = 0; monthIndex < MONTHS.length; monthIndex++)
                bindRows("Accounts!"
                                 + "EFGHIJKLMNOPQ".charAt(monthIndex),
                         start, prefix + MONTHS[monthIndex], "Book Statement Pending Adjusted Difference");
        }
    }

    /** Maps each opening item and the corresponding remaining balance in the support tables. */
    private static void bindOpenItems()
    {
        bindSeries("LedgerSettlement", "Ledger!P", FIRST_LEDGER_ROW, 608);
        bindOpenItem("Receivable", "AssetDetails!", 14, 23, "AL");
        bindOpenItem("Prepaid", "AssetDetails!", 31, 51, "CB");
        bindOpenItem("OtherAsset", "AssetDetails!", 59, 66, "CP");
        bindOpenItem("Deferred", "LiabilityDetails!", 12, 30, "DI");
        bindOpenItem("Payable", "LiabilityDetails!", 38, 47, "DY");
        bindOpenItem("OtherLiability", "LiabilityDetails!", 54, 62, "EO");
    }

    /**
     * Associates one opening range with its consolidated support amounts.
     * @param prefix schedule field prefix
     * @param sheet opening worksheet qualifier
     * @param firstRow first opening position
     * @param lastRow last opening position
     * @param column support table amount column
     */
    private static void bindOpenItem(String prefix, String sheet, int firstRow, int lastRow, String column)
    {
        for (String pair : List.of("B Party", "C Year", "D Reason", "E Type", "F Budget",
                                   "H Detail", "I Settlement", "J Remaining"))
            bindSeries(prefix + pair.substring(2), sheet + pair.charAt(0), firstRow, lastRow);
        bindField(prefix + "OpenTotal", "WorkbookTables!" + column + 9);
        bindSeries(prefix + "OpenAmount", "WorkbookTables!" + column, 13, 1012);
    }

    /** Connects opening obligations and ledger activity to the liability schedule. */
    private static void bindLiabilitySources()
    {
        bindSeries("LedgerCardMerchant", "Ledger!O", FIRST_LEDGER_ROW, 608);
        bindSeries("DeferredActivity", "Ledger!PL", FIRST_LEDGER_ROW, 608);
        bindSeries("PayableActivity", "Ledger!PN", FIRST_LEDGER_ROW, 608);
        bindSeries("OtherLiabilityActivity", "Ledger!PP", FIRST_LEDGER_ROW, 608);
    }

    /** Binds opening detail, timing, item quantities and per-transaction asset changes. */
    private static void bindAssetSources()
    {
        bindField("PreviousTiming", "Summary!AE27");
        bindSeries("LedgerParty", "Ledger!G", FIRST_LEDGER_ROW, 608);
        bindSeries("ReceivableActivity", "Ledger!PK", FIRST_LEDGER_ROW, 608);
        bindSeries("PrepaidActivity", "Ledger!PM", FIRST_LEDGER_ROW, 608);
        bindSeries("OtherAssetActivity", "Ledger!PO", FIRST_LEDGER_ROW, 608);
        for (int splitIndex = 0; splitIndex < 4; splitIndex++)
        {
            String prefix = "Split" + (splitIndex + 1);
            String column = "Ledger!" + "ABCD".charAt(splitIndex);
            bindSeries(prefix + "Item", column + "L", FIRST_LEDGER_ROW, 608);
            bindSeries(prefix + "Quantity", column + "M", FIRST_LEDGER_ROW, 608);
        }
        bindSeries("ItemFunction", "Assets&Inventory!J", 11, 519);
        bindField("ItemClassPlaceholder", "Summary!AI4");
        bindRows("Summary!AI", 5, "AssetLabel", "Inventory FiveYear SevenYear Regalia");
        for (String pair : List.of("B Acquired", "D OpeningUnits", "E OpeningCost", "I Class", "R Released",
                                   "T ReleasedUnits", "AE AppraisalDate", "AF AppraisedUnitValue"))
        {
            String[] parts = pair.split(" ");
            bindSeries("Item" + parts[1], "Assets&Inventory!" + parts[0], 11, 519);
        }
    }

    /** Maps custody inputs separately from the assets carried on the balance sheet. */
    private static void bindHoldings()
    {
        String[] supplies =
                ("Acquired Description Count Value UnitValue Guardian Email Phone "
                 +
                 "CustodyDate Confirmed Returned Notes RemovalApprover RemovalReason Removed AdditionalNotes")
                        .split(" ");
        for (int supplyColumnIndex = 0; supplyColumnIndex < supplies.length; supplyColumnIndex++)
            bindSeries("Supply" + supplies[supplyColumnIndex], "Supplies!" + (char)('B' + supplyColumnIndex),
                       10, 2009);
        for (String pair : List.of("C Description", "F PurchasedUnits", "G PurchaseCost", "H UnitValue",
                "K Guardian", "L Email", "M Phone", "N CustodyDate", "O Confirmed", "P Notes",
                "Q RemovalApprover", "S RemovalReason", "X SoldUnits", "Y Proceeds", "Z CostSold",
                "AB NetCostSold", "AC SaleGain", "AH ClosingUnits", "AI ClosingValue"))
        {
            String[] parts = pair.split(" ");
            bindSeries("Item" + parts[1], "Assets&Inventory!" + parts[0], 11, 519);
        }
    }

    /** Maps inventory detail and its total row by valuation or expense purpose. */
    private static void bindInventory()
    {
        bindField("DepreciationEnabled", "Assets&Inventory!BD2");

        String[] assetColumns = "AN AW AX AY AZ BZ CA CB CC CK CL CM CN CP CQ CR CS CZ DA DB".split(" ");
        for (int assetFieldIndex = 0; assetFieldIndex < ASSET_FIELDS.length; assetFieldIndex++)
        {
            String columnPrefix = "Assets&Inventory!" + assetColumns[assetFieldIndex];
            bindField("AssetTotal" + ASSET_FIELDS[assetFieldIndex], columnPrefix + 10);
            bindSeries("Asset" + ASSET_FIELDS[assetFieldIndex], columnPrefix, 11, 519);
        }
    }

    /**
     * Lists expense categories in template order.
     * @return expense categories in template order
     */
    static List<String> getExpenseCategories()
    {
        return List.of(EXPENSE_CATEGORIES);
    }

    /**
     * Lists receipt categories in template order.
     * @return receipt categories in template order
     */
    static List<String> getRevenueCategories()
    {
        return List.of(REVENUE_CATEGORIES);
    }

    /**
     * Lists inventory detail fields.
     * @return inventory detail fields
     */
    static List<String> getAssetFields()
    {
        return List.of(ASSET_FIELDS);
    }

    /**
     * Lists cutoff names starting with the opening balance.
     * @return cutoff names starting with the opening balance
     */
    static List<String> getMonths()
    {
        return List.of(MONTHS);
    }

    /**
     * Lists expense functions in workbook allocation order.
     * @return expense functions in workbook allocation order
     */
    static List<String> getFunctions()
    {
        return FUNCTIONS;
    }

    /**
     * Lists expense statement lines in presentation order.
     * @return expense statement lines in presentation order
     */
    static List<String> getExpenseLines()
    {
        return COST_LINES;
    }

    /**
     * Selects the prefix shared by all balances in one account slot.
     * @param bankIndex zero-based bank slot
     * @return field prefix for that slot
     */
    static String getBankName(int bankIndex)
    {
        return bankIndex == 9 ? "Undeposited" : "Bank" + (bankIndex + 1);
    }
}
