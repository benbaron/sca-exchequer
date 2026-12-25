# From Jakarta postings to the SCA return

The [Q1 comparison and output review](JAKARTA-OUTPUT-GAPS.md) now exercises the synthetic cash and inventory case.

[Filterable field catalog](jakarta-fields.tsv) · [Synthetic comparison procedure](JAKARTA-COMPARISON.md) · [Jakarta source reviewed](https://github.com/benbaron/sca-jakarta-h2/tree/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping)

Jakarta owns the accounting records. Read one authorized company snapshot for a calendar
year through quarter end. Retain transaction, posting, fund, item and allocation IDs
with each projected value. Exchequer independently evaluates the same economic facts.
The initial mapping used source inspection. The linked Q1 test uses only synthetic data.

## Reading the catalog

Open the TSV in a spreadsheet with tab delimiters. Filter by sheet and symbolic family.
For example, `Split2Amount_17` uses `Split#Amount_n`, and `Bank1MarchBook` uses
`Bank#MonthBook`. The suffix `_n` identifies a repeated row. Other digits become
`#` and month names become `Month`. Opening stays distinct. Slashes after a class
member list additional members of that class. The Exchequer column identifies
the reference calculation or consumer.

| Status | How to use the row |
| --- | --- |
| Source | Candidate stored fact. Verify company, relationship and effective date. |
| Request | Supply a report parameter or selection. |
| Config | Supply versioned labels and accounting mappings. |
| Rule | Calculate a result. Compare it to the corresponding Jakarta control where available. |
| Review | A candidate exists but the scope, classification or calculation requires verification. |
| Gap | No authoritative equivalent established. Obtain evidence before producing a final return. |

Statuses describe the mapping decision. None certifies numerical equivalence.
An unresolved source must remain visible even when the reference accepts a blank as zero.
The catalog covers named bindings on 18 sheets. Internal intermediate values such as
`BudgetNetActualLessPlan`, unnamed workbook cells and display literals are outside this index.
The final two sheets have document responsibilities below.

## Report destinations and dependencies

| Sheet | Jakarta source or interface | Result and downstream use |
| --- | --- | --- |
| Instructions | Versioned guidance | Present instructions with the return. No financial calculation. |
| Summary | Company, bank configuration, Fund, Merchant, report period | Establish identity and controls. Obtain opening and closing fund declarations independently. |
| Exchequers | Appointment evidence required | Roster and membership review at cutoff. Application users do not prove appointments. |
| FinancialCommittee | Committee configuration and term evidence required | Carry Exchequer identity into the roster. Validate listed members. |
| Ledger | Txn, TxnSplit, TxnSupplementalLine | Produce signed and recognized activity for banking, statements and budgets. |
| Outstanding | Opening instruments and dated settlement history | Opening less resolved plus new items by type feeds cash adjustments. |
| Accounts | Bank reconciliation sessions and bank postings | Compare each month before aggregating balances. Keep outstanding items from affecting cash twice. |
| AssetDetails | Open item projections | Receivables, prepaid expenses and other assets flow to BalanceStmt and WorkbookTables. |
| LiabilityDetails | Open item projections | Deferred revenue, payables and other liabilities flow to the same reports. |
| Assets&Inventory | Inventory movements and fixed asset register | Closing assets feed net worth. Matched sale costs and depreciation feed income. |
| Supplies | Property custody and dated valuation | Count, total and unit value. Exclude custody-only property from financial balances. |
| Budget | Approved plan version, category, fund and event | Compare annual plan with YTD recognition. Bridge adjusted net to change in net worth. |
| BalanceStmt | Balance Sheet, prior Dec 31 and cutoff | Assets less liabilities and change in net worth. Check approval evidence separately. |
| IncomeStmt | Income Statement and Functional Expenses | Gross income less expenses, then reconcile independently to change in net worth. |
| WorkbookTables | WorkbookTables schedules | Check open items, property and activity detail. Require explicit fees, refunds, cost of sales and recipient evidence. |
| TransactionsList | Transactions List | Apply filters to economic splits. Preserve distinct bank and budget timing. |
| WorkbookSummary | Workbook Summary | Recompute consolidated totals and rounding independently. Obtain last book review date. |
| AllChecksTfrs | Checks and Transfers | Group instrument allocations while preserving contributing posting IDs. |
| FundTransfers | Posted FundTransfer links | Pair in-company legs. Branch transfers require separate counterparty evidence. |
| Notes | Period-specific disclosure source required | Preserve explanations, author and approval history with the return. No named binding. |

## First comparison in Jakarta

Use the [synthetic example](../examples/report.txt) with the
[Jakarta sign convention](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/model/TxnSplit.java#L78-L85).
For an ordinary cash transaction, convert each nonbank operating posting to
credit minus debit. For a credit-normal account this is the stored signed amount.
For debit-normal it is the negated amount. Preserve contra entries and refunds.
Map a classified expense to the opposite of this contribution as the raw split
amount because Exchequer negates it once. Use the bank leg as a control.
Do not include the offset again as a second economic split.

| Posting evidence | Exchequer projection | Control |
| --- | --- | --- |
| Rent debit 20 and supplies debit 5 | Split1Signed_1 = −20 and Split2Signed_1 = −5 | Checking decreases 25 |
| Donation credit 8 | Split1Signed_3 = 8 | Checking increases 8 |
| Sale credit 5 with one unit released at cost 2 | IncomeInventorySales = 3 | Inventory falls from 6 to 4 |
| Opening cash 90, the payment, further spending 15, gift and sale | ClosingCash = 63 | March statement 65 plus pending −2 |
| Gross income 11 less expenses 40 | NetIncome = −29 | Net worth moves from 96 to 67 |

For the sale, use the inventory movement to explain the posted cost. Counting
the cost again as an ordinary expense would duplicate it. Reject ambiguous
line assignments, unresolved dates, truncated queries and more than four
economic splits per reference row until an explicit projection is agreed.
Keep ordinary bank timing separate from recognition and clearing.

[JakartaMappingTest](../src/test/java/org/sca/exchequer/JakartaMappingTest.java)
checks field coverage and the Exchequer side of the cash example. It cannot
detect schema changes in a separate repository. Recheck each cited member when
updating the Jakarta revision. See the linked comparison for the first run through Jakarta posting and
report services. Compare each amount before accepting the final difference.
Use a second company with identical fund codes to test isolation. Never substitute
a sum over all posting types for a declared fund balance.
