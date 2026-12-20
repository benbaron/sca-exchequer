# Total assets

Run `java -jar target/sca-exchequer-0.7.0.jar assets examples/assets.txt`.
The command reads opening detail and current activity. The existing
`schedules` and `reconcile` commands still accept previously calculated asset lines.

## Trace the closing total

`ClosingTotalAssets` sums the nine members of `ClosingAssets`. Run
`range ClosingAssets` to see their original workbook addresses. The opening
balance uses the same categories. The change total sums changes rounded
individually to cents.

| Example line | Opening | Closing | Source |
| --- | ---: | ---: | --- |
| Cash | 90 | 63 | Cash after outstanding activity |
| InterestBearingCash | 40 | 42 | Interest-bearing bank balances |
| Receivables | 10 | 30 | A receipt of 20 awaiting bank activity |
| Inventory | 50 | 40 | Two units sold at cost 5 each |
| Regalia | 0 | 0 | No items |
| DepreciableEquipment | 100 | 100 | Five-year equipment at cost |
| AccumulatedDepreciation | −20 | −20 | First year's 20% carried through September |
| PrepaidExpenses | 12 | 19 | Rent of 7 recognized in a future period |
| OtherAssets | 5 | 8 | An advance of 3 on the same payment as rent |
| **TotalAssets** | **287** | **282** | **Change of −5** |

Supply the four cash values from the bank report for the same period.
The command treats omitted numeric inputs as zero. An omitted cash balance
therefore understates assets when that balance is positive.

## Opening detail and ledger timing

For each of Receivables, PrepaidExpenses and OtherAssets, the workbook
splits the opening detail into resolved and unresolved balances, then adds
both back together. Java sums the opening detail once and adds the
corresponding activity through the inclusive quarter cutoff.

- A receipt whose bank timing is future increases receivables. Recognition
  in a previous period reduces them. A reversed receipt enters receivables
  unless an offsetting bad-debt entry matches party, reference and amount.
- A payment recognized in a future period increases prepayments. A payment
  whose bank timing is previous reduces them.
- Advances and refundable deposits enter OtherAssets with the opposite
  sign of the ledger split. Their returns reduce that balance. Tax lines
  bypass the ordinary timing rules.

Use CurrentTiming, FutureTiming and PreviousTiming to define the labels
used by LedgerBankTiming and LedgerRecognitionTiming. Match category text
to the appropriate RevenueLabel or ExpenseLabel setting as shown in the
example. Without a setting, the symbolic label itself is accepted.

## Item valuation and a template exception

Each item has a one-based identifier. Use Inventory, Regalia, FiveYear or
SevenYear for ItemClass. Split item and quantity fields connect purchases
and sales to that identifier. Reversals effective by cutoff exclude those
inventory movements. Sales remove cost using unit cost rounded to cents.
A dated appraisal replaces that valuation with the remaining units times
ItemAppraisedUnitValue. The annual depreciation schedule advances in the
fourth quarter. The statement subtracts accumulated depreciation once.

The reference template's final seven item slots (503–509) read purchase
quantity, purchase cost and sold units for items 28–34. Java matches each
item to its own identifier. This is an intentional difference to review if
those slots are populated. The original workbook has no activity exercising
these links. A synthetic test verifies independent valuation of item 509.
