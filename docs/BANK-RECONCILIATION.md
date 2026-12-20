# Monthly bank reconciliation

## Start at the decision

For account one at Q3, Accounts X12 selects N12, the September difference. X13 selects AM16, which remembers any unresolved month from opening through September. A zero in X12 alone cannot establish that all earlier statements balanced. Column D gives the business name for each row. Row 7 gives the month. The same layout repeats every 15 rows.

    X12 → N12 → N11 → N9  (light-blue statement balance)
                     → N10 → AM14 → Outstanding BA38 → V14 → L14 or F14
                           → AM12 → Ledger UK36 → AB103 → U103 → E103
              → N8  → E8 → C17 (opening ledger balance)
                    → AE10:AM10 → Ledger UC9:UK9 → C, J, U, EH and UC23:UK23
                    → AM12 → Ledger UK36

Opening E12 compares the opening book balance C17 to the opening statement C16 plus signed opening items. The opening register is filtered by Outstanding J. Amount K is signed. Reversal L takes precedence over statement date F. For current movements, Ledger C sums the four signed splits. Ledger J selects the bank, D supplies issue month, K selects bank timing, E supplies statement month and Q supplies reversal month. The workbook uses U=0 and AB=13 as sentinels. Java keeps an absent date distinct from an invalid one.

## Calculation for each bank and cutoff

1. Add the current year's cleared transactions through the cutoff to opening book. Subtract reversed amounts through the cutoff, including reversals of opening items.
2. Add current issued and uncleared amounts to get ledger balance. Use negative amounts for outgoing payments.
3. Combine remaining opening items with current uncleared amounts, then add the result to the actual statement balance.
4. Round ledger and adjusted bank balances to cents. Subtract adjusted bank from ledger. Preserve the difference and whether any earlier difference occurred.

The same current outstanding total appears on both sides. A missing uncleared payment can leave this comparison balanced. Check the independent change-in-net-worth reconciliation too. In the private scenario, treating one malformed statement date as empty shifts September N8, N10 and N11 by the same payment amount. N12 stays unchanged. No bank entry is corrected by this calculation.

## Decisions requiring review

* Accounts N23 adds AE23:AM23 (opening reversals) to AE25:AM25. AE25 already reads Ledger UC10, which includes UC24, and both UC24 and AE23 read Outstanding AS50. Accounts N8 avoids the extra term. The Java calculation applies a reversal once, flags the later-block discrepancy and has a separate second-account test. Confirm the desired handling before using as an official report.
* Accounts X55 points to row 56 (adjusted balance). This monthly view uses row 54 as the original statement and row 56 as the adjustment result. The legacy schedules command retains its existing template mapping.
* The tenth block computes its own statement. See the separate undeposited funds calculation below.
* The calculation uses each transaction's own dates, including the row 72 cases described in FORMULA-SEMANTICS.md. Early clearance is flagged. Java recognizes the transaction starting on its issue date. A reversal without a prior or simultaneous clearance requires review. This is a read-only calculation with no statement matching or persistence.

## Balance statement bank rows

Trace BalanceStmt!X19 backward through X9:X17. Each active bank contributes its
quarter-end difference from Accounts!X12, X27, …, X132. A zero total can hide
opposite differences. Check each Z9:Z17 flag independently. These read Accounts!X13,
X28, …, X133 and include earlier exceptions even after the bank balances again.
An inactive bank leaves a gap so Summary!B27 always maps to row 17.

BalanceStmt!V9:V17 reads Accounts!X10, X25, …, X130. The bank command preserves
the fourth bank's X55 link to adjusted balance and warns whenever that changes
V12. The original statement remains available in H54, K54, N54 or Q54.

## Undeposited funds

BalanceStmt!V19 sums V9:V18. V18 reads Accounts!X145, a literal zero in the
reference workbook. A template override is included once. X19 still sums
only X9:X17 because the tenth slot has no independent statement to reconcile.

Trace Accounts!H144 (March) back to H143 minus H145.

* H145 reads Outstanding!AU47. Sum the signed opening items matching Summary!B28
  that remain unresolved at March 31. A reversal date takes precedence over clearance.
* H143 starts with C152 from Outstanding!AR47 (all matching opening items).
  Subtract opening reversals through March, then add Ledger!UE45 via AG147
  for current bank timing, issued by March 31 and still uncleared. Round to cents.
  AE145:AG145 is blank in the template. Clearing an opening item reduces H145
  while reversing it reduces both H143 and H145.
* H146 adds H145 back to H144 and rounds. H147 checks the difference against H143.
  No formula connects H144 to X145.

Java uses full date cutoffs for opening items. The template compares month numbers
alone, which can treat a next-year clearance as occurring this year.

## Cash categories

Start at BalanceStmt!J11 (change in non-interest bearing bank accounts)
or J16 (change in cash earning interest). Each subtracts opening H from
closing I and rounds the difference to cents. Keep full precision until then.

| Statement row | Opening | Closing | Match in W9:W18 |
| --- | --- | --- | --- |
| 11 | P10 | Q10 | Summary!AH17 (No) |
| 16 | P11 | Q11 | Summary!AH16 (Yes) |

The SUMIF formulas group U9:U18 and V9:V18 by the Accounts column B flag
on rows 14, 29, …, 149. For example, U9 reads Summary!G19, which reads
Accounts!C16 (opening statement). C17 is the opening book balance used for
reconciliation. U18 reads Summary!G28 directly. V18 uses the X145 literal.
P12 and Q12 sum the two groups and should equal U19 and V19 respectively.

Supplying classification inputs enables this calculation. Java rejects
ambiguous labels and unmapped nonzero balances so they cannot silently
drop out of both groups. The example starts at 100 with book balance 90,
closes at 65 and reports a change of −35 in J11.

## Cash after outstanding items

Trace BalanceStmt!I15 to I12, the sum of I8:I11. I11 contains only non-interest
bearing accounts. Interest-bearing funds stay in I16. The opening H column
follows the same chain. J12 sums rounded changes while J15 rounds the difference
between the totals, so fractions of a cent can produce different results.

| Closing line | Summary | Outstanding | Source in examples/cash.txt |
| --- | --- | --- | --- |
| I8 | H13 | AJ53 | Signed payment −15 clearing April 1 |
| I9 | H14 | AJ54 | Receipt 8 with a reference |
| I10 | H15 | AJ55 | Receipt 5 without a reference |
| I11 | Q10 on BalanceStmt | — | Non-interest bearing statement 65 |

For each outstanding line, AJ equals opening AG less resolved AH plus new AI.
Opening items come from Outstanding rows 14–33. Ledger rows 9–608 supply
current items through the register starting at Outstanding!P41 (source row)
and K41 (signed amount). Exclude internal transfers and bad debt from that
register. A March 31 clearance removes the payment from March outstanding
items, while an April 1 clearance leaves it pending. The example therefore
closes at 65 − 15 + 8 + 5 = 63. Adding the monthly bank adjustment again
would count pending movements twice.
