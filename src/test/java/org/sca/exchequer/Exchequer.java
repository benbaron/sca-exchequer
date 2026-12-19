package org.sca.exchequer;

import java.io.*;
import java.math.*;
import java.nio.file.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;

public class Exchequer {
    static BigDecimal sum(Sheet s, int col, int first, int last) {
        BigDecimal total = BigDecimal.ZERO;
        for (int r = first; r <= last; r++) {
            XSSFCell c = (XSSFCell)s.getRow(r-1).getCell(col-1);
            if (c == null || c.getCellType() == CellType.BLANK) continue;
            var type = c.getCellType() == CellType.FORMULA
                ? c.getCachedFormulaResultType() : c.getCellType();
            if (type != CellType.NUMERIC || c.getRawValue() == null)
                throw new IllegalStateException("Check " + s.getSheetName()+"!"+c.getAddress());
            total = total.add(new BigDecimal(c.getRawValue()));
        }
        return total;
    }
    static BigDecimal worth(Sheet s, int col) {
        return sum(s,col,15,23).subtract(sum(s,col,27,30))
            .setScale(2,RoundingMode.HALF_UP);
    }
    public static void main(String[] args) throws Exception {
        try (var in = Files.newInputStream(Path.of(args[0]));
             var book = new XSSFWorkbook(in);
             var out = Files.newBufferedWriter(Path.of(args[1]), StandardOpenOption.CREATE_NEW)) {
            int count = 0;
            for (Sheet s : book) for (Row row : s) for (Cell c : row) {
                if (c.getCellType() != CellType.FORMULA) continue;
                out.write(s.getSheetName()+"!"+c.getAddress()+"\t="+
                    c.getCellFormula().replace("\n"," ").replace("\r"," "));
                out.newLine();
                count++;
            }
            System.out.println("Formulas: "+count);
            Sheet b = book.getSheet("BalanceStmt"), i = book.getSheet("IncomeStmt");
            var change = worth(b,9).subtract(worth(b,8));
            var income = sum(i,8,8,20).subtract(sum(i,8,39,43))
                .setScale(2,RoundingMode.HALF_UP);
            System.out.println("Net worth change: "+change);
            System.out.println("Net income: "+income);
            System.out.println("Difference: "+change.subtract(income));
        }
    }
}
