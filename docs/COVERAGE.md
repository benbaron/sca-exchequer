# Workbook coverage and next integration decision

**Start with a read-only reconciliation of one branch and one quarter.** Compare the
Jakarta journal, bank statements and opening items against the Java statement
lines before building the printable packet. The largest remaining workbook
calculation gap is the Kingdom support detail in WorkbookTables. Notes has
no Java record or export. The audit includes the officer review merged in PR #17.

This audit covers revision 2026-03 and the Java sources through
[19b8f21](https://github.com/benbaron/sca-exchequer/commit/19b8f21).
The [responsibility model](WORKBOOK-RESPONSIBILITIES.md) describes desired
ownership. The table below records what can run today. **Implemented** means
the stated chain has executable Java behavior. **Partial** identifies a
specific missing calculation or workflow. **Audit only** means a test can
reconstruct the result. No row establishes printable form fidelity.

## Sheet decisions

| Sheet | Trace from result back to inputs | Java evidence | Remaining work or acceptance check |
|---|---|---|---|
| `Instructions` | Help and filing guidance depend on template revision | Partial. [Submission guide](SUBMISSION.md) and CLI help | Keep revision-specific guidance separate from enforceable rules. Confirm current Kingdom requirements. |
| `Summary` | Branch, cutoff, cash and fund checks draw on settings, statements and declarations | Partial. Officers, Schedules, [fund checks](FUNDS.md) | Version the category and timing dictionaries. Reconcile all declared fund balances to the branch at both ends. |
| `Exchequers` | Committee identity follows the primary contact. Deputies have separate slots | Implemented. OfficersTest.sharedRecord | Resolve effective assignments at the cutoff and restrict export of contact data. |
| `FinancialCommittee` | Captions use the Seneschal and shared Exchequer record. Policy selects the roster | Implemented. OfficersTest.policy | Verify membership and signing authority with a person. No signature authentication. |
| `Outstanding` | Closing cash uses remaining opening items and uncleared eligible movements | Implemented. OutstandingTest and [cash trace](BANK-RECONCILIATION.md) | Match settlement events by stable ID. Keep missing, malformed and post-cutoff dates distinct. |
| `AssetDetails` | Closing receivables, prepayments and other assets depend on opening items and split timing | Partial. AssetReport and [asset trace](ASSETS.md) | Reconcile the remaining amount per original item and partial application. Resolve the broken lookup independently. |
| `LiabilityDetails` | Deferred revenue, payables and other liabilities use opening amounts and settlements | Partial. NetWorthTest and [net worth trace](NET-WORTH.md) | Prove per-obligation settlement allocation and over-application checks for multi-item payments. |
| `Accounts` | Monthly differences compare calculated book activity with statements adjusted for outstanding items | Implemented. BankReportTest | Preserve unresolved earlier months. Review the fourth bank override against independent evidence. |
| `Assets&Inventory` | Closing units and cost start from a lot, acquisitions, sales, releases and appraisal | Implemented. HoldingsTest and [holdings guide](HOLDINGS.md) | Tie custody history, prior depreciation and sale costs to stable item IDs. Test the final seven slots on a clean template. |
| `Budget` | Net actual and adjustments derive from classified splits, plan lines and event names | Implemented. ReportTest and [budget trace](BUDGET.md) | Map a specific approved plan version and event IDs. Preserve both variance definitions. |
| `Ledger` | Bank, recognition and balance activity depend on signed splits, dates and dimensions | Partial. Schedules, Registers and ValidationTest | Complete remaining cross-entry validations. Preserve links to posted journal lines and reversals. |
| `BalanceStmt` | Net worth derives from assets less obligations. The change column uses rounded line changes | Implemented. StatementsTest, RulesTest and [reconciliation](INCOME-RECONCILIATION.md) | Compare each period and the change column separately. Render signing lines only in the authorized view. |
| `IncomeStmt` | Net income uses gross receipts less cost and functional expenses plus other expense lines | Implemented. StatementsTest and ReportTest | Verify account-to-category mapping, merchant treatment and expense functions against journal detail. |
| `WorkbookTables` | Kingdom schedules combine prior open items, ledger activity, property and organization data | Partial. BudgetReport and AssetReport supply some inputs. No complete table builder | Reconstruct the output families below and tie detail to each control total. |
| `TransactionsList` | Filters select split rows, bank activity, budget activity and timing movements | Implemented. RegistersTest and [registers](REGISTERS.md) | Preserve filter semantics, complete results beyond display limits and reconcile subtotals by quarter. |
| `WorkbookSummary` | Final difference uses two balance positions and a reconstructed income statement | Audit only. WorkbookAuditTest and RulesTest | Publish consolidated detail, review date, status and supporting warnings. Preserve interim versus final distinctions. |
| `Supplies` | Approximate unit value divides lot estimate by count. Custody is independent of asset balances | Implemented. HoldingsTest | Verify the custody mapping and data access. The supplied workbook has no populated supply rows. |
| `AllChecksTfrs` | Open payments filter grouped references and unresolved carryovers by cutoff | Implemented. RegistersTest | Compare grouped and unresolved views separately. Resolve contradictory dates or payees before relying on the first entry. |
| `FundTransfers` | Each day must net to zero across signed transfers selected by first split | Implemented. ReportTest and [fund checks](FUNDS.md) | Match both legs to authoritative transfer IDs. Verify the corrected second group of fund names. |
| `Notes` | Free text is an input even though nothing calculates it | Missing. Architecture records the input candidate | Decide audience, authorship and revision history. Exclude private notes from the public packet by default. |

## How to reproduce the findings

The [architecture inventory](CELL-INVENTORY.md) supplies the sheet list,
including Notes. The [dependency index](sheet-dependencies.tsv) identifies
direct references. It cannot resolve a dynamically chosen sheet, column or
record by itself. For those cases follow the selection predicate, the next
eligible record and the lookup target, then inspect the target's source fields.
A reference in the formula catalog or a name in WorkbookNames alone does
not establish an implemented calculation.

Run `mvn test` for the synthetic checks. Run
`mvn -Dworkbook="/private/path/return.xlsx" -Dscenario=true test` with the
original fixture for the cached comparisons and the isolated clearing-date
experiment. WorkbookAuditTest checks this table against the sheet inventory.
RulesTest reads the original statement details and compares the reconstructed
summary with the corresponding cached numeric lines. This tests the summary
path independently of how the ledger produced those inputs. It cannot prove
a fresh Excel recalculation or the accuracy of the original books.

### Why the two differences need separate checks

Work backward from `ConsolidatedDifference`. Subtract consolidated income
from the change between closing and opening positions, then round once.
Each position sums the nine asset lines and subtracts four liability lines.
For income, present inventory sales and advertising as gross receipts and
negative costs. Keep event and other sale income net. Sum expenses by
function, then add other expenses, donations, outward transfers and other
remittances. Counting the already aggregated operating expense again would
double the functional expenses.

`ReconciliationDifference` instead uses the statement's change column and
rounded net income. Two independent asset increases of 0.004 each illustrate
the distinction. With all other amounts zero, each change rounds to zero.
The consolidated position increases by 0.008 and its final difference rounds
to 0.01. Keep both results visible. A matching net result alone can hide a
category error or a timing error.

### Remaining WorkbookTables calculations

The support sheet and consolidated summary refer to one another for headings
and status. The apparent loop resolves to a balance statement warning.
Compute the financial values first and render the status afterward. For
interim quarters preserve suppressed year-end fields as absent. A suppressed
depreciation amount and a calculated zero have different meanings.

| Destination | Sources to trace backward | Test before releasing |
|---|---|---|
| Open-item schedules | Receivables, prepayments, other assets, deferred revenue, payables and other liabilities combine prior-year detail with ledger-origin rows. Carry original date, counterparty, reason and remaining amount. | Settle part of a prior item and create a current item with the same counterparty. Check both IDs and tie the total to the closing statement. |
| Inventory and depreciation | Selected lots supply opening and closing counts, cost, accumulated depreciation, annual charge and retirements. | Compare Q3 and Q4 for the same asset, including a partial disposal. Check output suppression and the cost basis separately. |
| Fundraising and events | Group ledger activity by classification and event plus payment channel. Emit gross, signed fees, refunds and net. The last selected event row carries the cumulative total. | Two channels for one event, a refund-only row and an empty event set. Sum the net rows once. |
| Other income and expense schedules | Donations received, advertising, other income, bad debts, fees, insurance, other expenses and donations paid select different categories. Donations received and advertising also inspect opening items. | Match a prior outstanding receipt to later clearing. Prove the same receipt appears only once under the applicable recognition rule. |
| Kingdom and external transfers | Separate incoming and outgoing payments, counterparties, instrument dates, merchant remittances and prior-year expense timing. These are distinct from internal fund allocations. | Use the same amount for an interfund allocation and a payment to another branch. Only the latter belongs in the branch transfer schedule. |

### Decisions that affect compatibility

* Use the selected quarter. The supplied filename says Q4 while the configured
  period is Q3. Preserve the original invalid `LedgerClearingDate_95` and
  the reported difference. The [in-memory scenario](BACKWARD-TRACE.md)
  tests one explanation without authorizing an accounting correction.
* Retain the broken-reference evidence in [the catalog](CELL-INVENTORY.md).
  One opening asset lookup and six ledger date checks have lost their source.
  Compare with a clean matching template before treating a repair as authoritative.
* Review the documented differences for [funds](FUNDS.md),
  [inventory](HOLDINGS.md) and [budget variance](BUDGET.md). The unchanged
  workbook and the corrected Java behavior need separate expected results.
* Decide the official export format, print areas, treatment of overflow,
  signature evidence and retention before claiming a filing-ready packet.
  A fourth-quarter status label alone does not certify a return.

## Delivery order

1. Run the [Jakarta comparison](JAKARTA-COMPARISON.md) for one company and
   one period. Require both independent differences and detailed source links.
2. Build the open-item support schedules first. They also establish the
   prior-year recognition inputs needed for donations and advertising.
3. Add the remaining support groups above, then expose the audited summary
   calculation as a production view. Test Q3 and Q4 separately.
4. Resolve notes and officer access, approvals and export policy. Verify the
   complete rendered packet against an authorized clean template.
