package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.opencsv.CSVReader;
import com.opencsv.exceptions.CsvValidationException;

/**
 * Reads the UTF-8 CSV tables with a header that eqasim-switzerland writes for the PT pricing (pt_routes.csv,
 * od_stops.csv, od_fares.csv): each row is given as a Row, whose cells are read by column name.
 */
final class CsvTable {
    private CsvTable() {
    }

    /** A row of a table: the cell of a column, trimmed ("" past the end of a short row). */
    interface Row {
        String get(String column);
    }

    /** Reads a table, checking that it has the required columns, and gives each of its non-empty rows to rows. */
    static void read(URL url, List<String> required, Consumer<Row> rows) throws IOException {
        try (CSVReader reader = new CSVReader(new InputStreamReader(url.openStream(), StandardCharsets.UTF_8))) {
            String[] header = reader.readNext();
            if (header == null) {
                throw new IOException("Empty table (no header): " + url);
            }
            Map<String, Integer> columns = new HashMap<>();
            for (int i = 0; i < header.length; i++) {
                columns.put(header[i].replace("﻿", "").trim(), i);
            }
            List<String> missing = required.stream().filter(c -> !columns.containsKey(c)).toList();
            if (!missing.isEmpty()) {
                throw new IOException("Missing columns " + missing + " in " + url);
            }

            String[] row;
            while ((row = reader.readNext()) != null) {
                if (row.length == 1 && row[0].isBlank()) {
                    continue;
                }
                String[] cells = row;
                rows.accept(column -> {
                    Integer index = columns.get(column);
                    return index == null || index >= cells.length ? "" : cells[index].trim();
                });
            }
        } catch (CsvValidationException e) {
            throw new IOException("Invalid table " + url + ": " + e.getMessage(), e);
        }
    }
}
