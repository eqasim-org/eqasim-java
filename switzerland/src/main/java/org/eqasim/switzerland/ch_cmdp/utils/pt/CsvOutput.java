package org.eqasim.switzerland.ch_cmdp.utils.pt;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

/** The CSV files of the PT analyses: UTF-8, gzipped if the path ends with .gz, with large buffers. */
final class CsvOutput {
    private static final int BUFFER = 1 << 16;

    private CsvOutput() {
    }

    static Writer open(String path) throws IOException {
        OutputStream stream = new BufferedOutputStream(new FileOutputStream(path), BUFFER);
        if (path.endsWith(".gz")) {
            stream = new GZIPOutputStream(stream, BUFFER);
        }
        return new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8), BUFFER);
    }

    /** HH:mm, as String.format("%02d:%02d") (the hours go past 24). */
    static StringBuilder appendTime(StringBuilder row, int seconds) {
        int hours = seconds / 3600;
        int minutes = (seconds % 3600) / 60;
        if (hours < 10) {
            row.append('0');
        }
        row.append(hours).append(':');
        if (minutes < 10) {
            row.append('0');
        }
        return row.append(minutes);
    }
}
