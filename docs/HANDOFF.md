# Jakarta project handoff • Exchequer revision 2026-03

This is the original discovery brief. See the [coverage audit](COVERAGE.md) and [Jakarta comparison plan](JAKARTA-COMPARISON.md) for the current implementation and remaining work.

## Next assignment

Read the current sca-jakarta-h2 AGENTS.md and doc/PLAN.md. Verify the current branch and accounting authorities. Begin with discovery and documentation only. Leave production code, schemas and the active project sequence intact. The source checkout previously inspected was 7a10e9e29c321e60262b051f7e9d4bde3c536a1d. Obtain the populated workbook privately for field and layout analysis.

Jakarta/H2 owns persistent organizational and accounting facts. Keep one ledger and one application. Generalize reusable organizational workflows and isolate SCA policy, mappings and form revisions. Evaluate organization profiles as a design option. Preserve the generic P27 packet. Excel is generated from the application. Route corrections back through the application.

## Discovery deliverables

Prepare eight coordinated documents covering extension architecture, SCA business requirements, data mapping, workflows, accounting controls, report specification, gap analysis and implementation sequence. For every sheet trace inputs, operations, recognition rules, controls, outputs and dependencies. Map ranges to existing entities, queries, service methods and tests. Classify each as existing, derived, extension, missing, presentation, spreadsheet-only, supporting output or unresolved. Cite evidence and identify owner decisions. Verify policy separately from spreadsheet behavior.

## Integration points

Review doc/reporting/report-library.md and P27-S1 through S4, CoreAccountingPacketService, PacketOperationalSections, CorePacketExportAction, ReportExecutionService, AccountReportSection, FunctionalExpenseReportBuilder, SupplementalOpenItemReportBuilder, AssetInventoryReportQueryService and NMR and merchant builders. Investigate snapshot reuse, authorization, company isolation, exact decimals, cutoff behavior, audit and reproducible report revisions. Avoid assuming a service fully covers an SCA rule from its name.

## Risks and controls

The file labeled Q4 was configured for cumulative Q3 ending September 30, 2026 and contained October activity. The stored statements disagreed by $280 at BalanceStmt!J37 and IncomeStmt!H47. Ledger!E103 contains text in a date field. Test a corrected private copy and recalculate before attributing cause. Seven explicit broken references occur in AssetDetails!T14 and Ledger!FP66, FU66, GE66, GI66, GK66 and GN66. Keep defects visible. Verify named ranges, INDIRECT targets, split limits, prior/future recognition, clearing after cutoff, reversals and rounding.

## Acceptance

An authorized Exchequer maintains the books in Jakarta and generates all 20 components from one consistent snapshot without retyping financial data. Verify bank, fund, asset and liability controls, functional totals, classification coverage and change in net worth against net income. Trace exceptions to records. Provide preview, XLSX and PDF. Confirm official template fidelity, required editable formulas, certification, retention and overflow behavior with the owner. Use a clean template for compatibility tests. No official compliance claim has been made.

## Worksheet coverage
- Instructions (13 formulas) — Revision guidance
- Summary (552 formulas) — Branch, quarter, mappings and balances
- Exchequers (33 formulas) — Officer appointments and warrants
- FinancialCommittee (31 formulas) — Committee membership and signing authority
- Outstanding (7,571 formulas) — Prior and current outstanding items
- AssetDetails (1,529 formulas) — Receivables, advances, deposits and prepayments
- LiabilityDetails (1,468 formulas) — Payables, taxes and deferred revenue
- Accounts (2,105 formulas) — Statement reconciliation
- Assets&Inventory (83,134 formulas) — Custody, depreciation, valuation and disposal
- Budget (2,531 formulas) — Approved versions versus actuals
- Ledger (298,409 formulas) — Splits, timing, corrections and merchant processing
- BalanceStmt (193 formulas) — Comparative balances
- IncomeStmt (419 formulas) — Functional expenses and income
- WorkbookTables (210,582 formulas) — Intermediate dependencies
- TransactionsList (55,359 formulas) — Filtered activity
- WorkbookSummary (326 formulas) — Annual consolidation
- Supplies (2,005 formulas) — Minor property
- AllChecksTfrs (39,087 formulas) — Check and transfer lifecycle
- FundTransfers (31,358 formulas) — Paired fund movements
- Notes (0 formulas) — Confidential and publishable annotations
