package qtlseq.io;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** IO-BATCH-001: complete bytes, not just a final row, across each flush boundary. */
class CsvWriterBatchTest {
    private static final int BATCH = 1 << 20;
    @TempDir
    Path tmp;

    @Test
    void quotedHeadersAndValuesMatchIndependentRFullCsv() throws Exception {
        DataFrame df = new DataFrame(3);
        DataFrame.Column s = new DataFrame.Column(DataFrame.Type.STRING, 3);
        s.strings = new String[] {"x\"y", "", null};
        s.na[2] = true;
        df.put("a\"b", s);
        DataFrame.Column i = new DataFrame.Column(DataFrame.Type.INT, 3);
        i.ints = new int[] {1, 0, -7};
        i.na[1] = true;
        df.put("comma,tab\tline\n\r", i);
        s = new DataFrame.Column(DataFrame.Type.STRING, 3);
        s.strings = new String[] {"NA", "line\nend", "中😀"};
        df.put("标题😀", s);
        Path out = tmp.resolve("headers.csv");
        CsvWriter.writeCsv(df, out);
        try (java.io.InputStream in = getClass().getResourceAsStream("/csv-writer/quoted-headers.csv")) {
            assertArrayEquals(in.readAllBytes(), Files.readAllBytes(out));
        }
    }

    @Test
    void csvDataBatchesBelowAtAndAboveThresholdKeepEveryByte() throws Exception {
        for (int delta : new int[] {-1, 0, 1}) {
            String text = "x".repeat(BATCH + delta - 3);
            DataFrame df = strings(text, "tail");
            Path out = tmp.resolve("csv-" + delta);
            CsvWriter.writeCsv(df, out);
            assertArrayEquals(("\"s\"\n\"" + text + "\"\n\"tail\"\n").getBytes(StandardCharsets.UTF_8),
                    Files.readAllBytes(out), "data batch length " + (BATCH + delta));
        }
    }

    @Test
    void internalDataBatchesBelowAtAndAboveThresholdKeepEveryByte() throws Exception {
        for (int delta : new int[] {-1, 0, 1}) {
            String text = "x".repeat(BATCH + delta - 1);
            DataFrame df = strings(text, "tail");
            Path out = tmp.resolve("tsv-" + delta);
            CsvWriter.writeInternalTsv(df, out);
            String expected = "#qtlseq-internal\t2\t2\t1\ns\nc\n~\n" + text + "\ntail\n";
            assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(out));
            assertArrayEquals(new String[] {text, "tail"}, CsvWriter.readInternalTsv(out).col("s").strings);
        }
    }

    @Test
    void oversizedUnicodeRowAndEscapedFollowingRowsSurviveBothWriters() throws Exception {
        String huge = "中😀".repeat(BATCH / 3 + 1) + "\"\t\n\r\\";
        DataFrame df = strings(huge, "", "NA");
        Path csv = tmp.resolve("oversized.csv"), tsv = tmp.resolve("oversized.tsv");
        CsvWriter.writeCsv(df, csv);
        String expected = "\"s\"\n" + quoted(huge) + "\n\"\"\n\"NA\"\n";
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(csv));
        CsvWriter.writeInternalTsv(df, tsv);
        String encoded = huge.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
        expected = "#qtlseq-internal\t2\t3\t1\ns\nc\n~\n" + encoded + "\n\\E\n\\N\n";
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(tsv));
        assertArrayEquals(df.col("s").strings, CsvWriter.readInternalTsv(tsv).col("s").strings);
    }

    @Test
    void manySmallRowsCrossMultipleBatchesWithoutLosingOrRepeatingRecords() throws Exception {
        int rows = BATCH / 5 + 1;
        DataFrame df = new DataFrame(rows);
        DataFrame.Column col = new DataFrame.Column(DataFrame.Type.STRING, rows);
        java.util.Arrays.fill(col.strings, "row");
        df.put("s", col);
        Path csv = tmp.resolve("many.csv"), tsv = tmp.resolve("many.tsv");
        CsvWriter.writeCsv(df, csv);
        assertArrayEquals(("\"s\"\n" + "\"row\"\n".repeat(rows)).getBytes(StandardCharsets.UTF_8), Files.readAllBytes(csv));
        CsvWriter.writeInternalTsv(df, tsv);
        String expected = "#qtlseq-internal\t2\t" + rows + "\t1\ns\nc\n~\n" + "row\n".repeat(rows);
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(tsv));
        assertEquals(rows, CsvWriter.readInternalTsv(tsv).nrow());
    }

    @Test
    void wideTableAndZeroRowsRetainAllHeadersAndFields() throws Exception {
        for (int rows : new int[] {0, 2}) {
            int columns = 4096;
            DataFrame df = new DataFrame(rows);
            StringBuilder csv = new StringBuilder(), tsv = new StringBuilder();
            tsv.append("#qtlseq-internal\t2\t").append(rows).append('\t').append(columns).append('\n');
            for (int c = 0; c < columns; c++) {
                if (c > 0) { csv.append(','); tsv.append('\t'); }
                String name = "c" + c;
                csv.append(quoted(name));
                tsv.append(name);
                DataFrame.Column col = new DataFrame.Column(DataFrame.Type.INT, rows);
                for (int r = 0; r < rows; r++) { col.ints[r] = c + r; }
                df.put(name, col);
            }
            csv.append('\n'); tsv.append('\n');
            tsv.append("i\t".repeat(columns - 1)).append("i\n");
            tsv.append("~\t".repeat(columns - 1)).append("~\n");
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < columns; c++) {
                    if (c > 0) { csv.append(','); tsv.append('\t'); }
                    csv.append(c + r); tsv.append(c + r);
                }
                csv.append('\n'); tsv.append('\n');
            }
            Path out = tmp.resolve("wide-" + rows);
            CsvWriter.writeCsv(df, out);
            assertArrayEquals(csv.toString().getBytes(StandardCharsets.UTF_8), Files.readAllBytes(out));
            CsvWriter.writeInternalTsv(df, out);
            assertArrayEquals(tsv.toString().getBytes(StandardCharsets.UTF_8), Files.readAllBytes(out));
            DataFrame back = CsvWriter.readInternalTsv(out);
            assertEquals(columns, back.ncol());
            assertEquals(rows, back.nrow());
            assertEquals(df.names(), back.names());
        }
    }

    @Test
    void fastAsciiIntAndDoubleParsersMatchJdkBitForBit() throws Exception {
        String[] ints = {"0", "-0", "+0", "1", "-1", "+42", "2147483647", "-2147483648", "000123", "-00045"};
        for (String s : ints) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            assertEquals(Integer.parseInt(s), CsvWriter.parseAsciiInt(b, 0, b.length), s);
        }
        String[] badInts = {"", "-", "+", "2147483648", "-2147483649", "12a", " 1", "1 ", "999999999999"};
        for (String s : badInts) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class,
                    () -> CsvWriter.parseAsciiInt(b, 0, b.length), s);
        }

        double[] tricky = {
            0.0, -0.0, 1.0, -1.0, 0.5, -0.5, 0.1, 0.2, 0.3, 1.0 / 3.0, 1.0 / 7.0,
            Math.PI, -Math.E, Double.MIN_VALUE, -Double.MIN_VALUE, Double.MIN_NORMAL,
            Double.MAX_VALUE, -Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
            Double.NaN, 1e-22, 1e-23, 1e22, 1e23, 9007199254740991.0, 9007199254740992.0,
            Math.nextDown(1.0), Math.nextUp(1.0), 1e-308, 1e-320, 1e308
        };
        for (double v : tricky) {
            String s = Double.toString(v);
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            assertEquals(Double.doubleToRawLongBits(Double.parseDouble(s)),
                    Double.doubleToRawLongBits(CsvWriter.parseAsciiDouble(b, 0, b.length)), s);
        }
        String[] edgeStrings = {
            "0", "-0", "0.0", "-0.0", "-0.000000000000000000000000000000", "0.000000000000000000001e20",
            ".5", "-.5", "5.", "-5.", "+1.25", " 1.5 ", "1e-5", "1E+5", "9007199254740991",
            "9007199254740992", "9007199254740993", "0.5217391304347826", "-0.01272276695755814",
            "1.2345678901234567e-10", "0." + "0".repeat(120) + "1"
        };
        for (String s : edgeStrings) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            assertEquals(Double.doubleToRawLongBits(Double.parseDouble(s)),
                    Double.doubleToRawLongBits(CsvWriter.parseAsciiDouble(b, 0, b.length)), s);
        }
        java.util.Random rng = new java.util.Random(20261202L);
        for (int i = 0; i < 50_000; i++) {
            double v = Double.longBitsToDouble(rng.nextLong());
            if (Double.isNaN(v)) {
                continue;
            }
            String s = Double.toString(v);
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            assertEquals(Double.doubleToRawLongBits(Double.parseDouble(s)),
                    Double.doubleToRawLongBits(CsvWriter.parseAsciiDouble(b, 0, b.length)), s);
        }
        for (String bad : new String[] {"", "-", "1e", "1e-", "1e+", "abc", "1.2.3"}) {
            byte[] b = bad.getBytes(StandardCharsets.ISO_8859_1);
            org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class,
                    () -> CsvWriter.parseAsciiDouble(b, 0, b.length), bad);
        }
    }

    private static DataFrame strings(String... values) {
        DataFrame df = new DataFrame(values.length);
        DataFrame.Column col = new DataFrame.Column(DataFrame.Type.STRING, values.length);
        col.strings = values;
        df.put("s", col);
        return df;
    }

    private static String quoted(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
