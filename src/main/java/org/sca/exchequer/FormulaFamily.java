package org.sca.exchequer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.stream.Stream;

record FormulaFamily(String sheet, String column, String role, String sample, int count, String rows) {
    private static final Pattern ADDRESS = Pattern.compile("([^!]+)!([A-Za-z]+)([1-9][0-9]*)");

    /**
     * Streams formula families after skipping the catalog header. Close the stream to release
     * the underlying reader.
     */
    static Stream<FormulaFamily> all() {
        var reader = new BufferedReader(new InputStreamReader(
                FormulaFamily.class.getResourceAsStream("/families.tsv"), StandardCharsets.UTF_8));
        return reader.lines().skip(1).map(line -> {
            var f = line.split("\t");
            return new FormulaFamily(f[0], f[1], f[2], f[3], Integer.parseInt(f[4]), f[5]);
        }).onClose(() -> {
            try { reader.close(); } catch (IOException e) { throw new UncheckedIOException(e); }
        });
    }

    /**
     * Tests a one-based row against the family's comma-separated single rows and inclusive
     * ranges.
     */
    boolean contains(int row) {
        for (String span : rows.split(",")) {
            var ends = span.split("-");
            if (row >= Integer.parseInt(ends[0]) && row <= Integer.parseInt(ends[ends.length-1]))
                return true;
        }
        return false;
    }

    /**
     * Looks up a Sheet!A1 address by sheet, column and row membership. Rejects invalid
     * addresses and cells without a cataloged formula.
     */
    static FormulaFamily lookup(String address) {
        var m = ADDRESS.matcher(address);
        if (!m.matches()) throw new IllegalArgumentException("Expected Sheet!A1");
        int row = Integer.parseInt(m.group(3));
        try (var data = all()) {
            return data.filter(f -> f.sheet.equalsIgnoreCase(m.group(1))
                    && f.column.equalsIgnoreCase(m.group(2)) && f.contains(row))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("No formula at " + address));
        }
    }
}
