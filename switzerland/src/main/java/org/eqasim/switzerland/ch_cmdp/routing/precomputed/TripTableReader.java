package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import com.opencsv.CSVParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import org.apache.logging.log4j.LogManager;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.facilities.ActivityFacility;

/** Stream the common unquoted format directly. Delegate escaping, quoting and multiline fields to OpenCSV. */
final class TripTableReader {
    private static final String[] COLUMNS = {"person_id", "trip_id", "origin_facility_id",
            "destination_facility_id", "distance_m", "travel_time_s"};
    private final CSVParser parser = new CSVParser();
    private final String[] values = new String[COLUMNS.length];
    private final int[] columns;
    private final int width;

    private TripTableReader(BufferedReader reader) throws IOException {
        String first = reader.readLine();
        if (first == null) throw new IllegalArgumentException("Missing CSV header");
        String[] header = quoted(reader, first.replace("\uFEFF", ""));
        width = header.length;
        var names = new HashMap<String, Integer>();
        for (int i = 0; i < width; i++) {
            if (names.put(header[i], i) != null) throw new IllegalArgumentException("Duplicate column " + header[i]);
        }
        columns = new int[width];
        java.util.Arrays.fill(columns, -1);
        for (int i = 0; i < COLUMNS.length; i++) {
            Integer index = names.get(COLUMNS[i]);
            if (index == null) throw new IllegalArgumentException("Missing column " + COLUMNS[i]);
            columns[index] = i;
        }
    }

    static TripTable read(Config config, String file, TripTable shared) {
        long started = System.nanoTime();
        long line = 1;
        try (var reader = IOUtils.getBufferedReader(ConfigGroup.getInputFileURL(config.getContext(), file))) {
            var csv = new TripTableReader(reader);
            var builder = new TripTable.Builder();
            String text;
            while ((text = reader.readLine()) != null) {
                line++;
                if (text.isBlank()) continue;
                csv.parse(reader, text);
                String[] row = csv.values;
                builder.add(Id.createPersonId(row[0]).index(), row[1],
                        Id.create(row[2], ActivityFacility.class).index(), Id.create(row[3], ActivityFacility.class).index(),
                        metric(row[4], COLUMNS[4]), metric(row[5], COLUMNS[5]));
            }
            var result = builder.build(shared);
            LogManager.getLogger(TripTableReader.class).info("Loaded {} precomputed trips from {} in {} ms",
                    result.size(), file, (System.nanoTime() - started) / 1_000_000);
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read precomputed routes " + file + " at record " + line, e);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid precomputed routes " + file + " at record " + line + ": " + e.getMessage(), e);
        }
    }

    private void parse(BufferedReader reader, String line) throws IOException {
        if (line.indexOf('"') >= 0 || line.indexOf('\\') >= 0) {
            String[] fields = quoted(reader, line);
            if (fields.length != width) throw new IllegalArgumentException("Column count differs from header");
            for (int i = 0; i < width; i++) if (columns[i] >= 0) values[columns[i]] = fields[i];
        } else {
            int start = 0;
            for (int i = 0; i < width; i++) {
                int end = line.indexOf(',', start);
                if ((end < 0) != (i == width - 1)) throw new IllegalArgumentException("Column count differs from header");
                if (columns[i] >= 0) values[columns[i]] = line.substring(start, end < 0 ? line.length() : end);
                start = end + 1;
            }
        }
        for (int i = 0; i < values.length; i++) {
            if (values[i].isBlank()) throw new IllegalArgumentException("Empty " + COLUMNS[i]);
        }
    }

    private String[] quoted(BufferedReader reader, String line) throws IOException {
        String[] fields = parser.parseLineMulti(line);
        if (!parser.isPending()) return fields;
        var all = new java.util.ArrayList<String>();
        java.util.Collections.addAll(all, fields);
        while (parser.isPending()) {
            String next = reader.readLine();
            if (next == null) throw new IllegalArgumentException("Unterminated quoted field");
            java.util.Collections.addAll(all, parser.parseLineMulti(next));
        }
        return all.toArray(String[]::new);
    }

    private static float metric(String text, String name) {
        double value = Double.parseDouble(text);
        float compact = (float) value;
        if (value < 0 || !Float.isFinite(compact))
            throw new IllegalArgumentException(name + " must be finite, nonnegative and representable as a float");
        return compact;
    }
}
