# First Jakarta comparison

See the [updated field mapping](JAKARTA-MAPPING.md) for the later source review and report destinations.

Use a single authorized company snapshot to reproduce one calendar quarter's
year-to-date return. Keep the posted journal and supporting records in
Jakarta/H2. This is a source review and a proposed integration test.
No production database was opened or changed.

## What already exists

Reviewed [sca-jakarta-h2 at 3b73c7c](https://github.com/benbaron/sca-jakarta-h2/tree/3b73c7c12b5f3981b24fcac6318ded609a516e35).
Class names below refer to `org.nonprofitbookkeeping.service` unless prefixed
with `report`. Recheck the current production plan and repository instructions
before changing that application.

* [CoreAccountingPacketService](https://github.com/benbaron/sca-jakarta-h2/blob/3b73c7c12b5f3981b24fcac6318ded609a516e35/src/main/java/org/nonprofitbookkeeping/service/CoreAccountingPacketService.java)
  authorizes export, takes a private H2 backup, opens a snapshot and calls
  its private assembly method. Preview and export each capture separately.
  Reuse the same captured data for a comparison. Two successive calls can
  produce different revisions. The public result contains export metadata,
  not a public handle to the snapshot.
* [PacketOperationalSections](https://github.com/benbaron/sca-jakarta-h2/blob/3b73c7c12b5f3981b24fcac6318ded609a516e35/src/main/java/org/nonprofitbookkeeping/service/PacketOperationalSections.java)
  already reads company-scoped splits, prior bank items, reconciliations,
  assets, settlements, budgets and transfers. Use typed results before
  formatting. Preserve the existing general accounting packet.
* `ExchequerImportService.commit` is a posting path for reviewed CSV data.
  A report comparison must never call it. Existing report readiness,
  signature review, financial close and posting are separate actions.

## Source contract

| Target | Existing source to investigate or reuse | Required mapping or proof |
|---|---|---|
| ReportingYear, ReportingQuarter, BranchName | Selected company, CompanyAdminService.findCompany and authorized period | Record company code, Jan 1, inclusive cutoff, revision, snapshot digest, currency and template mapping version. Confirm a noncalendar fiscal year explicitly. |
| LedgerIssueDate, LedgerReference, LedgerClearingDate, LedgerReversalDate | PacketOperationalSections.LedgerRow carries transactionId, splitId, date, issuedOn, deliveredOn, clearedOn, reversalOf and replacementFor | Keep posting date, instrument date, delivery and clearing separate. Resolve the reversal's effective date from the linked transaction. |
| Split amounts, labels, function, fund and event | Account ID and type, debit, credit, categoryId, function, fundId, eventId and merchantId | Map one economic movement once. Exclude the balancing bank leg from income. Preserve both sides of transfers. Version the mapping from identifiers to SCA categories. |
| OpeningCash and ClosingCash | Bank activity and reconciliation sessions in PacketOperationalSections.ledgerAndBanks | Include uncleared prior activity. Compare book, statement, pending amounts and differences by account and month. Preserve missing evidence as missing. |
| Receivables and obligations | SupplementalOpenItemQueryService.queryAll and periodEffects, merchant receivable and NMR controls | Tie each application to its original obligation. Reconcile opening plus movements to closing. Do not infer bank versus budget timing solely from clearing. |
| Property and supplies | report.AssetInventoryReportQueryService.propertyCustodyAsOf, fixedAssetRegister, fixedAssetDepreciation, inventoryValuation and inventoryMovementHistory | Match asset and lot IDs. Keep nonfinancial custody separate. Reconcile posted depreciation against the template calculation without posting twice. |
| Budget and named funds | BudgetPlanService.activeVariance, packet budget versions and company-scoped transfer rows | Preserve fiscal basis and version. Compare declared fund totals separately from journal activity. Resolve unposted transfers as exceptions. |
| Balance, income and functions | FinancialReportService.balanceSheet, incomeStatement, trialBalance and functionalExpenses | Compare the prior Dec 31 and cutoff positions, period income, each function, statement difference and consolidated difference independently. |
| Officers, committee, signatures and Notes | No complete source established in the inspected packet | Confirm the authoritative personnel and evidence services, effective dates and access controls before exporting these fields. |

**Company scope needs a test.** In the inspected revision,
[FundBalanceService.balancesAsOf](https://github.com/benbaron/sca-jakarta-h2/blob/3b73c7c12b5f3981b24fcac6318ded609a516e35/src/main/java/org/nonprofitbookkeeping/service/FundBalanceService.java)
filters by date and groups by fund code and name. Its query has no explicit
company predicate. Verify isolation before using it for a branch total.
Use two synthetic companies with identical fund codes and different balances.
The selected company's result must be unchanged when the other company posts.

## First executable integration test

1. In an isolated Jakarta test database, seed the economic facts from
   [the named example](../examples/report.txt) using supported test fixtures.
   Give each transaction, split and item a stable ID. Keep the private workbook
   out of the production repository.
2. Use one authorized snapshot. Read opening cash 90 and inventory 6.
   Check closing cash 63 and inventory 4. Verify net worth moves from 96 to 67,
   income is 11, expenses are 40 and net income is −29.
3. Compare each named output to its independent source and retain contributing
   IDs for drill-down. A discrepancy record needs company, period, source IDs,
   calculation name, both amounts, difference and mapping revision.
4. Vary one input at a time. Exercise a one-cent bank mismatch, post-cutoff
   clearance, a dated reversal, an unmapped category, insufficient permission,
   and a transaction exceeding four splits. Never drop or silently truncate
   activity to fit the template. Verify no changes to journal or period state.
5. Repeat on the same snapshot and compare deterministic financial content.
   Recheck authorization before releasing an artifact. Do not publish an
   incomplete packet as certified.

## Build boundary

Jakarta's inspected Maven release is 17. This reference project targets 21.
The production sources passed a separate `javac --release 17` check after
replacing a Java 21 list accessor. The normal JAR is still compiled for 21.
A production adapter would need a compatible build, an explicit public API
and tests in Jakarta. Most calculation entry points here are package-private.
Keep the reference calculator outside production until that decision is made.
