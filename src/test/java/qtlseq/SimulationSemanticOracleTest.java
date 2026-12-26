package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.TakagiSim;
import qtlseq.io.DataFrame;

/** SIM-NULL-001 / SIM-JOIN-001: whole outputs from the real R analysis. */
class SimulationSemanticOracleTest {
    @TempDir Path tmp;

    @Test
    void fractionalDpSmoothsAndJoinsAtExplicitIntegerDepths() throws Exception {
        DataFrame got = new TakagiSim(7).runQtlseqAnalysis(SemanticOracleSupport.typed("sim-double.tsv"),
                1e6, "F2", new int[] {3}, new int[] {10, 11, 12, 13}, 20, null, new double[] {90, 95});
        SemanticOracleSupport.csvEquals(got, "sim-double-r.csv", tmp);
    }

    @Test
    void integralDoubleAndMixedDpColumnsUseAutomaticReadDepthsWithoutNarrowing() throws Exception {
        DataFrame got = new TakagiSim(7).runQtlseqAnalysis(SemanticOracleSupport.typed("sim-integral-double.tsv"),
                1e6, "F2", new int[] {3, 4}, null, 20, null, new double[] {90, 95});
        SemanticOracleSupport.csvEquals(got, "sim-integral-double-r.csv", tmp);
    }

    @Test
    void repeatedUnsortedDepthsExpandEveryMatchAndRetainTheIndependentRngOrder() throws Exception {
        DataFrame got = new TakagiSim(7).runQtlseqAnalysis(SemanticOracleSupport.typed("sim-join.tsv"),
                1e6, "F2", new int[] {3, 4}, new int[] {12, 10, 10, 11}, 20, null, new double[] {90, 95});
        assertEquals(60, got.nrow(), "the repeated simulated depth matches each of 30 input rows twice");
        SemanticOracleSupport.csvEquals(got, "sim-join-r.csv", tmp);
    }

    @Test
    void missingAutomaticDepthFailsLikeRInsteadOfFabricatingDepthOne() throws Exception {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TakagiSim(7).runQtlseqAnalysis(SemanticOracleSupport.typed("sim-auto-na.tsv"),
                        1e6, "F2", new int[] {3}, null, 20, null, new double[] {90, 95}));
        assertEquals(referenceError("auto-depth-na"), e.getMessage());
    }

    @Test
    void fractionalAutomaticDepthIsNotTruncatedIntoASuccessfulSimulation() throws Exception {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TakagiSim(7).runQtlseqAnalysis(SemanticOracleSupport.typed("sim-double.tsv"),
                        1e6, "F2", new int[] {3}, null, 20, null, new double[] {90, 95}));
        assertEquals(referenceError("auto-depth-fractional"), e.getMessage());
    }

    @Test
    void singleDepthMultipleIntervalsReportsTheOriginalRShapeError() throws Exception {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TakagiSim(7).simulateConfInt("F2", new int[] {3}, new int[] {10},
                        20, null, new double[] {.05, .025}));
        assertEquals(referenceError("single-depth-multiple-intervals"), e.getMessage());
    }

    private static String referenceError(String id) throws Exception {
        String fixture = new String(SemanticOracleSupport.resource("reference-errors.tsv"), StandardCharsets.UTF_8);
        for (String line : fixture.split("\r?\n")) {
            String[] row = line.split("\t", -1);
            if (row.length == 2 && row[0].equals('"' + id + '"')) {
                return row[1].substring(1, row[1].length() - 1).replace("\"\"", "\"");
            }
        }
        throw new AssertionError("missing independent R error fixture " + id);
    }
}
