package org.sca.exchequer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * A contiguous inventory span with shared responsibilities.
 *
 * @param sheet worksheet name
 * @param column column letters
 * @param first first included row
 * @param last last included row
 * @param owner responsible domain area
 * @param kind stored cell type
 * @param roles assigned responsibilities
 * @param evidence classification clues
 * @param references recorded dependencies
 */
record Architecture(String sheet, String column, int first, int last, String owner, String kind, String roles,
                    String evidence, String references)
{
    private static final Pattern CELL = Pattern.compile("([^!]+)!([A-Za-z]+)([1-9][0-9]*)");

    /**
     * Decodes one tab-separated inventory span, including its ownership, roles and supporting
     * references.
     *
     * @param line one data row from architecture.tsv
     * @return inventory span described by this row
     */
    static Architecture parse(String line)
    {
        var f = line.split("\t");
        return new Architecture(f[0], f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), f[4], f[5], f[6],
                                f[7], f[8]);
    }

    /**
     * Opens the bundled UTF-8 architecture index at its header. The caller must close the
     * reader.
     *
     * @return reader positioned at the header, to be closed by the caller
     */
    static BufferedReader open()
    {
        return new BufferedReader(new InputStreamReader(
                Architecture.class.getResourceAsStream("/architecture.tsv"), StandardCharsets.UTF_8));
    }

    /**
     * Finds the inclusive row span containing a resolved workbook address. Sheet and column comparisons
     * ignore case. Malformed addresses and cells absent from the inventory are rejected.
     *
     * @param address address resolved by {@code WorkbookNames.cell("ReconciliationDifference")}
     * @return inventory span containing the requested address
     * @throws IOException if the inventory cannot be read
     * @throws IllegalArgumentException if the address is malformed or absent
     * @see #open()
     */
    static Architecture lookup(String address) throws IOException
    {
        var match = CELL.matcher(address);
        if (!match.matches())
            throw new IllegalArgumentException("Expected Sheet!A1");
        int row = Integer.parseInt(match.group(3));
        try (var reader = open())
        {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null)
            {
                if (!line.regionMatches(true, 0, match.group(1), 0, match.group(1).length()))
                    continue;
                var item = parse(line);
                if (item.sheet.equalsIgnoreCase(match.group(1)) &&
                    item.column.equalsIgnoreCase(match.group(2)) && row >= item.first && row <= item.last)
                    return item;
            }
        }
        throw new IllegalArgumentException("No stored cell at " + address);
    }
}
