package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;

import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** Inputs and expected bytes generated independently by gen_semantic_repros.R. */
final class SemanticOracleSupport {
    static byte[] resource(String name) throws IOException {
        try (InputStream in = SemanticOracleSupport.class.getResourceAsStream("/semantics/" + name)) {
            assertNotNull(in, "missing independent oracle fixture " + name);
            return in.readAllBytes();
        }
    }

    static Path extract(Path directory, String name) throws IOException {
        Path file = directory.resolve(name);
        Files.write(file, resource(name));
        return file;
    }

    static void csvEquals(DataFrame actual, String expected, Path directory) throws IOException {
        Path file = directory.resolve("actual-" + expected);
        CsvWriter.writeCsv(actual, file);
        assertArrayEquals(resource(expected), Files.readAllBytes(file),
                "complete CSV differs from the independent R oracle " + expected);
    }

    /** Reads the oracle generator's typed fixture, not the production exchange format. */
    static DataFrame typed(String name) throws IOException {
        byte[] bytes = resource(name);
        if (name.endsWith(".gz")) {
            try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(bytes))) {
                bytes = in.readAllBytes();
            }
        }
        List<String> lines = new java.util.ArrayList<>(Arrays.asList(
                new String(bytes, StandardCharsets.UTF_8).split("\r?\n", -1)));
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        String[] names = lines.get(0).split("\t", -1);
        String[] types = lines.get(1).split("\t", -1);
        DataFrame df = new DataFrame(lines.size() - 2);
        for (int c = 0; c < names.length; c++) {
            DataFrame.Type type = "i".equals(types[c]) ? DataFrame.Type.INT
                    : "d".equals(types[c]) ? DataFrame.Type.DOUBLE : DataFrame.Type.STRING;
            DataFrame.Column col = new DataFrame.Column(type, df.nrow());
            for (int r = 0; r < df.nrow(); r++) {
                String value = lines.get(r + 2).split("\t", -1)[c];
                if ("NA".equals(value)) {
                    col.na[r] = true;
                } else if (type == DataFrame.Type.INT) {
                    col.ints[r] = Integer.parseInt(value);
                } else if (type == DataFrame.Type.DOUBLE) {
                    col.doubles[r] = Double.parseDouble(value);
                } else {
                    col.strings[r] = value;
                }
            }
            df.put(names[c], col);
        }
        String levelsName = (name.endsWith(".gz") ? name.substring(0, name.length() - 3) : name) + ".levels";
        try (InputStream in = SemanticOracleSupport.class.getResourceAsStream("/semantics/" + levelsName)) {
            if (in != null) {
                String[] levels = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip().split("\r?\n");
                df.col(levels[0]).levels = Arrays.copyOfRange(levels, 1, levels.length);
            }
        }
        return df;
    }

    private SemanticOracleSupport() {
    }
}
