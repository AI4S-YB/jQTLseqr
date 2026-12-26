package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import qtlseq.analysis.Plots;
import qtlseq.io.DataFrame;

/**
 * plotQTLStats' scaleChroms: TRUE (upstream default) sizes the chromosome
 * panels by their x ranges (facet_grid space = "free_x"); FALSE draws them
 * all equally wide. The x scales stay free in both cases.
 */
class PlotFacetWidthTest {

    private static DataFrame twoChromosomes() {
        int n = 110;
        DataFrame df = new DataFrame(n);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, n);
        int[] pos = new int[n];
        int[] nSnps = new int[n];
        for (int i = 0; i < n; i++) {
            boolean first = i < 100;
            chrom.strings[i] = first ? "Chr1" : "Chr2";
            pos[i] = first ? 1000 * (i + 1) : 1000 * (i - 99);
            nSnps[i] = 5;
        }
        df.put("CHROM", chrom);
        df.putInt("POS", pos);
        df.putInt("nSNPs", nSnps);
        return df;
    }

    /** Pixel widths of the facet strips (one per chromosome panel, in order). */
    private static List<Double> stripWidths(String svg) {
        List<Double> out = new ArrayList<>();
        Matcher m = Pattern.compile("<rect x=\"[^\"]*\" y=\"[^\"]*\" width=\"([^\"]*)\" height=\"18(?:\\.0)?\"")
                .matcher(svg);
        while (m.find()) {
            out.add(Double.parseDouble(m.group(1)));
        }
        return out;
    }

    @Test
    void scaleChromsSizesPanelsByTheirRange() {
        List<Double> w = stripWidths(new Plots().qtlStats(twoChromosomes(), null, "nSNPs", true, true, false, false, 0.05));
        assertEquals(2, w.size(), "one strip per chromosome");
        double ratio = w.get(0) / w.get(1);
        assertTrue(ratio > 8 && ratio < 12, "Chr1 (100 positions) against Chr2 (10): ratio " + ratio);
    }

    @Test
    void equalChromsDrawsPanelsEquallyWide() {
        List<Double> w = stripWidths(new Plots().qtlStats(twoChromosomes(), null, "nSNPs", false, true, false, false, 0.05));
        assertEquals(2, w.size());
        assertEquals(w.get(0), w.get(1), 1e-9, "equal panel widths");
    }
}
