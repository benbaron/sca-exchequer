# Why does the balance statement differ from income?

Start from the destination. Each arrow below means “depends on”. Range membership identifies a possible input. The filter or lookup must still select it. Use sheet-qualified references when crossing a sheet boundary. This trace follows the two branches relevant to the discrepancy, leaving unrelated line items fixed.

## Destination and decision

BalanceStmt J37 rounds J35 minus J36. J35 rounds the change in net worth from J33. J36 rounds IncomeStmt H45. Trace both sides separately before looking at entry colors.

### Expense branch

    BalanceStmt J37 → J36 → IncomeStmt H45 → H44 → H42 → O49 → M49
      → Ledger TT28 → TH28 → AR103 → AH103

H45 subtracts H44 from H21. H44 includes H42, which is the transfer-out line. O49 totals L49:N49. M49 looks up K49 in Ledger TF9:TU48, returning column 15 (TT). Both K49 and TF28 reference Summary AB35. TT28 adds the activity expense across four splits. TH28 selects AR where AJ matches TF28 and AK matches TH7. AR103 uses the entered amount only when W103, HW103 and X103 hold. These depend on the transaction date and cutoff, budget timing, and reversal date. The bank statement date is absent from this eligibility test. Verify other allocations separately if the category or function changes.

### Cash branch

    BalanceStmt J37 → J35 → J33 → J24 → J15 → I15 → I12 → I8
      → Summary H13 → Outstanding AJ53 → AI53 → O43 → K43 → P43 → Q42
      → Ledger HS76 → HS77 → … → HS102 → HR103 → U103 → E103

J33 subtracts liability changes from asset changes. J15 subtracts opening cash from closing cash. AJ53 takes opening outgoing items (AG53), removes settled items (AH53), then adds current negative register amounts (AI53). The opening branch starts at Outstanding K14:K33, with L taking priority over F for the settlement month.

AI53 uses both the amount K and the negative flag O. Row 43 is the **prospective** register slot. Its actual cached P43 and AC43 are errors. Q42 uses the sheet prefix AI37, the column from Q39 and the cached row P42 to construct Ledger!HS76. HS searches forward for the next eligible row, so tracing predecessors walks through later row numbers. HR103 reads the following facts.

* C103 sums signed splits AO through DO. AO103 reads amount AH103 and expense classification AJ103.
* W103 checks the issue month V103 against the year and quarter cutoff. D103 supplies the date.
* HT103 requires current bank timing K103 and no bad-debt amount WY103. HO103 excludes internal transfers from the first split using AI103 and AJ103.
* U103 derives the statement month from E103, the ledger year and bank timing. A blank returns zero. Invalid text produces an error. FP103 also flags the date independently.

The dynamic link AC43 → Ledger C103 is **conditional**. It requires P43 to resolve to 103. The saved workbook cannot verify that edge. A working example is AC42 → Ledger C76. The calculation uses V37 → Ledger BP3 to construct column C. A nonnumeric date breaks the row-selection chain and can affect later items as well. The saved aggregate alone does not explain how the spreadsheet engine handled errors.

### Interpretation of the source cells

Ledger D, E, K, M, Q and split fields AH:AM are light blue in the inspected row. Outstanding K14 is also a light-blue entry field, while K43 is a formula despite the same column letter. The workbook uses light blues #CAEDFB and #C1E4F5. White-looking cells can have an explicit white fill. Use a formula when present, then inspect fill, visibility and context at the leaves. An uncolored literal may be configuration. Never infer a write from a formula.

## Reproduction

Use Python 3.10 or newer from the project root. The caller supplies the trusted original workbook matching the catalog revision. Source files are read only.

```sh
python3 tools/backtrace.py 'BalanceStmt!J37' --depth 3
python3 tools/backtrace.py 'IncomeStmt!M49' --via 'Ledger!TT28' 'Ledger!TH28' 'Ledger!AR103' 'Ledger!AH103'
python3 tools/backtrace.py 'Outstanding!Q42' --workbook "$WORKBOOK" --depth 2
WORKBOOK="$WORKBOOK" python3 tools/test_trace.py
python3 tools/outstanding_scenario.py "$WORKBOOK" --blank-row 103
```

The tracer reads A1 references and rectangular ranges. It leaves ranges collapsed. Use --via to verify each chosen predecessor and descend into a specific member. It shows potential dependencies, including inactive branches and address-building references. It resolves simple INDIRECT concatenations using saved values. Named ranges, complex dynamic expressions and OFFSET require further review. It does not evaluate Excel formulas. Tests check both paths including the skipped ledger rows.

The scenario independently sums eligible signed amounts, treating one date as blank in memory. It keeps other statement lines at saved values and propagates only the change in outstanding payments. It assumes the reference template, Excel 1900 dates, valid other dates, standard labels and dates within the ledger year for opening settlements. Inspect the selected rows before relying on results. This is a sensitivity test, not a full workbook recalculation or evidence that a payment actually cleared. Confirm bank evidence before changing any entry.

## Interpreting the surrounding text

With --workbook the tracer attaches the source addresses of relevant header labels. The anchors are specific to these tables in revision 2026-03. Read Ledger rows 6–7 together. K means bank timing and M means budget timing. E identifies a statement date here, while E in the opening register identifies an instrument. The same column letter can have different meanings across forms.

Outstanding B4:B6 and C8:C9 establish prior-year provenance and sign. B37 introduces the current ledger section. K14:K33 are signed opening inputs. K41:K325 are computed amounts. AF53:AF55 and AG51:AJ52 explain how the bridge works. For each category use opening less resolved opening items plus newly outstanding amounts. Date reversed takes priority over date cleared for opening items. A reversed opening payment also feeds AH57 and a reversed receipt feeds AH60.

| Evidence | Opening / current classification | Summary destination | Balance statement |
|---|---|---|---|
| Negative amount | P / O, outgoing | G/H13 | H/I8 |
| Positive with reference | Q / R, checks or transfers | G/H14, B14 says cash | H/I9, checks |
| Positive without reference | R / S, cash | G/H15, B15 says checks | H/I10, cash |

Use Outstanding AF54:AF55, the reference predicates and BalanceStmt C9:C10 to name the business categories. Preserve the actual Summary links. Review Summary captions against an official template before changing published forms.

The Java model uses actual calendar cutoffs for clearing, including later-year dates. It treats a present instrument reference as an identifier. The workbook tests numeric zero for current references and uses month-only comparisons in places. An uncleared current reversal through cutoff requires review because HR omits X. The adapter refuses register overflow. Early statement dates produce a separate FU warning. These are explicit boundaries of the modeled workflow.
