package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.ImportFilter;
import qtlseq.analysis.QtlTable;
import qtlseq.analysis.TakagiSim;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** A real import/filter/simulation/summary chain, never pre-smoothed rows. */
class QtlseqOnlyPipelineTest {
    @TempDir Path tmp;
    private static final String[] GPRIME = { "G", "Gprime", "pvalue", "negLog10Pval", "qvalue", "logGprime" };

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = QtlseqOnlyPipelineTest.class.getResourceAsStream("/qtlseq-only/" + name)) {
            assertNotNull(in, "missing independently generated R pipeline fixture " + name);
            return in.readAllBytes();
        }
    }

    private Path input() throws Exception {
        Path file = tmp.resolve("input.table");
        Files.write(file, resource("input.table"));
        assertTrue(new String(resource("r_provenance.tsv"), StandardCharsets.UTF_8)
                .contains("importFromGATK -> filterSNPs -> runQTLseqAnalysis -> getQTLTable(method=QTLseq)"));
        return file;
    }

    private static void noGprime(DataFrame df) {
        for (String name : GPRIME) { assertFalse(df.has(name), "direct QTLseq must not require or manufacture " + name); }
    }

    private static void unanalysed(DataFrame df) {
        noGprime(df);
        for (String name : new String[] { "nSNPs", "tricubeDeltaSNP", "minDP", "tricubeDP", "CI_95", "CI_99" }) {
            assertFalse(df.has(name), "the actual imported/filtered input is not already analysed: " + name);
        }
    }

    private void expected(Path actual, String stage) throws Exception {
        String name = "table".equals(stage) ? "qtltable_qtlseq" : stage;
        byte[] r = resource("r_" + name + ".csv"), j = Files.readAllBytes(actual);
        if ("qtlseq".equals(stage) && !Arrays.equals(r, j)) {
            // The only permitted exception is the existing narrow, tested
            // upstream countSNPs UB classifier. Every other byte must match.
            Path reference = tmp.resolve("expected-qtlseq.csv");
            Files.write(reference, r);
            CheckUbDiff.requireSignature(reference, actual);
        } else {
            assertArrayEquals(r, j, "complete " + stage + " CSV differs from real R pipeline");
        }
    }

    private void expected(DataFrame actual, String stage) throws Exception {
        Path csv = tmp.resolve("api-" + stage + ".csv");
        CsvWriter.writeCsv(actual, csv);
        expected(csv, stage);
    }

    private void cli(String... arguments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        int exit = Qtlseq.run(arguments, new PrintStream(out, true), new PrintStream(err, true));
        assertEquals(0, exit, () -> String.join(" ", arguments) + "\n" + err.toString());
    }

    @Test
    void actualCliRunsImportFilterDirectQtlseqAndNonemptyTableWithoutGprime() throws Exception {
        Path raw = input();
        Path imported = tmp.resolve("import.tsv"), filtered = tmp.resolve("filter.tsv"), analysed = tmp.resolve("qtlseq.tsv");
        Path importCsv = tmp.resolve("import.csv"), filterCsv = tmp.resolve("filter.csv");
        Path qtlseqCsv = tmp.resolve("qtlseq.csv"), tableCsv = tmp.resolve("table.csv");
        cli("import", "--gatk", raw.toString(), "--high", "S1", "--low", "S2",
                "--out", importCsv.toString(), "--internal", imported.toString());
        unanalysed(CsvWriter.readInternalTsv(imported));
        expected(importCsv, "import");
        cli("filter", "--in", imported.toString(), "--ref-allele-freq", ".2", "--min-total-depth", "20",
                "--max-total-depth", "100", "--min-sample-depth", "10", "--min-gq", "30",
                "--out", filterCsv.toString(), "--internal", filtered.toString());
        DataFrame clean = CsvWriter.readInternalTsv(filtered);
        unanalysed(clean);
        assertEquals(54, clean.nrow(), "four genuine input rejects, not fabricated smoothed rows");
        expected(filterCsv, "filter");
        cli("qtlseq", "--in", filtered.toString(), "--window-size", "1000000", "--bulk-size", "30", "--pop-struc", "F2",
                "--seed", "7", "--replications", "1000", "--filter", ".3", "--intervals", "95,99",
                "--out", qtlseqCsv.toString(), "--internal", analysed.toString());
        DataFrame result = CsvWriter.readInternalTsv(analysed);
        noGprime(result);
        assertEquals(54, result.nrow());
        for (String ci : new String[] { "CI_95", "CI_99" }) {
            for (int i = 0; i < result.nrow(); i++) {
                assertFalse(result.col(ci).na[i]);
                assertTrue(Double.isFinite(result.col(ci).doubles[i]));
            }
        }
        expected(qtlseqCsv, "qtlseq");
        cli("table", "--in", analysed.toString(), "--method", "QTLseq", "--interval", "99", "--out", tableCsv.toString());
        expected(tableCsv, "table");
        assertEquals(3, CheckUbDiff.records(Files.readString(tableCsv)).size(), "two nonempty signed QTL summaries");
    }

    @Test
    void publicPipelineImportsRawDataAndSummarisesWithoutPvaluesOrGprime() throws Exception {
        DataFrame imported = ImportFilter.importFromGatk(input(), "S1", "S2", null);
        unanalysed(imported);
        assertEquals(58, imported.nrow());
        expected(imported, "import");
        ImportFilter.FilterParams p = new ImportFilter.FilterParams();
        p.refAlleleFreq = .2; p.minTotalDepth = 20.0; p.maxTotalDepth = 100.0;
        p.minSampleDepth = 10.0; p.minGQ = 30.0; p.verbose = false;
        DataFrame filtered = ImportFilter.filterSnps(imported, p);
        unanalysed(filtered);
        assertEquals(54, filtered.nrow());
        expected(filtered, "filter");
        DataFrame result = new TakagiSim(7).runQtlseqAnalysis(filtered, 1000000, "F2", new int[] { 30 },
                null, 1000, .3, new double[] { 95, 99 });
        noGprime(result);
        expected(result, "qtlseq");
        DataFrame table = QtlTable.qtlTable(result, "QTLseq", .05, 99);
        noGprime(table);
        assertEquals(2, table.nrow(), "direct simulation must discover meaningful positive and negative regions");
        assertTrue(table.col("avgDeltaSNP").doubles[0] > 0);
        assertTrue(table.col("avgDeltaSNP").doubles[1] < 0);
        assertArrayEquals(imported.col("CHROM").levels, table.col("CHROM").levels,
                "real imported factor order survives the no-Gprime chain");
        expected(table, "table");
        assertThrows(IllegalArgumentException.class, () -> QtlTable.qtlTable(result, "Gprime", .05, 99),
                "the tested result genuinely has no Gprime/qvalue prerequisites");
    }
}
