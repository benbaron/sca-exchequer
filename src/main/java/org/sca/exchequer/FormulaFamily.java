package org.sca.exchequer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A set of related formulas in one worksheet column.
 *
 * @param sheet worksheet name
 * @param column column letters
 * @param role classification of the formula
 * @param sample representative local address
 * @param count number of matching cells
 * @param rows comma-separated single rows and inclusive ranges
 */
record FormulaFamily(String sheet, String column, String role, String sample, int count, String rows)
{
    private static final Pattern ADDRESS = Pattern.compile("([^!]+)!([A-Za-z]+)([1-9][0-9]*)");

    /**
     * Streams formula families after skipping the catalog header. Close the stream to release
     * the underlying reader.
     *
     * @return lazy family stream that the caller must close
     */
    static Stream<FormulaFamily> streamFamilies()
    {
        var reader = new BufferedReader(new InputStreamReader(
                FormulaFamily.class.getResourceAsStream("/families.tsv"), StandardCharsets.UTF_8));
        return reader.lines()
                .skip(1)
                .map(line ->
                {
                    var columns = line.split("\t");
                    return new FormulaFamily(columns[0], columns[1], columns[2], columns[3],
                                             Integer.parseInt(columns[4]), columns[5]);
                })
                .onClose(() ->
                {
                    try
                    {
                        reader.close();
                    }
                    catch (IOException exception)
                    {
                        throw new UncheckedIOException(exception);
                    }
                });
    }

    /**
     * Tests a one-based row against the family's comma-separated single rows and inclusive
     * ranges.
     *
     * @param worksheetRow one-based worksheet row
     * @return true if any recorded span includes the row
     */
    boolean containsRow(int worksheetRow)
    {
        for (String span : rows.split(","))
        {
            var ends = span.split("-");
            if (worksheetRow >= Integer.parseInt(ends[0]) &&
                worksheetRow <= Integer.parseInt(ends[ends.length - 1]))
                return true;
        }
        return false;
    }

    /**
     * Looks up a resolved workbook address by sheet, column and row membership. Rejects invalid
     * addresses and cells without a cataloged formula.
     *
     * @param address address resolved by {@code WorkbookNames.resolveCell("ReconciliationDifference")}
     * @return family containing the requested formula
     * @throws IllegalArgumentException if the address is invalid or has no formula
     * @see #containsRow
     */
    static FormulaFamily findFamily(String address)
    {
        var addressMatch = ADDRESS.matcher(address);
        if (!addressMatch.matches())
            throw new IllegalArgumentException("Expected Sheet!A1");
        int worksheetRow = Integer.parseInt(addressMatch.group(3));
        try (var data = streamFamilies())
        {
            return data
                    .filter(formulaFamily
                            -> formulaFamily.sheet.equalsIgnoreCase(addressMatch.group(1)) &&
                                       formulaFamily.column.equalsIgnoreCase(addressMatch.group(2)) &&
                                       formulaFamily.containsRow(worksheetRow))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("No formula at " + address));
        }
    }
}
