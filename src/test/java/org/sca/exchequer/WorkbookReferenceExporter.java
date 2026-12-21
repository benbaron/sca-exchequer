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
     * @param worksheet worksheet containing the cached numeric values
     * @param columnNumber one-based worksheet column
     * @param firstRow first one-based row to include
     * @param lastRow last one-based row to include
     * @return sum of nonblank cached numeric amounts
     * @throws IllegalStateException if a nonblank cell lacks a cached numeric value
     */
    static BigDecimal sumCachedAmounts(Sheet worksheet, int columnNumber, int firstRow, int lastRow)
    {
        BigDecimal total = BigDecimal.ZERO;
        for (int rowNumber = firstRow; rowNumber <= lastRow; rowNumber++)
        {
            XSSFCell cell = (XSSFCell)worksheet.getRow(rowNumber - 1).getCell(columnNumber - 1);
            if (cell == null || cell.getCellType() == CellType.BLANK)
                continue;
            var type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType()
                                                              : cell.getCellType();
            if (type != CellType.NUMERIC || cell.getRawValue() == null)
                throw new IllegalStateException("Check " + worksheet.getSheetName() + "!" +
                                                cell.getAddress());
            total = total.add(new BigDecimal(cell.getRawValue()));
        }
        return total;
    }
    /**
     * Computes net worth for one balance column by subtracting liabilities from assets before
     * rounding to cents.
     *
     * @param worksheet worksheet containing the cached numeric values
     * @param columnNumber one-based worksheet column
     * @return assets less liabilities rounded to cents
     * @see #sumCachedAmounts
     */
    static BigDecimal calculateNetWorth(Sheet worksheet, int columnNumber)
    {
        return sumCachedAmounts(worksheet, columnNumber, 15, 23)
                .subtract(sumCachedAmounts(worksheet, columnNumber, 27, 30))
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
        try (var inputStream = Files.newInputStream(Path.of(args[0]));
             var workbook = new XSSFWorkbook(inputStream);
             var catalogWriter = Files.newBufferedWriter(Path.of(args[1]), StandardOpenOption.CREATE_NEW))
        {
            int formulaCount = 0;
            for (Sheet worksheet : workbook)
                for (Row row : worksheet)
                    for (Cell cell : row)
                    {
                        if (cell.getCellType() != CellType.FORMULA)
                            continue;
                        catalogWriter.write(worksheet.getSheetName() + "!" + cell.getAddress() +
                                  "\t=" + cell.getCellFormula().replace("\n", " ").replace("\r", " "));
                        catalogWriter.newLine();
                        formulaCount++;
                    }
            System.out.println("Formulas: " + formulaCount);
            Sheet balanceSheet = workbook.getSheet("BalanceStmt"), incomeStatement =
                                                                           workbook.getSheet("IncomeStmt");
            var netWorthChange =
                    calculateNetWorth(balanceSheet, 9).subtract(calculateNetWorth(balanceSheet, 8));
            var netIncome = sumCachedAmounts(incomeStatement, 8, 8, 20)
                                 .subtract(sumCachedAmounts(incomeStatement, 8, 39, 43))
                                 .setScale(2, RoundingMode.HALF_UP);
            System.out.println("Net worth change: " + netWorthChange);
            System.out.println("Net income: " + netIncome);
            System.out.println("Difference: " + netWorthChange.subtract(netIncome));
        }
    }
}
