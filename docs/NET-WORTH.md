# Net worth from ledger activity

Run `java -jar target/sca-exchequer-0.7.0.jar net-worth examples/net-worth.txt`.
Use the same cash balances, item register and transaction fields as the
[assets command](ASSETS.md). Add the four classes of obligations below.
Sparse amounts default to zero, so include all material opening balances.

## Follow ClosingNetWorth backward

The example deducts 75 in liabilities from 238 in assets. Net worth falls
from 171 to 163 because liabilities increase by 46 while assets increase by 38.

| Liability | Opening | Activity | Closing |
| --- | ---: | --- | ---: |
| NewsletterLiability | 4 | Supplied closing balance | 2 |
| DeferredRevenue | 10 | Receive 50 for a future event and recognize 10 previously received | 50 |
| Payables | 10 | Incur 20 unpaid and settle a prior bill of 10 | 20 |
| OtherLiabilities | 5 | Settle 5 and collect 3 in tax | 3 |

OpeningNewsletterLiability and ClosingNewsletterLiability are independent inputs.
For each other line the workbook separates the opening detail into two parts,
then adds both back. Java sums DeferredDetail, PayableDetail and OtherLiabilityDetail
directly and adds the corresponding activity through the quarter cutoff.

- For ordinary receipts, PreviousTiming at the bank reduces deferred revenue.
  Otherwise FutureTiming for recognition increases it.
- For ordinary payments, FutureTiming at the bank creates a payable unless
  LedgerCardMerchant is populated. Otherwise PreviousTiming for recognition
  reduces payables. Advances, refundable deposits and tax use separate rules.
- OtherLiabilitySettlement identifies a transaction by its one-based ledger
  position. A linked transaction bypasses payables. Tax collected increases
  other liabilities and tax remitted decreases them.

## Linked payments with tax

The workbook compares each signed tax split with the entire transaction.
On a linked tax-only payment of 5 the result is −5. On a linked payment
combining 5 of tax and 2 of another expense the formula includes the tax
twice, producing −12. Java preserves that result and prints a warning
identifying the affected OtherLiabilityActivity field. Review the transaction
before closing the period.

## Rounding

ChangeNewsletterLiability retains fractional cents. The other liability
changes round individually to cents. ChangeNetWorth subtracts the sum of
liability changes from the sum of asset changes and rounds the result.
This can differ by a cent from ClosingNetWorth less OpeningNetWorth.
