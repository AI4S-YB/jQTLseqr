package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.ImportFilter;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/**
 * IMP-TYPE-001 from the audit: fractional AD/DP cells are legal input -
 * readr guesses DOUBLE and tidyr's separate(convert = TRUE) keeps them as
 * doubles (importFromTable crashed with NPE; importFromGATK silently NA'd
 * the whole AD column; filterSNPs NPE'd on a DOUBLE DP column). Expected
 * CSVs are the actual WSL R 4.1.2 outputs (verify/out/audit-20261116/
 * m3-verify/r_frac_*.csv).
 */
class FractionalColumnsTest {

    @TempDir
    Path tmp;

    private static final String FRAC_TABLE = "CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS1.GQ\tS2.AD\tS2.DP\tS2.GQ\n"
            + "chr1\t100\tA\tG\t1.5,2.5\t4\t50\t3.5,0.5\t4\t50\n"
            + "chr1\t200\tA\tG\t2.5,1.5\t4\t50\t0.5,3.5\t4\t50\n";

    private static final String FRAC_TBL = "CHROM\tPOS\tREF\tALT\tAD_REF.S1\tAD_ALT.S1\tAD_REF.S2\tAD_ALT.S2\n"
            + "chr1\t100\tA\tG\t1.5\t2.5\t3.5\t0.5\n"
            + "chr1\t200\tA\tG\t2.5\t1.5\t0.5\t3.5\n";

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
    void importFromGatkKeepsFractionalAdAsDoubles() throws IOException {
        Path in = tmp.resolve("frac.table");
        Files.write(in, FRAC_TABLE.getBytes(StandardCharsets.ISO_8859_1));
        DataFrame df = ImportFilter.importFromGatk(in, "S1", "S2", null);
        String csv = csvOf(df);
        assertEquals(expected("/frac-r-gatk.csv"), csv,
                () -> "fractional AD must survive as doubles like R");
    }

    @Test
    void importFromTableHandlesFractionalAd() throws IOException {
        Path in = tmp.resolve("frac.tbl");
        Files.write(in, FRAC_TBL.getBytes(StandardCharsets.ISO_8859_1));
        DataFrame df = assertDoesNotThrow(
                () -> ImportFilter.importFromTable(in, "S1", "S2", null, '\t'),
                "importFromTable must not NPE on DOUBLE AD columns");
        assertEquals(expected("/frac-r-import.csv"), csvOf(df));
    }

    @Test
    void filterAcceptsDoubleDpColumns() throws IOException {
        Path in = tmp.resolve("frac.table");
        Files.write(in, FRAC_TABLE.getBytes(StandardCharsets.ISO_8859_1));
        DataFrame df = ImportFilter.importFromGatk(in, "S1", "S2", null);
        ImportFilter.FilterParams p = new ImportFilter.FilterParams();
        p.minTotalDepth = 8.0;
        p.maxTotalDepth = 9.0;
        p.minSampleDepth = 3.0;
        p.verbose = false;
        DataFrame f = assertDoesNotThrow(
                () -> ImportFilter.filterSnps(df, p),
                "filterSNPs must not NPE on DOUBLE DP columns");
        assertEquals(expected("/frac-r-filter.csv"), csvOf(f));
    }

    @Test
    void filterDoubleDpComparesAsDoubles() {
        // audit API-level repro: DP.HIGH = DP.LOW = 10.5 keeps the row
        // under minTotalDepth = 20 (21 >= 20); ints behind the mask crash
        DataFrame df = new DataFrame(1);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, 1);
        chrom.strings[0] = "chr1";
        df.put("CHROM", chrom);
        DataFrame.Column pos = new DataFrame.Column(DataFrame.Type.INT, 1);
        pos.ints[0] = 100;
        df.put("POS", pos);
        putD(df, "DP.HIGH", 10.5);
        putD(df, "DP.LOW", 10.5);
        DataFrame.Column ref = new DataFrame.Column(DataFrame.Type.DOUBLE, 1);
        ref.doubles[0] = 0.5;
        df.put("REF_FRQ", ref);
        DataFrame.Column delta = new DataFrame.Column(DataFrame.Type.DOUBLE, 1);
        delta.doubles[0] = 0.1;
        df.put("deltaSNP", delta);
        ImportFilter.FilterParams p = new ImportFilter.FilterParams();
        p.minTotalDepth = 20.0;
        p.verbose = false;
        DataFrame f = ImportFilter.filterSnps(df, p);
        assertTrue(f.nrow() == 1, "10.5 + 10.5 = 21 >= 20 keeps the row");
    }

    private static void putD(DataFrame df, String name, double v) {
        DataFrame.Column c = new DataFrame.Column(DataFrame.Type.DOUBLE, df.nrow());
        c.doubles[0] = v;
        df.put(name, c);
    }
}
