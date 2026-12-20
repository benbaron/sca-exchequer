# Named funds and transfers

The [example](../examples/funds.txt) declares 90 in General at opening.
It closes with 53 in General and 10 in Travel. The fund total falls by 27.
Net worth falls by 29 because inventory also falls by 2.

## Trace a fund difference

For each period, subtract the calculated fund basis from the declared total.
A positive difference means declarations exceed available resources.

* Sum up to 30 declared balances using `FundOpening_1` and `FundClosing_1`
  through `FundOpening_30` and `FundClosing_30`. Each pair needs a unique
  `FundName`. A blank amount counts as zero. Omitting all fund declarations
  skips this balance check.
* Combine cash adjusted for outstanding items with interest-bearing cash,
  receivables, prepaid expenses and other assets. Subtract deferred revenue,
  payables and other liabilities. Round the result to cents.
* Review `OpeningFundDifference` and `ClosingFundDifference` separately.
  These checks cannot prove each fund's allocation. The workbook accepts
  declared balances and a transfer alone does not explain operating activity.

## Trace a transfer

The first split selects transfer entries using `RevenueLabelTransferIn` or
`ExpenseLabelTransferOut`. Sum all four signed splits for each selected entry.
The transfer register uses issue dates across the ledger independently of
statement recognition timing. Each date should sum to zero.

In the example, `LedgerFund_5` identifies General and `LedgerFund_6` identifies
Travel. The report shows −10 in `FundTransfersOut_1` and 10 in
`FundTransfersIn_16`. Moving one entry to the next day causes two warnings
even though `FundTransferDifference` remains zero.

For funds 16 through 30 the workbook's transfer formulas use the adjacent
column as their matching criterion instead of the displayed fund name.
Java matches all 30 names directly, ignoring case. An unknown name produces
a warning and the amount still contributes to daily and overall totals.
The workbook and formula catalog remain unchanged.
