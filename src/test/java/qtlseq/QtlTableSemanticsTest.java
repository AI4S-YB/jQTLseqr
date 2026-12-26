package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.rmath.Locfit;

/**
 * TAB-QONLY-001 / TAB-GROUP-001 / FIT-ORDER-001 from the audit: a
 * QTLseq-only pipeline (no pvalue/Gprime/qvalue) must produce its table,
 * interleaved chromosome rows must collapse into one region per
 * (CHROM, qtl), and locfit must fit the full data range for unordered POS.
 * Expected outputs are byte-identical to the WSL R 4.1.2 baseline
 * (verify/out/audit-20261116/m3-verify).
 */
class QtlTableSemanticsTest {

    @TempDir
    Path tmp;

    private DataFrame fromTsv(String body) throws IOException {
        Path f = tmp.resolve("in.tsv");
        Files.write(f, body.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        return CsvWriter.readInternalTsv(f);
    }

    private String tableCsv(DataFrame df) throws IOException {
        DataFrame t = qtlseq.analysis.QtlTable.qtlTable(df, "QTLseq", 0.05, 99);
        Path out = tmp.resolve("out.csv");
        CsvWriter.writeCsv(t, out);
        return Files.readString(out).replace("\r\n", "\n");
    }

    @Test
    void qtlseqOnlyTableNeedsNoPvalue() throws IOException {
        String csv = assertDoesNotThrow(() -> tableCsv(fromTsv(
                "CHROM\tPOS\ttricubeDeltaSNP\tCI_99\n"
                        + "c\ti\td\td\n"
                        + "chr1\t100\t0.3\t0.1\n"
                        + "chr1\t200\t0.3\t0.1\n"
                        + "chr2\t300\t0.2\t0.1\n")));
        assertEquals("\"CHROM\",\"qtl\",\"start\",\"end\",\"length\",\"nSNPs\","
                + "\"avgSNPs_Mb\",\"peakDeltaSNP\",\"posPeakDeltaSNP\",\"avgDeltaSNP\"\n"
                + "\"chr1\",1,100,200,100,2,20000,0.3,100,0.3\n"
                + "\"chr2\",1,300,300,0,1,Inf,0.2,300,0.2\n", csv);
    }

    @Test
    void interleavedChromosomesCollapseToOneRegionPerKey() throws IOException {
        String csv = tableCsv(fromTsv(
                "CHROM\tPOS\ttricubeDeltaSNP\tCI_99\n"
                        + "c\ti\td\td\n"
                        + "chr1\t100\t0.3\t0.1\n"
                        + "chr2\t100\t0.3\t0.1\n"
                        + "chr1\t200\t0.3\t0.1\n"
                        + "chr2\t200\t0.3\t0.1\n"));
        List<String> lines = Arrays.asList(csv.split("\n"));
        // exactly two regions - the audit reproduction had four with
        // duplicated keys and length 0
        assertEquals(3, lines.size(), () -> "expected header + 2 regions, got: " + csv);
        assertEquals("\"chr1\",1,100,200,100,2,20000,0.3,100,0.3", lines.get(1));
        assertEquals("\"chr2\",1,100,200,100,2,20000,0.3,100,0.3", lines.get(2));
    }

    @Test
    void locfitFitsFullRangeForUnorderedPos() {
        // R: tricubeStat predicts 2.0804467454856828 at POS=1
        // (audit: pos[0]/pos[n-1] truncated the domain to [10,40])
        double[] pos = {10, 1, 20, 30, 5, 40};
        double[] stat = {1, 2, 0, 5, 3, 4};
        double got = Locfit.predict(Locfit.fit(pos, stat, 20), 1.0);
        double expected = Double.parseDouble("0x1.0a4c1436771f5p1");
        assertEquals(Double.doubleToRawLongBits(expected),
                Double.doubleToRawLongBits(got),
                () -> "expected 2.0804467454856828 got " + got);
    }
}
