package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import qtlseq.analysis.GFunctions;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.rmath.Locfit;

class AnalysisPipelineTest {
    @TempDir Path tmp;

    @Test
    void maximumCanBeFirstEvenAfterOmittingMissingStatistics() {
        // R 4.1.2 / QTLseqr 0.7.5.2: sprintf('%a', tricubeStat(x, c(4,1,2,0,5,3), 20))
        double[] y = {4, 1, 2, 0, 5, 3};
        double[] x = {40, 10, 1, 20, 30, 5};
        double[] expected = {0x1.19acc337fd9adp+2, 0x1.95e08a45416bap+0, 0x1.0a4c1436771f5p+1,
                0x1.d929467134a68p+0, 0x1.a4180b0d83ffep+1, 0x1.dc468ccd13362p+0};
        assertArrayEquals(expected, GFunctions.tricubeStat(x, y, 20));
        assertEquals(expected[0], GFunctions.tricubeStat(new double[] {70, 40, 10, 1, 20, 30, 5},
                new double[] {Double.NaN, 4, 1, 2, 0, 5, 3}, 20)[1]);
        assertArrayEquals(new double[] {0x1.65f36cb00e5f3p+1, 0x1.1266930a4ee33p+1, 0x1.732c655ae35c2p+0,
                0x1.3cef50814771cp+1, 0x1.5a4dd68b07abbp+1, 0x1.71cca82c6e407p+1},
                GFunctions.tricubeStat(new double[] {40, 30, 20, 10, 5, 1}, y, 20));
        assertArrayEquals(new double[] {0x1p+2, 0x1.13f9f89d85a1ep+1, 0x1.0ab1a52fcb189p+1,
                0x1.182039f17b357p+1, 0x1.182039f17b357p+1, 0x1.0ed1ca441e004p+1},
                GFunctions.tricubeStat(new double[] {40, 10, 1, 20, 20, 5}, y, 20));
        assertArrayEquals(new double[] {40, 10, 1, 20, 30, 5}, x);
    }

    @Test
    void unorderedCountsAreReturnedInOriginalOrderAndBadWindowsFailEarly() {
        double[] pos = {30, 10, 10, 20, 5};
        assertArrayEquals(new double[] {1, 4, 4, 2, 3},
                GFunctions.countSNPsWithPolicy(pos, 20, GFunctions.CountPolicy.BOUNDED));
        assertArrayEquals(new double[] {30, 10, 10, 20, 5}, pos);
        assertThrows(IllegalArgumentException.class, () -> GFunctions.countSNPs(pos, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Locfit.fit(new double[] {1, 1e8}, new double[] {1, 2}, 1));
    }

    @Test
    void badParametersFailBeforeReadingData() {
        for (String[] args : new String[][] {
                {"qtlseq", "--bulk-size", "10", "--pop-struc", "f2"},
                {"qtlseq", "--bulk-size", "10", "--filter", "NaN"},
                {"gprime", "--outlier-filter", "deltasnp"}, {"filter", "--min-gq", "Infinity"},
                {"count", "--count-policy", "typo"}, {"table", "--interval", "-1"}}) {
            String[] cmd = java.util.Arrays.copyOf(args, args.length + 2);
            cmd[args.length] = "--in";
            cmd[args.length + 1] = "must-not-be-opened";
            String error = run(1, cmd);
            assertTrue(error.contains(args[args.length - 2]), error);
            assertFalse(error.contains("must-not-be-opened"));
        }
    }

    @Test
    void strictModeCannotPresentAllMissingThresholdsAsANegativeResult() throws Exception {
        DataFrame input = SemanticOracleSupport.typed("sim-join.tsv");
        CsvWriter.writeInternalTsv(input, file("in.tsv"));
        String[] command = {"qtlseq", "--in", file("in.tsv").toString(), "--bulk-size", "3", "--seed", "7",
                "--replications", "20", "--depth", "40,41", "--internal", file("q.tsv").toString()};
        String[] strict = java.util.Arrays.copyOf(command, command.length + 1);
        strict[command.length] = "--strict";
        assertTrue(run(1, strict).contains("no testable sites"));
        assertFalse(Files.exists(file("q.tsv")));
        run(0, command);
        assertTrue(run(1, "table", "--method", "QTLseq", "--in", file("q.tsv").toString(), "--strict",
                "--out", file("out.csv").toString()).contains("no testable sites"));
        assertFalse(Files.exists(file("out.csv")));
    }

    @Test
    void strictCliDistinguishesMissingStatisticsFromValidNegativeResults() throws Exception {
        Path in = file("sim.tsv"), out = file("out.csv");
        DataFrame df = SemanticOracleSupport.typed("sim-join.tsv");
        CsvWriter.writeInternalTsv(df, in);
        run(0, "qtlseq", "--in", in.toString(), "--bulk-size", "3", "--seed", "7", "--depth", "10,11",
                "--replications", "100", "--strict", "--intervals", "1.1", "--count-policy", "bounded",
                "--internal", file("computed.tsv").toString());
        assertTrue(CsvWriter.readInternalTsv(file("computed.tsv")).has("CI_1.1"));
        DataFrame tiny = new DataFrame(1);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, 1);
        chrom.strings[0] = "Chr1";
        tiny.put("CHROM", chrom);
        tiny.putInt("POS", new int[]{100});
        tiny.putDouble("tricubeDeltaSNP", new double[]{.1});
        tiny.putDouble("CI_99", new double[]{-.5});
        CsvWriter.writeInternalTsv(tiny, in);
        run(0, "table", "--in", in.toString(), "--method", "QTLseq", "--strict", "--out", out.toString());
        assertEquals(1, Files.readAllLines(out).size());
        run(0, "count", "--in", in.toString(), "--count-policy", "bounded", "--out", file("count.csv").toString());
        assertEquals("1", Files.readAllLines(file("count.csv")).get(1));
    }

    @Test
    void strictGprimeRejectsAllMissingQValuesBeforeReplacingOutput() throws Exception {
        Path raw = file("zero.table"), in = file("zero.tsv"), out = file("prior.csv");
        StringBuilder rows = new StringBuilder("CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS2.AD\tS2.DP\n");
        for (int i = 1; i <= 100; i++) rows.append("Chr1\t").append(i * 10000).append("\tA\tG\t10,10\t20\t10,10\t20\n");
        Files.writeString(raw, rows);
        Files.writeString(out, "prior result");
        run(0, "import", "--gatk", raw.toString(), "--high", "S1", "--low", "S2", "--internal", in.toString());
        for (String method : List.of("Hampel", "deltaSNP")) {
            assertTrue(run(1, "gprime", "--in", in.toString(), "--strict", "--outlier-filter", method,
                    "--out", out.toString()).contains("no testable sites"));
            assertEquals("prior result", Files.readString(out));
        }
    }

    private Path file(String name) { return tmp.resolve(name); }

    private String run(int exit, String... args) {
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int actual = Qtlseq.run(args, System.out, new PrintStream(errors, true));
        String diagnostic = errors.toString(StandardCharsets.ISO_8859_1);
        assertEquals(exit, actual, () -> String.join(" ", args) + ": " + diagnostic);
        return diagnostic;
    }

    @Test
    void equivalentInputsReachTheSameNonemptyQtlTable() throws Exception {
        // Represent the same independently verified positive + negative QTL fixture in all three formats.
        try (var in = getClass().getResourceAsStream("/qtlseq-only/input.table")) {
            Files.copy(in, file("raw"));
        }
        List<String> lines = Files.readAllLines(file("raw"));
        StringBuilder tab = new StringBuilder("CHROM,POS,REF,ALT,AD_REF.S1,AD_ALT.S1,GQ.S1,AD_REF.S2,AD_ALT.S2,GQ.S2\n");
        StringBuilder vcf = new StringBuilder("##fileformat=VCFv4.2\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\tFORMAT\tS1\tS2\n");
        for (String line : lines.subList(1, lines.size())) {
            String[] a = line.split("\t");
            tab.append(String.join(",", a[0], a[1], a[2], a[3], a[4], a[6], a[7], a[9])).append('\n');
            vcf.append(String.join("\t", a[0], a[1], ".", a[2], a[3], "100", "PASS", ".", "GT:AD:DP:GQ",
                    "0/1:" + a[4] + ":" + a[5] + ":" + a[6], "0/1:" + a[7] + ":" + a[8] + ":" + a[9])).append('\n');
        }
        Files.writeString(file("table"), tab);
        Files.writeString(file("input.vcf"), vcf);
        // An unrelated S-1 must not be selected for S.1 regardless of column order.
        for (boolean first : List.of(false, true)) {
            StringBuilder text = new StringBuilder();
            for (String line : lines) {
                String[] a = line.split("\t");
                String high = String.join("\t", a[4], a[5], a[6]).replace("S1.", "S.1.");
                String low = String.join("\t", a[7], a[8], a[9]);
                String extra = low.replace("S2.", "S-1.");
                text.append(String.join("\t", a[0], a[1], a[2], a[3], first ? extra : high, low,
                        first ? high : extra)).append('\n');
            }
            Files.writeString(file("extra-" + first), text);
        }
        String[] inputs = {"raw", "table", "input.vcf", "extra-true", "extra-false"};
        String[] commands = {"import", "import-table", "importvcf", "import", "import"};
        for (int i = 0; i < inputs.length; i++) {
            String prefix = inputs[i];
            String imported = file(prefix + "-raw.tsv").toString(), filtered = file(prefix + "-f.tsv").toString();
            run(0, commands[i], "--file", file(prefix).toString(), "--high", i >= 3 ? "S.1" : "S1", "--low", "S2", "--internal", imported);
            run(0, "filter", "--in", imported, "--ref-allele-freq", ".2", "--min-total-depth", "20",
                    "--max-total-depth", "100", "--min-sample-depth", "10", "--min-gq", "30", "--internal", filtered);
            assertEquals(54, CsvWriter.readInternalTsv(Path.of(filtered)).nrow());
            run(0, "count", "--in", filtered, "--out", file(prefix + "-count.csv").toString());
            String gp = file(prefix + "-g.tsv").toString(), qt = file(prefix + "-q.tsv").toString();
            run(0, "gprime", "--in", filtered, "--internal", gp);
            run(0, "table", "--in", gp, "--method", "Gprime", "--out", file(prefix + "-g.csv").toString());
            run(0, "qtlseq", "--strict", "--in", filtered, "--seed", "7", "--bulk-size", "30", "--replications", "1000", "--internal", qt);
            run(0, "table", "--strict", "--in", qt, "--method", "QTLseq", "--out", file(prefix + "-q.csv").toString());
            try (var ref = getClass().getResourceAsStream("/qtlseq-only/r_qtltable_qtlseq.csv")) {
                assertArrayEquals(ref.readAllBytes(), Files.readAllBytes(file(prefix + "-q.csv")), commands[i]);
            }
            assertArrayEquals(Files.readAllBytes(file("raw-g.csv")), Files.readAllBytes(file(prefix + "-g.csv")));
        }
    }

    @Test
    void signedCoordinateRegression2000544AndStrictGenomicDomain() throws Exception {
        DataFrame df = SemanticOracleSupport.typed("sim-join.tsv");
        // The synthetic case has two signed offsets near the origin, not missing data.
        int[] pos = df.col("POS").ints;
        pos[0] = -61;
        pos[1] = -16;
        pos[2] = 0;
        DataFrame result = GFunctions.countSnpsByChromWithPolicy(df, 250000, GFunctions.CountPolicy.BOUNDED);
        assertArrayEquals(pos, result.col("POS").ints);
        assertEquals(df.nrow(), result.col("nSNPs").doubles[0]);
        assertEquals(df.nrow() + 1, GFunctions.countSnpsByChrom(df, 250000).col("nSNPs").doubles[0]);
        Path input = file("signed.tsv"), output = file("strict.csv");
        CsvWriter.writeInternalTsv(df, input);
        String[] analysis = {"qtlseq", "--in", input.toString(), "--bulk-size", "3", "--seed", "7",
                "--replications", "20", "--depth", "10,11", "--out", output.toString(), "--strict"};
        assertTrue(run(1, analysis).contains("positive genomic POS"));
        assertFalse(Files.exists(output));
        run(0, java.util.Arrays.copyOf(analysis, analysis.length - 1));
        assertTrue(Files.size(output) > 0);
        pos[0] = Integer.MIN_VALUE;
        assertThrows(IllegalArgumentException.class, () -> GFunctions.countSnpsByChrom(df, 20));
    }

    @Test
    void missingOrUnrepresentableCoordinatesAreNotZeroOrTruncated() {
        DataFrame df = new DataFrame(1);
        DataFrame.Column chr = new DataFrame.Column(DataFrame.Type.STRING, 1);
        chr.strings[0] = "Chr1";
        df.put("CHROM", chr);
        df.putInt("POS", new int[] {0});
        df.col("POS").na[0] = true;
        assertThrows(IllegalArgumentException.class, () -> GFunctions.countSnpsByChrom(df, 20));
        assertThrows(IllegalArgumentException.class, () -> GFunctions.tricubeStatPerChrom(df, new double[] {1}, 20));
        for (String bad : List.of("1.2", "NA", "", "2147483648", "-2147483648", "1e3")) {
            DataFrame.Column p = new DataFrame.Column(DataFrame.Type.STRING, 1);
            p.strings[0] = bad;
            df.put("POS", p);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> GFunctions.countSnpsByChrom(df, 20))
                    .getMessage().contains("POS"));
        }
    }
}
