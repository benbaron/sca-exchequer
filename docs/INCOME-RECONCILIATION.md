# Reconciling income with the change in net worth

Run the report from the project root after packaging.

```sh
java -jar target/sca-exchequer-0.7.0.jar report examples/report.txt
```

The command writes named amounts to standard output and warnings to standard error.
Start with `ReconciliationDifference`. It subtracts rounded `NetIncome` from
`ChangeNetWorth` and rounds the difference to cents. A positive result means
net worth grew more than the income statement explains. Check individual bank
warnings even when the overall difference is zero.

## Tracing the example backward

The [synthetic inputs](../examples/report.txt) produce the same loss on both sides.

| Result | How to reproduce it |
| --- | --- |
| ReconciliationDifference | −29 − (−29) = 0 |
| ChangeNetWorth | Closing net worth of 67 less opening net worth of 96 |
| Closing net worth | Cash of 63 plus two remaining inventory units worth 4 |
| Opening net worth | Cash of 90 plus three inventory units worth 6 |
| NetIncome | GrossIncome of 11 less TotalExpenses of 40 |
| GrossIncome | Gift of 8 plus sale proceeds of 5 less inventory cost of 2 |
| TotalExpenses | Activity rent of 20, administration supplies of 5 and fundraising supplies of 15 |

The sale links to inventory through `Split1Item_4` and `Split1Quantity_4`.
The unit cost comes from `ItemOpeningCost_1` divided by `ItemOpeningUnits_1`.
This explains why cash falls by 27 while net worth falls by 29.

## Supplying data

Use the [bank settings](BANK-RECONCILIATION.md) and [net worth inputs](NET-WORTH.md)
together with the category and function labels shown in the example.
Keep `LedgerRecognitionTiming_1` separate from `LedgerBankTiming_1`.
The former controls statement recognition. The latter controls bank activity.
For each recognized expense split, supply its category and function.
For example, `Split1Expense_1` matches `ExpenseLabelOccupancy` and
`Split1Function_1` matches `ActivityLabel`.

For depreciation and disposals, supply the asset function such as `ItemFunction_1`.
The asset schedule calculates annual depreciation. The income statement recognizes
it in the fourth quarter. Disposals use the remaining cost after prior depreciation,
including when no units remain.

The optional workbook scenario treats `LedgerClearingDate_95` as blank in memory.
It leaves the source workbook unchanged.
