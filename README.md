# SCA Exchequer • Java 21

Independent reference model for the 2026-03 workbook. See docs/HANDOFF.md for Jakarta discovery. This tool has no ledger or database connection.

## Build and run

Use JDK 21 and Maven 3.9. From this folder run

```sh
mvn package
java -jar target/sca-exchequer-0.2.0.jar summary
java -jar target/sca-exchequer-0.2.0.jar lookup 'Ledger!U10'
java -jar target/sca-exchequer-0.2.0.jar errors
java -jar target/sca-exchequer-0.2.0.jar calculate examples/synthetic.txt
java -jar target/sca-exchequer-0.2.0.jar statements examples/statements.txt
```

The JAR runs with Java alone. The catalog holds 736,705 expanded formula texts from 19 sheets. Notes is the twentieth sheet and contains no formulas. The errors command lists seven explicit broken references. It does not evaluate formulas or detect propagated errors.

Rules implements 17 statement outputs and the Ledger U statement month helper. Calculation reads decimal line inputs in Java properties format. Supply every key in the synthetic example, including separate opening, closing and change figures and the expense subtotal. The example produces 35 net income and zero difference. The program does not yet calculate the intermediate lines from transactions or verify the supplied change column independently.

## Private verification

```sh
mvn test -DargLine=-Xmx5g -Dworkbook="/absolute/path/to/reference.xlsx"
```

Without this option the private test skips. It compares 191 calculated outputs with stored numeric caches. This checks translation, not accounting correctness. Apache POI and the original Exchequer extraction utility live in test scope. Keep real workbooks and input files outside the project. The packaged catalog contains expressions only, including their original formula literals. Read it as text.

## Expanded statement calculations (0.2.0)

Use statements with examples/statements.txt as the schedule input format. It computes 191 formula cells including the original 17. The older calculate command still accepts the smaller set of intermediate lines. Supply flags as 0 or 1. Missing required values stop processing. The synthetic example should return net income 35 and a reconciliation difference of 0.00.

| Inputs | Calculated dependencies |
|---|---|
| Summary G/H and BalanceStmt P/Q bank figures, H27 and I27 | Cash, opening and closing asset and liability lines, per-line changes and net worth |
| IncomeStmt L3:L22 selected lines, Q3 and Q6:Q8, Outstanding AH57 | Income, costs, refunds and reversed instruments |
| IncomeStmt L30:N58, Outstanding AH60, Assets&Inventory BD2 and AX:AZ, CZ:DB on row 10 | Category totals, functional expenses, conditional depreciation and disposals |
| Summary AB10 | Merchant NMR classification between H41 and H43 |
| Both statements | IncomeStmt H45, BalanceStmt J35:J37 and IncomeStmt H46:H47 |

The next dependency boundary is the ledger category lookups and the upstream bank and asset schedules. The program still accepts those results as inputs. The reference comparison checks saved values without recalculating Excel.
