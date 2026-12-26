package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.ImportFilter;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/**
 * Audit 5.3 integer-overflow / INT_MIN NA propagation, pinned to the WSL
 * R 4.1.2 baseline: (DP.HIGH + DP.LOW) is INTEGER arithmetic in R - a
 * 1.5e9 + 1.5e9 total overflows to NA (warning), making REF_FRQ NA and
 * dropping the row from >= / <= depth filters; and readr's col_integer
 * (which importFromGATK pins POS to) parses -2147483648 as NA - the
 * integer-NA sentinel - even though the value parses as a Java int.
 */
class IntegerOverflowTest {

    @TempDir
    Path tmp;

    private static final String OVF_TABLE = "CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS1.GQ\tS2.AD\tS2.DP\tS2.GQ\n"
            + "chr1\t100\tA\tG\t750000000,750000000\t1500000000\t50\t750000000,750000000\t1500000000\t50\n"
            + "chr1\t200\tA\tG\t5,5\t10\t50\t5,5\t10\t50\n";

    private static final String INTMIN_TABLE = "CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS1.GQ\tS2.AD\tS2.DP\tS2.GQ\n"
            + "chr1\t-2147483648\tA\tG\t5,5\t10\t50\t5,5\t10\t50\n";

    private String csvOf(DataFrame df) throws IOException {
        Path out = tmp.resolve("out.csv");
        CsvWriter.writeCsv(df, out);
        return Files.readString(out).replace("\r\n", "\n");
    }

    private String expected(String resource) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
    }

    @Test
    void integerSumOverflowMakesRefFrqNa() throws IOException {
        Path in = tmp.resolve("ovf.table");
        Files.write(in, OVF_TABLE.getBytes(StandardCharsets.ISO_8859_1));
        DataFrame df = ImportFilter.importFromGatk(in, "S1", "S2", null);
        assertEquals(expected("/ovf-r-import.csv"), csvOf(df),
                () -> "DP sums of 3e9 overflow R integers: REF_FRQ must be NA,"
                        + " single-pool values stay");
    }

    @Test
    void overflowedTotalDropsFromDepthFilters() throws IOException {
        Path in = tmp.resolve("ovf.table");
        Files.write(in, OVF_TABLE.getBytes(StandardCharsets.ISO_8859_1));
        DataFrame df = ImportFilter.importFromGatk(in, "S1", "S2", null);
        // r_ovf_filter.csv is the minTotalDepth=100 run: BOTH rows drop
        // (the 3e9 overflow row via NA, the normal row via 20 < 100)
        ImportFilter.FilterParams p = new ImportFilter.FilterParams();
        p.minTotalDepth = 100.0;
        p.verbose = false;
        DataFrame f = ImportFilter.filterSnps(df, p);
        assertEquals(expected("/ovf-r-filter.csv"), csvOf(f));
        // maxTotalDepth=100 keeps ONLY the normal row (20 <= 100); the
        // overflowed-NA total drops - the old double arithmetic kept BOTH
        ImportFilter.FilterParams p1 = new ImportFilter.FilterParams();
        p1.maxTotalDepth = 100.0;
        p1.verbose = false;
        DataFrame f1 = ImportFilter.filterSnps(df, p1);
        assertEquals(1, f1.nrow());
        assertEquals(200, f1.col("POS").ints[0]);
        // and minTotalDepth=15 also drops only the NA row (20 >= 15 keeps)
        ImportFilter.FilterParams p2 = new ImportFilter.FilterParams();
        p2.minTotalDepth = 15.0;
        p2.verbose = false;
        DataFrame f2 = ImportFilter.filterSnps(df, p2);
        assertEquals(1, f2.nrow());
        assertEquals(200, f2.col("POS").ints[0]);
    }

    @Test
    void intMinPosIsReadrIntegerNa() throws IOException {
        Path in = tmp.resolve("intmin.table");
        Files.write(in, INTMIN_TABLE.getBytes(StandardCharsets.ISO_8859_1));
        DataFrame df = ImportFilter.importFromGatk(in, "S1", "S2", null);
        assertTrue(df.col("POS").na[0],
                () -> "readr col_integer parses -2147483648 as NA");
        assertEquals(expected("/intmin-r-import.csv"), csvOf(df));
    }
}
