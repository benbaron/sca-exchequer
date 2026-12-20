package org.sca.exchequer;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

record Architecture(String sheet, String column, int first, int last, String owner,
                    String kind, String roles, String evidence, String references) {
    private static final Pattern CELL = Pattern.compile("([^!]+)!([A-Za-z]+)([1-9][0-9]*)");

    static Architecture parse(String line) {
        var f = line.split("\t");
        return new Architecture(f[0], f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                f[4], f[5], f[6], f[7], f[8]);
    }

    static BufferedReader open() {
        return new BufferedReader(new InputStreamReader(
                Architecture.class.getResourceAsStream("/architecture.tsv"), StandardCharsets.UTF_8));
    }

    static Architecture lookup(String address) throws IOException {
        var match = CELL.matcher(address);
        if (!match.matches()) throw new IllegalArgumentException("Expected Sheet!A1");
        int row = Integer.parseInt(match.group(3));
        try (var reader = open()) {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.regionMatches(true, 0, match.group(1), 0, match.group(1).length())) continue;
                var item = parse(line);
                if (item.sheet.equalsIgnoreCase(match.group(1)) && item.column.equalsIgnoreCase(match.group(2))
                        && row >= item.first && row <= item.last) return item;
            }
        }
        throw new IllegalArgumentException("No stored cell at " + address);
    }
}
