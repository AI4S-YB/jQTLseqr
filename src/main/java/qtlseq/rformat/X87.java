package qtlseq.rformat;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * x87 80-bit arithmetic emulation written for the port, mirroring the long
 * double accumulations inside R (sum / mean / rowSums).
 */

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * Minimal x87 80-bit (64-bit significand) float emulation, used to mirror the
 * LDOUBLE (long double) accumulations inside R (sum/mean/rowSums/median-mean)
 * on x86-64 builds where long double is the x87 extended type.
 *
 * Values are held as exact BigDecimals; every operation rounds to a 64-bit
 * significand with round-half-even, matching x87 behaviour.
 */
public final class X87 {
    private static final int PREC_BITS = 64;
    private static final double LOG2_10 = 3.321928094887362347870319429489;

    /**
     * Exact decimal value; null while fastExact holds (materialized on
     * demand). Laziness keeps the fast add path allocation-free: X87 is
     * immutable, so racing idempotent assignments of equal objects are benign.
     */
    private volatile BigDecimal val;
    /**
     * Fast-exact tracking: when true, val is exactly representable as a
     * double (significand fits 53 bits) and equals fast. Lets add(double)
     * skip the BigDecimal work when the running sum stays exact in double -
     * provably identical results, because a sum exact in 53 bits is also
     * exact at x87's 64-bit significand width.
     */
    private final boolean fastExact;
    private final double fast;

    private X87(BigDecimal v) {
        this.val = v;
        this.fastExact = false;
        this.fast = 0.0;
    }

    private X87(BigDecimal v, double fast, boolean fastExact) {
        this.val = v;
        this.fast = fast;
        this.fastExact = fastExact;
    }

    /** the exact decimal value (materializes the lazy fast-path form). */
    private BigDecimal exact() {
        BigDecimal v = val;
        if (v == null) {
            v = new BigDecimal(fast);
            val = v;
        }
        return v;
    }

    public static X87 of(double d) {
        return new X87(null, d, true); // exact binary value
    }

    public static X87 zero() {
        return new X87(null, 0.0, true);
    }

    public X87 subtract(X87 o) {
        return new X87(roundTo64(exact().subtract(o.exact())));
    }

    public X87 add(X87 o) {
        return new X87(roundTo64(exact().add(o.exact())));
    }

    public X87 add(double d) {
        if (fastExact) {
            double a = fast;
            double s = a + d;
            if (!Double.isInfinite(s)) {
                // Fast2Sum (exact regardless of operand magnitudes):
                // err == 0 means the double addition was exact, hence the
                // identical result at x87's 64-bit significand width
                double err = Math.abs(a) >= Math.abs(d)
                        ? (a - s) + d
                        : (d - s) + a;
                if (err == 0.0) {
                    return new X87(null, s, true);
                }
            }
        }
        return add(of(d));
    }

    public X87 multiply(X87 o) {
        return new X87(roundTo64(exact().multiply(o.exact())));
    }

    public X87 divide(X87 o) {
        BigDecimal q = exact().divide(o.exact(), java.math.MathContext.DECIMAL128);
        return new X87(roundTo64(q));
    }

    public X87 divide(double d) {
        return divide(of(d));
    }

    public boolean isNegative() {
        return fastExact ? fast < 0 : exact().signum() < 0;
    }

    public boolean isNaN() {
        return false;
    }

    /** cast to double (round to nearest 53-bit, half-even). */
    public double toDouble() {
        return fastExact ? fast : val.doubleValue();
    }

    /** > DBL_MAX check mirroring R's sum clamp: if(s > DBL_MAX) Inf. */
    public boolean greaterThanDoubleMax() {
        return fastExact ? fast > Double.MAX_VALUE
                : exact().compareTo(new BigDecimal(Double.MAX_VALUE)) > 0;
    }

    public boolean lessThanMinusDoubleMax() {
        return fastExact ? fast < -Double.MAX_VALUE
                : exact().compareTo(new BigDecimal(-Double.MAX_VALUE)) < 0;
    }

    /**
     * 10^e as the C tbl[]/powl supply it: for |e| &lt;= 27 the value is the
     * DOUBLE literal 1eN converted to long double (tbl holds double literals;
     * the double rounding of 1e23..1e27 is preserved and matters). Beyond
     * that, powl(10,e) emulated as 10^e correctly rounded to 64-bit mantissa.
     * Memoized: X87 is immutable, so cached instances are shareable.
     */
    private static final java.util.concurrent.ConcurrentHashMap<Integer, X87> POW10_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static X87 pow10(int e) {
        if (e == 0) {
            return new X87(BigDecimal.ONE);
        }
        X87 cached = POW10_CACHE.get(e);
        if (cached != null) {
            return cached;
        }
        BigDecimal exact;
        if (Math.abs(e) <= 27) {
            exact = new BigDecimal(Double.parseDouble("1e" + e)); // exact double value
        } else if (e > 0) {
            exact = new BigDecimal(BigInteger.TEN.pow(e));
        } else {
            exact = new BigDecimal(BigInteger.ONE, -e);
        }
        X87 v = new X87(roundTo64(exact));
        POW10_CACHE.put(e, v);
        return v;
    }

    /** Memoized 10^e decimals for lessThanPow10. */
    private static final java.util.concurrent.ConcurrentHashMap<Integer, BigDecimal> P10_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public boolean lessThanPow10(int e) {
        BigDecimal cached = P10_CACHE.get(e);
        if (cached == null) {
            if (e >= 0) {
                cached = new BigDecimal(BigInteger.TEN.pow(e));
            } else {
                cached = new BigDecimal(BigInteger.ONE, -e);
            }
            P10_CACHE.put(e, cached);
        }
        return exact().compareTo(cached) < 0;
    }

    /** nearbyintl: round to nearest integral value, ties to even. */
    public long nearbyint() {
        return exact().setScale(0, RoundingMode.HALF_EVEN).longValueExact();
    }

    /** Round to m * 2^E with 2^63 <= m < 2^64, round-half-even (x87 normalize). */
    static BigDecimal roundTo64(BigDecimal v) {
        if (v.signum() == 0) {
            return BigDecimal.ZERO;
        }
        boolean negative = v.signum() < 0;
        BigDecimal a = v.abs();

        // e2 = floor(log2(a)); approximation can be off by one at boundaries
        BigInteger unscaled = a.unscaledValue();
        int scale = a.scale();
        double approx = (unscaled.bitLength() - 1) - scale * LOG2_10;
        int e2 = (int) Math.floor(approx);
        while (comparePow2(a, e2 + 1) >= 0) {
            e2++;
        }
        while (comparePow2(a, e2) < 0) {
            e2--;
        }
        // now 2^e2 <= a < 2^(e2+1)
        BigDecimal scaled = shiftPow2Exact(a, 63 - e2);
        BigInteger m = scaled.setScale(0, RoundingMode.HALF_EVEN).toBigInteger();
        // value = m * 2^(e2 - 63), exact decimal
        BigDecimal result = shiftPow2Exact(new BigDecimal(m), e2 - 63);
        return negative ? result.negate() : result;
    }

    /** Memoized 2^e / 5^e values for comparePow2 and shiftPow2Exact. */
    private static final java.util.concurrent.ConcurrentHashMap<Integer, BigDecimal> P2_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Integer, BigInteger> P5_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static BigDecimal pow2BigDecimal(int e) {
        BigDecimal cached = P2_CACHE.get(e);
        if (cached != null) {
            return cached;
        }
        BigDecimal p2 = e >= 0
                ? new BigDecimal(BigInteger.ONE.shiftLeft(e))
                : new BigDecimal(pow5BigInteger(-e), -e);
        P2_CACHE.put(e, p2);
        return p2;
    }

    static BigInteger pow5BigInteger(int k) {
        BigInteger cached = P5_CACHE.get(k);
        if (cached != null) {
            return cached;
        }
        BigInteger v = BigInteger.valueOf(5).pow(k);
        P5_CACHE.put(k, v);
        return v;
    }

    /** exact comparison: a vs 2^e (both finite decimals). */
    private static int comparePow2(BigDecimal a, int e) {
        return a.compareTo(pow2BigDecimal(e));
    }

    /** exact a * 2^k for finite-decimal a. */
    private static BigDecimal shiftPow2Exact(BigDecimal a, int k) {
        if (k >= 0) {
            if (k <= 62) {
                return a.multiply(BigDecimal.valueOf(1L << k));
            }
            return a.multiply(pow2BigDecimal(k));
        }
        int nk = -k;
        // a / 2^nk = a * 5^nk / 10^nk (exact finite decimal)
        BigInteger m5 = a.unscaledValue().multiply(pow5BigInteger(nk));
        int newScale = a.scale() + nk;
        return new BigDecimal(m5, newScale);
    }
}
