# From the consolidated report back to the journal

Run the synthetic example after building the project.

```sh
java -jar target/sca-exchequer-0.7.0.jar consolidated examples/consolidated.txt
```

The command writes tab-separated fields to standard output and validation
findings to standard error. The existing `summary` command inventories formulas.
Use `consolidated` for one branch and one period. It reads the same financial
inputs as `report`, plus `BranchName`, `BranchType` and `LastBookReviewDate`.
A missing review date stays blank and produces a finding.

## Calculation chains

Start at the first unexplained destination and work across its row.
The middle column identifies a calculation to inspect. The last column
identifies the records a Jakarta adapter would need to retrieve.

| Destination | Calculation to inspect | Source records |
|---|---|---|
| ConsolidatedDifference | Subtract consolidated net income from closing less opening net worth, then round once | Both statement positions and all income and expense detail |
| ReconciliationDifference | Compare the statement change column with rounded net income | Per-line changes and statement income lines |
| Opening and closing cash | BankReport compares book balances to statements adjusted for outstanding movements | Opening book and bank balances, monthly statements, signed transactions, clearing and reversal dates |
| Receivables, prepayments, other assets, deferred revenue, payables and other liabilities | AssetReport rolls balances forward. OpenItemSchedules separately checks remaining detail | Opening items, recognition and bank timing, budget labels and settlement links |
| Inventory, regalia and equipment | AssetReport values retained units and applies depreciation at the selected cutoff | Acquisition lots, sales, releases, appraisals and useful lives |
| ConsolidatedGrossIncome | FinancialStatements supplies revenue lines. ConsolidatedReport uses gross inventory sales and advertising with their costs deducted once | Recognized splits, event receipts and deductions, inventory cost and advertising expense |
| ConsolidatedOperatingExpenses | Sum administration, activity and fundraising detail once | Expense categories, functions, retained property and disposals |
| ConsolidatedTotalExpenses | Add other expenses, donations, transfers out and other remittances to operating expenses | Classified payments and merchant relationship |
| Fund and budget findings | AccountingSchedules and BudgetReport independently compare allocations and plans | Fund openings and closings, internal movements, budget names and plans |
| WorkbookReportStatus | Q1 through Q3 produce Incomplete. Q4 produces FINAL | Selected reporting quarter |

The statement and consolidated paths share source records. They independently
aggregate detail and round at different stages. A pair of 0.004 asset increases
can leave the statement difference at 0.00 and the consolidated difference at
0.01. Keep both controls when importing or displaying a return.

## Reading the example

Opening net worth is 96. Closing net worth is 67. The change of −29 matches
net income, so both differences are zero. The report still carries an interim
warning. The April clearance of a 15 payment explains why the next statement
balance falls from 65 to 50 without a second expense.

A FINAL label indicates the fourth quarter. Check ReviewFindings and read
the individual findings before relying on the numbers. The negative-report
field follows the template's fixed N/A value. The command does not establish
signature validity, submission approval or compliance with filing rules.

## Jakarta boundary

Read one consistent snapshot for all calculations. Keep stable identifiers
for journal splits, bank movements, settlement links and property lots.
Resolve those identifiers to the template's indexed names at the adapter.
Treat support schedules as explanations of statement lines. Adding their
totals to the statements would double count the same transactions.

Use the [comparison plan](JAKARTA-COMPARISON.md) to compare the two systems
by line and source identifier. The command reads a properties file and does
not connect to Jakarta or update stored books.
