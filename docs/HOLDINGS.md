# Supplies and inventory

The [example](../examples/holdings.txt) uses one file for the two views.
Both commands accept the standard reporting year and quarter.

## Supplies

Use `supplies` for the custody list of miscellaneous items. Only entered rows
appear. The register includes guardian contact information, confirmation,
return and removal details. Treat the output as a custody record when sharing it.

`SupplyUnitValue_1` divides `SupplyValue_1` by `SupplyCount_1` and rounds
to cents. Three ladles valued at 10 give 3.33 each. If either input is
blank the result stays blank. An explicit zero count with a value gives zero.
The removal count is recorded separately. This sheet contributes no amounts
to assets or expenses. A supply purchase recorded in the ledger still follows
the usual expense rules.

## Assets and inventory

Use `inventory` for physical counts, sale results and closing lot values.
The register shares the balance sheet's item movement and valuation calculations.
Each of the four ledger splits can name a different item and quantity.
Only entries in the reporting year through quarter end contribute. A reversal
in that period cancels the movement.

* `ItemClosingUnits_1` starts with ten guides. Two sold and one released
  leave seven. At three per guide, `ItemClosingValue_1` is 21.
* `ItemClosingUnits_509` starts with twelve badges purchased for 24.
  Three sold leave nine worth 18. Proceeds of 15 less cost of 6 give
  `ItemSaleGain_509` of 9.
* An effective appraisal replaces the closing unit value for remaining
  stock. The cost of units sold still uses the original basis. For depreciable
  assets, net cost sold reflects prior depreciation. Closing lot value is
  shown before accumulated depreciation.

The workbook's last seven purchase and sale lookups for items 503 through
509 point to items 28 through 34. Java uses each actual item identifier
through 509. This intentional difference prevents unrelated lots from
sharing activity. The source workbook and formula catalog are unchanged.
