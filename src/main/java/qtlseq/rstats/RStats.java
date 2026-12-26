package qtlseq.rstats;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * The R Core Team's R is distributed under GPL-2.0-or-later, which permits
 * distributing this port as part of a GPL-3.0-only work.
 *
 * Port of R 4.1.2's summary.c (mean / median / mad / quantile) and sort
 * routines.
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import qtlseq.rformat.X87;

/**
 * Base/stats primitives with R-exact arithmetic semantics.
 *
 * Key points:
 * - R's sum()/mean()/rowSums() accumulate in C long double (x87 80-bit on
 *   x86-64); median()'s even-n case takes mean() of the two middle values.
 *   Those are emulated with {@link X87}.
 * - quantile type 7 replicates the exact expression order of stats::quantile.
 * - p.adjust("BH") replicates order/cummin/pmin ordering of stats::p.adjust.
 */
public final class RStats {

    // ------------------------------------------------------------------
    // median / mad
    // ------------------------------------------------------------------

    /** median(x, na.rm) for doubles; NaN is NA-like for is.na(). */
    public static double median(double[] x, boolean[] na, boolean naRm) {
        int n = x.length;
        double[] v = new double[n];
        int m = 0;
        boolean anyNa = false;
        for (int i = 0; i < n; i++) {
            if (na != null && na[i]) {
                anyNa = true;
            } else if (Double.isNaN(x[i])) {
                anyNa = true; // is.na(NaN) is TRUE
            } else {
                v[m++] = x[i];
            }
        }
        if (anyNa && !naRm) {
            return Double.NaN; // R returns NA_real_ (x[NA_integer_])
        }
        if (!anyNa) {
            m = n;
            v = Arrays.copyOf(x, n);
        }
        if (m == 0) {
            return Double.NaN;
        }
        Arrays.sort(v, 0, m);
        int half = (m + 1) / 2;
        if (m % 2 == 1) {
            return v[half - 1];
        }
        // mean of two middle values: LDOUBLE accumulation then /n in long double
        return mean(v, half - 1, 2);
    }

    public static double median(double[] x, boolean naRm) {
        return median(x, null, naRm);
    }

    /** stats::mad(x, center=median(x), constant, na.rm) with low=high=FALSE. */
    public static double mad(double[] x, boolean[] na, double constant) {
        int n = x.length;
        double[] v = new double[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            if (na == null || !na[i]) {
                if (!Double.isNaN(x[i])) {
                    v[m++] = x[i];
                }
            }
        }
        if (m == 0) {
            return Double.NaN; // median of empty -> NA; constant * NA -> NA
        }
        double[] vv = Arrays.copyOf(v, m);
        double center = median(vv, false);
        if (Double.isNaN(center)) {
            return Double.NaN;
        }
        double[] absdev = new double[m];
        for (int i = 0; i < m; i++) {
            absdev[i] = Math.abs(vv[i] - center);
        }
        return constant * median(absdev, false);
    }

    // ------------------------------------------------------------------
    // mean / sum / rowSums (LDOUBLE)
    // ------------------------------------------------------------------

    /**
     * R 4.1.2 mean() for doubles - a faithful port of real_mean()
     * (src/main/summary.c): LDOUBLE accumulate, divide by n, then a SECOND
     * residual pass {@code t += (x[k] - s); s += t/n} when the first-pass
     * mean is finite; when the LDOUBLE sum itself exceeds the double range
     * R restarts with {@code s += x[k]/n} and, if that mean is finite,
     * corrects with {@code t += (x[k] - s)/n; s += t}. Non-finite inputs
     * follow IEEE in LDOUBLE (NaN propagates; +Inf wins unless cancelled by
     * -Inf, which yields NaN). Verified bit-for-bit against R 4.1.2 on the
     * case_600025 Chr1/qtl25 region (64 values) and cancellation vectors
     * (verify/out/audit-20261116; MeanFidelityTest).
     */
    public static double mean(double[] x, int from, int len) {
        if (len == 0) {
            return Double.NaN; // R: mean(numeric(0)) is NA, not an error
        }
        boolean anyNaN = false;
        boolean posInf = false;
        boolean negInf = false;
        for (int i = from; i < from + len; i++) {
            double v = x[i];
            if (Double.isNaN(v)) {
                anyNaN = true;
            } else if (v == Double.POSITIVE_INFINITY) {
                posInf = true;
            } else if (v == Double.NEGATIVE_INFINITY) {
                negInf = true;
            }
        }
        if (anyNaN || (posInf && negInf)) {
            return Double.NaN;
        }
        if (posInf) {
            return Double.POSITIVE_INFINITY;
        }
        if (negInf) {
            return Double.NEGATIVE_INFINITY;
        }
        X87 n = X87.of((double) len); // exact (len <= 2^53)
        X87 s = X87.zero();
        for (int i = from; i < from + len; i++) {
            s = s.add(x[i]);
        }
        // finite_s = R_FINITE((double) s): the LDOUBLE sum may exceed DBL_MAX
        boolean finiteS = !(s.greaterThanDoubleMax() || s.lessThanMinusDoubleMax());
        if (finiteS) {
            s = s.divide(n);
        } else {
            s = X87.zero();
            for (int i = from; i < from + len; i++) {
                s = s.add(X87.of(x[i]).divide(n));
            }
        }
        if (finiteS && Double.isFinite(s.toDouble())) {
            X87 t = X87.zero();
            for (int i = from; i < from + len; i++) {
                t = t.add(X87.of(x[i]).subtract(s));
            }
            s = s.add(t.divide(n));
        } else if (Double.isFinite(s.toDouble())) {
            X87 t = X87.zero();
            for (int i = from; i < from + len; i++) {
                t = t.add(X87.of(x[i]).subtract(s).divide(n));
            }
            s = s.add(t);
        }
        return s.toDouble();
    }

    public static double mean(double[] x) {
        return mean(x, 0, x.length);
    }

    /** R sum() including the DBL_MAX clamping of summary.c rsum();
     * non-finite inputs follow IEEE like R's LDOUBLE accumulation. */
    public static double sum(double[] x) {
        boolean anyNaN = false;
        boolean posInf = false;
        boolean negInf = false;
        for (double v : x) {
            if (Double.isNaN(v)) {
                anyNaN = true;
            } else if (v == Double.POSITIVE_INFINITY) {
                posInf = true;
            } else if (v == Double.NEGATIVE_INFINITY) {
                negInf = true;
            }
        }
        if (anyNaN || (posInf && negInf)) {
            return Double.NaN;
        }
        if (posInf) {
            return Double.POSITIVE_INFINITY;
        }
        if (negInf) {
            return Double.NEGATIVE_INFINITY;
        }
        X87 s = X87.zero();
        for (double v : x) {
            s = s.add(v);
        }
        if (s.greaterThanDoubleMax()) {
            return Double.POSITIVE_INFINITY;
        }
        if (s.lessThanMinusDoubleMax()) {
            return Double.NEGATIVE_INFINITY;
        }
        return s.toDouble();
    }

    /**
     * rowSums over a n x 4 row-major matrix (getG path), LDOUBLE, column
     * order. Terms may be Inf/NaN (zero-count SNPs); X87 cannot hold those,
     * so such rows fall back to plain IEEE left-to-right summation, which
     * matches the C LDOUBLE behaviour for non-finite operands.
     */
    public static double[] rowSums4(double[][] rows) {
        double[] out = new double[rows.length];
        for (int r = 0; r < rows.length; r++) {
            boolean finite = true;
            for (double v : rows[r]) {
                if (Double.isInfinite(v) || Double.isNaN(v)) {
                    finite = false;
                    break;
                }
            }
            if (finite) {
                X87 s = X87.zero();
                for (double v : rows[r]) {
                    s = s.add(v);
                }
                out[r] = s.toDouble();
            } else {
                double s = 0.0;
                for (double v : rows[r]) {
                    s += v; // IEEE: NaN wins over Inf, Inf+finite=Inf
                }
                out[r] = s;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // quantile type 7
    // ------------------------------------------------------------------

    /** stats::quantile(x, probs, type=7) (na.rm=FALSE; NA input raises in R). */
    public static double[] quantileType7(double[] xIn, double[] probs) {
        // quantile(numeric(0), probs) returns NA for every prob (no error)
        if (xIn.length == 0) {
            double[] out = new double[probs.length];
            java.util.Arrays.fill(out, Double.NaN);
            return out;
        }
        for (double v : xIn) {
            if (Double.isNaN(v)) {
                throw new IllegalStateException(
                        "missing values and NaN's not allowed if 'na.rm' is FALSE");
            }
        }
        int n = xIn.length;
        double[] x = Arrays.copyOf(xIn, n);
        Arrays.sort(x);
        double[] out = new double[probs.length];
        for (int j = 0; j < probs.length; j++) {
            // R 1-based: index = 1 + (n-1)p; lo = floor(index); hi = ceil(index)
            double index = 1 + (double) Math.max(n - 1, 0) * probs[j];
            int lo1 = (int) Math.floor(index);
            int hi1 = (int) Math.ceil(index);
            double qs = x[lo1 - 1];
            if (index > lo1 && x[hi1 - 1] != qs) {
                double h = index - lo1;
                qs = (1 - h) * qs + h * x[hi1 - 1];
            }
            out[j] = qs;
        }
        return out;
    }

    // ------------------------------------------------------------------
    // cummin / p.adjust
    // ------------------------------------------------------------------

    /** R cummin(): NaN values propagate as "smaller than everything". */
    public static double[] cummin(double[] x) {
        double[] out = new double[x.length];
        double r = Double.POSITIVE_INFINITY;
        boolean rIsNan = false;
        for (int i = 0; i < x.length; i++) {
            if (Double.isNaN(x[i]) || rIsNan) {
                r = x[i];
                rIsNan = Double.isNaN(r);
            } else if (x[i] < r) {
                r = x[i];
            }
            out[i] = r;
        }
        return out;
    }

    /**
     * stats::p.adjust(p, "BH"):
     *   o <- order(p, decreasing = TRUE); ro <- order(o); i <- n:1L
     *   pmin(1, cummin(n / i * p[o]))[ro]
     */
    public static double[] pAdjustBH(double[] pIn) {
        // stats::p.adjust BH: NA/NaN values are dropped first (p <- p[nna]),
        // the arithmetic runs on the lp = #non-NA values with i <- lp:1L but
        // n kept at the original length; NA positions stay NA in the output.
        int n = pIn.length;
        double[] out = new double[n];
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(pIn[i])) {
                out[i] = Double.NaN;
            } else {
                ok.add(i);
            }
        }
        int lp = ok.size();
        if (lp <= 1) {
            for (int idx : ok) {
                out[idx] = pMin1(pIn[idx]);
            }
            return out;
        }
        // o = order(p, decreasing = TRUE) over non-NA, stable
        Integer[] oBoxed = new Integer[lp];
        for (int i = 0; i < lp; i++) {
            oBoxed[i] = ok.get(i);
        }
        final double[] pp = pIn;
        Arrays.sort(oBoxed, (a, b) -> {
            int c = Double.compare(pp[b], pp[a]); // decreasing
            if (c != 0) {
                return c;
            }
            return Integer.compare(a, b); // stable
        });
        int[] o = new int[lp];
        for (int i = 0; i < lp; i++) {
            o[i] = oBoxed[i];
        }
        int[] ro = new int[n];
        for (int i = 0; i < lp; i++) {
            ro[o[i]] = i;
        }
        // pmin(1, cummin(n / i * p[o]))[ro], i <- lp:1L
        double r = Double.POSITIVE_INFINITY;
        boolean rIsNan = false;
        for (int k = 0; k < lp; k++) {
            double iVal = (double) (lp - k);
            double v = pMin1((double) lp / iVal * pp[o[k]]);
            if (Double.isNaN(v) || rIsNan) {
                r = v;
                rIsNan = Double.isNaN(r);
            } else if (v < r) {
                r = v;
            }
            out[o[k]] = r;
        }
        return out;
    }

    private static double cumminStep(int k, double v) {
        return v; // cummin applied in the loop above
    }

    private static double pMin1(double v) {
        if (Double.isNaN(v)) {
            return Double.NaN; // pmin(1, NaN) = NaN
        }
        return Math.min(1.0, v);
    }

    // ------------------------------------------------------------------
    // sort
    // ------------------------------------------------------------------

    /** R sort() for doubles (multiset semantics; NaNs last, like sort(na.last=TRUE)). */
    public static double[] sortDoubles(double[] x) {
        double[] v = Arrays.copyOf(x, x.length);
        Arrays.sort(v);
        return v;
    }

    /** R max(): NaN/NA propagate. */
    public static double maxDoubles(double[] x) {
        double mx = Double.NEGATIVE_INFINITY;
        for (double v : x) {
            if (Double.isNaN(v)) {
                return Double.NaN;
            }
            if (v > mx) {
                mx = v;
            }
        }
        return mx;
    }

    /** R min(). */
    public static double minDoubles(double[] x) {
        double mn = Double.POSITIVE_INFINITY;
        for (double v : x) {
            if (Double.isNaN(v)) {
                return Double.NaN;
            }
            if (v < mn) {
                mn = v;
            }
        }
        return mn;
    }

    /**
     * R sd(): stats::var -> cov.c cov_complete1: MEAN(x) (LDOUBLE), then
     * LDOUBLE accumulation of (x-xm)^2, var = (double)(sum/n1) with the
     * division in long double, sd = sqrt(var).
     */
    public static double sd(double[] x) {
        if (x.length <= 1) {
            return Double.NaN;
        }
        // cov.c MEAN + cov_complete1 variance, all arithmetic in 80-bit
        // (LDOUBLE): differences, products and divisions keep 64-bit mantissas.
        int nobs = x.length;
        X87 sum = X87.zero();
        for (double v : x) {
            sum = sum.add(v);
        }
        X87 tmp = sum.divide((double) nobs);
        X87 sum2 = X87.zero();
        for (double v : x) {
            sum2 = sum2.add(X87.of(v).subtract(tmp));
        }
        tmp = tmp.add(sum2.divide((double) nobs));
        X87 s2 = X87.zero();
        for (double v : x) {
            X87 d = X87.of(v).subtract(tmp);
            s2 = s2.add(d.multiply(d));
        }
        double var = s2.divide((double) (nobs - 1)).toDouble();
        return Math.sqrt(var);
    }

    private RStats() {
    }
}
