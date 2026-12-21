package org.sca.exchequer;

import java.io.*;
import java.math.*;
import java.nio.file.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;

/** Exports reference formulas and checks cached workbook balances for tests. */
public class WorkbookReferenceExporter
{
    /**
     * Sums cached numeric amounts using one-based worksheet coordinates. Blank cells
     * contribute zero and unexpected types identify the offending cell.
     *
     * @param s worksheet containing the cached numeric values
     * @param col one-based worksheet column
     * @param first first one-based row to include
     * @param last last one-based row to include
     * @return sum of nonblank cached numeric amounts
     * @throws IllegalStateException if a nonblank cell lacks a cached numeric value
     */
    static BigDecimal sumCachedAmounts(Sheet s, int col, int first, int last)
    {
        BigDecimal total = BigDecimal.ZERO;
        for (int r = first; r <= last; r++)
        {
            XSSFCell c = (XSSFCell)s.getRow(r - 1).getCell(col - 1);
            if (c == null || c.getCellType() == CellType.BLANK)
                continue;
            var type = c.getCellType() == CellType.FORMULA ? c.getCachedFormulaResultType() : c.getCellType();
            if (type != CellType.NUMERIC || c.getRawValue() == null)
                throw new IllegalStateException("Check " + s.getSheetName() + "!" + c.getAddress());
            total = total.add(new BigDecimal(c.getRawValue()));
        }
        return total;
    }
    /**
     * Computes net worth for one balance column by subtracting liabilities from assets before
     * rounding to cents.
     *
     * @param s worksheet containing the cached numeric values
     * @param col one-based worksheet column
     * @return assets less liabilities rounded to cents
     * @see #sumCachedAmounts
     */
    static BigDecimal calculateNetWorth(Sheet s, int col)
    {
        return sumCachedAmounts(s, col, 15, 23)
                .subtract(sumCachedAmounts(s, col, 27, 30))
                .setScale(2, RoundingMode.HALF_UP);
    }
    /**
     * Exports worksheet formulas to a new tab-separated file and checks reconciliation from
     * cached values.
     *
     * @param args input workbook path followed by a new output file path
     * @throws Exception if the workbook cannot be processed or the export cannot be created
     */
    public static void main(String[] args) throws Exception
    {
        try (var in = Files.newInputStream(Path.of(args[0])); var book = new XSSFWorkbook(in);
             var out = Files.newBufferedWriter(Path.of(args[1]), StandardOpenOption.CREATE_NEW))
        {
            int count = 0;
            for (Sheet s : book)
                for (Row row : s)
                    for (Cell c : row)
                    {
                        if (c.getCellType() != CellType.FORMULA)
                            continue;
                        out.write(s.getSheetName() + "!" + c.getAddress() +
                                  "\t=" + c.getCellFormula().replace("\n", " ").replace("\r", " "));
                        out.newLine();
                        count++;
                    }
            System.out.println("Formulas: " + count);
            Sheet b = book.getSheet("BalanceStmt"), i = book.getSheet("IncomeStmt");
            var change = calculateNetWorth(b, 9).subtract(calculateNetWorth(b, 8));
            var income = sumCachedAmounts(i, 8, 8, 20)
                                 .subtract(sumCachedAmounts(i, 8, 39, 43))
                                 .setScale(2, RoundingMode.HALF_UP);
            System.out.println("Net worth change: " + change);
            System.out.println("Net income: " + income);
            System.out.println("Difference: " + change.subtract(income));
        }
    }
}
