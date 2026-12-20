# Formula families and record ownership

## How to use the index

The [family index](../src/main/resources/families.tsv) assigns every formula address to one of 4,566 structural families. Use the JAR command `family 'Ledger!FP103'` and then `lookup 'Ledger!FP9'` to see its representative expression. Run `python3 tools/families.py` from the project root to regenerate the index from the catalog without a workbook.

Within each worksheet column, the generator replaces ordinary A1 relative rows with offsets from the formula row. It retains absolute rows, columns, quoted strings, quoted sheet names and operators. Rows can be discontiguous. A role change splits a family. This is lexical grouping of vertical copies. Horizontal copies, constructed addresses and algebraically equivalent expressions can remain separate. One family does not imply one Java method. Notes has no formulas.

The first pass in architecture.tsv assigns overlapping roles to each cell. This second pass selects a single review priority per family. Position-specific rules take precedence over syntax-based candidates. A dynamic branch therefore appears once. The six explicit broken Ledger checks and the broken AssetDetails formula remain separate families. The index covers all addresses. Most families still need business interpretation. Labels ending in review or candidate are provisional.

## Controller path traced through the workbook

1. Ledger E is the date on a statement. FP checks whether the nonempty value can be interpreted as a date. FP7 links to Summary AE151, whose corresponding AF151 message requires a date or empty field. FP4 aggregates the warning over 600 slots. This is validation evidence.
2. Ledger FE:FJ are primary predicates. FK summarizes them. FL:HI contain additional predicates, including FP. HJ aggregates FE:HI. FK4 and HJ4 use MATCH to select the first flagged position. These are relative positions in the range starting at row 9. They are unsuitable as durable transaction identifiers.
3. Ledger FE2 chooses the priority group, looks up a message and appends a position. This is controller routing plus view composition. A group-wide first error column and first flagged row can come from different records. Java should return an issue containing both the stable record ID and field, then let the view render its message. The spreadsheet warning alone does not establish a posting prohibition.
4. Ledger U derives the clearing month from E, the reporting year and bank timing. W determines transaction inclusion. HT and HO distinguish current bank impact and transfers. HR selects nonzero outstanding rows. HS finds the next selected row. Outstanding P41/Q41 and later rows use these pointers to build a list. Keep the selection predicate in the reporting query and replace the Excel pointer chain with ordered iteration.
5. Accounts X quarter selection is a query parameter. Ledger AR is a conditional amount. Neither requires a database update. BalanceStmt J37 and IncomeStmt H47 expose the same discrepancy. Drill-down is a proposed action.

## Eight anomalous references

Ledger U72, AC72, FP72, FU72, GE72, GI72, GK72 and GN72 refer to E66. The surrounding formula families use the current row. U supplies the month and AC checks a numbered outgoing payment for a statement date. The six validation columns also contain broken references at row 66. These eight cross-row references are distinct from the seven explicit broken references. The scanner checks relative E references in those eight columns only. Verify with a clean template before interpreting intent. No original expression has been edited. No causal connection to the earlier statement discrepancy has been established.

## Persistent model and write boundaries

Source inspected at sca-jakarta-h2 revision 7a10e9e2 under src/main/java/org/nonprofitbookkeeping. These are integration targets. The standalone project performs no database writes.

| Workbook concept | Existing authority or gap | Boundary |
|---|---|---|
| Ledger issue date, payee, memo, corrections | model/Txn with txnDate, payee, memo, reversalOf and replacementFor | Keep transaction identity across views. Investigate paymentIssuedOn separately from txnDate. |
| Split amount and classification | model/TxnSplit with amountSigned, account, fund, activity, budgetCategory, merchant, expenseFunction and nmr | JournalPostingService is the posting integration point. Verify sign and functional mapping before export. |
| Statement evidence | model/BankStatementLine with company, bankAccount, transactionDate, postedDate, matchedTransaction and status | Preserve statement evidence separately from the journal. |
| Clearing event | model/TxnSplit with bankCleared, bankClearedOn and matchedBankStatementLine | service/BankClearedStateService.markMatchedAndCleared uses statement line ID and split ID, checks write access and uses posted date with transaction date fallback. Never clear every split by row number. Verify historical unmatching and correction evidence separately. |
| Asset and liability applications | model/TxnSupplementalLine with itemId, txnSplit and itemEffect | Reconstruct open balances by cutoff. Confirm opening history and linkage coverage. |
| Property, supplies, inventory | model/FixedAssetLifecycleEvent and InventoryMovement | Preserve dated events, amounts and quantity changes. Derive period schedules. |
| Budget | model/BudgetPlan and BudgetLine | Select the applicable company, version, period and approval status. |
| Period, filter, error position, next row | Request or transient view state | Capture report parameters with issued evidence. Keep helper pointers out of business tables. |
| Officer, committee, signing authority, published note | Effective-dated record mapping unresolved | Do not infer office or certification from login roles. |

## Executable decision example

ClearingReview models one ordinary issued payment with an optional clearing date. Review accepts ISO dates and a genuinely empty statement field. Invalid text, whitespace and a date earlier than issue request correction. A valid payment is outside the period before issue, outstanding until clearance and cleared from the clearing day onward. The same immutable facts answer successive historical requests. This proposed application rule handles later-year clearance and does not replicate Excel date coercion. It excludes reversals, transfers, voids and changes in match history. It neither posts nor certifies a transaction.

## Remaining work

Trace high-volume dynamic families to their actual sources, beginning with Outstanding and WorkbookTables. Test issue priority with multiple erroneous rows. Confirm identity and clearance history under reversals and unmatching before integrating the query into Jakarta. Keep the raw formula catalog as evidence even when the business rule differs from a defective formula.
