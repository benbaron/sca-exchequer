# Which SCA outputs still need work?

For [Jakarta 736c9150](https://github.com/benbaron/sca-jakarta-h2/tree/736c9150cb6b357fe020a3a644c9db0825e9e039), start with **sale cost classification**. The quarter balances while two statement lines differ. The other gaps below come from reviewing source routes, report builders and schedule coverage notices. A missing window means no dedicated end-to-end route was identified in this revision. Desktop interaction and rendered exports were outside the test.

## What the synthetic quarter demonstrates

[Source facts](../examples/report.txt) → [Jakarta posting and comparison test](../tools/jakarta/ExchequerQuarterTest.java) → [named Exchequer controls](JAKARTA-MAPPING.md).

| Control | Native Jakarta | SCA reference | Interpretation |
| --- | ---: | ---: | --- |
| Opening cash / inventory | 90 / 6 | 90 / 6 | Prior-year stock receipt offsets opening equity |
| Closing cash / inventory | 63 / 4 | 63 / 4 | Inventory subledger and asset account agree |
| Opening / closing net worth | 96 / 67 | 96 / 67 | Both balance sheets and the closing trial balance reconcile |
| Gift / merchandise proceeds | 8 / 5 | 8 / 5 | Gross amounts match |
| Activity / administration / fundraising | 20 / 5 / 15 | 20 / 5 / 15 | Fixture maps these to AR, OA and FR |
| Cost of sale | 2 in expense, function unclassified | 2 deducted from proceeds | One unit issued at 2 |
| Total income | 13 | 11 | SCA includes net merchandise income of 3 |
| Total expenses | 42 | 40 | SCA excludes that same cost from expenses |
| Net income / net worth change | −29 / −29 | −29 / −29 | Both differences are zero |

The fixture deliberately uses a dedicated expense account for cost of sales. This demonstrates one chart configuration. The [income builder](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/report/CoreFinancialReportTableBuilder.java#L285-L309) displays negative income account balances as costs or refunds. A separately posted expense does not automatically appear there. The test subtracts the identified cost from both native totals for comparison only. It leaves Jakarta's books, native reports and unclassified warning intact.

## Extend existing reports and windows

| Source → missing calculation or output | Existing Jakarta route | Acceptance check |
| --- | --- | --- |
| Sale + inventory issue → matched units, cost and net proceeds | Inventory, Income Statement, Functional Expenses and WorkbookTables | Show sale 5, linked issue 2 and margin 3. Trace both journal IDs. An unlinked issue or donation must remain unresolved. |
| Event + merchant + signed receipts, refunds and fees → channel totals and event net | Event Accounting and Merchant Settlement Assistant, then WorkbookTables | Show each channel once and a single final total. Include a refund-only channel. |
| Classified splits → donations paid/received, honoraria, advertising, insurance, bad debt and other detail | WorkbookTables income and expense detail | Show contributing postings, recipient tax identity where applicable, and unmatched classifications. Preserve gross versus refunds even when posted to one account. |
| Counterparty identity + direction → internal and external branch transfers | Checks and Transfers and WorkbookTables | Separate ordinary and event receipts. Keep in-company Fund Transfers independent. |
| Carry items + bank activity → opening, resolved, added and outstanding by instrument | Banking workspace, Bank Account Activity and Checks and Transfers | Tie the unresolved register to each month, retain prior discrepancies and separate undeposited receipts. Show missing interest classification. |
| Posted activity + approval version → budget adjustments and unexplained difference | Budget vs Actual | Display annual plan, YTD, unassigned amounts, timing and asset adjustments, then adjusted net less net worth change. |
| Declared fund balances + eligible assets and obligations → opening and closing fund differences | Funds and Fund Transfers | Add dated declarations and compare the basis independently at both boundaries. Test two companies with identical fund codes. |
| Economic splits + recognition timing → bank, budget and balance movements | Transactions List | Trace one split to each timing column. Expose merchant, budget, function and balance-type filters alongside existing account and fund selection. |
| Custody + quantities + valuation → supply register | Inventory and Property Custody | Include guardian, confirmation, approval and removal evidence. Verify total divided by count and exclude custody-only amounts from assets. |
| Statement classifications → consolidated return | Workbook Summary | Current summary reads ending totals, net income and a balance check. Add opening and closing detail, functional totals, independent change-minus-income check, review date and filing status. |

## Distinct workflows without a complete window identified

| Proposed view | Reuse | Responsibility |
| --- | --- | --- |
| Branch officers and financial committee | Company Administration | Effective appointments, deputies, committee setup, membership expiry and role-specific contact details. Produce both rosters as of cutoff. |
| Quarterly return review | Report Library and accounting packet | One company snapshot, year and quarter. List all required forms, validation findings and links to the source records. Flag truncated results, unresolved mappings and missing declarations before submission. |
| Notes, signatures and submission history | Close review evidence and Approval Audit | Attach explanations, book review date, Exchequer and Seneschal attestations to a particular return version. Preserve the submitted artifact and distinguish a revised submission from a reopened accounting period. |

Instructions can use Help. Existing open-item, depreciation, inventory valuation, reconciliation, transaction and transfer screens provide useful detail. Add links to those screens from exceptions. Avoid a second editor for the same journal.

## Evidence and scope

- [PanelFactory](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/ui/PanelFactory.java) identifies existing workspaces. [ReportDefinition](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/report/ReportDefinition.java) identifies selectable reports and filters.
- [WorkbookTablesReport](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/report/WorkbookTablesReport.java#L78-L89) explicitly identifies missing classifications. [WorkbookSemanticReportService](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/report/template/WorkbookSemanticReportService.java) shows summary and transaction sources.
- [PacketOperationalSections](https://github.com/benbaron/sca-jakarta-h2/blob/736c9150cb6b357fe020a3a644c9db0825e9e039/src/main/java/org/nonprofitbookkeeping/service/PacketOperationalSections.java) already gathers bank, schedule, asset, budget, transfer and exception evidence. Its exception notes and period-close attestations do not establish signed quarterly filing history.

## Reproduce

With JDK 21, Maven, Python 3.9+, Git and tar, run from the Exchequer root against a trusted local checkout containing the pinned commit.

```sh
python3 tools/jakarta/compare.py ../sca-jakarta-h2
```

The runner builds Exchequer from source, runs the named example, extracts Jakarta build files into a temporary directory and runs one JUnit test with a new H2 database. Use `--revision` to test a different trusted commit. Additional Maven options use the temporary working directory, so use absolute paths for settings.

This is a fixed Q1 2026 comparison, not a general importer. It starts with opening book cash, receives stock against prior-year equity, posts four cash entries and issues one inventory unit. The fixture supplies the sale association and purpose mapping. It does not test live bank clearing, company isolation, historical cutoff corrections, automated matching, other quarters or export formatting.
