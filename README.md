# SCA Exchequer • Java 21

Independent reference model for the 2026-03 workbook. See docs/HANDOFF.md for Jakarta discovery. This tool has no ledger or database connection.

## Build and run

Use JDK 21 and Maven 3.9. From this folder run

```sh
mvn package
java -jar target/sca-exchequer-0.1.0.jar summary
java -jar target/sca-exchequer-0.1.0.jar lookup 'Ledger!U10'
java -jar target/sca-exchequer-0.1.0.jar errors
java -jar target/sca-exchequer-0.1.0.jar calculate examples/synthetic.txt
```

The JAR runs with Java alone. The catalog holds 736,705 expanded formula texts from 19 sheets. Notes is the twentieth sheet and contains no formulas. The errors command lists seven explicit broken references. It does not evaluate formulas or detect propagated errors.

Rules implements 17 statement outputs and the Ledger U statement month helper. Calculation reads decimal line inputs in Java properties format. Supply every key in the synthetic example, including separate opening, closing and change figures and the expense subtotal. The example produces 35 net income and zero difference. The program does not yet calculate the intermediate lines from transactions or verify the supplied change column independently.

## Private verification

```sh
mvn test -DargLine=-Xmx5g -Dworkbook="/absolute/path/to/reference.xlsx"
```

Without this option the private test skips. It compares 17 calculated outputs with stored numeric caches. This checks translation, not accounting correctness. Apache POI and the original Exchequer extraction utility live in test scope. Keep real workbooks and input files outside the project. The packaged catalog contains expressions only, including their original formula literals. Read it as text.
