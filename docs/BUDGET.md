# Budget and event accounting

The [example](../examples/budget.txt) has an annual net plan of −5 and
year-to-date net activity of −27. The 2 cost of inventory sold brings the
adjusted result to −29, equal to the change in net worth.

## Trace the difference backward

* `BudgetDifference` subtracts the rounded change in net worth from rounded
  `BudgetAdjustedNet`. This follows the workbook's actual reference despite
  the comparison line being labeled net income.
* `BudgetAdjustments` accounts for advances, deposits, tax, equipment,
  inventory, sale costs, other income, reversed receipts, depreciation and disposals.
* `BudgetBeforeAdjustments` combines `BudgetNetActual` with signed ledger
  activity lacking a budget item. Unknown names generate warnings and stay
  outside the totals so that misclassifications remain visible.
* `BudgetNetActual` subtracts expenses from revenue. The ledger supplies all
  four signed splits for each current recognition entry through the reporting
  quarter. Negative splits also require an active entry.

## Enter a plan

Use the section names Restricted, Event, General, Officer, Administration,
Equipment, Marketing and Overhead. For example, `BudgetEventName_1` identifies
Spring Fair and `BudgetEventPlanLine_1` supplies its annual plan.
`LedgerBudgetItem_1` assigns the entire transaction. Names ignore case.
Each name can occur once under revenue and once under expense.

Spring Fair receives 8 for admission and 5 from a sale, then spends 25.
Its single budget line shows −12. Adding a matching expense name splits
this into 13 revenue and 25 spending without changing the net result.

## Interpret the variances

Revenue variance is actual less plan. Expense variance is plan less actual.
The workbook subtracts the latter from the former, so `BudgetNetVariance`
is −27 less 5, or −32. For a direct comparison use `BudgetNetActualLessPlan`,
which gives −27 less −5, or −22. Rates are fractions of plan and default to
zero for a zero plan. Empty numeric lines are represented as zero.

## Event receipts by payment channel

`EventNet_1` includes only admission receipts, signed merchant fees and
refunds. In this example it is 8. The inventory sale and rent belong to
the broader budget calculation. The event register applies current recognition
to receipts and includes fees and refunds regardless of recognition. It has
no quarter or reversal filter.

`EventChannel0Net_1` covers a blank payment merchant. Declare up to three
merchants with `EventMerchant_1` through `EventMerchant_3` and choose one by
name with `LedgerCardMerchant_3` for the third transaction. Unknown merchants
produce a warning and remain in the event total under the unassigned channel.
