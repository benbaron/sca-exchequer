# Workbook responsibilities • 2026-03

Proposed design for the Jakarta integration. This matrix assigns ownership at the worksheet level. Validate individual fields against the workbook and the existing Jakarta services before changing storage.

## Decision rule

Classify a field by who can change its meaning and how long it must survive. A literal or a formula describes Excel representation. Neither determines ownership. Record input, storage, computation and display independently for each field. Multiple views may expose one fact. Give each fact one authoritative write path.

* The model contains typed business facts, relationships and accounting rules. Jakarta/H2 persists business facts and history. Use stable identifiers across accounting periods and template revisions.
* Controllers handle actions such as recording a payment, matching a statement line or requesting a report. They parse input, check permission and call application services. Services enforce invariants and commit changes atomically. A failed validation leaves accounting state unchanged.
* Report queries produce read-only results for a company, cutoff and consistent snapshot. Views format them as JavaFX, XLSX or PDF. Preview and export never post transactions. Any archival operation records report history separately.
* Workbook adapters translate dates, cell coordinates, lookup labels and display conventions. Keep cell references for traceability and regression tests. The current AccountingSchedules, FinancialStatements and StatementCalculations classes are a reference for comparison during migration.

## Controller behavior inside formulas

Trace each conditional branch through its consumers. A single expression can select a workflow, enforce a rule and produce a message. Record those responsibilities separately. A predicate becomes controller behavior when its result directs an action, prompts for information or selects what the user sees next.

| Formula or chain | Decision and routing | Rule or output |
|---|---|---|
| Ledger FP103 and downstream error indicators | On statement-date entry, route invalid input to a correction prompt before matching. Check whether Excel merely warns or actually blocks entry. | Date validation belongs to a shared validator. The view identifies the offending field. |
| Accounts X10 SWITCH | Use the selected quarter to choose the relevant statement. | The query retrieves that dated balance. The adapter owns the H/K/N/Q layout. |
| Ledger W, HW, X and AR | No user action is implied by the IF alone. | Eligibility by cutoff, recognition timing and reversal is a reusable accounting rule. |
| BalanceStmt J37 and IncomeStmt H47 | The proposed review controller offers drill-down when a difference exists. | The model computes one variance. Both views display it. A filing block requires separate policy evidence. |

For each branch inventory the trigger, predicate, true and false outcomes, downstream consumers, blank and error paths, warning versus blocking behavior, permitted state change and test. Distinguish observed spreadsheet behavior from proposed application actions. Recalculation alone must never trigger a write.

## Worksheet decisions

The storage column describes the owner of a fact even if another screen edits it. A dash means the form needs no additional business record. Actions are proposed workflows, subject to verification.

| Sheet | Input or controller action | Authoritative facts in Jakarta/H2 | Read-only output or template |
|---|---|---|---|
| Instructions | Select help topic | — | Revision-specific guidance |
| Summary | Edit organization settings or select period in separate actions | Organization, accounts, funds, policies and mappings | Report heading, cutoff and consolidated balances |
| Exchequers | Assign officer or renew warrant | Person and effective-dated assignment | Officer roster for report date |
| FinancialCommittee | Maintain membership and signing authority | Membership and authority dates | Committee list and authority disclosures |
| Outstanding | Match, reverse or establish opening items | Instrument, opening provenance, settlement and reversal events | Outstanding items at cutoff |
| AssetDetails | Establish and apply advances, receivables and deposits | Asset open items linked to postings and applications | Outstanding asset balances |
| LiabilityDetails | Record obligations and apply settlements | Liability open items, recognition and payment links | Liability balances |
| Accounts | Configure bank, enter statement and reconcile | Bank metadata, statement evidence and matches | Book balance, adjusted statement and variance |
| Assets&Inventory | Acquire, move, depreciate or dispose | Item, custody, cost, movement and posted depreciation | Valuation and property schedules |
| Budget | Propose, approve or amend | Budget versions, allocations and approvals | Approved versus actual |
| Ledger | Enter, split, post or reverse | Journal, lines, instrument and accounting dimensions | Register, running balances and validation messages |
| BalanceStmt | Request drill-down or certification | Separate certification evidence if required | Comparative position and reconciliation |
| IncomeStmt | Request drill-down or certification | Separate certification evidence if required | Revenue, functional expenses and net income |
| WorkbookTables | No direct edits | — | Derived support tables for compatible exports |
| TransactionsList | Select filters | — | Filtered register from the same journal |
| WorkbookSummary | Select reporting period | — | Year-to-date or annual aggregation |
| Supplies | Record receipt, assignment or disposal | Supplies and movement records | Supplies register |
| AllChecksTfrs | Filter or open source instrument | — | Check and transfer history |
| FundTransfers | Initiate a balanced transfer through posting service | Linked journal lines and transfer identifier | Transfer register and exceptions |
| Notes | Write note and set audience | Period, author, text, visibility and revision | Only explicitly reportable notes appear in output |

## Literals and constants

| Workbook evidence | Responsibility | Change and retention |
|---|---|---|
| Summary H6 and H7 | Year and quarter in the report request | Session state. Capture with issued reports. Selecting another quarter never changes postings. |
| Summary T6 and Ledger W7 | End date and last eligible month | Derive from one period definition. Three months per calendar quarter belongs in period logic. |
| Summary I3 | Text assembled from the selected quarter | Versioned display pattern. Do not save a second period value. |
| Summary T10 | Capitalization threshold | Effective-dated policy with currency and scope. Verify policy authority before applying changes. |
| Summary AE25, AH16 and AH17 | Labels for timing and yes/no choices | Map to typed values at the adapter. Changing wording must leave prior classifications intact. |
| Summary Y and AB category tables | Report categories and their account mappings | Version the category definitions with the form. Persist organization-specific assignments separately. |
| Ledger rows 9–608 and four split groups | Template capacity | Check overflow explicitly at export. Never silently truncate journal lines. |
| Ledger E9, U9 | Clearing evidence and derived month | Keep the clearing event. Compute month for the requested year. Preserve an absent date as absent. |
| BalanceStmt J37 | Cross-report validation | Derive from change in net worth and net income. Retain reported variance in review evidence if needed. |

Keep blank, zero, false, unknown and invalid distinct at input. Any conversion of blank amounts to zero must be specific to a documented aggregation. Catch missing required inputs before calculation. Workbook literals embedded inside formulas can also be business policies, labels or layout details.

## First implementation slice

Start with one check issued in September and cleared in October. Enter the payment once. Record the October settlement once. The September view must show the payment outstanding and the December view must show it cleared. Reopening September after settlement must reproduce the earlier cutoff. The ledger, bank reconciliation, Outstanding and AllChecksTfrs must agree on the instrument identifier and amount. Invalid text in the date field must fail before posting. Repeated preview and export must leave journal and matching records unchanged.

For each participating field record its workbook revision and range, semantic name and type, input action, validation, authoritative service and identifier, effective date, derivation, output destinations, blank handling and test. Verify against the existing Jakarta model before introducing new entities. Keep sensitive fixtures outside version control.
