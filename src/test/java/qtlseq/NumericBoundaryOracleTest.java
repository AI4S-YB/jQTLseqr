package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import qtlseq.analysis.GFunctions;
import qtlseq.rmath.Locfit;

/** FIT-ORDER-001 / CNT-BOUND-001: independent R fit and explicit named count policy. */
class NumericBoundaryOracleTest {
    private static byte[] resource(String name) throws Exception {
        try (InputStream in = NumericBoundaryOracleTest.class.getResourceAsStream("/numeric-boundaries/" + name)) {
            assertNotNull(in, "missing numeric boundary fixture " + name);
            return in.readAllBytes();
        }
    }

    private static List<String> lines(String name) throws Exception {
        return Arrays.asList(new String(resource(name), StandardCharsets.UTF_8).stripTrailing().split("\n"));
    }

    private static double[] vector(String text) {
        if (text.isEmpty()) {
            return new double[0];
        }
        return Arrays.stream(text.split(",", -1)).mapToDouble(Double::parseDouble).toArray();
    }

    private static void exact(double expected, double actual, String context) {
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual),
                () -> context + ": expected " + Double.toHexString(expected) + " got " + Double.toHexString(actual));
    }

    @Test
    void everyOriginalOrderPredictionMatchesTheActualSixPointRFit() throws Exception {
        List<String> rows = lines("fit-unordered.tsv");
        assertEquals("row\tpos_hex\tstat_hex\twindow_hex\tpredicted_hex", rows.get(0));
        assertEquals(7, rows.size(), "six predictions must really be compared");
        double[] pos = new double[6], stat = new double[6], expected = new double[6];
        double window = 0;
        for (int i = 0; i < 6; i++) {
            String[] row = rows.get(i + 1).split("\t", -1);
            assertEquals(5, row.length);
            assertEquals(i + 1, Integer.parseInt(row[0]));
            pos[i] = Double.parseDouble(row[1]);
            stat[i] = Double.parseDouble(row[2]);
            expected[i] = Double.parseDouble(row[4]);
            window = Double.parseDouble(row[3]);
            assertEquals(20.0, window);
        }
        assertArrayEquals(new double[] {10, 1, 20, 30, 5, 40}, pos, "do not sort the counterexample");
        assertArrayEquals(new double[] {1, 2, 0, 5, 3, 4}, stat);
        double[] beforePos = pos.clone(), beforeStat = stat.clone();
        Locfit.Fit fit = Locfit.fit(pos, stat, window);
        assertFalse(fit.ord, "the unordered full-scan path must be exercised");
        double[] pipeline = GFunctions.tricubeStat(pos, stat, window);
        assertEquals(6, pipeline.length);
        for (int i = 0; i < 6; i++) {
            exact(expected[i], Locfit.predict(fit, pos[i]), "raw fit row " + (i + 1));
            exact(expected[i], pipeline[i], "tricubeStat row " + (i + 1));
        }
        assertArrayEquals(beforePos, pos, "fitting must not sort the caller's positions");
        assertArrayEquals(beforeStat, stat, "fitting must not reorder the caller's statistics");
    }

    @Test
    void emptySingletonDuplicateNegativeAndExactBoundaryCountsMatchLegacyPolicy() throws Exception {
        List<String> rows = lines("count-legacy-tail-extra.tsv");
        assertEquals("case\tprofile\tn\twindow_hex\tpos_hex\tbounded_hex\texpected_hex", rows.get(0));
        Set<String> cases = new HashSet<>();
        int compared = 0, extras = 0;
        for (String line : rows.subList(1, rows.size())) {
            String[] row = line.split("\t", -1);
            assertEquals(7, row.length);
            assertTrue(cases.add(row[0]), "duplicate count case " + row[0]);
            assertEquals("legacy-tail-extra", row[1], "not a deterministic vanilla-R UB oracle");
            int n = Integer.parseInt(row[2]);
            double[] pos = vector(row[4]), bounded = vector(row[5]), expected = vector(row[6]);
            assertEquals(n, pos.length, row[0]);
            assertEquals(n, bounded.length, row[0]);
            assertEquals(n, expected.length, row[0]);
            double[] before = pos.clone();
            double[] actual = GFunctions.countSNPs(pos, Double.parseDouble(row[3]));
            assertEquals(n, actual.length, row[0]);
            assertArrayEquals(bounded, GFunctions.countSNPsWithPolicy(pos, Double.parseDouble(row[3]),
                    GFunctions.CountPolicy.BOUNDED), row[0]);
            for (int i = 0; i < n; i++) {
                exact(expected[i], actual[i], row[0] + " row " + (i + 1));
                double extra = expected[i] - bounded[i];
                assertTrue(extra == 0 || extra == 1, "only the named terminal extra is allowed");
                if (extra == 1) { extras++; }
                compared++;
            }
            assertArrayEquals(before, pos, "counting must not mutate " + row[0]);
        }
        assertEquals(Set.of("empty", "singleton_zero", "singleton_positive", "singleton_negative", "all_duplicates",
                "duplicated_boundaries", "negative_positions", "exact_half_window", "adjacent_boundary_values",
                "fractional_positions", "all_inside", "isolated_positions", "two_ends"), cases);
        assertEquals(40, compared, "nonempty boundary slots must actually be compared");
        assertTrue(extras > 0, "do not silently substitute bounded counts for legacy-tail-extra");
    }

    @Test
    void allBoundaryFixturesHaveIndependentProvenanceAndMatchingHashes() throws Exception {
        List<String> checksumLines = lines("sha256sums");
        assertEquals(6, checksumLines.size());
        Set<String> names = new HashSet<>();
        for (String line : checksumLines) {
            String[] pair = line.split(" ", 2);
            assertEquals(2, pair.length);
            assertTrue(pair[0].matches("[0-9a-f]{64}"));
            assertTrue(pair[1].matches("[a-z0-9-]+\\.tsv"));
            assertTrue(names.add(pair[1]));
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(resource(pair[1]));
            StringBuilder actual = new StringBuilder();
            for (byte value : digest) { actual.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); }
            assertEquals(pair[0], actual.toString(), pair[1]);
        }
        assertEquals(Set.of("fit-unordered.tsv", "count-legacy-tail-extra.tsv", "rng-states.tsv", "rng-draws.tsv",
                "rng-cursor-probes.tsv", "provenance.tsv"), names);
        String provenance = new String(resource("provenance.tsv"), StandardCharsets.UTF_8);
        assertTrue(provenance.contains("R version 4.1.2"));
        assertTrue(provenance.contains("count_vanilla_UB_byte_pass_claim\tnone"));
        assertTrue(provenance.contains("actual QTLseqr:::tricubeStat"));
        assertTrue(provenance.contains("rng_merged_kinds\t10403"));
    }
}
