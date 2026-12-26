package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * ggplot2 3.3.5 (Copyright (c) 2020 ggplot2 authors), scales 1.1.1
 * (Copyright (c) 2010-2016 Hadley Wickham) and labeling 0.4.2
 * (Copyright (c) 2020 Justin Talbot) are MIT-licensed; the MIT notice is
 * reproduced in THIRD-PARTY-NOTICES.md. This port keeps the project's
 * GPL-3.0-only.
 *
 * Port of the axis-tick pipeline of ggplot2 3.3.5, scales 1.1.1 and labeling
 * 0.4.2 (censor/label_number/format_genomic, training and breaks, extended
 * and Welch callbacks).
 */

import qtlseq.rformat.RFormat;

/**
 * Bit-faithful port of the ggplot2 3.3.5 + scales 1.1.x + labeling tick
 * pipeline (verified against ggplot_build dumps of the installed R
 * packages):
 *
 * - panel range = get_limits() expanded by 5% of the width on both sides
 *   (expand_range4 with expansion(mult = 0.05); zero-width ranges use a
 *   width of 1, as scales::expand_range does);
 * - major breaks = labeling::extended(range, 5) with the package defaults
 *   Q = (1,5,2,2.5,4,3), w = (0.25,0.2,0.5,0.05), then censored to the
 *   panel range (out-of-range breaks become NA - they still occupy a
 *   label slot, exactly like ggplot);
 * - labels = R's format(x, trim = TRUE, justify = "left") over the whole
 *   censored vector: common decimal count across the finite values at 7
 *   significant digits (so (2, 2.5, 3) renders "2.0","2.5","3.0");
 * - minor breaks = scales::regular_minor_breaks(n = 2) over the major
 *   breaks without NA, extended to the panel range, then discarded
 *   outside it.
 *
 * plotQTLStats' x axis carries explicit breaks (seq(0, max(POS),
 * 10^floor(log10(max(POS))))) and format_genomic() labels; both ported
 * here as well.
 */
public final class GgScales {

    /** Panel range: limits +/- 5% of the width (zero width -> width 1). */
    public static double[] panelRange(double lo, double hi) {
        double width = zeroRange(lo, hi) ? 1.0 : hi - lo;
        double e = width * 0.05;
        return new double[] { lo - e, hi + e };
    }

    /** scales::zero_range, also shared with normalized coord projection. */
    static boolean zeroRange(double lo, double hi) {
        if (lo == hi) {
            return true;
        }
        double m = Math.min(Math.abs(lo), Math.abs(hi));
        if (m == 0) {
            return false;
        }
        return Math.abs((lo - hi) / m) < 1000 * 2.220446049250313e-16;
    }

    // ------------------------------------------------------------------
    // labeling::extended (Heckbert-style tick selection, package defaults)
    // ------------------------------------------------------------------

    private static final double[] Q = { 1, 5, 2, 2.5, 4, 3 };
    private static final double[] W = { 0.25, 0.2, 0.5, 0.05 };
    private static final double EPS = 2.220446049250313e-16 * 100;

    /** labeling::extended(dmin, dmax, m) with the package defaults. */
    public static double[] extendedTicks(double dmin, double dmax, int m) {
        // NaN/Inf ranges must never reach the scoring loops: the z-loop
        // advances only while 10^z < delta and NaN comparisons are false,
        // which hangs the caller (audit: constant/NaN inputs froze plots).
        // R never gets here - its scale training drops non-finite values.
        if (!Double.isFinite(dmin) || !Double.isFinite(dmax)) {
            return new double[0];
        }
        if (dmin > dmax) {
            double t = dmin;
            dmin = dmax;
            dmax = t;
        }
        if (dmax - dmin < EPS) {
            return seqLen(dmin, dmax, m);
        }
        if ((dmax - dmin) > Math.sqrt(1.7976931348623157e308)) {
            return seqLen(dmin, dmax, m);
        }
        int n = Q.length;
        double bestScore = -2;
        double bestLmin = 0, bestLmax = 0, bestLstep = 0;
        int j = 1;
        outer:
        while (true) {
            for (double q : Q) {
                double sm = simplicityMax(q, n, j);
                if ((W[0] * sm + W[1] + W[2] + W[3]) < bestScore) {
                    break outer;
                }
                int k = 2;
                while (true) {
                    double dm = densityMax(k, m);
                    if ((W[0] * sm + W[1] + W[2] * dm + W[3]) < bestScore) {
                        break;
                    }
                    double delta = (dmax - dmin) / (k + 1) / j / q;
                    // z = ceiling(log(delta, base = 10)): the smallest
                    // integer z with 10^z >= delta (exact, no libm)
                    int z = 0;
                    while (Math.pow(10.0, z) < delta) {
                        z++;
                    }
                    while (z > -400 && Math.pow(10.0, z - 1) >= delta) {
                        z--;
                    }
                    while (true) {
                        double step = j * q * Math.pow(10.0, z);
                        double cm = coverageMax(dmin, dmax, step * (k - 1));
                        if ((W[0] * sm + W[1] * cm + W[2] * dm + W[3]) < bestScore) {
                            break;
                        }
                        double minStart = Math.floor(dmax / step) * j - (k - 1) * j;
                        double maxStart = Math.ceil(dmin / step) * j;
                        if (minStart > maxStart) {
                            z++;
                            continue;
                        }
                        // R iterates start in min_start:max_start; the values
                        // themselves can exceed int range, so loop by count
                        long nIter = (long) (maxStart - minStart) + 1;
                        for (long idx = 0; idx < nIter; idx++) {
                            double start = minStart + idx;
                            double lmin = start * (step / j);
                            double lmax = lmin + step * (k - 1);
                            double lstep = step;
                            double s = simplicity(q, n, j, lmin, lmax, lstep);
                            double c = coverage(dmin, dmax, lmin, lmax);
                            double g = density(k, m, dmin, dmax, lmin, lmax);
                            double score = W[0] * s + W[1] * c + W[2] * g + W[3] * 1.0;
                            if (score > bestScore) {
                                bestScore = score;
                                bestLmin = lmin;
                                bestLmax = lmax;
                                bestLstep = lstep;
                            }
                        }
                        z++;
                    }
                    k++;
                }
            }
            j++;
        }
        // R's seq(from, to, by = lstep): n = as.integer((to-from)/by + 1e-10),
        // ticks = from + (0:n) * by - by is the ORIGINAL lstep, not a
        // recomputed quotient (that recomputation loses the exact bits)
        int nTicks = (int) ((bestLmax - bestLmin) / bestLstep + 1e-10);
        double[] out = new double[nTicks + 1];
        for (int i = 0; i <= nTicks; i++) {
            out[i] = bestLmin + bestLstep * i;
        }
        return out;
    }

    private static double[] seqLen(double from, double to, int len) {
        double[] out = new double[len];
        if (len == 1) {
            out[0] = from;
            return out;
        }
        double by = (to - from) / (len - 1);
        for (int i = 0; i < len; i++) {
            out[i] = from + by * i;
        }
        return out;
    }

    private static double simplicityMax(double q, int n, int j) {
        int i = 1;
        for (int t = 0; t < n; t++) {
            if (Q[t] == q) {
                i = t + 1;
                break;
            }
        }
        return 1 - (i - 1.0) / (n - 1) - j + 1;
    }

    private static double densityMax(int k, int m) {
        if (k >= m) {
            return 2 - (k - 1.0) / (m - 1);
        }
        return 1;
    }

    private static double coverageMax(double dmin, double dmax, double span) {
        double range = dmax - dmin;
        if (span > range) {
            double half = (span - range) / 2;
            return 1 - 0.5 * (half * half + half * half) / ((0.1 * range) * (0.1 * range));
        }
        return 1;
    }

    /** R's %% (floor-based modulo). */
    private static double rmod(double a, double b) {
        return a - Math.floor(a / b) * b;
    }

    private static double simplicity(double q, int n, int j, double lmin,
            double lmax, double lstep) {
        int i = 1;
        for (int t = 0; t < n; t++) {
            if (Q[t] == q) {
                i = t + 1;
                break;
            }
        }
        double v;
        if ((rmod(lmin, lstep) < EPS || lstep - rmod(lmin, lstep) < EPS)
                && lmin <= 0 && lmax >= 0) {
            v = 1;
        } else {
            v = 0;
        }
        return 1 - (i - 1.0) / (n - 1) - j + v;
    }

    private static double coverage(double dmin, double dmax, double lmin, double lmax) {
        double range = dmax - dmin;
        return 1 - 0.5 * ((dmax - lmax) * (dmax - lmax)
                + (dmin - lmin) * (dmin - lmin)) / ((0.1 * range) * (0.1 * range));
    }

    private static double density(int k, int m, double dmin, double dmax,
            double lmin, double lmax) {
        double r = (k - 1.0) / (lmax - lmin);
        double rt = (m - 1.0) / (Math.max(lmax, dmax) - Math.min(dmin, lmin));
        return 2 - Math.max(r / rt, rt / r);
    }

    // ------------------------------------------------------------------
    // censor + minor breaks
    // ------------------------------------------------------------------

    /** scales::censor(only.finite = FALSE): out-of-range -> NaN. */
    public static double[] censor(double[] b, double lo, double hi) {
        double[] out = new double[b.length];
        for (int i = 0; i < b.length; i++) {
            if (b[i] < lo || b[i] > hi) {
                out[i] = Double.NaN;
            } else {
                out[i] = b[i];
            }
        }
        return out;
    }

    /**
     * scales::regular_minor_breaks(n = 2) followed by discard outside the
     * panel range. major must already be NA-free.
     */
    public static double[] minorBreaks(double[] major, double lo, double hi) {
        if (major.length < 2) {
            return new double[0];
        }
        double[] b = major;
        double bd = b[1] - b[0];
        if (lo < b[0]) {
            double[] nb = new double[b.length + 1];
            nb[0] = b[0] - bd;
            System.arraycopy(b, 0, nb, 1, b.length);
            b = nb;
        }
        if (hi > b[b.length - 1]) {
            double[] nb = new double[b.length + 1];
            System.arraycopy(b, 0, nb, 0, b.length);
            nb[b.length] = b[b.length - 1] + bd;
            b = nb;
        }
        // seq_between(a, b) = seq(a, b, length.out = 3)[-3] = {a, midpoint}
        java.util.List<Double> out = new java.util.ArrayList<>();
        for (int i = 0; i + 1 < b.length; i++) {
            out.add(b[i]);
            out.add(b[i] + (b[i + 1] - b[i]) / 2);
        }
        out.add(b[b.length - 1]);
        double[] res = new double[out.size()];
        int m = 0;
        for (double v : out) {
            if (v >= lo && v <= hi) {
                res[m++] = v;
            }
        }
        double[] fin = new double[m];
        System.arraycopy(res, 0, fin, 0, m);
        return fin;
    }

    // ------------------------------------------------------------------
    // R format() over a numeric vector (common decimals, digits = 7)
    // ------------------------------------------------------------------

    /**
     * R's format(x, trim = TRUE) for the axis-label path at the default
     * 7 significant digits: one fixed/scientific decision and one decimal
     * count for the whole vector ({@link RFormat#formatVector}), trailing
     * zeros kept, NaN slots as null (the renderer skips them, like ggplot
     * drops NA breaks).
     */
    public static String[] rFormat(double[] x) {
        String[] f = RFormat.formatVector(x, 7);
        for (int i = 0; i < x.length; i++) {
            if (Double.isNaN(x[i])) {
                f[i] = null;
            }
        }
        return f;
    }

    /** Decimals of the 7-significant-digit rounding of v (0 for 0). */
    private static int decimals7Sig(double v) {
        if (v == 0) {
            return 0;
        }
        long[] me = sig7mantExp(v); // v = mant * 10^E (mant stripped, > 0)
        long mant = me[0];
        long e = me[1];
        if (e >= 0) {
            return 0;
        }
        return (int) -e;
    }

    /** v (7-sig rounded) = mant * 10^E with mant free of trailing zeros. */
    private static long[] sig7mantExp(double v) {
        double a = Math.abs(v);
        int exp10 = (int) Math.floor(Math.log10(a));
        long mant = Math.round(v / Math.pow(10.0, exp10 - 6));
        long e = exp10 - 6;
        // rounding carry into a new decade (9.9999995 -> 10.000000)
        if (Math.abs(mant) >= 10000000L) {
            mant /= 10;
            e += 1;
        }
        while (mant != 0 && mant % 10 == 0) {
            mant /= 10;
            e += 1;
        }
        return new long[] { mant, e };
    }

    /**
     * %.{d}f as glibc renders it: exact decimal expansion of the double,
     * round-half-even at the d-th decimal (Math.round is half-up, which
     * diverges from the C path on ties like -389028197.5).
     */
    private static String fixed(double v, int d) {
        return new java.math.BigDecimal(v).setScale(d,
                java.math.RoundingMode.HALF_EVEN).toPlainString();
    }

    // ------------------------------------------------------------------
    // format_genomic (upstream format_genomic.R)
    // ------------------------------------------------------------------

    /**
     * paste(format(round(x/limits[i], 1), trim = TRUE, scientific = FALSE))
     * with limits c(1, 1000, 1e6) and findInterval(|x|, limits); the
     * common-decimal rule applies to the divided vector (R format).
     */
    public static String[] formatGenomic(double[] x) {
        double[] limits = { 1, 1000, 1e6 };
        double[] div = new double[x.length];
        for (int i = 0; i < x.length; i++) {
            if (Double.isNaN(x[i])) {
                div[i] = Double.NaN;
                continue;
            }
            double a = Math.abs(x[i]);
            int idx = a < 1 ? 0 : a < 1000 ? 1 : a < 1e6 ? 2 : 3; // findInterval
            if (idx == 0) {
                idx = 1; // which(limits == 1)
            } else {
                idx = idx; // findInterval returns 1-based index i already
            }
            div[i] = round1(x[i] / limits[idx - 1]);
        }
        // R's format over the divided vector, but ALWAYS scientific = FALSE
        int common = 0;
        for (double v : div) {
            if (Double.isNaN(v)) {
                continue;
            }
            common = Math.max(common, decimals7SigFixed(v));
        }
        String[] out = new String[x.length];
        for (int i = 0; i < x.length; i++) {
            out[i] = Double.isNaN(div[i]) ? null : fixed(div[i], common);
        }
        return out;
    }

    /**
     * round(x, 1) with R's semantics: scale by 10, round-half-even
     * (nearbyintl), divide back. Math.round's half-up gave 1.25 -> 1.3
     * where R produces 1.2.
     */
    /**
     * R 4.1.2's round(x, 1) (nmath/fround.c): the scaled value x*10 is
     * rounded to the neighbouring multiples of 0.1 that double arithmetic
     * produces, and the nearer one wins - a tie goes to the even multiple.
     * That differs from exact half-even rounding of x*10: round(0.15, 1)
     * is 0.1 and round(0.35, 1) is 0.3 in R, 0.2 and 0.4 with exact
     * arithmetic, because the candidates 0.1 / 0.3 / 0.4 are themselves
     * rounded doubles.
     */
    private static double round1(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v) || v == 0.0) {
            return v;
        }
        double sgn = 1.0;
        double x = v;
        if (x < 0.0) {
            sgn = -1.0;
            x = -x;
        }
        double l10x = 0.30102999566398119521 * (0.5 + Math.getExponent(x)); // M_LOG10_2 * (0.5 + logb(x))
        if (l10x + 1 > 15) { // rounding to so many digits that none is needed
            return sgn * x;
        }
        double pow10 = 10.0;
        double x10 = x * pow10;
        double i10 = Math.floor(x10);
        double xd = i10 / pow10;
        double xu = Math.ceil(x10) / pow10;
        double du = xu - x;
        double dd = x - xd;
        return sgn * ((du < dd || (i10 % 2.0 == 1.0 && du == dd)) ? xu : xd);
    }

    private static int decimals7SigFixed(double v) {
        return decimals7Sig(v);
    }

    private GgScales() {
    }
}
