# Transaction and payment registers

Each command reads a named input file and prints tab-separated records.
Warnings go to standard error. The [example](../examples/registers.txt)
requires only reporting settings, opening items and ledger fields.

## TransactionsList

Use `transactions` to trace each nonzero split to a source such as
`Split2Amount_1`. Expenses have a negative sign. The example's five splits
sum to −25. Bank activity is −37 because a gift of 12 reaches the bank later.
Budget activity is −15 because a deposit of 10 is recognized later.
The balance column shows the related timing movement. Balance types can be
named using `BalanceTypeReceivable`, `BalanceTypeDeferred`,
`BalanceTypePrepaid` and `BalanceTypePayable`.

Add any of these optional fields to the input file.

| Field | Selection |
| --- | --- |
| FilterPeriod | ALL (default), YTD through ReportingQuarter, or Q1 through Q4 |
| FilterBudget, FilterFund, FilterMerchant | Match the transaction's labels |
| FilterBalanceType | Match the transaction's calculated balance type |
| FilterRevenue | Restrict receipt categories |
| FilterExpense, FilterFunction | Restrict expense categories and functions |

Blank filters select all. Text comparisons ignore case. The revenue and
expense selections operate independently. For example, filtering for Admin
expenses still includes receipts. These are transaction list filters only.

## AllChecksTfrs

Use `payments` to see unresolved opening items and referenced net payments
through the reporting quarter. Current bank timing is required. Bad-debt
entries are excluded. The example combines the two ledger entries for
reference 101 into one payment of −35, preserving both notes. The opening
item of −8 remains outstanding through March because it clears in April.

Use `outstanding` for the subset still open at quarter end. A clearance
or reversal on the cutoff date resolves a payment. Conflicting dates, payees
or accounts on a shared reference produce warnings. The first entry supplies
the displayed details and status, so review these warnings before relying
on the outstanding list.

This register differs from the [cash reconciliation](BANK-RECONCILIATION.md).
Cash reconciliation also considers unreferenced payments and pending receipts,
and excludes internal transfers. The registers leave the ledger unchanged.
