package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

import qtlseq.analysis.Plots;

/**
 * PLOT-BIN-001: statBinCounts must reproduce ggplot2 3.3.5's bin_vector
 * exactly - breaks from bin_breaks_width over the x dimension (boundary =
 * width/2), right-closed intervals with fuzz, include.lowest on the first
 * bin. The audit showed every value shifted one bin right and the last bin
 * silently dropped. Expected vectors are the actual R
 * ggplot2:::bin_vector(cut(...)) results from the baseline.
 */
class PlotSemanticsTest {

    private static void assertBins(String label, double v, int[] expected) {
        int[] got = Plots.statBinCounts(new double[] {v}, 0, 2, 0.5);
        assertArrayEquals(expected, got,
                () -> label + ": value " + v + " binned into "
                        + java.util.Arrays.toString(got));
    }

    @Test
    void statBinBoundaryAndInteriorValuesMatchR() {
        // R: bin_vector over breaks seq(-0.25, 2.5-eps, 0.5)
        assertBins("lower boundary", 0.0, new int[] {1, 0, 0, 0, 0});
        assertBins("interior", 0.25, new int[] {1, 0, 0, 0, 0});
        assertBins("upper edge of bin 0", 0.25 + 0.0, new int[] {1, 0, 0, 0, 0});
        assertBins("bin 1 lower edge", 0.5, new int[] {0, 1, 0, 0, 0});
        assertBins("bin 1 interior", 0.6, new int[] {0, 1, 0, 0, 0});
        // the range endpoint belongs to the LAST bin (was dropped entirely)
        assertBins("range endpoint", 2.0, new int[] {0, 0, 0, 0, 1});
    }

    @Test
    void statBinOutsideRangeIsCensored() {
        int[] got = Plots.statBinCounts(new double[] {3.0, -1.0}, 0, 2, 0.5);
        assertArrayEquals(new int[] {0, 0, 0, 0, 0}, got);
    }
}
