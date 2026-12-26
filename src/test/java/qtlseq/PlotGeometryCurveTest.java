package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.Plots;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.rmath.GlibcLogExp;

/**
 * M4 leftovers, pinned to the WSL R 4.1.2 baseline: (1) the null-curve's
 * 101 dlnorm points match raw-bit - nmath dnorm multiplies
 * (M_1_SQRT_2PI * exp(-z^2/2)) THEN divides by (x*sd); the port's
 * divide-first form shifted 26 of 101 points; (2) histogram bars never
 * carry a negative pixel width (binwidth 0.001 shrank bins below the old
 * unconditional 0.8px inset, producing width=-0.62 rects).
 */
class PlotGeometryCurveTest {

    @TempDir
    Path tmp;

    @Test
    void nullCurveMatchesRBitForBitAtAll101Points() throws IOException {
        // baseline inputs mirror verify/.../curve_ref.R: Gprime=(.1,.2,.7,1,2,3)
        double[] g = {0.1, 0.2, 0.7, 1, 2, 3};
        double med = qtlseq.rstats.RStats.median(g, false);
        double mode = qtlseq.analysis.GFunctions.hsm(g, 0.5);
        double muE = GlibcLogExp.log(med);
        double varE = Math.abs(muE - GlibcLogExp.log(mode));
        double sdE = Math.sqrt(varE);
        double[] ys = Plots.nullCurvePoints(0, 4, muE, sdE, g.length, 0.5);

        List<String> lines = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream("/r-curve101.txt");
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.ISO_8859_1))) {
            String line;
            while ((line = br.readLine()) != null && !line.isEmpty()) {
                lines.add(line);
            }
        }
        assertEquals(101, lines.size(), "baseline row count");
        int bad = 0;
        StringBuilder report = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            String[] t = lines.get(i).split("\t");
            double rx = Double.parseDouble(t[0]);
            double ry = Double.parseDouble(t[1]);
            // xs use seq(lo,hi,length.out=101): same construction both sides
            double xv = 0 + 4.0 / 100.0 * i;
            if (Double.compare(rx, xv) != 0
                    || Double.doubleToRawLongBits(ys[i])
                            != Double.doubleToRawLongBits(ry)) {
                bad++;
                if (report.length() < 200) {
                    report.append(String.format("pt %d: r=%s j=%s%n", i,
                            Double.toHexString(ry), Double.toHexString(ys[i])));
                }
            }
        }
        assertEquals(0, bad, () -> report.toString());
    }

    @Test
    void narrowBinsNeverProduceNegativeBarWidths() throws IOException {
        // Gprime cluster spanning ~0.1..0.3 with binwidth 0.001 -> 200 bins
        // over a ~800px panel: ~4px bins, far below the old 0.8px inset
        DataFrame df = new DataFrame(6);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, 6);
        DataFrame.Column delta = new DataFrame.Column(DataFrame.Type.DOUBLE, 6);
        double[] g = {0.10, 0.12, 0.14, 0.16, 0.20, 0.28};
        for (int i = 0; i < 6; i++) {
            chrom.strings[i] = "chr1";
            delta.doubles[i] = 0.0; // deltaSNP filter keeps every row
        }
        df.put("CHROM", chrom);
        DataFrame.Column pos = new DataFrame.Column(DataFrame.Type.INT, 6);
        for (int i = 0; i < 6; i++) {
            pos.ints[i] = 100 + i;
        }
        df.put("POS", pos);
        DataFrame.Column gp = new DataFrame.Column(DataFrame.Type.DOUBLE, 6);
        System.arraycopy(g, 0, gp.doubles, 0, 6);
        df.put("Gprime", gp);
        df.put("deltaSNP", delta);

        String svg = new Plots().gprimeDist(df, "deltaSNP", 0.1, 0.001);
        Path out = tmp.resolve("narrow.svg");
        java.nio.file.Files.write(out,
                svg.getBytes(StandardCharsets.ISO_8859_1));
        Pattern w = Pattern.compile("width=\"(-?[0-9.]+)\"");
        Matcher m = w.matcher(svg);
        int bars = 0;
        while (m.find()) {
            double v = Double.parseDouble(m.group(1));
            // the legend/background rects are positive; only bars could go
            // negative before the fix
            assertTrue(v >= 0, () -> "rect width " + v + " is negative");
            bars++;
        }
        assertTrue(bars > 0, "the histogram drew bars");
    }
}
