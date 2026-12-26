package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import qtlseq.rstats.RStats;

/**
 * R 4.1.2 mean() fidelity: real_mean() (src/main/summary.c) accumulates in
 * LDOUBLE, divides by n, and - when the first-pass mean is finite - runs a
 * SECOND residual pass {@code t += (x[k] - s); s += t/n}. The port's
 * single-pass sum/n misses that second pass and differs from R by 1 ulp on
 * real pipeline data (case_600025 Chr1/qtl25, 64 tricube values); the
 * expected bits here come from the actual R 4.1.2 baseline on the identical
 * hex-transported inputs (verify/out/audit-20261116, two fresh R processes
 * byte-identical). Non-finite and empty inputs follow R semantics
 * (mean(numeric(0)) = NA, NaN propagates, Inf wins unless cancelled).
 */
class MeanFidelityTest {

    private static double[] region64() throws IOException {
        List<Double> vals = new ArrayList<>();
        try (InputStream in = MeanFidelityTest.class
                .getResourceAsStream("/mean-case600025.hex")) {
            byte[] all = in.readAllBytes();
            for (String line : new String(all, StandardCharsets.ISO_8859_1).split("\n")) {
                if (!line.isEmpty()) {
                    vals.add(Double.parseDouble(line.trim()));
                }
            }
        }
        assertEquals(64, vals.size(), "fixture drifted");
        double[] x = new double[64];
        for (int i = 0; i < 64; i++) {
            x[i] = vals.get(i);
        }
        return x;
    }

    @Test
    void case600025RegionMatchesR412BitForBit() throws IOException {
        double got = RStats.mean(region64());
        // R 4.1.2: sprintf("%a", mean(...)) = 0x1.4c63879024a81p-11
        double expected = Double.parseDouble("0x1.4c63879024a81p-11");
        assertAll(
                () -> assertTrue(Double.isFinite(got), "mean must stay finite"),
                () -> assertEquals(Double.doubleToRawLongBits(expected),
                        Double.doubleToRawLongBits(got),
                        () -> "expected " + Double.toHexString(expected)
                                + " got " + Double.toHexString(got)));
    }

    @Test
    void cancellationUsesResidualPassLikeR() {
        // R: mean(c(1e16, 1, -1e16)) = 0.333658854166667
        // (the residual pass's own x87 rounding is part of the contract)
        double got = RStats.mean(new double[] { 1e16, 1, -1e16 });
        double expected = Double.parseDouble("0x1.55aaaaaaaaaabp-2");
        assertEquals(Double.doubleToRawLongBits(expected),
                Double.doubleToRawLongBits(got),
                () -> "expected " + Double.toHexString(expected)
                        + " got " + Double.toHexString(got));
    }

    @Test
    void emptyNaNAndInfinityFollowRSemantics() {
        assertAll(
                () -> assertTrue(Double.isNaN(RStats.mean(new double[0])),
                        "mean(numeric(0)) is NA"),
                () -> assertTrue(Double.isNaN(
                        RStats.mean(new double[] { 1, Double.NaN, 3 })),
                        "NaN propagates"),
                () -> assertEquals(Double.doubleToRawLongBits(Double.POSITIVE_INFINITY),
                        Double.doubleToRawLongBits(
                                RStats.mean(new double[] { 1, Double.POSITIVE_INFINITY, 3 })),
                        "+Inf input -> +Inf (R divides overflowed sum by n)"),
                () -> assertTrue(Double.isNaN(
                        RStats.mean(new double[] { Double.POSITIVE_INFINITY,
                                Double.NEGATIVE_INFINITY })),
                        "Inf + (-Inf) -> NaN"));
    }
}
