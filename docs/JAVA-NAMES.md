# Java naming guide

Run the packaged program with the same `java -jar` commands and named
accounting inputs. Code that imports the old classes or calls the previous
methods needs to update its references and recompile. The Maven manifest
selects `org.sca.exchequer.ExchequerCli` as the entry point.

## Where to start

| Previous entry point | Current entry point | Responsibility |
|---|---|---|
| `Main.main` | `ExchequerCli.main` | Dispatch command line requests |
| `Architecture.lookup` | `CellResponsibilitySpan.findSpan` | Locate the ownership and roles of a workbook cell |
| `Schedules.report` | `AccountingSchedules.buildReport` | Gather bank, balance, income, budget and fund results |
| `Statements.calculate` | `FinancialStatements.calculateStatements` | Assemble financial statements from accounting activity |
| `Rules.calculate` | `StatementCalculations.calculateStatementTotals` | Calculate independent statement totals and reconciliation |
| `AssetReport.netWorth` | `AssetReport.calculateNetWorth` | Calculate assets, liabilities and net worth |
| `Outstanding.calculate` | `OutstandingItems.calculateOutstandingItems` | Classify opening and current bank movements |
| `OpenItems.calculate` | `OpenItemSchedules.buildSchedules` | Reconcile receivables and obligations against settlements |
| `Registers.transactions` | `AccountingRegisters.buildTransactionRegister` | Display the selected ledger transactions |
| `Officers.read` | `Officers.buildRoster` | Collect branch and committee information |
| `Validation.check` | `ReturnValidation.validateReturn` | Collect independent errors and review findings |
| `ConsolidatedReport.render` | `ConsolidatedReport.buildReport` | Present both financial controls and the review status |
| `Exchequer.main` | `WorkbookReferenceExporter.main` | Export the workbook reference in test scope |

## Public workbook adapter

The public methods on `WorkbookNames` preserve their parameters and return
types. For each task, replace the old call with the corresponding action.

| Task | Previous method | Current method |
|---|---|---|
| Find a cell by purpose | `cell` | `resolveCell` |
| Find a purpose by address | `name` | `resolveName` |
| Get ordered addresses | `range` | `resolveRange` |
| Get ordered symbolic names | `fields` | `getFields` |
| Read the name and address map | `bindings` | `getBindings` |
| List the available ranges | `ranges` | `getRanges` |

For example, use `WorkbookNames.getFields("ClosingAssets")` when summing
asset balances. Keep the accounting names intact as data passes between
the adapter, calculation classes and reports.
