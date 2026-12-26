package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/**
 * Audit 6.2 - the internal TSV's string domain: the writer truncated every
 * char to its low byte (U+4E2D -> '-'), emitted embedded TAB/LF raw
 * (the reader then mis-split and crashed), and conflated the empty string
 * and the literal "NA" with NA. The format now escapes \, TAB, LF, CR,
 * the empty string and a literal NA per cell and is written/read as UTF-8
 * - ASCII cells are byte-identical to the previous format (pipeline
 * corpora unaffected), and the CSV writer emits UTF-8 bytes like R's
 * write.csv under C.UTF-8 (baseline r_uni.csv).
 */
class InternalTsvUnicodeTest {

    @TempDir
    Path tmp;

    @Test
    void internalTsvRoundTripsUnicodeAndControlCharacters() throws IOException {
        String[] vals = {"中文Chr1", "tab\there", "line\nbreak", "cr\rhere",
                "back\\slash", "", "NA", "plain"};
        DataFrame df = new DataFrame(vals.length);
        DataFrame.Column c = new DataFrame.Column(DataFrame.Type.STRING, vals.length);
        System.arraycopy(vals, 0, c.strings, 0, vals.length);
        df.put("S", c);
        DataFrame.Column n = new DataFrame.Column(DataFrame.Type.INT, vals.length);
        for (int i = 0; i < n.length(); i++) {
            n.ints[i] = i;
        }
        df.put("N", n);

        Path tsv = tmp.resolve("chain.tsv");
        CsvWriter.writeInternalTsv(df, tsv);
        DataFrame back = CsvWriter.readInternalTsv(tsv);
        assertEquals(vals.length, back.nrow());
        for (int i = 0; i < vals.length; i++) {
            final int k = i;
            assertFalse(back.col("S").na[k],
                    () -> "row " + k + " must not be NA");
            assertEquals(vals[k], back.col("S").strings[k],
                    () -> "row " + k + " value must survive the round trip");
            assertEquals(k, back.col("N").ints[k]);
        }
    }

    @Test
    void internalTsvNaCellSurvivesRoundTrip() throws IOException {
        DataFrame df = new DataFrame(1);
        DataFrame.Column c = new DataFrame.Column(DataFrame.Type.STRING, 1);
        c.na[0] = true;
        df.put("S", c);
        DataFrame.Column n = new DataFrame.Column(DataFrame.Type.INT, 1);
        n.ints[0] = 7;
        df.put("N", n);
        Path tsv = tmp.resolve("na.tsv");
        CsvWriter.writeInternalTsv(df, tsv);
        DataFrame back = CsvWriter.readInternalTsv(tsv);
        assertEquals(true, back.col("S").na[0], "a true NA cell stays NA");
        assertEquals(7, back.col("N").ints[0]);
    }

    @Test
    void versionedAsciiDataKeepsLegacyCellEncoding() throws IOException {
        // V2 adds dimensions and metadata, not new encodings for ordinary cells.
        DataFrame df = new DataFrame(2);
        DataFrame.Column c = new DataFrame.Column(DataFrame.Type.STRING, 2);
        c.strings[0] = "Chr1";
        c.strings[1] = "scaffold_7";
        df.put("CHROM", c);
        DataFrame.Column p = new DataFrame.Column(DataFrame.Type.INT, 2);
        p.ints[0] = 100;
        p.ints[1] = 200;
        df.put("POS", p);
        DataFrame.Column d = new DataFrame.Column(DataFrame.Type.DOUBLE, 2);
        d.doubles[0] = 0.5;
        d.doubles[1] = 1.5;
        df.put("X", d);
        Path tsv = tmp.resolve("ascii.tsv");
        CsvWriter.writeInternalTsv(df, tsv);
        byte[] got = Files.readAllBytes(tsv);
        byte[] want = ("#qtlseq-internal\t2\t2\t3\nCHROM\tPOS\tX\n"
                + "c\ti\td\n~\t~\t~\n"
                + "Chr1\t100\t0.5\n"
                + "scaffold_7\t200\t1.5\n")
                        .getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(want, got, "V2 header plus unchanged ASCII cell encoding");
    }

    @Test
    void csvWriterEmitsUtf8BytesLikeRWsWriteCsv() throws IOException {
        DataFrame df = new DataFrame(5);
        DataFrame.Column c = new DataFrame.Column(DataFrame.Type.STRING, 5);
        c.strings[0] = "中文Chr1";
        c.strings[1] = "tab\there";
        c.strings[2] = "line\nbreak";
        c.strings[3] = "";
        c.strings[4] = "NA";
        df.put("CHROM", c);
        DataFrame.Column pos = new DataFrame.Column(DataFrame.Type.INT, 5);
        for (int i = 0; i < 5; i++) {
            pos.ints[i] = i + 1;
        }
        df.put("POS", pos);
        Path out = tmp.resolve("uni.csv");
        CsvWriter.writeCsv(df, out);
        String got = new String(Files.readAllBytes(out), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertEquals(expected("/uni-r.csv"), got,
                () -> "must match R write.csv under the C.UTF-8 locale"
                        + " (UTF-8 bytes, embedded TAB/LF kept inside quotes)");
    }

    private String expected(String resource) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
    }
}
