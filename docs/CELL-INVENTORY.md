# Cell architecture inventory • template 2026-03

Use `role 'Ledger!FP103'` on the JAR to inspect the range containing a cell. Pair this with `lookup 'Ledger!FP103'` for its expression. Nonformula addresses also support role lookup.

## Results and evidence

The [index](../src/main/resources/architecture.tsv) groups consecutive stored cells within each column by identical metadata. First and last are inclusive. A range can contain different formulas. Only addresses explicitly stored in worksheet XML are included. Empty styled cells are common. The range index has 13,582 entries for 1,870,095 cells across 20 sheets.

The [counts](inventory-counts.tsv) distinguish 736,705 formulas, 14,871 literal text cells, 13,927 other literal cells and 1,104,592 blanks. Roles overlap. These counts measure spreadsheet cells, not the number of Java methods or database fields.

The [dependency table](sheet-dependencies.tsv) counts a formula once per directly named external worksheet. The 92 directed pairs include 6,001 Assets&Inventory formulas reading Ledger and 3,405 Ledger formulas reading Assets&Inventory. Check these at cell level before defining service boundaries. Mutual sheet references alone do not prove a circular formula. Quoted strings are ignored for dependency extraction. Named ranges and dynamic targets are unresolved. 229,674 formulas use INDIRECT or OFFSET.

## How to interpret the index

* Owner indicates the proposed application area. The [sheet matrix](WORKBOOK-RESPONSIBILITIES.md) describes its responsibilities. A dash indicates no evidence recorded in that column.
* The kind comes from XML. Role assignments are proposals. The classifier has explicit rules for transaction entry fields, bank flags, summary parameters, policies, reference labels and query controls. A persist tag describes a business fact to map to an existing service. It does not authorize writing data.
* Template-specific blue fills 9 and 10 and validation ranges identify possible entry areas. A validated field may also have a formula. Other blanks default to review as potential layout. Formatting alone cannot establish editability. Text and scalar literals outside known areas need comparison to a blank template. Display and constant candidates may include entered values.
* A branch identifies IF, IFERROR, SWITCH, CHOOSE or IFS. Controller candidates include the Ledger validation area and Accounts quarter selection. Trace the downstream prompt, filter or action before treating a predicate as controller code. The rule tag includes arithmetic and aggregate function heuristics. Output tags identify likely display regions. Helper columns can also occur there.
* Number and text literal markers indicate syntax inside formulas. A number may be a lookup index or rounding precision. Empty strings also count. Review each repeated family before moving literals into policy configuration.
* Review priorities are seven broken references, date-as-text, dynamic formulas, candidate controllers and unresolved branches. A known case is Ledger E103. Its text occupies a settlement date field. FP103 flags a date issue. U103 derives a month. A correction action belongs to the controller, the clearing event belongs to the model, and the view identifies the affected field. Verify warnings versus blocking separately.
* Summary H7 is a report selection, S7:S10 are quarter constants, T10 is proposed policy, and I3 renders a heading. TransactionsList F6:F13 select a view. None of these filters should post entries.

## Regeneration

From the repository root run `python3 tools/inventory.py /path/to/reference.xlsx` with the exact reference workbook. The script uses Python's standard library and the Java-generated formula catalog. It checks formula address order and validation coverage. Use a matching catalog, since address checks cannot detect changed expressions at unchanged coordinates. Run `mvn test` to verify range coverage, counts and representative roles. The index omits values but records where populated fields and type anomalies occur.
