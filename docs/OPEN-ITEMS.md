# Outstanding assets and liabilities

Run the synthetic example from the repository root.

```sh
java -jar target/sca-exchequer-0.7.0.jar open-items examples/open-items.txt
```

Read each tab-separated Total row backward. Difference is the sum of remaining
items less the closing balance computed from opening balances and signed
postings through the selected quarter. Source identifies the original input
or ledger activity. Settlement identifies the ledger transaction reducing it.

| Schedule prefix | Balance used for comparison |
|---|---|
| Receivable | SummaryClosingReceivables |
| Prepaid | SummaryClosingPrepaidExpenses |
| OtherAsset | SummaryClosingOtherAssets |
| Deferred | SummaryClosingDeferredRevenue |
| Payable | SummaryClosingPayables |
| OtherLiability | SummaryClosingOtherLiabilities |

For an opening item, supply an amount such as `ReceivableDetail_1` and
optional Year, Party, Reason, Type and Budget fields with the same prefix
and suffix. Set `ReceivableSettlement_1=7` to link it to ledger transaction
7. For a current item arising from transaction 3, use `LedgerSettlement_3=7`.
Transaction numbers start at one. Omit the link for an unsettled item.

## Shared payments

The example links two opening receivables of 20 and 15 to a receipt of 25.
The first receives 20 and the second receives 5, leaving 10 outstanding.
Opening items remain visible after full settlement. Fully settled current
items drop out of the detail.

Java processes opening items in index order, followed by ledger items in
index order. Each reduction is available only once per schedule. Budget
labels must agree after trimming and ignoring case, including for opening
items. These rules and the quarter cutoff are deliberate reconciliation
choices where workbook formulas may reuse a payment or include later activity.

Review warnings on standard error and in `validate`. A leftover payment
can indicate a missing link, an excess payment or a budget mismatch.
Check the transaction before changing source data. The report makes no edits.
It provides schedule totals and opening type labels. Current transaction
subtypes and separate subtotals by type remain future work.
