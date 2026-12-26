package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import qtlseq.analysis.AnalysisChecks;
import qtlseq.analysis.GFunctions;
import qtlseq.analysis.QtlTable;
import qtlseq.analysis.TakagiSim;
import qtlseq.io.DataFrame;
import qtlseq.util.RMessage;

class AnalysisSafetyTest {
    private static void rejects(String parameter, Executable call) {
        String message = assertThrows(IllegalArgumentException.class, call).getMessage();
        assertTrue(message.contains(parameter), message);
    }

    private static TakagiSim.SimResult simulate(TakagiSim sim, String pop, Double filter, double... quantiles) {
        return sim.simulateConfInt(pop, new int[] {3}, new int[] {10, 11}, 20, filter, quantiles);
    }

    @Test
    void unknownPopulationDoesNotFallThroughToRilOrConsumeRandomNumbers() {
        TakagiSim sim = new TakagiSim(7);
        for (String pop : new String[] {null, "f2", "RIL ", "F3"}) {
            rejects("popStruc", () -> simulate(sim, pop, null, .025));
        }
        assertArrayEquals(simulate(new TakagiSim(7), "RIL", null, .025).ci[0],
                simulate(sim, "RIL", null, .025).ci[0]);
    }

    @Test
    void rejectsInvalidFiltersAndBulkSizes() {
        for (double filter : new double[] {-.01, 1.01, Double.NaN, Double.POSITIVE_INFINITY}) {
            rejects("filter", () -> simulate(new TakagiSim(7), "F2", filter, .025));
        }
        for (int[] bulk : new int[][] {{0}, {3, 0}, {1, 2, 3}}) {
            rejects("bulkSize", () -> TakagiSim.validateSimulationResources(bulk, 2, 20, 1));
        }
    }

    @Test
    void duplicateAndRoundedCiNamesAreRejectedBeforeSimulation() {
        rejects("intervals", () -> simulate(new TakagiSim(7), "F2", null, .025, .025));
        rejects("intervals", () -> simulate(new TakagiSim(7), "F2", null, .025, Math.nextUp(.025)));
        rejects("intervals", () -> new TakagiSim(7).runQtlseqAnalysis(SemanticOracleSupport.typed("sim-join.tsv"),
                1e6, "F2", new int[] {3}, new int[] {10, 11}, 20, null, new double[] {95, Math.nextUp(95.0)}));
    }

    @Test
    void recalculationReplacesAllOldConfidenceIntervalsWithoutMutatingInput() throws Exception {
        for (int[] depths : new int[][] {{10, 11}, {10, 10}}) {
            DataFrame source = SemanticOracleSupport.typed("sim-join.tsv");
            source.putDouble("CI_99", new double[source.nrow()]);
            source.putDouble("CI_90.5", new double[source.nrow()]);
            source.putDouble("CI_SOURCE", new double[source.nrow()]);
            source.putDouble("CI_95", new double[source.nrow()]);
            source.col("CI_95").doubles[0] = 123;
            List<String> before = source.names();
            DataFrame out = new TakagiSim(7).runQtlseqAnalysis(source, 1e6, "F2", new int[] {3},
                    depths, 20, null, new double[] {95});
            assertFalse(out.has("CI_99"));
            assertFalse(out.has("CI_90.5"));
            assertTrue(out.has("CI_SOURCE"));
            assertTrue(Math.abs(out.col("CI_95").doubles[0]) <= 1);
            assertEquals(depths[0] == depths[1] ? 60 : 30, out.nrow());
            assertEquals(before, source.names());
            assertEquals(123, source.col("CI_95").doubles[0]);
        }
    }

    @Test
    void countingPolicyOnlyChangesTheCountsNotTheSimulationStream() throws Exception {
        DataFrame source = SemanticOracleSupport.typed("sim-join.tsv");
        DataFrame legacy = new TakagiSim(7).runQtlseqAnalysis(source, 1e6, "F2", new int[] {3},
                new int[] {10, 11}, 20, null, new double[] {95});
        DataFrame bounded = new TakagiSim(7).runQtlseqAnalysisWithPolicy(source, 1e6, "F2", new int[] {3},
                new int[] {10, 11}, 20, null, new double[] {95}, GFunctions.CountPolicy.BOUNDED);
        int last = source.nrow() - 1;
        assertEquals(legacy.col("nSNPs").doubles[last], bounded.col("nSNPs").doubles[last] + 1);
        assertArrayEquals(legacy.col("CI_95").doubles, bounded.col("CI_95").doubles);
    }

    private static DataFrame sites() {
        DataFrame df = new DataFrame(2);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, 2);
        chrom.strings[0] = chrom.strings[1] = "chr1";
        df.put("CHROM", chrom);
        df.putDouble("tricubeDeltaSNP", new double[] {.8, Double.NaN});
        df.putDouble("CI_95", new double[] {.5, .3});
        df.col("CI_95").na[0] = true;
        df.putDouble("Gprime", new double[] {1, Double.NaN});
        df.putDouble("qvalue", new double[] {Double.NaN, .01});
        return df;
    }

    private static String warnings(Runnable action) {
        PrintStream original = System.err;
        ByteArrayOutputStream warnings = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(warnings)) {
            // Initialize RMessage's cached progress stream before redirecting stderr.
            RMessage.emit("", capture);
            warnings.reset();
            System.setErr(capture);
            action.run();
        } finally {
            System.setErr(original);
        }
        return warnings.toString();
    }

    @Test
    void compatibilityWarnsWhenNoStatisticAndThresholdAreFiniteOnTheSameRow() {
        String qtl = warnings(() -> assertTrue(QtlTable.sigRegions(sites(), "QTLseq", .05, 95).isEmpty()));
        assertTrue(qtl.contains("CI_95"), qtl);
        String gprime = warnings(() -> QtlTable.sigRegions(sites(), "Gprime", .05, 95));
        assertTrue(gprime.contains("qvalue"), gprime);
        DataFrame partial = sites();
        partial.col("CI_95").na[0] = false;
        assertEquals("", warnings(() -> assertEquals(1, QtlTable.sigRegions(partial, "QTLseq", .05, 95).size())));
    }

    @Test
    void unmatchedSimulationDepthPreservesMissingThresholdsAndWarns() throws Exception {
        DataFrame source = SemanticOracleSupport.typed("sim-join.tsv");
        String log = warnings(() -> {
            DataFrame out = new TakagiSim(7).runQtlseqAnalysis(source, 1e6, "F2", new int[] {3},
                    new int[] {40, 41}, 20, null, new double[] {95});
            assertEquals(source.nrow(), out.nrow());
            for (boolean missing : out.col("CI_95").na) {
                assertTrue(missing);
            }
        });
        assertTrue(log.contains("no finite CI") && log.contains("--depth"), log);
    }

    @Test
    void strictPreflightRequiresAFinitePairNotASignificantHit() {
        DataFrame df = sites();
        rejects("CI_95", () -> QtlTable.requireTestable(df, "QTLseq", 95));
        rejects("qvalue", () -> QtlTable.requireTestable(df, "Gprime", 95));
        df.col("CI_95").na[0] = false;
        df.col("CI_95").doubles[0] = Double.NEGATIVE_INFINITY;
        df.col("Gprime").doubles[1] = Double.POSITIVE_INFINITY;
        rejects("tricubeDeltaSNP", () -> QtlTable.requireTestable(df, "QTLseq", 95));
        rejects("Gprime", () -> QtlTable.requireTestable(df, "Gprime", 95));

        df.col("CI_95").doubles[0] = .9;
        df.col("qvalue").doubles[0] = .8;
        QtlTable.requireTestable(df, "QTLseq", 95);
        QtlTable.requireTestable(df, "Gprime", 95);
        assertTrue(QtlTable.sigRegions(df, "QTLseq", .05, 95).isEmpty());
        for (String method : new String[] {"Gprime", "QTLseq"}) {
            DataFrame empty = df.subsetRows(new int[0]);
            rejects("empty input", () -> QtlTable.requireTestable(empty, method, 95));
            assertTrue(QtlTable.sigRegions(empty, method, .05, 95).isEmpty());
        }
    }

    @Test
    void sharedChecksKeepValidEndpointsAndRejectMisspellings() {
        assertEquals("deltaSNP", AnalysisChecks.outlier("deltaSNP"));
        assertEquals("Hampel", AnalysisChecks.outlier("Hampel"));
        for (String name : new String[] {null, "hampel", "deltaSNP ", "other"}) {
            rejects("--outlier-filter", () -> AnalysisChecks.outlier(name));
        }
        assertNull(AnalysisChecks.filter(null));
        for (double value : new double[] {0, 1}) {
            assertEquals(value, AnalysisChecks.filter(value).doubleValue());
            assertEquals(value, AnalysisChecks.alpha(value));
        }
        for (double value : new double[] {-.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY}) {
            rejects("--alpha", () -> AnalysisChecks.alpha(value));
        }
        for (double value : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            rejects("--window-size", () -> AnalysisChecks.window(value));
        }
        assertArrayEquals(new double[] {1, 100}, AnalysisChecks.intervals(new double[] {1, 100}));
        for (double[] values : new double[][] {null, {}, {.95}, {101}, {Double.NaN}, {95, 95}}) {
            rejects("--intervals", () -> AnalysisChecks.intervals(values));
        }
    }

    @Test
    void malformedSignificanceParametersCannotSilentlySelectNothing() {
        rejects("alpha", () -> QtlTable.sigRegions(sites(), "Gprime", Double.NaN, 95));
        rejects("interval", () -> QtlTable.sigRegions(sites(), "QTLseq", .05, Double.POSITIVE_INFINITY));
    }
}
