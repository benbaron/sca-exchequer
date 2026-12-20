# Validating a return

Run the command with a full set of named accounting inputs.

```sh
java -jar target/sca-exchequer-0.7.0.jar validate examples/validation.txt
```

The [example](../examples/validation.txt) includes identification and chronology
details that an amount-only calculation can omit. The command reads a properties
file and leaves the source unchanged. It does not open an Excel file.

| Exit code | Result | Next action |
| --- | --- | --- |
| 0 | No findings in the implemented checks | Continue the review of the return |
| 1 | REVIEW | Resolve or explain the reported discrepancies |
| 2 | ERROR | Correct the inputs and rerun validation |

Each finding has three tab-separated fields giving severity, source field or
calculation, and explanation. An error takes precedence over a review.

## Follow a finding back to its source

Change `Bank1MarchStatement` from 65 to 65.01 in a copy of the example.
The bank difference becomes −0.01 and the income reconciliation difference
becomes +0.01. Both refer to the same change. Check the bank statement and
clearing dates before changing any ledger entries.

For a second exercise, enter an invalid date in `LedgerClearingDate_1` and
an out-of-range identifier in `Split1Item_4`. The source pass identifies
both fields. A calculation marked incomplete could not finish using those
inputs. Correct the source errors first, then rerun to expose dependent results.

## What runs

* Reporting year and quarter establish the period. Invalid periods or unknown
  input names block the run because the reader cannot safely interpret the data.
* Account and fund names must be unique within each list. Budget names may
  appear once under revenue and once under expenses.
* Opening items check prior-year receipt, issue and clearing chronology,
  account, payee, notes and incompatible clearing and reversal entries.
* Ledger checks cover all four splits, including gaps, amount formats, category
  conflicts, expense functions, mixed transfers, write-offs, merchant details,
  timing and item references. When funds are declared, each transaction needs a
  matching fund. `LedgerParty` is the existing name for the check or transfer
  date. `LedgerPayee` identifies the person or organization.
* Payments, inventory and supplies run independently. The integrated report
  checks bank reconciliation, assets, liabilities, income, named funds and
  budgets. The bank check runs separately if the integrated report fails.

The source pass collects multiple findings. Each downstream calculation can
stop at its first invalid dependency. This stage covers financial checks in
the Java schedules and selected workbook validation formulas. It does not
certify the return or check officer signatures, filing instructions or every
Excel error condition.

The [open-item checks](OPEN-ITEMS.md) flag settlement link problems, unapplied reductions and differences from closing balances.
