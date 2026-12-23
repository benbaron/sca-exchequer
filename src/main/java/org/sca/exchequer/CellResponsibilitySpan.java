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
record CellResponsibilitySpan(String sheet, String column, int first, int last, String owner, String kind,
                              String roles, String evidence, String references)
{
    private static final Pattern CELL = Pattern.compile("([^!]+)!([A-Za-z]+)([1-9][0-9]*)");

    /**
     * Preserves the role command's existing output independently of the Java record name.
     * @return the inventory span in the original field order
     */
    String formatRole()
    {
        return "Architecture[sheet=" + sheet + ", column=" + column + ", first=" + first + ", last=" + last
                + ", owner=" + owner + ", kind=" + kind + ", roles=" + roles + ", evidence=" + evidence
                + ", references=" + references + "]";
    }

    /**
     * Decodes one tab-separated inventory span, including its ownership, roles and supporting
     * references.
     *
     * @param line one data row from architecture.tsv
     * @return inventory span described by this row
     */
    static CellResponsibilitySpan parseSpan(String line)
    {
        var columns = line.split("\t");
        return new CellResponsibilitySpan(columns[0], columns[1], Integer.parseInt(columns[2]),
                                          Integer.parseInt(columns[3]), columns[4], columns[5], columns[6],
                                          columns[7], columns[8]);
    }

    /**
     * Opens the bundled UTF-8 architecture index at its header. The caller must close the
     * reader.
     *
     * @return reader positioned at the header, to be closed by the caller
     */
    static BufferedReader openInventory()
    {
        return new BufferedReader(
                new InputStreamReader(CellResponsibilitySpan.class.getResourceAsStream("/architecture.tsv"),
                                      StandardCharsets.UTF_8));
    }

    /**
     * Finds the inclusive row span containing a resolved workbook address. Sheet and column comparisons
     * ignore case. Malformed addresses and cells absent from the inventory are rejected.
     *
     * @param address address resolved by {@code WorkbookNames.resolveCell("ReconciliationDifference")}
     * @return inventory span containing the requested address
     * @throws IOException if the inventory cannot be read
     * @throws IllegalArgumentException if the address is malformed or absent
     * @see #openInventory()
     */
    static CellResponsibilitySpan findSpan(String address) throws IOException
    {
        var match = CELL.matcher(address);
        if (!match.matches())
            throw new IllegalArgumentException("Expected Sheet!A1");
        int worksheetRow = Integer.parseInt(match.group(3));
        try (var reader = openInventory())
        {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null)
            {
                if (!line.regionMatches(true, 0, match.group(1), 0, match.group(1).length()))
                    continue;
                var item = parseSpan(line);
                if (item.sheet.equalsIgnoreCase(match.group(1)) &&
                    item.column.equalsIgnoreCase(match.group(2)) && worksheetRow >= item.first &&
                    worksheetRow <= item.last)
                    return item;
            }
        }
        throw new IllegalArgumentException("No stored cell at " + address);
    }
}
