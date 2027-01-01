# SCA Exchequer • Java 21

Independent reference model for the 2026-03 workbook. This tool has no database connection.

Start with the [20-sheet audit](docs/COVERAGE.md), the [Jakarta field mapping](docs/JAKARTA-MAPPING.md) and the [comparison plan](docs/JAKARTA-COMPARISON.md).

See the [Jakarta comparison results and missing reporting windows](docs/JAKARTA-OUTPUT-GAPS.md).

## Use accounting names

[WorkbookNames](src/main/java/org/sca/exchequer/WorkbookNames.java) defines the
Java names for the accounting fields and ranges used by the report commands.
Run the [named cash example](examples/cash-named.txt) after building the JAR.

```sh
java -jar target/sca-exchequer-0.7.0.jar bank examples/cash-named.txt
java -jar target/sca-exchequer-0.7.0.jar names
java -jar target/sca-exchequer-0.7.0.jar ranges
java -jar target/sca-exchequer-0.7.0.jar range ClosingAssets
java -jar target/sca-exchequer-0.7.0.jar lookup ReconciliationDifference
```

| Java name | Workbook reference | Meaning |
| --- | --- | --- |
| ReportingYear | Summary!H6 | Year used to select activity |
| LedgerIssueDate_1 | Ledger!D9 | First transaction's issue date |
| Split2Amount_1 | Ledger!BH9 | Second split of the first transaction |
| ClosingAssets | BalanceStmt!I15:I23 | Lines summed for closing assets |
| ClosingTotalAssets | BalanceStmt!I24 | Result of that sum |
| ReconciliationDifference | BalanceStmt!J37 | Change in net worth less net income |

The commands `bank`, `reconcile`, `schedules`, `statements` and `calculate` accept
case-insensitive field names. A file containing any named field produces named
results. Files using only worksheet addresses retain their original output keys.
Supplying a name and its address for the same input raises an error. Use numbered
members for data entry. For instance, `LedgerIssueDate_1` and `LedgerIssueDate_2`
refer to consecutive transactions. The suffix starts at one even though the
ledger starts at row nine.

The Java API exposes `WorkbookNames.resolveCell("ClosingCash")` for the address,
`WorkbookNames.resolveName("BalanceStmt!I15")` for the reverse mapping and
`WorkbookNames.resolveRange("ClosingAssets")` for the ordered list of addresses.
The calculation models read and return symbolic keys. For example,
`result.get("NetIncome")` retrieves the amount directly. To sum a range, Java
iterates `WorkbookNames.getFields("ClosingAssets")`, whose members include
`ClosingCash` and `ClosingReceivables`. Only workbook adapters and catalog tools
need to translate those keys into coordinates. Diagnostics use symbolic names
even when the input file uses coordinates.
The catalog commands `lookup`, `family` and `role` resolve a name before reading
the original catalog. For example, the reconciliation lookup still displays
`BalanceStmt!J37` and `=ROUND(J35-J36,2)`. The Java mapping does not add names
to Excel's Name Manager or rewrite the reference file.

## Java conventions

Name classes for the records or calculations they own, such as `Officers`,
`BankReconciliation` and `FinancialStatements`. Start methods with an action,
such as `buildRoster`, `reconcileMonths` or `calculateNetWorth`. Use a predicate
for a boolean check. Keep generated record accessors aligned with their data
components. See the [Java naming guide](docs/JAVA-NAMES.md) for renamed entry points.

Choose variable names that tell the reader what a value represents.
For example, `transactionIndex` is a zero-based position, `settlementId` is a
one-based ledger identifier, and `splitNumber` selects a split within a transaction.
Distinguish a lookup key such as `openingAmountField` from the amount it retrieves.

Separate queries from updates where practical. For example, store the result of
`resolveAccount` in a local variable and call `addOpeningEntry` or `addLedgerMovement`
on that account. Keep the underlying collections private.

Use Allman braces in production and test code, including block lambdas.
Keep template bindings in `WorkbookNames` and use accounting names in calculations.
Document new methods with Javadoc, including parameters, return values, exceptions
and related calculations as applicable.

## Build and run

Use JDK 21 and Maven 3.9. From this folder run

```sh
mvn package
java -jar target/sca-exchequer-0.7.0.jar summary
java -jar target/sca-exchequer-0.7.0.jar lookup 'Ledger!U10'
java -jar target/sca-exchequer-0.7.0.jar role 'Ledger!FP103'
java -jar target/sca-exchequer-0.7.0.jar errors
java -jar target/sca-exchequer-0.7.0.jar calculate examples/synthetic.txt
java -jar target/sca-exchequer-0.7.0.jar statements examples/statements.txt
java -jar target/sca-exchequer-0.7.0.jar schedules examples/schedules.txt
```

The JAR runs with Java alone. The catalog holds 736,705 expanded formula texts from 19 sheets. Notes is the twentieth sheet and contains no formulas. The errors command lists seven explicit broken references. It does not evaluate formulas or detect propagated errors.

StatementCalculations computes statement totals and determines the ledger statement month. Calculation reads decimal line inputs in Java properties format. Supply every key in the synthetic example, including separate opening, closing and change figures and the expense subtotal. The example produces 35 net income and zero difference. Use the report command to derive the intermediate lines from transactions.

## Private verification

```sh
mvn test -DargLine=-Xmx5g -Dworkbook="/absolute/path/to/reference.xlsx"
```

Without this option the private test skips. It compares 8,134 calculated outputs with stored numeric caches. This checks translation, not accounting correctness. Apache POI and the WorkbookReferenceExporter utility live in test scope. Keep real workbooks and input files outside the project. The packaged catalog contains expressions only, including their original formula literals. Read it as text.

## Expanded statement calculations (0.2.0)

Use statements with examples/statements.txt as the schedule input format. It computes 191 formula cells including the original 17. The older calculate command still accepts the smaller set of intermediate lines. Supply flags as 0 or 1. Missing required values stop processing. The synthetic example should return net income 35 and a reconciliation difference of 0.00.

| Inputs | Calculated dependencies |
|---|---|
| Summary G/H and BalanceStmt P/Q bank figures, H27 and I27 | Cash, opening and closing asset and liability lines, per-line changes and net worth |
| IncomeStmt L3:L22 selected lines, Q3 and Q6:Q8, Outstanding AH57 | Income, costs, refunds and reversed instruments |
| IncomeStmt L30:N58, Outstanding AH60, Assets&Inventory BD2 and AX:AZ, CZ:DB on row 10 | Category totals, functional expenses, conditional depreciation and disposals |
| Summary AB10 | Merchant NMR classification between H41 and H43 |
| Both statements | IncomeStmt H45, BalanceStmt J35:J37 and IncomeStmt H46:H47 |

## Total assets from source detail

Run `java -jar target/sca-exchequer-0.7.0.jar assets examples/assets.txt`.
The [asset calculation trace](docs/ASSETS.md) follows the nine named lines
from total assets to cash balances, opening detail, ledger splits and
inventory. The example opens at 287 and closes at 282. Supply cash and
interest-bearing balances from the bank report. Omitted amounts default to zero.

## Supporting schedules (0.3.0)

The schedules command chains ledger classification, bank balances and asset totals into statements. Its 8,134 output addresses include the 191 previous results. The synthetic sample produces net income 35 and a zero difference. Use a separate private input file for your own data.

Inputs use UTF-8 Java properties and worksheet addresses. Omitted numeric amounts mean zero. Only include the selected quarter's bank amounts and active inputs. The CLI rejects unused keys. A sparse file can omit real activity, so completeness must be checked separately.

* Supply Summary!H6 (year) and H7 (quarter 1–4). Ledger rows 9–608 use D for transaction date, Q for optional reversal date and M for recognition timing. Supply ISO dates or whole Excel 1900-system serials. AE25 on Summary defines current timing. Each split prefix A through D combines with H for amount, I for income category, J for expense category and K for expense function. Supply unique classification labels on Summary Y16:Y36, AB16:AB44 and AE21/20/22 (administration, activity, fundraising). The reference applies reversal filtering to expense totals only. Missing or unmapped current classifications cause errors.
* Bank openings use Summary G19:G28. Accounts B14, B29 and every fifteenth row through B149 identify interest status against Summary AH17 (no) and AH16 (yes). Closing amounts use Accounts H/K/N/Q for Q1–Q4 at rows 9,24,39,56,69,84,99,114,129. The fourth row follows X55 literally. The last account uses X145 directly.
* Assets&Inventory rows 11–519 supply AN/AW accumulated depreciation, AX:AZ functional depreciation, BZ:CC and CK:CN opening and closing values, CP:CS costs and CZ:DB disposal amounts. The standard template category order and Q4 depreciation trigger are assumed.
* Other direct inputs remain Summary G/H rows 13–15, 32–34 and 45–47, Summary AB10, Outstanding AH57/AH60 and BalanceStmt H27/I27. Use 1 or 0 for AB10.
* Private checks normalize empty cached split amounts and bank balances to numeric zero. The test compares calculated values with cached results, including any discrepancies already present. It does not establish accounting correctness or full workbook equivalence.

Next dependencies include bank reconciliation from cleared movements, item-level valuation and depreciation, and outstanding and supplemental open items.

See [Workbook responsibilities](docs/WORKBOOK-RESPONSIBILITIES.md) for the proposed separation of input, storage, calculations and reporting across all 20 sheets.

See [Cell inventory](docs/CELL-INVENTORY.md) for the role lookup, classification method and dependency review.

## Formula families and clearing review (0.5.0)

See [formula semantics and Jakarta ownership](docs/FORMULA-SEMANTICS.md). The family command returns the representative formula address, role and member rows. The clearing command is a read-only decision example taking issue date, clearing date (or an empty string) and cutoff.

```sh
java -jar target/sca-exchequer-0.7.0.jar family 'Ledger!FP103'
java -jar target/sca-exchequer-0.7.0.jar clearing 2026-09-29 2026-10-02 2026-09-30
java -jar target/sca-exchequer-0.7.0.jar clearing 2026-09-29 2026-10-02 2026-12-31
```

## Start at a calculated destination

[Backward calculation traces](docs/BACKWARD-TRACE.md) follow the two branches of the reconciliation difference to the original transaction fields. Run `python3 tools/backtrace.py 'BalanceStmt!J37' --depth 3` without Excel. A private workbook enables additional evidence for INDIRECT and visible input cells.

## Outstanding payments and deposits (0.6.0)

Run `java -jar target/sca-exchequer-0.7.0.jar reconcile examples/reconcile.txt`. The September report includes an outgoing 15 that clears in October. Bank 150 less outstanding 15 gives cash 135 and a zero discrepancy. This is statement reconciliation, not automatic bank matching.

Start from the schedules format. Replace Summary G/H13–15 and Outstanding AH57/AH60 with opening items (Outstanding rows 14–33, K signed amount, E reference, F statement date, L reversal date) and Ledger K bank timing, E clearing date and F reference. Supply Summary Y35, AB43 and AB42 for internal transfers and bad debt. Use ISO dates or whole Excel date serials. See [the trace and label conflict](docs/BACKWARD-TRACE.md).

With the original private fixture, add `-Dscenario=true` to the private Maven test. This optional test checks that invalid E103 is identified, then simulates only that input as blank and checks the resulting register and statements. The original workbook remains unchanged.

## Monthly bank report (0.7.0)

Run `java -jar target/sca-exchequer-0.7.0.jar bank examples/bank.txt`. The [backward trace](docs/BANK-RECONCILIATION.md) explains the output and template exceptions. In the example an opening check clears in January. A split payment appears as outstanding in February and clears in March. Both months end with a ledger balance of 65.

Supply a dedicated properties file with Summary H6/H7 for year and quarter, AE25 for current bank timing, and B19:B27 for active bank names. For bank one use Accounts C16/C17 for opening statement/book and F9:Q9 for January through December, stopping at the selected quarter. Shift the rows by 15 for each later bank. Every applicable balance is required, including zeros. Use Outstanding J/K/F/L on rows 14–33 and Ledger J/D/K/E/Q on rows 9–608. Enter magnitude in AH/BH/CH/DH and set the matching AJ/BJ/CJ/DJ expense category for an outgoing split. For noncurrent timing supply the corresponding AE24 or AE26 label. Use ISO dates or whole Excel 1900 serials.

For bank one read X12 for the quarter-end difference and X13 for any difference through cutoff (1 means review). Differences and date warnings go to standard error. A successful run means the calculation finished. Review the flags before closing any period.

The bank command also prints BalanceStmt!V, X and Z for active banks in rows 9–17 and the net difference in X19. Check each Z flag even when X19 is zero.

For undeposited funds, set `Summary!B28` to the account name used in Outstanding J and Ledger J. The bank command calculates Accounts rows 143–147 without monthly statement inputs. BalanceStmt!V19 includes V18 from the separate template literal `Accounts!X145` (defaults to zero). See [the formula trace](docs/BANK-RECONCILIATION.md#undeposited-funds).

To include [cash categories](docs/BANK-RECONCILIATION.md#cash-categories) in the bank command, add the following lines to a copy of `examples/bank.txt`.

```properties
Summary!AH17=No
Summary!AH16=Yes
Accounts!B14=No
```

Supply the interest flag for each bank with a nonzero opening or closing statement balance, advancing 15 rows per slot. For undeposited funds use Summary!G28 for opening (defaults to zero) and Accounts!B149 for the flag. Without classification inputs, the command continues to produce the reconciliation alone.

### Cash after outstanding payments and deposits

Run `java -jar target/sca-exchequer-0.7.0.jar bank examples/cash.txt`.
Alongside the interest flags, supply Summary!Y35 and AB43 for internal receipts
and payments and AB42 for bad debt. Include Ledger!AI for incoming transfer
classification, Ledger!F for current references and Outstanding!E for opening
references. Supplying any of the three classification settings enables the
[full cash calculation](docs/BANK-RECONCILIATION.md#cash-after-outstanding-items)
and requires all three. The example reports 90 opening, 63 closing and −27 change.

## Liabilities and net worth

Run `java -jar target/sca-exchequer-0.7.0.jar net-worth examples/net-worth.txt`.
The [net worth trace](docs/NET-WORTH.md) explains the opening obligations,
ledger timing, linked settlements and rounding. The example opens at 171
and closes at 163. Check standard error for linked tax split warnings.

## Outstanding assets and liabilities

Run `java -jar target/sca-exchequer-0.7.0.jar open-items examples/open-items.txt` to trace six closing balances to opening items and ledger settlements. See the [schedule guide](docs/OPEN-ITEMS.md).

## Consolidated financial report

Run `java -jar target/sca-exchequer-0.7.0.jar consolidated examples/consolidated.txt` to see the branch summary, both reconciliation differences and review findings. The [calculation map](docs/CONSOLIDATED.md) traces the results back to source records.

## Income and expense reconciliation

Run `java -jar target/sca-exchequer-0.7.0.jar report examples/report.txt`.
The [calculation trace](docs/INCOME-RECONCILIATION.md) follows the difference
back to the bank statements, ledger splits and inventory records.

## Named funds and transfers

Run `java -jar target/sca-exchequer-0.7.0.jar report examples/funds.txt`.
The [fund calculation trace](docs/FUNDS.md) explains how declared balances
relate to cash and how the report checks each transfer date.

## Budget and event accounting

Run `java -jar target/sca-exchequer-0.7.0.jar report examples/budget.txt`.
The [budget trace](docs/BUDGET.md) explains event results, variances and the
adjustments that reconcile budget activity to the change in net worth.

## Fundraising and event support schedules

Run `java -jar target/sca-exchequer-0.7.0.jar events examples/events.txt`.
Follow Source to the named budget field and Splits to the ledger amounts.
The tab-separated output includes separate totals for each schedule.

* Fundraising combines internal and external receipts for each active,
  currently recognized ledger entry. A mixed entry carries the internal
  label when the internal component is nonzero, following the workbook.
* Event rows follow budget order, then direct payments (blank channel),
  then configured merchants. Fees and refunds are signed expenses. The
  example yields 80 direct plus 97 by card less a 20 refund, or 157.
  FinalEventNet repeats that cumulative amount only on the last detail
  row. Sum detail Net once, excluding the Total row.
* Only event receipts require current recognition. Event fees and refunds
  follow the event and channel even for previous recognition. The workbook
  applies no issue-quarter filter to these two schedules and no reversal
  filter to event rows. Budget actuals use different timing rules.
* Java retains the event and channel names on refund-only rows for tracing.
  Unknown merchants generate warnings and stay outside configured channel
  totals. Check the merchant configuration before using those totals.

## Income and expense support schedules

Run `java -jar target/sca-exchequer-0.7.0.jar categories examples/categories.txt`.
Each tab-separated detail line names the contributing ledger splits or
opening amount. Read each Total by adding its detail once. Dates identify
ledger issue dates or opening reversals.

The forms combine matching splits within each active, currently recognized
transaction, skipping zero results. They apply no separate issue-quarter
filter. Donations received keep their ledger sign. Advertising, bad debts,
fees and honoraria, insurance, other expenses and donations paid reverse
the signed expense amounts. Donations paid include merchant remittances
when `MerchantSameEntity` is zero. Other income also reverses the ledger
sign, so the example's 8 receipt contributes −8 to this support form.

Two schedules include opening reversals first. A reversed payment of 30
brings example other income to 22. A reversed receipt of 12 plus a ledger
bad debt of 6 yields 18. Clearing alone contributes nothing. The template
excludes the account identified by `AccountName_10` and compares reversal
month with quarter end. Java warns about a different reversal year.

The workbook's first bad-debt selector can advance past a qualifying
`CarryAmount_1`. Java includes each eligible opening reversal once and
warns about that first-row discrepancy. It reads the opening items directly
to avoid following inconsistent workbook lookup references.

## Kingdom and external transfers

Run `java -jar target/sca-exchequer-0.7.0.jar transfers examples/transfers.txt`.
The four forms show incoming and outgoing transfers within the Kingdom and
with outside organizations. Sources identifies the ledger splits making up
the amount. Receipts use the check or transfer date from `LedgerParty`.
Payments use the issue date. Recognition shows the original timing label,
so a prior-year expense paid now remains identifiable on the payment form.
These forms do not post a second expense.

* The first split selects an active transfer. Its amount includes all signed
  splits, with the sign reversed for payments. The example's receipt of 100
  less 10 reports 90. The two internal fund movements of 45 are excluded,
  leaving one Kingdom payment of 45. The forms use the ledger reversal flag
  without an additional issue-quarter filter.
* External receipts occupy one of two columns. The template merchant lookup
  returns `#NAME?`. Java assigns a receipt with a nonblank
  `LedgerCardMerchant` to AsEventIncome and emits a review warning.
  A blank merchant goes to Amount. The example shows 60 and 25 separately.
* For a same-entity merchant remittance, the outgoing amount uses only the
  remittance splits. This selector can include reversed entries, which Java
  flags for review. Other-entity remittances follow the donations schedule.
* Corporate recipients use exact configured aliases to avoid partial name
  matches. Set `CorporateRecipient` for the printed name. The transfer
  command reports branch names without reconstructing the state headings.

## Transaction and payment registers

Run any of the [register commands](docs/REGISTERS.md) with a sparse ledger file.

```sh
java -jar target/sca-exchequer-0.7.0.jar transactions examples/registers.txt
java -jar target/sca-exchequer-0.7.0.jar payments examples/registers.txt
java -jar target/sca-exchequer-0.7.0.jar outstanding examples/registers.txt
```

## Supplies and inventory

The [holdings guide](docs/HOLDINGS.md) traces custody estimates and financial
inventory separately. Both commands print tab-separated records.

```sh
java -jar target/sca-exchequer-0.7.0.jar supplies examples/holdings.txt
java -jar target/sca-exchequer-0.7.0.jar inventory examples/holdings.txt
```

## Property support schedules

Run `java -jar target/sca-exchequer-0.7.0.jar property examples/property.txt`.
The tab-separated report groups inventory and regalia under Stock, followed
by five- and seven-year Equipment. Item keeps the original lot identifier
even when the schedule skips unused positions. Use the inventory command
to trace purchases and sales behind each lot.

For the example tent, four sections cost 400. One section retires in August.
In Q2 the cost is still 400. In Q3 the three remaining sections carry 300
and the retirement removes 20 of prior depreciation. Q4 charges 32% of 300,
or 96. Closing depreciation is 156, comprising 60 carried forward plus 96.
The fully depreciated trailer has a Q4 charge of zero.

Before Q4 the report leaves stock closing units and cost, equipment charge
and equipment closing depreciation blank. Equipment closing cost and units
remain visible. ReleasedCost is the original basis removed without a sale.
RetiredDepreciation is the prior depreciation on those units. The view
uses the statement cutoff for acquisitions and releases and includes two
extra release columns for tracing. It does not write back to the workbook.

## Validate a return

Run `java -jar target/sca-exchequer-0.7.0.jar validate examples/validation.txt`
to check a complete set of named report inputs. The [validation guide](docs/VALIDATION.md)
describes the checks, field names, exit codes and limits.

## Officers and submission review

The [submission guide](docs/SUBMISSION.md) explains the two personnel views,
committee policy choices and manual signing steps. The sample is deliberately
unsigned, so the second command reports four missing fields and exits with 2.

```sh
java -jar target/sca-exchequer-0.7.0.jar officers examples/submission.txt
java -jar target/sca-exchequer-0.7.0.jar submission examples/submission.txt
```
