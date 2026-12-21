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
                    var f = line.split("\t");
                    return new FormulaFamily(f[0], f[1], f[2], f[3], Integer.parseInt(f[4]), f[5]);
                })
                .onClose(() ->
                {
                    try
                    {
                        reader.close();
                    }
                    catch (IOException e)
                    {
                        throw new UncheckedIOException(e);
                    }
                });
    }

    /**
     * Tests a one-based row against the family's comma-separated single rows and inclusive
     * ranges.
     *
     * @param row one-based worksheet row
     * @return true if any recorded span includes the row
     */
    boolean containsRow(int row)
    {
        for (String span : rows.split(","))
        {
            var ends = span.split("-");
            if (row >= Integer.parseInt(ends[0]) && row <= Integer.parseInt(ends[ends.length - 1]))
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
        var m = ADDRESS.matcher(address);
        if (!m.matches())
            throw new IllegalArgumentException("Expected Sheet!A1");
        int row = Integer.parseInt(m.group(3));
        try (var data = streamFamilies())
        {
            return data
                    .filter(f
                            -> f.sheet.equalsIgnoreCase(m.group(1)) &&
                                       f.column.equalsIgnoreCase(m.group(2)) && f.containsRow(row))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("No formula at " + address));
        }
    }
}
