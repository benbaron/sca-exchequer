package org.sca.exchequer;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.util.CellReference;
import java.nio.file.*;

public class RulesTest {
    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
    @Test void synthetic() {
        var inputs = new HashMap<String, BigDecimal>();
        inputs.put("BalanceStmt!J15", new BigDecimal("12.75"));
        inputs.put("BalanceStmt!J27", new BigDecimal("2.00"));
        inputs.put("IncomeStmt!H8", new BigDecimal("14.00"));
        inputs.put("IncomeStmt!H39", new BigDecimal("3.25"));
        var result = Rules.calculate(k -> inputs.getOrDefault(k, BigDecimal.ZERO));
        check(result.size()==17 && result.get("BalanceStmt!J37").signum()==0,"reconciliation");
        var date = LocalDate.of(2026,9,30);
        check(Rules.statementMonth(date,2026,true)==9 &&
              Rules.statementMonth(date,2025,true)==0 &&
              Rules.statementMonth(date,2026,false)==0 &&
              Rules.statementMonth(null,2026,true)==0,"Ledger U");
        System.out.println("Synthetic tests passed");
    }
    @Test void privateWorkbook() throws Exception {
        String path=System.getProperty("workbook");
        org.junit.jupiter.api.Assumptions.assumeTrue(path!=null);
        try (var stream=Files.newInputStream(Path.of(path));
             var wb=new XSSFWorkbook(stream)) {
            java.util.function.Function<String,BigDecimal> read = key -> {
                var ref=new CellReference(key);
                var cell=wb.getSheet(ref.getSheetName()).getRow(ref.getRow()).getCell(ref.getCol());
                return new BigDecimal(cell.getRawValue());
            };
            var actual=Statements.calculate(read);
            actual.forEach((k,v)->check(v.compareTo(read.apply(k))==0,k));
            System.out.println(actual.size()+" cached statement cells matched");
        }
    }
}
