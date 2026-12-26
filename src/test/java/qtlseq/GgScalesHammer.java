package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Random;

/**
 * Emits the differential corpus for GgScales: random ranges through
 * panelRange/extendedTicks/censor/minorBreaks/rFormat/formatGenomic, plus
 * the observed ggplot_build cases. Run R against the same corpus with
 * verify/r/ggscales_ref.R and compare with diff_ggscales.py.
 */
public class GgScalesHammer {
    public static void main(String[] a) throws Exception {
        Random rng = new Random(4242);
        StringBuilder sb = new StringBuilder(1 << 20);
        // random ranges (log-uniform magnitudes, both signs)
        for (int i = 0; i < 3000; i++) {
            double lo = (rng.nextDouble() - 0.5) * Math.pow(10, rng.nextInt(14) - 4);
            double hi = lo + Math.pow(10, rng.nextInt(10) - 2) * (1 + rng.nextDouble() * 100);
            if (rng.nextInt(10) == 0) {
                hi = lo; // zero-width
            }
            emit(sb, lo, hi, null);
        }
        // the real corpora cases (decimal exact from R dumps)
        emit(sb, 0, 4.390656, null);
        emit(sb, 0, 751.25, null);
        emit(sb, -0.55, 0.55, null);
        emit(sb, 87.098, 236.09, null);
        // format_genomic corpus
        StringBuilder fg = new StringBuilder();
        double[][] fgCases = {
                { 0, 1e6, 2e6, 3e6 },
                { 0, 1, 2, 3, 4 },
                { 500, 1000, 1500, 2000 },
                { 1e7, 2.5e7, 5e8, 1e9 },
                { 0, 12345, 999999, 1000000, 123456789 },
                { -5, 0.5, 10, 999.5, 1000, 100000 },
                // half-even rounding of round(x, 1): exact .x5 ties, both signs
                { 1.25, 1.75, 2.25, 2.75, -1.25, -1.75, -2.25, -2.75, 0.15, 0.25, 0.35, 0.45 },
                { 1234.5, 1235.5, 0.05, 0.15, 0.25, 0.35, -0.05, -0.15 },
                // the prefix boundaries of findInterval
                { 999.95, 999.949, 999999.5, 999999.4, 1000000, 1000000.5, 5e6 + 5e5, 5e6 + 4e5 },
                // mixed magnitudes in one vector: the common decimal count
                { 0, 0.1, 1.25, 1234.5, 1234567, 1e9 },
        };
        // random magnitudes, deterministic
        Random r = new Random(777);
        for (int k = 0; k < 60; k++) {
            double[] c = new double[6];
            for (int j = 0; j < c.length; j++) {
                c[j] = (r.nextDouble() - 0.5) * Math.pow(10, r.nextInt(10));
            }
            fgCases = java.util.Arrays.copyOf(fgCases, fgCases.length + 1);
            fgCases[fgCases.length - 1] = c;
        }
        for (double[] c : fgCases) {
            StringBuilder row = new StringBuilder("FG\t");
            for (double v : c) {
                row.append(doubleHex(v)).append(' ');
            }
            fg.append(row).append('\n');
            sb.append(row).append('\n');
            // the port's labels for the row, compared with QTLseqr:::format_genomic
            sb.append("FGOUT");
            for (String s : qtlseq.analysis.GgScales.formatGenomic(c)) {
                sb.append('\t').append(s == null ? "<NA>" : s);
            }
            sb.append('\n');
        }
        Files.write(Paths.get(a[0]), sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        System.out.println("HAMMER_CORPUS_DONE");
    }

    private static void emit(StringBuilder sb, double lo, double hi,
            double[] explicitBreaks) {
        sb.append("CASE\t").append(doubleHex(lo)).append('\t').append(doubleHex(hi)).append('\n');
        double[] pr = qtlseq.analysis.GgScales.panelRange(lo, hi);
        sb.append("PR\t").append(doubleHex(pr[0])).append('\t').append(doubleHex(pr[1])).append('\n');
        double[] br = explicitBreaks != null ? explicitBreaks
                : qtlseq.analysis.GgScales.extendedTicks(pr[0], pr[1], 5);
        for (double v : br) {
            sb.append("B\t").append(doubleHex(v)).append('\n');
        }
        sb.append("BEND\n");
        double[] cen = qtlseq.analysis.GgScales.censor(br, pr[0], pr[1]);
        double[] majors = new double[cen.length];
        int m = 0;
        for (double v : cen) {
            if (!Double.isNaN(v)) {
                majors[m++] = v;
            }
        }
        double[] minors = qtlseq.analysis.GgScales.minorBreaks(
                java.util.Arrays.copyOf(majors, m), pr[0], pr[1]);
        for (double v : minors) {
            sb.append("M\t").append(doubleHex(v)).append('\n');
        }
        sb.append("MEND\n");
        String[] labels = qtlseq.analysis.GgScales.rFormat(cen);
        sb.append("L");
        for (String s : labels) {
            sb.append('\t').append(s == null ? "<NA>" : s);
        }
        sb.append('\n');
    }

    private static String doubleHex(double v) {
        return Double.toHexString(v);
    }
}
