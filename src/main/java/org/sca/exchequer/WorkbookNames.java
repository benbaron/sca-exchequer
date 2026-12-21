package org.sca.exchequer;

import java.util.*;

/**
 * Bidirectional bindings for the 2026-03 report. Names identify accounting concepts.
 * One-based suffixes identify positions in a named range, independent of its location.
 */
public final class WorkbookNames
{
    /** External receipts share one row index across the ordinary and event columns. */
    private static void transferSchedules()
    {
        bind("CorporateRecipient", "WorkbookTables!Q5");
        series("CorporateAlias", "Summary!AD", 17, 21);
        for (String pair : List.of("JN KingdomIn", "JY KingdomOut", "KK ExternalIn",
                "KL ExternalEventIn", "LC ExternalOut"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            String prefix = "Transfer" + parts[1];
            series(prefix, column, 13, 612);
            bind(prefix + "Total", column + 9);
        }
    }

    /** Maps compact lot rows separately from the source inventory identifiers. */
    private static void propertySchedules()
    {
        for (String pair : List.of("AU StockOpeningCost", "AV StockOpeningUnits",
                "AW StockClosingCost", "AX StockClosingUnits", "BG EquipmentUnits",
                "BH EquipmentLife", "BJ EquipmentOpeningCost", "BK EquipmentPriorDepreciation",
                "BL EquipmentClosingCost", "BM EquipmentCharge", "BN EquipmentRetiredDepreciation",
                "BO EquipmentClosingDepreciation"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            series(parts[1], column, 13, 521);
            if (parts[1].startsWith("Stock"))
                bind(parts[1] + "Total", column + 9);
            else if (!parts[1].equals("EquipmentUnits") && !parts[1].equals("EquipmentLife"))
                bind(parts[1] + "Total", column + 8);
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
    private static void bind(String name, String address)
    {
        if (groups.containsKey(name) || addresses.putIfAbsent(name, address) != null ||
            names.putIfAbsent(address, name) != null)
            throw new IllegalStateException("Duplicate binding " + name + " " + address);
    }

    /** Binds consecutive named rows in a single column.
     * @param column sheet-qualified column
     * @param first first worksheet row
     * @param prefix common name prefix
     * @param fields ordered space-separated field names
     */
    private static void rows(String column, int first, String prefix, String fields)
    {
        for (String field : fields.split(" "))
            bind(prefix + field, column + first++);
    }

    /** Registers an indexed range in template order.
     * @param name range name
     * @param column sheet-qualified column
     * @param first first worksheet row
     * @param last last worksheet row, inclusive
     */
    private static void series(String name, String column, int first, int last)
    {
        List<String> members = new ArrayList<>();
        for (int r = first; r <= last; r++)
        {
            bind(name + "_" + (r - first + 1), column + r);
            members.add(name + "_" + (r - first + 1));
        }
        registerRange(name, List.copyOf(members));
    }

    /** Defines a financial subtotal over previously named cells.
     * @param name subtotal range
     * @param prefix period or statement prefix
     * @param fields member names in calculation order
     */
    private static void group(String name, String prefix, String fields)
    {
        registerRange(name, Arrays.stream(fields.split(" ")).map(f -> prefix + f).toList());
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
    public static String cell(String name)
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
    public static List<String> range(String name)
    {
        return fields(name).stream().map(WorkbookNames::cell).toList();
    }

    /**
     * Provides ordered symbolic keys for calculations, independent of worksheet addresses.
     * @param name case-insensitive range name
     * @return immutable list of member names
     * @throws IllegalArgumentException if the range is unknown
     * @see #range
     */
    public static List<String> fields(String name)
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
    public static String name(String address)
    {
        var result = names.get(address);
        if (result == null)
            throw new IllegalArgumentException("Unmapped worksheet cell: " + address);
        return result;
    }

    /** Lists scalar bindings, including individual range members.
     * @return read-only name-to-address map
     */
    public static Map<String, String> bindings()
    {
        return Collections.unmodifiableMap(addresses);
    }

    /** Lists available ranges.
     * @return read-only range names
     */
    public static Set<String> ranges()
    {
        return Collections.unmodifiableSet(groups.keySet());
    }

    private static final int FIRST_LEDGER_ROW = 9;

    /**
     * Preserves source row references in the pending register.
     * @param index zero-based transaction position
     * @return one-based row in the original template
     */
    static int ledgerRow(int index)
    {
        return FIRST_LEDGER_ROW + index;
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
        statements();
        consolidation();
        settings();
        officers();
        registers();
        budget();
        ledger();
        accounts();
        inventory();
        holdings();
        assetSources();
        liabilitySources();
        openItems();
        propertySchedules();
        transferSchedules();
        for (String pair : List.of("GC DonationsReceived", "GQ OtherIncome", "GY Advertising",
                "HN BadDebt", "HW Honoraria", "IE Insurance", "IN OtherExpenses", "IZ DonationsPaid"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            String prefix = "Support" + parts[1];
            series(prefix, column, 13, 632);
            bind(prefix + "Total", column + 9);
        }
    }

    /** Binds the eight entry sections and their calculated subtotals. */
    private static void budget()
    {
        series("LedgerBudgetItem", "Ledger!L", FIRST_LEDGER_ROW, 608);
        series("EventMerchant", "Summary!AR", 3, 5);
        for (String pair : List.of("FC FundraiserAmount", "FK EventGross", "FL EventFeesSigned",
                "FM EventRefundsSigned", "FN EventProceeds", "FP EventFinalProceeds"))
        {
            String[] parts = pair.split(" ");
            String column = "WorkbookTables!" + parts[0];
            series(parts[1], column, 13, parts[0].equals("FC") ? 612 : 72);
            bind(parts[1] + "Total", column + 9);
        }
        int[] starts = {9, 23, 41, 52, 67, 87, 94, 101};
        int[] totals = {19, 38, 44, 64, 84, 91, 98, 104, 46, 48, 106, 108};
        var sections = List.of("Restricted", "Event", "General", "Officer", "Administration",
                               "Equipment", "Marketing", "Overhead", "Unrestricted", "Revenue",
                               "Expense", "Net");
        for (int i = 0; i < sections.size(); i++)
        {
            String prefix = "Budget" + sections.get(i);
            if (i < starts.length)
                series(prefix + "Name", "Budget!F", starts[i], totals[i] - 1);
            for (String pair : List.of("GPlan", "IActual", "KVariance", "LRate"))
            {
                String column = "Budget!" + pair.charAt(0);
                String key = prefix + pair.substring(1);
                if (i < starts.length)
                    series(key + "Line", column, starts[i], totals[i] - 1);
                bind(key, column + totals[i]);
            }
        }
        bind("BudgetUnassigned", "Budget!I110");
        bind("BudgetBeforeAdjustments", "Budget!I111");
        bind("BudgetAdjustments", "Budget!I134");
        bind("BudgetAdjustedNet", "Budget!I136");
        bind("BudgetDifference", "Budget!I138");
    }

    /** Binds register filters, transaction metadata and cached totals. */
    private static void registers()
    {
        series("LedgerPayee", "Ledger!H", FIRST_LEDGER_ROW, 608);
        series("LedgerNotes", "Ledger!I", FIRST_LEDGER_ROW, 608);
        series("CarryReceivedDate", "Outstanding!C", 14, 33);
        series("CarryIssueDate", "Outstanding!D", 14, 33);
        series("CarryPayee", "Outstanding!G", 14, 33);
        series("CarryNotes", "Outstanding!H", 14, 33);
        rows("TransactionsList!F", 6, "Filter", "Period Revenue Expense Budget Fund Function BalanceType Merchant");
        rows("Summary!AE", 5, "BalanceType", "Receivable Deferred Payable Prepaid");
        series("TransactionBalance", "TransactionsList!O", 16, 2415);
        series("TransactionAmount", "TransactionsList!L", 16, 2415);
        series("TransactionBank", "TransactionsList!M", 16, 2415);
        series("TransactionBudget", "TransactionsList!N", 16, 2415);
        bind("TransactionTotal", "TransactionsList!L8");
        bind("TransactionBankTotal", "TransactionsList!M8");
        bind("TransactionBudgetTotal", "TransactionsList!N8");
        series("PaymentAmount", "AllChecksTfrs!K", 8, 606);
        series("GroupedPayment", "AllChecksTfrs!U", 8, 606);
    }

    /** Maps branch identity, officer contacts, committee membership and certification. */
    private static void officers()
    {
        rows("Summary!D", 6, "Branch", "Type Kingdom Location Name");
        bind("BranchCurrency", "Summary!H8");
        bind("ReportingEntity", "Summary!B2");
        bind("BranchHeading", "Summary!B3");
        bind("OfficerHeading", "Exchequers!B4");
        bind("CommitteeHeading", "FinancialCommittee!B4");
        bind("CommitteeSetup", "FinancialCommittee!B7");
        bind("CommitteeExchequerName", "FinancialCommittee!C13");
        bind("CommitteeExchequerMembership", "FinancialCommittee!D13");
        bind("CommitteeExchequerExpiry", "FinancialCommittee!E13");
        bind("CommitteeExchequerSocietyName", "FinancialCommittee!C14");
        for (int n = 0; n <= 3; n++)
        {
            String prefix = n == 0 ? "Exchequer" : "Deputy" + n;
            int start = 8 + 8 * n;
            if (n > 0)
                bind(prefix + "Title", "Exchequers!G" + (start - 1));
            rows("Exchequers!C", start, prefix, "LegalName SocietyName");
            rows("Exchequers!L", start, prefix, "Membership Expiry");
            bind(prefix + "Address", "Exchequers!D" + (start + 2));
            rows("Exchequers!K", start + 2, prefix, "City Country");
            rows("Exchequers!C", start + 3, prefix, "Region Phone");
            bind(prefix + "PostalCode", "Exchequers!G" + (start + 3));
            bind(prefix + "PersonalEmail", "Exchequers!H" + (start + 4));
            bind(prefix + "OfficeEmail", (n == 0 ? "Exchequers!F" : "Exchequers!G") + (start + 5));
        }
        for (int n = 0; n <= 18; n++)
        {
            String prefix = n == 0 ? "Seneschal" : "CommitteeMember" + n;
            int start = n == 0 ? 11 : 13 + 2 * n;
            if (n > 0)
                bind(prefix + "Title", "FinancialCommittee!B" + start);
            rows("FinancialCommittee!C", start, prefix, "LegalName SocietyName");
            bind(prefix + "Membership", "FinancialCommittee!D" + start);
            bind(prefix + "Expiry", "FinancialCommittee!E" + start);
        }
        rows("BalanceStmt!B", 40, "", "ExchequerCaption SeneschalCaption");
        rows("BalanceStmt!G", 40, "", "ExchequerSignature SeneschalSignature");
        rows("BalanceStmt!I", 40, "", "ExchequerSignedDate SeneschalSignedDate");
    }

    /** Binds the consolidated financial lines and book review metadata. */
    private static void consolidation()
    {
        String column = "WorkbookSummary!C";
        bind("LastBookReviewDate", column + 2);
        bind("WorkbookReportStatus", column + 3);
        bind("NegativeReportFiled", column + 5);
        for (int n = 0; n < 2; n++)
        {
            String prefix = "Consolidated" + PERIODS.get(n);
            rows(column, 7 + 18 * n, prefix, ASSETS + " TotalAssets " + DEBTS + " TotalLiabilities");
            bind(prefix + "NetWorth", column + (23 + 18 * n));
        }
        rows(column, 43, "Consolidated", "ChangeNetWorth ReportedIncome Difference");
        String revenue = REVENUES.replace("InventorySales", "InventorySalesGross InventorySalesCost")
                .replace("Advertising", "AdvertisingGross AdvertisingCost");
        rows(column, 47, "ConsolidatedIncome", revenue);
        group("ConsolidatedRevenueLines", "Income", revenue);
        bind("ConsolidatedGrossIncome", column + 62);
        for (int n = 0; n < FUNCTIONS.size(); n++)
            rows(column, 64 + 17 * n, "Consolidated" + FUNCTIONS.get(n) + "Expense", COSTS + " Total");
        bind("ConsolidatedOperatingExpenses", column + 114);
        rows(column, 116, "Consolidated", "OtherExpenses Donations TransfersOut OtherRemittances TotalExpenses");
        bind("ConsolidatedNetIncome", column + 122);
    }

    /** Binds balance, income and reconciliation lines and their summation ranges. */
    private static void statements()
    {
        for (int n = 0; n < 3; n++)
        {
            String p = PERIODS.get(n), col = "BalanceStmt!"
                                             + "HIJ".charAt(n);
            rows(col, 8, p, PENDING + " NonInterestCash CashSubtotal");
            rows(col, 15, p, ASSETS + " TotalAssets");
            rows(col, 27, p, DEBTS + " TotalLiabilities");
            bind(p + "NetWorth", col + 33);
            group(p + "Assets", p, ASSETS);
            group(p + "Liabilities", p, DEBTS);
            group(p + "CashComponents", p, PENDING + " NonInterestCash");
            if (n == 2)
                continue;
            String summary = "Summary!"
                             + "GH".charAt(n);
            rows(summary, 13, "Summary" + p, PENDING + " OutstandingTotal");
            group(p + "OutstandingItems", "Summary" + p, PENDING);
            rows(summary, 32, "Summary" + p, "Receivables PrepaidExpenses OtherAssets");
            rows(summary, 38, "Summary" + p,
                 "Inventory DepreciableEquipment AccumulatedDepreciation Regalia");
            rows(summary, 45, "Summary" + p, "DeferredRevenue Payables OtherLiabilities");
            rows("BalanceStmt!"
                         + "PQ".charAt(n),
                 10, p + "Bank", "NonInterest Interest Total");
        }
        rows("BalanceStmt!J", 35, "", "ReportedNetWorthChange ReportedNetIncome ReconciliationDifference");
        rows("IncomeStmt!H", 8, "Income", REVENUES);
        group("RevenueLines", "Income", REVENUES);
        bind("GrossIncome", "IncomeStmt!H21");
        rows("IncomeStmt!H", 39, "",
             EXPENSES + " TotalExpenses NetIncome IncomeNetWorthChange IncomeDifference");
        group("ExpenseLines", "", EXPENSES);
        for (int n = 0; n < 4; n++)
        {
            String prefix = n == 3 ? "Expense" : FUNCTIONS.get(n) + "Expense";
            rows("IncomeStmt!"
                         + "EFGH".charAt(n),
                 24, prefix, COSTS);
            group(n == 3 ? "ExpenseLinesDetail" : prefix + "Lines", prefix, COSTS);
            if (n < 3)
                bind(prefix + "Total", "IncomeStmt!"
                                                 + "EFG".charAt(n) + 39);
        }
        for (int r : java.util.List.of(12, 16, 17, 19))
        {
            String purpose = name("IncomeStmt!H" + r);
            bind(purpose + "Gross", "IncomeStmt!F" + r);
            bind(purpose + "Cost", "IncomeStmt!G" + r);
        }
        rows("IncomeStmt!Q", 6, "", "FiveYearSaleCost SevenYearSaleCost RegaliaSaleCost OtherSaleCosts");
        group("OtherSaleCostLines", "", "FiveYearSaleCost SevenYearSaleCost RegaliaSaleCost");
        bind("InventorySaleCost", "IncomeStmt!Q3");
        bind("PaymentRecovery", "IncomeStmt!Q20");
        bind("ReceiptReversal", "IncomeStmt!Q22");
        bind("IncomeSameEntity", "IncomeStmt!Q24");
    }

    /** Maps report configuration, opening items and the selected pending register. */
    private static void settings()
    {
        rows("Summary!H", 6, "", "ReportingYear ReportingQuarter");
        bind("MerchantSameEntity", "Summary!AB10");
        rows("Summary!AE", 20, "", "ActivityLabel AdministrationLabel FundraisingLabel");
        rows("Summary!AE", 24, "", "AlternateTiming CurrentTiming FutureTiming");
        rows("Summary!AH", 16, "", "InterestYes InterestNo");
        series("FundName", "Summary!B", 59, 88);
        series("FundOpening", "Summary!G", 59, 88);
        series("FundClosing", "Summary!H", 59, 88);
        series("FundChange", "Summary!I", 59, 88);
        bind("OpeningFundTotal", "Summary!G89");
        bind("ClosingFundTotal", "Summary!H89");
        bind("FundTotalChange", "Summary!I89");
        bind("OpeningFundBasis", "Summary!G96");
        bind("ClosingFundBasis", "Summary!H96");
        rows("FundTransfers!E", 7, "", "FundTransfersOut FundTransfersIn FundTransferDifference");
        series("LedgerFund", "Ledger!N", FIRST_LEDGER_ROW, 608);
        series("AccountName", "Summary!B", 19, 28);
        series("AccountOpening", "Summary!G", 19, 28);
        for (String pair :
             List.of("E Reference", "F ClearingDate", "J Account", "K Amount", "L ReversalDate"))
            series("Carry" + pair.substring(2), "Outstanding!" + pair.charAt(0), 14, 33);
        series("RegisterSourceRow", "Outstanding!P", 41, 325);
        series("RegisterAmount", "Outstanding!K", 41, 325);
        for (String pair : List.of("AG Opening", "AH Resolved", "AI Added", "AJ Closing"))
            rows("Outstanding!" + pair.substring(0, 2), 53, "Register" + pair.substring(3), PENDING);
        bind("ReversedPayments", "Outstanding!AH57");
        bind("ReversedReceipts", "Outstanding!AH60");
    }

    /** Maps ledger entry ranges and category breakdowns for all four splits. */
    private static void ledger()
    {

        rows("Summary!Y", 16, "RevenueLabel", String.join(" ", REVENUE_CATEGORIES));
        rows("Summary!AB", 16, "ExpenseLabel", String.join(" ", EXPENSE_CATEGORIES));
        rows("IncomeStmt!L", 3, "Revenue", String.join(" ", REVENUE_CATEGORIES));
        rows("Ledger!TB", 9, "LedgerRevenue", String.join(" ", REVENUE_CATEGORIES));
        rows("Ledger!TV", 9, "LedgerExpense", String.join(" ", EXPENSE_CATEGORIES));
        rows("IncomeStmt!O", 30, "CategoryTotal", String.join(" ", EXPENSE_CATEGORIES));
        for (int n = 0; n < 3; n++)
        {
            rows("Ledger!T"
                         + "STU".charAt(n),
                 9, "Ledger" + FUNCTIONS.get(n), String.join(" ", EXPENSE_CATEGORIES));
            rows("IncomeStmt!"
                         + "LMN".charAt(n),
                 30, "Category" + FUNCTIONS.get(n), String.join(" ", EXPENSE_CATEGORIES));
        }
        for (String pair : List.of("C NetAmount", "D IssueDate", "E ClearingDate", "F Reference", "J Account",
                                   "K BankTiming", "M RecognitionTiming", "Q ReversalDate", "V IssueMonth",
                                   "W InPeriod", "X Active", "HW CurrentRecognition", "FU EarlyClearance"))
        {
            String[] parts = pair.split(" ");
            series("Ledger" + parts[1], "Ledger!" + parts[0], FIRST_LEDGER_ROW, 608);
        }
        List<String> receipts = List.of("SX", "SY", "SZ", "TA");
        String[] costs = "TG TH TI TJ TK TL TM TN TO TP TQ TR".split(" ");
        for (int s = 0; s < 4; s++)
        {
            String split = "Split" + (s + 1);
            for (String pair :
                 List.of("H Amount", "I Revenue", "J Expense", "K Function", "O Signed", "R Recognized"))
                series(split + pair.substring(2),
                       "Ledger!"
                               + "ABCD".charAt(s) + pair.charAt(0),
                       FIRST_LEDGER_ROW, 608);
            rows("Ledger!" + receipts.get(s), 9, split + "Revenue", String.join(" ", REVENUE_CATEGORIES));
            for (int n = 0; n < 3; n++)
                rows("Ledger!" + costs[3 * s + n], 9, split + FUNCTIONS.get(n),
                     String.join(" ", EXPENSE_CATEGORIES));
        }
    }

    /** Preserves account slots and names each monthly snapshot by cutoff. */
    private static void accounts()
    {
        series("BankOpening", "BalanceStmt!U", 9, 18);
        series("BankClosing", "BalanceStmt!V", 9, 18);
        series("BankDifference", "BalanceStmt!X", 9, 17);
        series("BankReview", "BalanceStmt!Z", 9, 17);
        bind("AllBanksOpening", "BalanceStmt!U19");
        bind("AllBanksClosing", "BalanceStmt!V19");
        bind("AllBanksDifference", "BalanceStmt!X19");
        String[] columns = "AR AS AT AU AV AW AX AY AZ BA BB BC BD".split(" ");

        for (int m = 0; m < MONTHS.length; m++)
            bind("UndepositedRemaining" + MONTHS[m], "Outstanding!" + columns[m] + 47);
        for (int slot = 1; slot <= 10; slot++)
        {
            int start = 8 + 15 * (slot - 1);
            String prefix = bankName(slot - 1);
            bind(prefix + "InterestFlag", "Accounts!B" + (start + 6));
            if (slot < 10)
                bind(prefix + "InitialStatement", "Accounts!C" + (start + 8));
            bind(prefix + "InitialBook", "Accounts!C" + (start + 9));
            bind(prefix + "ReportedBalance", "Accounts!X" + (start + 2));
            if (slot < 10)
                rows("Accounts!X", start + 4, prefix, "Difference Review");
            for (int m = 0; m < MONTHS.length; m++)
                rows("Accounts!"
                             + "EFGHIJKLMNOPQ".charAt(m),
                     start, prefix + MONTHS[m], "Book Statement Pending Adjusted Difference");
        }
    }

    /** Maps each opening item and the corresponding remaining balance in the support tables. */
    private static void openItems()
    {
        series("LedgerSettlement", "Ledger!P", FIRST_LEDGER_ROW, 608);
        openItem("Receivable", "AssetDetails!", 14, 23, "AL");
        openItem("Prepaid", "AssetDetails!", 31, 51, "CB");
        openItem("OtherAsset", "AssetDetails!", 59, 66, "CP");
        openItem("Deferred", "LiabilityDetails!", 12, 30, "DI");
        openItem("Payable", "LiabilityDetails!", 38, 47, "DY");
        openItem("OtherLiability", "LiabilityDetails!", 54, 62, "EO");
    }

    /**
     * Associates one opening range with its consolidated support amounts.
     * @param prefix schedule field prefix
     * @param sheet opening worksheet qualifier
     * @param first first opening position
     * @param last last opening position
     * @param column support table amount column
     */
    private static void openItem(String prefix, String sheet, int first, int last, String column)
    {
        for (String pair : List.of("B Party", "C Year", "D Reason", "E Type", "F Budget",
                                   "H Detail", "I Settlement", "J Remaining"))
            series(prefix + pair.substring(2), sheet + pair.charAt(0), first, last);
        bind(prefix + "OpenTotal", "WorkbookTables!" + column + 9);
        series(prefix + "OpenAmount", "WorkbookTables!" + column, 13, 1012);
    }

    /** Connects opening obligations and ledger activity to the liability schedule. */
    private static void liabilitySources()
    {
        series("LedgerCardMerchant", "Ledger!O", FIRST_LEDGER_ROW, 608);
        series("DeferredActivity", "Ledger!PL", FIRST_LEDGER_ROW, 608);
        series("PayableActivity", "Ledger!PN", FIRST_LEDGER_ROW, 608);
        series("OtherLiabilityActivity", "Ledger!PP", FIRST_LEDGER_ROW, 608);
    }

    /** Binds opening detail, timing, item quantities and per-transaction asset changes. */
    private static void assetSources()
    {
        bind("PreviousTiming", "Summary!AE27");
        series("LedgerParty", "Ledger!G", FIRST_LEDGER_ROW, 608);
        series("ReceivableActivity", "Ledger!PK", FIRST_LEDGER_ROW, 608);
        series("PrepaidActivity", "Ledger!PM", FIRST_LEDGER_ROW, 608);
        series("OtherAssetActivity", "Ledger!PO", FIRST_LEDGER_ROW, 608);
        for (int i = 0; i < 4; i++)
        {
            String prefix = "Split" + (i + 1);
            String column = "Ledger!" + "ABCD".charAt(i);
            series(prefix + "Item", column + "L", FIRST_LEDGER_ROW, 608);
            series(prefix + "Quantity", column + "M", FIRST_LEDGER_ROW, 608);
        }
        series("ItemFunction", "Assets&Inventory!J", 11, 519);
        bind("ItemClassPlaceholder", "Summary!AI4");
        rows("Summary!AI", 5, "AssetLabel", "Inventory FiveYear SevenYear Regalia");
        for (String pair : List.of("B Acquired", "D OpeningUnits", "E OpeningCost", "I Class",
                                   "R Released", "T ReleasedUnits", "AE AppraisalDate", "AF AppraisedUnitValue"))
        {
            String[] parts = pair.split(" ");
            series("Item" + parts[1], "Assets&Inventory!" + parts[0], 11, 519);
        }
    }

    /** Maps custody inputs separately from the assets carried on the balance sheet. */
    private static void holdings()
    {
        String[] supplies = ("Acquired Description Count Value UnitValue Guardian Email Phone "
                + "CustodyDate Confirmed Returned Notes RemovalApprover RemovalReason Removed AdditionalNotes")
                .split(" ");
        for (int i = 0; i < supplies.length; i++)
            series("Supply" + supplies[i], "Supplies!" + (char) ('B' + i), 10, 2009);
        for (String pair : List.of("C Description", "F PurchasedUnits", "G PurchaseCost", "H UnitValue",
                "K Guardian", "L Email", "M Phone", "N CustodyDate", "O Confirmed", "P Notes",
                "Q RemovalApprover", "S RemovalReason", "X SoldUnits", "Y Proceeds", "Z CostSold",
                "AB NetCostSold", "AC SaleGain", "AH ClosingUnits", "AI ClosingValue"))
        {
            String[] parts = pair.split(" ");
            series("Item" + parts[1], "Assets&Inventory!" + parts[0], 11, 519);
        }
    }

    /** Maps inventory detail and its total row by valuation or expense purpose. */
    private static void inventory()
    {
        bind("DepreciationEnabled", "Assets&Inventory!BD2");

        String[] cols = "AN AW AX AY AZ BZ CA CB CC CK CL CM CN CP CQ CR CS CZ DA DB".split(" ");
        for (int i = 0; i < ASSET_FIELDS.length; i++)
        {
            String col = "Assets&Inventory!" + cols[i];
            bind("AssetTotal" + ASSET_FIELDS[i], col + 10);
            series("Asset" + ASSET_FIELDS[i], col, 11, 519);
        }
    }

    /**
     * Lists expense categories in template order.
     * @return expense categories in template order
     */
    static List<String> expenseCategories()
    {
        return List.of(EXPENSE_CATEGORIES);
    }

    /**
     * Lists receipt categories in template order.
     * @return receipt categories in template order
     */
    static List<String> revenueCategories()
    {
        return List.of(REVENUE_CATEGORIES);
    }

    /**
     * Lists inventory detail fields.
     * @return inventory detail fields
     */
    static List<String> assetFields()
    {
        return List.of(ASSET_FIELDS);
    }

    /**
     * Lists cutoff names starting with the opening balance.
     * @return cutoff names starting with the opening balance
     */
    static List<String> months()
    {
        return List.of(MONTHS);
    }

    /**
     * Lists expense functions in workbook allocation order.
     * @return expense functions in workbook allocation order
     */
    static List<String> functions()
    {
        return FUNCTIONS;
    }

    /**
     * Lists expense statement lines in presentation order.
     * @return expense statement lines in presentation order
     */
    static List<String> expenseLines()
    {
        return COST_LINES;
    }

    /**
     * Selects the prefix shared by all balances in one account slot.
     * @param index zero-based bank slot
     * @return field prefix for that slot
     */
    static String bankName(int index)
    {
        return index == 9 ? "Undeposited" : "Bank" + (index + 1);
    }
}
