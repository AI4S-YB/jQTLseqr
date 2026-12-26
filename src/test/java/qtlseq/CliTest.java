package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.cmd.Cli;

/**
 * The command line: one option table per command drives validation, the
 * defaults and the help text; every error path exits 1 with one message and
 * no side effect; result files are written as a transaction.
 */
class CliTest {

    @TempDir
    Path tmp;

    private static final String[] R_FUNCTIONS = {"importFromGATK", "importFromVCF", "importFromTable",
        "filterSNPs", "runGprimeAnalysis", "runQTLseqAnalysis", "getQTLTable", "countSNPs_cpp",
        "plotGprimeDist", "plotQTLStats", "plotSimulatedThresholds"};

    private static int run(String[] args, ByteArrayOutputStream out, ByteArrayOutputStream err) {
        return Qtlseq.run(args, new PrintStream(out, true), new PrintStream(err, true));
    }

    private static String errorOf(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(1, run(args, out, err), "exit code of: " + String.join(" ", args));
        assertEquals("", out.toString().trim(), "nothing on stdout for: " + String.join(" ", args));
        return err.toString().trim();
    }

    private static String ok(String[] args, ByteArrayOutputStream err) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(0, run(args, out, err), "exit code of: " + String.join(" ", args));
        return out.toString();
    }

    /** Option values that satisfy every required option of a command. */
    private static List<String> dummyValues(Qtlseq.Command c) {
        List<String> a = new ArrayList<>();
        for (Cli.Opt o : c.options) {
            if (o.isRequired()) {
                a.add(o.name());
                switch (o.kind()) {
                    case INT_LIST:
                        a.add("1");
                        break;
                    default:
                        a.add("x");
                }
            }
        }
        return a;
    }

    @Test
    void usageListsEveryCommandWithTheRFunctionItReproduces() {
        assertEquals(R_FUNCTIONS.length, Qtlseq.COMMANDS.size());
        String u = Qtlseq.usage();
        for (String f : R_FUNCTIONS) {
            assertTrue(u.contains(f), f + " missing from the usage text");
        }
        for (Qtlseq.Command c : Qtlseq.COMMANDS) {
            assertTrue(u.contains(c.summary), c.name);
        }
    }

    @Test
    void everyCommandHasUniqueOptionNames() {
        for (Qtlseq.Command c : Qtlseq.COMMANDS) {
            List<String> names = Cli.names(c.options);
            assertEquals(names.stream().distinct().count(), names.size(), c.name);
        }
    }

    @Test
    void helpTextNamesEveryOptionItsValueAndItsDefault() {
        for (Qtlseq.Command c : Qtlseq.COMMANDS) {
            String h = c.help();
            assertTrue(h.startsWith("Usage: qtlseq " + c.name + " [options]"), c.name);
            assertTrue(h.contains(c.summary), c.name);
            for (Cli.Opt o : c.options) {
                String left = o.name() + (o.isFlag() ? "" : " " + o.valueName());
                assertTrue(h.contains("  " + left + " "), c.name + " " + o.name());
                if (o.defaultValue() != null) {
                    assertTrue(h.contains("[" + o.defaultValue() + "]"), c.name + " " + o.name());
                }
                if (o.isRequired()) {
                    assertTrue(h.contains("(required)"), c.name + " " + o.name());
                }
            }
        }
    }

    @Test
    void theDeclaredDefaultIsTheValueTheCommandSees() {
        for (Qtlseq.Command c : Qtlseq.COMMANDS) {
            Cli.Values v = Cli.parse(c.name, c.options, dummyValues(c).toArray(new String[0]));
            for (Cli.Opt o : c.options) {
                String d = o.defaultValue();
                if (d == null) {
                    if (!o.isRequired()) {
                        assertFalse(v.has(o.name()), c.name + " " + o.name() + " has no default");
                    }
                    continue;
                }
                assertTrue(v.has(o.name()), c.name + " " + o.name());
                switch (o.kind()) {
                    case TEXT:
                        assertEquals(d, v.get(o.name()), c.name + " " + o.name());
                        break;
                    case NUMBER:
                        assertEquals(Double.parseDouble(d), v.number(o.name()), 0.0, c.name + " " + o.name());
                        break;
                    case INTEGER:
                        assertEquals(Integer.valueOf(d), v.integer(o.name()), c.name + " " + o.name());
                        break;
                    case INT_LIST:
                        assertArrayEquals(new int[] {Integer.parseInt(d)}, v.intList(o.name()), c.name + " " + o.name());
                        break;
                    case NUMBER_LIST:
                        String[] parts = d.split(",");
                        double[] expected = new double[parts.length];
                        for (int i = 0; i < parts.length; i++) {
                            expected[i] = Double.parseDouble(parts[i]);
                        }
                        assertArrayEquals(expected, v.numberList(o.name()), c.name + " " + o.name());
                        break;
                    default:
                        throw new AssertionError(o.kind());
                }
            }
        }
    }

    @Test
    void noArgumentsPrintsTheUsageAndExitsOne() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(1, run(new String[0], out, err));
        assertEquals("", out.toString());
        assertTrue(err.toString().startsWith("Usage: qtlseq <command> [options]"));
    }

    @Test
    void helpExitsZeroWhereverItStands() {
        for (String[] args : new String[][] {{"--help"}, {"-h"}, {"help"}, {"import", "--help"},
                {"import", "--high", "x", "-h"}, {"qtlseq", "--seed", "3", "--help"}}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            assertEquals(0, run(args, out, err), String.join(" ", args));
            assertEquals("", err.toString(), String.join(" ", args));
            assertTrue(out.toString().startsWith("Usage: qtlseq"), String.join(" ", args));
        }
    }

    @Test
    void unknownCommandAndUnknownOptionAreUserErrors() {
        assertTrue(errorOf("improt").contains("unknown command 'improt'"));
        assertTrue(errorOf("filter", "--in", "x", "--bogus").contains("unknown option: --bogus"));
    }

    @Test
    void aMissingValueIsReportedBeforeAnythingHappens() {
        assertTrue(errorOf("filter", "--in").contains("--in needs a value"));
        assertTrue(errorOf("import", "--high").contains("--high needs a value"));
    }

    @Test
    void aMalformedValueIsReportedBeforeTheInputIsRead() {
        String e = errorOf("qtlseq", "--in", "no-such-file.tsv", "--bulk-size", "30", "--intervals", "95,");
        assertTrue(e.contains("--intervals is not a comma-separated list of numbers: '95,'"), e);
        assertFalse(e.contains("no-such-file"), e);
        assertTrue(errorOf("filter", "--in", "x", "--min-gq", "abc").contains("--min-gq is not a number: 'abc'"));
        assertTrue(errorOf("qtlseq", "--in", "x", "--bulk-size", "30", "--seed", "1.5")
                .contains("--seed is not an integer: '1.5'"));
        assertTrue(errorOf("plot-sim-thresholds", "--out", "x.svg", "--depth", "5")
                .contains("--depth must be LO,HI"));
    }

    @Test
    void anOptionGivenTwiceIsRejected() {
        assertTrue(errorOf("gprime", "--in", "a", "--window-size", "1", "--window-size", "2")
                .contains("--window-size is given twice"));
    }

    @Test
    void aMissingRequiredOptionIsReportedByName() {
        assertTrue(errorOf("table", "--alpha", "0.05").contains("--in is required"));
        assertTrue(errorOf("import", "--high", "S1", "--low", "S2").contains("--gatk is required"));
    }

    @Test
    void anInputAliasGivenTwiceIsRejected() {
        assertTrue(errorOf("import", "--gatk", "a", "--file", "b", "--high", "S1", "--low", "S2")
                .contains("name the same input"));
    }

    @Test
    void noneStandsForRsNull() {
        Qtlseq.Command c = command("qtlseq");
        Cli.Values withNone = Cli.parse("qtlseq", c.options, new String[] {"--in", "x", "--bulk-size", "30",
            "--filter", "none"});
        assertNull(withNone.nullableNumber("--filter"));
        Cli.Values byDefault = Cli.parse("qtlseq", c.options, new String[] {"--in", "x", "--bulk-size", "30"});
        assertEquals(Double.valueOf(0.3), byDefault.nullableNumber("--filter"));
        assertNull(byDefault.intList("--depth"), "R's depth = NULL");
        assertNull(byDefault.integer("--seed"));
    }

    @Test
    void digestRunsAfterTheWholeLineIsValidated() {
        // --digest comes first here; the malformed number behind it still wins
        String e = errorOf("plot-gprime-dist", "--digest", "--in", "no-such-file.tsv", "--filter-threshold", "abc");
        assertTrue(e.contains("--filter-threshold is not a number"), e);
        assertTrue(errorOf("plot-gprime-dist", "--digest").contains("--in is required"));
        assertTrue(errorOf("plot-gprime-dist", "--in", "x.tsv").contains("--out is required"));
    }

    @Test
    void importvcfWritesTheReferenceCsv() throws IOException {
        Path out = tmp.resolve("dir with space").resolve("中文 file.csv");
        Files.createDirectories(out.getParent());
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        String stdOut = ok(new String[] {"importvcf", "--vcf", "src/test/resources/vcf-tiny.vcf", "--high", "S1",
                "--low", "S2", "--out", out.toString()}, err);
        assertEquals("", stdOut);
        byte[] expected;
        try (java.io.InputStream in = getClass().getResourceAsStream("/vcf-r-gz.csv")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n")
                    .getBytes(StandardCharsets.UTF_8);
        }
        assertEquals(new String(expected, StandardCharsets.UTF_8),
                new String(Files.readAllBytes(out), StandardCharsets.UTF_8));
        assertNoLeftovers(out.getParent());
    }

    @Test
    void aFailingSecondOutputLeavesNoFileBehind() throws IOException {
        Path first = tmp.resolve("first.csv");
        Files.writeString(first, "previous result");
        String e = errorOf("importvcf", "--vcf", "src/test/resources/vcf-tiny.vcf", "--high", "S1", "--low", "S2",
                "--out", first.toString(), "--internal", tmp.resolve("no such dir/x.tsv").toString());
        assertTrue(e.contains("cannot write"), e);
        assertEquals("previous result", Files.readString(first), "the earlier result stays untouched");
        assertNoLeftovers(tmp);
    }

    @Test
    void anUnwritableTargetIsReportedAsSuch() throws IOException {
        Path missing = tmp.resolve("no such dir").resolve("out.csv");
        String e = errorOf("importvcf", "--vcf", "src/test/resources/vcf-tiny.vcf", "--high", "S1", "--low", "S2",
                "--out", missing.toString());
        assertTrue(e.startsWith("Error: cannot write " + missing), e);
        assertFalse(Files.exists(missing));
        assertNoLeftovers(tmp);
    }

    @Test
    void twoOutputsNamingOneFileAreRefusedBeforeAnythingIsWritten() throws IOException {
        Path same = tmp.resolve("same.csv");
        String e = errorOf("importvcf", "--vcf", "src/test/resources/vcf-tiny.vcf", "--high", "S1", "--low", "S2",
                "--out", same.toString(), "--internal", same.toString());
        assertTrue(e.contains("two outputs write the same file"), e);
        assertFalse(Files.exists(same));
        assertNoLeftovers(tmp);
    }

    @Test
    void outputMayNameTheInput() throws IOException {
        Path inout = tmp.resolve("stage.tsv");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ok(new String[] {"importvcf", "--vcf", "src/test/resources/vcf-tiny.vcf", "--high", "S1", "--low", "S2",
                "--internal", inout.toString()}, err);
        long size = Files.size(inout);
        ok(new String[] {"filter", "--in", inout.toString(), "--min-gq", "0", "--internal", inout.toString()}, err);
        assertEquals(size, Files.size(inout), "the same rows are read back and written again");
        assertNoLeftovers(tmp);
    }

    @Test
    void unknownInputIsOneMessageAndExitOne() {
        String e = errorOf("filter", "--in", tmp.resolve("absent.tsv").toString());
        assertTrue(e.startsWith("Error: "), e);
        assertFalse(e.contains("\n"), "one line, no stack trace: " + e);
    }

    @Test
    void plotQtlStatsRefusesUnknownChromosomesLikeR() throws IOException {
        Path in = tmp.resolve("stage.tsv");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ok(new String[] {"importvcf", "--vcf", "src/test/resources/vcf-tiny.vcf", "--high", "S1", "--low", "S2",
                "--internal", in.toString()}, err);
        Path svg = tmp.resolve("plot.svg");
        String e = errorOf("plot-qtl-stats", "--in", in.toString(), "--out", svg.toString(),
                "--chroms", "nope,chrX,nope");
        assertEquals("Error: The following are not true chromosome names: nope, chrX, nope", e);
        assertFalse(Files.exists(svg));
    }

    @Test
    void simThresholdsDrawsEveryDepthOfTheRange() throws IOException {
        // R's depth = LO:HI: the two ends of --depth are a range, not two depths
        Path svg = tmp.resolve("sim.svg");
        ok(new String[] {"plot-sim-thresholds", "--out", svg.toString(), "--depth", "10,12",
                "--replications", "20", "--seed", "1"}, new ByteArrayOutputStream());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<path d=\"([^\"]*)\"")
                .matcher(Files.readString(svg, StandardCharsets.UTF_8));
        int paths = 0;
        while (m.find()) {
            paths++;
            assertEquals(2, m.group(1).split(" L ").length - 1, "one line segment per depth step: " + m.group(1));
        }
        assertEquals(4, paths, "two intervals, each mirrored");
        assertTrue(errorOf("plot-sim-thresholds", "--out", svg.toString(), "--depth", "12,10").contains("LO <= HI"));
    }

    @Test
    void simulationBudgetsFailBeforeReadingInputOrAllocatingRanges() {
        String huge = errorOf("qtlseq", "--in", "must-not-read.tsv", "--bulk-size", "30", "--replications", "214748365");
        assertTrue(huge.contains("--replications"), huge);
        assertFalse(huge.contains("must-not-read"), huge);
        String range = errorOf("plot-sim-thresholds", "--in", "must-not-read.tsv", "--out", "must-not-write.svg",
                "--depth", "0,2147483647");
        assertTrue(range.contains("--depth"), range);
        assertFalse(range.contains("must-not-read"), range);
        String intervals = errorOf("qtlseq", "--in", "must-not-read.tsv", "--bulk-size", "30", "--intervals", "NaN,99");
        assertTrue(intervals.contains("--intervals"), intervals);
        assertFalse(intervals.contains("must-not-read"), intervals);
        assertTrue(errorOf("qtlseq", "--in", "must-not-read.tsv", "--bulk-size", "30", "--window-size", "Infinity")
                .contains("--window-size"));
    }

    private void assertNoLeftovers(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                String n = p.getFileName() == null ? "" : p.getFileName().toString();
                assertFalse(n.endsWith(".tmp"), "temporary file left behind: " + p);
                assertFalse(n.contains(".previous-"), "backup file left behind: " + p);
            }
        }
    }

    private static Qtlseq.Command command(String name) {
        for (Qtlseq.Command c : Qtlseq.COMMANDS) {
            if (c.name.equals(name)) {
                return c;
            }
        }
        throw new AssertionError(name);
    }
}
