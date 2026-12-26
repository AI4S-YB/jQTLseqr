package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import qtlseq.analysis.PlotSpec;
import qtlseq.analysis.Plots;
import qtlseq.io.DataFrame;

/** Regressions first revealed by the real ggplot_build layer oracle. */
class PlotSpecTest {
    private static DataFrame qtl() {
        DataFrame df = new DataFrame(6);
        DataFrame.Column c = new DataFrame.Column(DataFrame.Type.STRING, 6);
        c.strings = new String[] { "chr2", "chr10", "chr2", "chr10", "chr2", "chr10" };
        df.put("CHROM", c);
        df.putInt("POS", new int[] { 300, 10, 100, 20, 100, 10 });
        df.putDouble("Gprime", new double[] { 1, 100, 2, 3, 4, 5 });
        df.putDouble("pvalue", new double[] { .8, .000001, .8, .8, .8, .8 });
        df.putDouble("negLog10Pval", new double[] { .2, 6, .3, .4, .5, .6 });
        df.putDouble("tricubeDeltaSNP", new double[] { .1, .2, Double.NaN, .7, Double.POSITIVE_INFINITY, -.3 });
        df.putInt("nSNPs", new int[] { 1, 2, 3, 4, 5, 6 });
        for (String ci : new String[] { "CI_99.9", "CI_99", "CI_90", "CI_95" }) {
            df.putDouble(ci, new double[] { .2, .3, .7, .1, Double.NaN, .4 });
        }
        return df;
    }

    private static DataFrame distribution() {
        DataFrame df = new DataFrame(6);
        df.putDouble("Gprime", new double[] { .1, .2, .7, 1, 2, 3 });
        df.putDouble("deltaSNP", new double[6]);
        return df;
    }

    private static List<String> keys(PlotSpec spec) {
        return spec.panels.stream().map(p -> p.key).collect(Collectors.toList());
    }

    @Test
    void facetOrderRespectsFactorMetadataButCharactersAreLexical() {
        DataFrame df = qtl();
        assertEquals(Arrays.asList("chr10", "chr2"), keys(PlotSpec.qtlStats(df, null, "Gprime", true, true, false, false, .05)));
        df.col("CHROM").levels = new String[] { "chr2", "unused", "chr10" };
        assertEquals(Arrays.asList("chr2", "chr10"), keys(PlotSpec.qtlStats(df, null, "Gprime", true, true, false, false, .05)));
        assertEquals(Arrays.asList("chr10"), keys(PlotSpec.qtlStats(df, Arrays.asList("chr10"), "Gprime", true, true, false, false, .05)));
    }

    @Test
    void characterFacetsUseReferenceLocaleNotUtf16OrNaturalSort() {
        DataFrame df = qtl();
        df.col("CHROM").strings = new String[] { "中", "chr-1", "chr_1", "á", "A", "a" };
        Arrays.fill(df.col("POS").ints, 1000);
        assertEquals(Arrays.asList("a", "A", "á", "chr_1", "chr-1", "中"),
                keys(PlotSpec.qtlStats(df, null, "nSNPs", true, true, false, false, .05)));
    }

    @Test
    void thresholdFromOmittedPeakTrainsTheSharedYScale() {
        DataFrame df = qtl();
        PlotSpec spec = PlotSpec.qtlStats(df, Arrays.asList("chr2"), "Gprime", true, true, true, false, .05);
        assertEquals(-3.95, spec.panels.get(0).y.lo);
        assertEquals(104.95, spec.panels.get(0).y.hi);
        PlotSpec.Layer threshold = spec.layers.get(1);
        assertEquals("threshold", threshold.key);
        assertEquals(3, threshold.rows.size(), "ggplot_build retains repeated intercept rows");
        assertTrue(threshold.rows.stream().allMatch(r -> r.value("yintercept") == 100));
        assertEquals(1, new Plots().render(spec).split("stroke=\"red\"", -1).length - 1,
                "GeomHline draws unique rows, avoiding repeated alpha overlays");
    }

    @Test
    void facetedWidthsUseExpandedRangesIncludingSingletons() {
        DataFrame df = qtl();
        df.col("POS").ints = new int[] { 1000, 1000, 2000, 1000, 3000, 1000 };
        PlotSpec free = PlotSpec.qtlStats(df, null, "Gprime", true, true, false, false, .05);
        for (PlotSpec.Panel p : free.panels) { assertEquals(p.x.hi - p.x.lo, p.weight); }
        assertEquals(22000, free.panels.get(1).weight / free.panels.get(0).weight, 1e-5);
        PlotSpec equal = PlotSpec.qtlStats(df, null, "Gprime", false, true, false, false, .05);
        assertEquals(.5, equal.panels.get(0).relativeWidth);
        assertEquals(.5, equal.panels.get(1).relativeWidth);
    }

    @Test
    void deltaLayersPrecedeMainAndKeepMissingSortedSlotsAndGroups() {
        PlotSpec spec = PlotSpec.qtlStats(qtl(), null, "deltaSNP", true, true, false, true, .05);
        assertEquals(Arrays.asList("zero", "ci+", "ci-", "main"),
                spec.layers.stream().map(l -> l.key).collect(Collectors.toList()));
        assertEquals(Arrays.asList("CI_90", "CI_95", "CI_99", "CI_99.9"),
                spec.legends.get(0).keys.stream().map(k -> k.key).collect(Collectors.toList()));
        assertArrayEquals(new String[] { "#F8766D", "#7CAE00", "#00BFC4", "#C77CFF" },
                spec.legends.get(0).keys.stream().map(k -> k.colour).toArray(String[]::new));
        PlotSpec.Layer main = spec.layers.get(3);
        assertEquals(6, main.rows.size(), "NA/Inf/censored rows stay in the layer");
        assertTrue(PlotSpec.isNA(main.rows.get(2).value("y")), "out-of-ylim becomes NA");
        assertEquals(100, main.rows.get(3).value("x"));
        assertTrue(PlotSpec.isNA(main.rows.get(3).value("y")), "NaN is mapped to NA by continuous scale");
        assertEquals(Double.POSITIVE_INFINITY, main.rows.get(4).value("y"));
    }

    @Test
    void genomicLabelsFormatTheWholeVectorWithAlignedDecimals() {
        DataFrame df = qtl();
        Arrays.fill(df.col("CHROM").strings, "chr1");
        df.putDouble("POS", new double[] { 0, .1, .2, .3, .5, .6 });
        PlotSpec spec = PlotSpec.qtlStats(df, null, "nSNPs", true, true, false, false, .05);
        assertEquals("0.0", spec.panels.get(0).x.labels()[0], "scalar formatting falsely emitted 0");
        assertEquals("0.1", spec.panels.get(0).x.labels()[1]);
        assertEquals(Double.doubleToRawLongBits(.6),
                Double.doubleToRawLongBits(spec.panels.get(0).x.breaks()[6]),
                "R seq clamps the rounded final multiple to its endpoint");
    }

    @Test
    void simulatedLinesSortRepeatedDepthWithoutDroppingMissingRows() {
        PlotSpec spec = PlotSpec.simThresholds(new int[] { 30, 10, 20, 10 },
                new double[][] { { .4, .2, PlotSpec.NA, .3 } }, new String[] { "CI_95" });
        assertEquals(9, spec.panels.get(0).x.lo);
        assertEquals(31, spec.panels.get(0).x.hi);
        PlotSpec.Layer plus = spec.layers.get(0);
        assertEquals(4, plus.rows.size());
        assertArrayEquals(new double[] { 10, 10, 20, 30 }, plus.rows.stream().mapToDouble(r -> r.value("x")).toArray());
        assertArrayEquals(new double[] { .2, .3 }, plus.rows.subList(0, 2).stream().mapToDouble(r -> r.value("y")).toArray());
        assertTrue(PlotSpec.isNA(plus.rows.get(2).value("y")));
        String svg = new Plots().render(spec);
        assertEquals(2, svg.split("<path ", -1).length - 1, "one finite two-point run per sign, no isolated M-only run");
    }

    @Test
    void specSnapshotsInputsAndNeverExposesWritableStorage() {
        DataFrame df = qtl();
        PlotSpec spec = PlotSpec.qtlStats(df, null, "Gprime", true, true, false, false, .05);
        String before = new Plots().render(spec);
        df.col("Gprime").doubles[0] = 900;
        df.col("CHROM").strings[0] = "changed";
        double[] breaks = spec.panels.get(0).x.breaks();
        breaks[0] = 999;
        String[] labels = spec.panels.get(0).x.labels();
        labels[0] = "changed";
        double[] row = spec.layers.get(0).rows.get(0).values();
        row[0] = 999;
        assertEquals(before, new Plots().render(spec));
        assertThrows(UnsupportedOperationException.class, () -> spec.panels.clear());
        assertThrows(UnsupportedOperationException.class, () -> spec.layers.get(0).rows.clear());
        assertThrows(UnsupportedOperationException.class, () -> spec.statistics.put("bad", 1.0));
        assertThrows(UnsupportedOperationException.class, () -> spec.legends.clear());
    }

    @Test
    void statBinDigestAndNullCurveAreTheActualRendererLayers() {
        DataFrame df = distribution();
        PlotSpec spec = PlotSpec.gprimeDist(df, "deltaSNP", .1, .5);
        assertEquals(9, spec.layers.get(0).rows.size(), "ggplot includes boundary slots, not floor bins");
        assertTrue(PlotSpec.isNA(spec.layers.get(0).rows.get(0).value("xmin")));
        assertTrue(Plots.gprimeDistDigest(df, "deltaSNP", .1, .5).contains("bins 9\n"));
        double[] curve = Plots.nullCurvePoints(0, 4, spec.statistics.get("muE"),
                Math.sqrt(spec.statistics.get("varE")), 6, .5);
        for (int i = 0; i < 101; i++) {
            assertEquals(Double.doubleToRawLongBits(curve[i]),
                    Double.doubleToRawLongBits(spec.layers.get(2).rows.get(i).value("y")));
        }
    }

    @Test
    void functionSamplesUseExactEndpointsNotRoundedLastMultiples() {
        DataFrame df = distribution();
        df.col("Gprime").doubles = new double[] { .1, .2, .3, .4, .5, .7 };
        PlotSpec spec = PlotSpec.gprimeDist(df, "deltaSNP", .1, .5);
        assertEquals(Double.doubleToRawLongBits(1.7),
                Double.doubleToRawLongBits(spec.layers.get(2).rows.get(100).value("x")));
        assertTrue(Double.doubleToRawLongBits(1.7 / 100 * 100) != Double.doubleToRawLongBits(1.7),
                "fixture exercises the old one-ulp endpoint error");
    }

    @Test
    void rawMissingDistributionIsNotPrefilteredIntoAFictitiousFiniteLimit() {
        DataFrame df = distribution();
        df.col("Gprime").na[1] = true;
        df.col("deltaSNP").doubles[1] = .2; // excluded only from the trimmed layer
        PlotSpec spec = PlotSpec.gprimeDist(df, "deltaSNP", .1, .5);
        assertEquals(3.4125, spec.panels.get(0).x.hi, 1e-15,
                "NA xlim upper is trained from actual bins, not max(na.rm=TRUE)+1");
        assertThrows(IllegalArgumentException.class, () -> PlotSpec.gprimeDist(df, "Hampel", .1, .5));
    }

    @Test
    void missingAndInfiniteSlotsCannotBecomeFabricatedCoordinates() {
        PlotSpec spec = PlotSpec.simThresholds(new int[] { 1, 2, 3 },
                new double[][] { { Double.NaN, Double.POSITIVE_INFINITY, PlotSpec.NA } }, new String[] { "CI_99" });
        String svg = new Plots().render(spec);
        assertFalse(svg.contains("<path "));
        assertFalse(svg.contains("NaN"));
        assertFalse(svg.contains("Infinity"));
    }

    @Test
    void formatterRejectsAllNonfiniteValuesBeforeRounding() throws Exception {
        Method fmt = Plots.class.getDeclaredMethod("fmt", double.class);
        fmt.setAccessible(true);
        for (double v : new double[] { Double.NaN, PlotSpec.NA, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY }) {
            InvocationTargetException e = assertThrows(InvocationTargetException.class, () -> fmt.invoke(null, v));
            assertTrue(e.getCause() instanceof IllegalArgumentException);
        }
    }

    @Test
    void renderingIsReusableAndDoesNotAccumulatePreviousDocuments() {
        Plots renderer = new Plots();
        renderer.render(PlotSpec.gprimeDist(distribution(), "deltaSNP", .1, .5));
        PlotSpec second = PlotSpec.qtlStats(qtl(), null, "nSNPs", false, false, false, false, .05);
        assertEquals(new Plots().render(second), renderer.render(second));
    }

    @Test
    void huePaletteMatchesRForArbitraryCardinalityNotJustTwo() {
        assertArrayEquals(new String[] { "#F8766D", "#00BA38", "#619CFF" }, PlotSpec.huePalette(3));
        assertArrayEquals(new String[] { "#F8766D", "#A3A500", "#00BF7D", "#00B0F6", "#E76BF3" }, PlotSpec.huePalette(5));
        assertArrayEquals(new String[] { "#F8766D", "#B79F00", "#00BA38", "#00BFC4", "#619CFF", "#F564E3" }, PlotSpec.huePalette(6));
        assertArrayEquals(new String[] { "#F8766D", "#CD9600", "#7CAE00", "#00BE67", "#00BFC4", "#00A9FF", "#C77CFF", "#FF61CC" }, PlotSpec.huePalette(8));
    }
}
