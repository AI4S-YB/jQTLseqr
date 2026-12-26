package qtlseq.rmath;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * The R Core Team's R is distributed under GPL-2.0-or-later, which permits
 * distributing this port as part of a GPL-3.0-only work.
 *
 * Port of the decimal branch of R_strtod5 (R 4.1.2, src/main/util.c), the
 * conversion behind as.numeric() on character data.
 */

import java.math.BigInteger;

/**
 * Port of the decimal branch of R_strtod5 (R 4.1.2, src/main/util.c): the
 * conversion behind as.numeric() on character data. R accumulates the digits
 * into an x87 80-bit long double (64-bit significand), then scales by powers
 * of ten through repeated squaring in that same type, and only the final
 * value is rounded to double. Every one of those steps rounds, so the result
 * is not the correctly rounded decimal: it differs from Double.parseDouble by
 * one ulp on a small share of long / large-exponent inputs, and callers that
 * must reproduce R bit for bit need exactly this sequence.
 *
 * The 80-bit type is emulated with exact integers (one round-to-nearest-even
 * per operation, as the x87 instructions do); nothing here depends on the
 * host FPU.
 */
public final class RStrtod {

    /** 64-bit significand, exponent range of the x87 extended type. */
    private static final int EXT_PREC = 64;
    private static final int EXT_EMIN = -16382;
    private static final int EXT_EMAX = 16383;
    private static final int EXT_SUBNORMAL_LSB = -16445;
    /** 53-bit significand, exponent range of IEEE binary64. */
    private static final int DBL_PREC = 53;
    private static final int DBL_EMIN = -1022;
    private static final int DBL_SUBNORMAL_LSB = -1074;

    /** R's MAX_EXPONENT_PREFIX: longer exponents keep growing only below this. */
    private static final int MAX_EXPONENT_PREFIX = 9999;

    private static final Ext TEN = Ext.of(BigInteger.TEN);
    private static final Ext ONE = Ext.of(BigInteger.ONE);
    /** DBL_MAX = (2^53 - 1) * 2^971 exactly. */
    private static final Ext DBL_MAX = new Ext(BigInteger.ONE.shiftLeft(53).subtract(BigInteger.ONE),
            971);

    private RStrtod() {
    }

    /**
     * Converts a decimal token exactly like R_strtod5(str, NULL, '.', FALSE,
     * FALSE) on the x86-64 baseline. TOKEN must be a complete decimal number
     * (optional sign, digits with optional fraction and exponent); anything
     * else yields NaN, which is what R turns into NA.
     */
    public static double parse(String token) {
        int p = 0;
        int n = token.length();
        int sign = 1;
        if (p < n && (token.charAt(p) == '+' || token.charAt(p) == '-')) {
            if (token.charAt(p) == '-') {
                sign = -1;
            }
            p++;
        }
        Ext ans = Ext.ZERO;
        int ndigits = 0;
        int expn = 0;
        for (; p < n && isDigit(token.charAt(p)); p++, ndigits++) {
            ans = ans.timesTenPlus(token.charAt(p) - '0');
        }
        if (p < n && token.charAt(p) == '.') {
            for (p++; p < n && isDigit(token.charAt(p)); p++, ndigits++, expn--) {
                ans = ans.timesTenPlus(token.charAt(p) - '0');
            }
        }
        if (ndigits == 0) {
            return Double.NaN;
        }
        if (p < n && (token.charAt(p) == 'e' || token.charAt(p) == 'E')) {
            p++;
            int expsign = 1;
            if (p < n && (token.charAt(p) == '+' || token.charAt(p) == '-')) {
                if (token.charAt(p) == '-') {
                    expsign = -1;
                }
                p++;
            }
            int en = 0;
            for (; p < n && isDigit(token.charAt(p)); p++) {
                en = en < MAX_EXPONENT_PREFIX ? en * 10 + (token.charAt(p) - '0') : en;
            }
            expn += expsign * en;
        }
        if (p != n) {
            // trailing garbage: R stops here and still converts the prefix,
            // but the number scanner never hands us such a token
            return Double.NaN;
        }

        /* avoid unnecessary underflow for large negative exponents */
        if (expn + ndigits < -300) {
            for (int i = 0; i < ndigits; i++) {
                ans = ans.divide(TEN);
            }
            expn += ndigits;
        }
        Ext p10 = TEN;
        Ext fac = ONE;
        if (expn < -307) { /* use underflow, not overflow */
            for (int k = -expn; k != 0; k >>= 1, p10 = p10.multiply(p10)) {
                if ((k & 1) != 0) {
                    fac = fac.divide(p10);
                }
            }
            ans = ans.multiply(fac);
        } else if (expn < 0) {
            for (int k = -expn; k != 0; k >>= 1, p10 = p10.multiply(p10)) {
                if ((k & 1) != 0) {
                    fac = fac.multiply(p10);
                }
            }
            ans = ans.divide(fac);
        } else if (!ans.isZero()) { /* allow big exponents on 0, e.g. 0E4933 */
            for (int k = expn; k != 0; k >>= 1, p10 = p10.multiply(p10)) {
                if ((k & 1) != 0) {
                    fac = fac.multiply(p10);
                }
            }
            ans = ans.multiply(fac);
        }

        /* explicit overflow to infinity */
        if (ans.isInfinite() || ans.compareTo(DBL_MAX) > 0) {
            return sign > 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        }
        double d = ans.toDouble();
        return sign > 0 ? d : -d;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /**
     * Non-negative x87 extended value: magnitude m * 2^e with m either 0, a
     * 64-bit normalized significand, or a shorter subnormal whose least
     * significant bit sits at 2^-16445; infinite when m is null.
     */
    private static final class Ext {
        static final Ext ZERO = new Ext(BigInteger.ZERO, 0);
        static final Ext INF = new Ext(null, 0);

        final BigInteger m;
        final int e;

        private Ext(BigInteger m, int e) {
            this.m = m;
            this.e = e;
        }

        static Ext of(BigInteger exact) {
            return round(exact, 0, EXT_PREC, EXT_EMIN, EXT_EMAX, EXT_SUBNORMAL_LSB);
        }

        boolean isZero() {
            return m != null && m.signum() == 0;
        }

        boolean isInfinite() {
            return m == null;
        }

        /** ans = 10*ans + d as compiled: fmul (rounded), then fadd (rounded). */
        Ext timesTenPlus(int d) {
            Ext t = multiply(TEN);
            if (t.isInfinite()) {
                return t;
            }
            return addSmall(t, d);
        }

        private static Ext addSmall(Ext a, int d) {
            // both exact under a common LSB exponent, then one rounding
            int e = Math.min(a.e, 0);
            BigInteger sum = a.m.shiftLeft(a.e - e).add(BigInteger.valueOf(d).shiftLeft(-e));
            return round(sum, e, EXT_PREC, EXT_EMIN, EXT_EMAX, EXT_SUBNORMAL_LSB);
        }

        Ext multiply(Ext o) {
            if (isInfinite() || o.isInfinite()) {
                return INF;
            }
            return round(m.multiply(o.m), e + o.e, EXT_PREC, EXT_EMIN, EXT_EMAX,
                    EXT_SUBNORMAL_LSB);
        }

        Ext divide(Ext o) {
            if (isInfinite()) {
                return INF;
            }
            if (o.isInfinite()) {
                return ZERO;
            }
            if (isZero()) {
                return ZERO;
            }
            // exact quotient with at least 65 leading bits plus a remainder
            // for rounding (more when the dividend is shorter than the divisor)
            int k = EXT_PREC + 2 + Math.max(0, o.m.bitLength() - m.bitLength());
            BigInteger[] qr = m.shiftLeft(k).divideAndRemainder(o.m);
            BigInteger q = qr[0];
            // round to nearest even on the remainder
            int cmp = qr[1].shiftLeft(1).compareTo(o.m);
            if (cmp > 0 || (cmp == 0 && q.testBit(0))) {
                q = q.add(BigInteger.ONE);
            }
            return round(q, e - o.e - k, EXT_PREC, EXT_EMIN, EXT_EMAX, EXT_SUBNORMAL_LSB);
        }

        int compareTo(Ext o) {
            if (isInfinite()) {
                return 1;
            }
            int e = Math.min(this.e, o.e);
            return m.shiftLeft(this.e - e).compareTo(o.m.shiftLeft(o.e - e));
        }

        /** the (double) cast: one rounding to 53 bits, half-even. */
        double toDouble() {
            Ext r = round(m, e, DBL_PREC, DBL_EMIN, 2046, DBL_SUBNORMAL_LSB);
            if (r.isInfinite()) {
                return Double.POSITIVE_INFINITY;
            }
            if (r.isZero()) {
                return 0.0;
            }
            int bits = r.e + r.m.bitLength() - 1; // exponent of the leading bit
            long mag;
            if (bits >= DBL_EMIN) {
                mag = ((long) (bits + 1023) << 52) | r.m.shiftRight(r.m.bitLength() - 53)
                        .and(BigInteger.ONE.shiftLeft(52).subtract(BigInteger.ONE)).longValue();
            } else {
                mag = r.m.longValue(); // subnormal: value is m * 2^-1074
            }
            return Double.longBitsToDouble(mag);
        }

        /**
         * Rounds the exact non-negative value m * 2^e to a significand of
         * prec bits (subnormals keep their least significant bit at lsbMin),
         * half-even, saturating to infinity above eMax.
         */
        private static Ext round(BigInteger m, int e, int prec, int eMin, int eMax, int lsbMin) {
            if (m.signum() == 0) {
                return ZERO;
            }
            int len = m.bitLength();
            int top = e + len - 1;
            if (top > eMax) {
                return INF;
            }
            int shift = len - prec; // bits to drop; negative = pad (exact)
            if (top < eMin) {
                shift = Math.max(shift, lsbMin - e);
            }
            if (shift <= 0) {
                return new Ext(m.shiftLeft(-shift), e + shift);
            }
            BigInteger q = m.shiftRight(shift);
            BigInteger rem = m.subtract(q.shiftLeft(shift));
            BigInteger half = BigInteger.ONE.shiftLeft(shift - 1);
            int cmp = rem.compareTo(half);
            if (cmp > 0 || (cmp == 0 && q.testBit(0))) {
                q = q.add(BigInteger.ONE);
            }
            e += shift;
            if (q.bitLength() > prec) {
                // carry out: one more half-even step, the dropped bit is the low bit
                boolean dropped = q.testBit(0);
                q = q.shiftRight(1);
                if (dropped && q.testBit(0)) {
                    q = q.add(BigInteger.ONE);
                }
                e++;
                if (e + q.bitLength() - 1 > eMax) {
                    return INF;
                }
            }
            return new Ext(q, e);
        }
    }
}
