package qtlseq.rformat;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * The R Core Team's R is distributed under GPL-2.0-or-later, which permits
 * distributing this port as part of a GPL-3.0-only work.
 *
 * Port of R 4.1.2's number formatting (src/main/format.c, printutils.c and
 * coerce.c).
 */

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Port of R's as.character(&lt;double&gt;) formatting chain, R 4.3.2:
 *
 *   coerce.c:      R_print.digits = DBL_DIG (= 15); StringFromReal(x)
 *   printutils.c:  StringFromReal -> formatReal(&x,1,&w,&d,&e,0) -> EncodeRealDrop0
 *   format.c:      scientific() with the long-double (80-bit) branch
 *
 * The long-double steps are evaluated with exact scaled rounding. The common
 * paths run entirely on primitive longs: the scaling product and the fixed
 * notation's round(|x| * 10^d) fit a 128-bit (hi, lo) pair obtained via
 * Math.multiplyHigh, and in the fixed branch d = DIGITS - kpower by
 * construction, so round(|x| * 10^d) &lt; 10^17 always fits a long. BigInteger
 * remains only on rare paths (|x| &gt;= 1e14 scaling divide, E notation,
 * |exponent| &gt; 27 powers of ten). The multiplication paths are identical to
 * the original BigDecimal chain; the divide path skips that chain's
 * intermediate rounding to 34 significant digits, which can only matter
 * within ~1e-34 relative of a rounding boundary - asserted absent over
 * verify/corpus/rformat_big.txt (561,913 R-oracle cases vs the previous
 * implementation).
 */
public final class RFormat {

    private static final int DIGITS = 15; // DBL_DIG
    private static final int KP_MAX = 27;

    /**
     * R's StringFromReal + EncodeRealDrop0 for a single value.
     * NA handling is done by callers (data-frame layers); NaN/Inf handled here.
     */
    public static String encodeDouble(double x) {
        return encodeTo(x, null, true).toString();
    }

    /**
     * Appends the value encoded the way R's write.csv prints it:
     * EncodeReal0/EncodeReal2 semantics - identical to
     * {@link #encodeTo(StringBuilder, double, boolean)} with trailing zeros
     * KEPT (write.csv's C path does not run EncodeRealDrop0, so a value
     * whose 15-digit rounding ends in 0 keeps that zero).
     */
    public static StringBuilder encodeForWrite(double x, StringBuilder sb) {
        return encodeTo(x, sb, false);
    }

    /** Appends the as.character-encoded value to sb (created when null). */
    public static StringBuilder encodeTo(double x, StringBuilder sb) {
        return encodeTo(x, sb, true);
    }

    /** Appends the encoded value to sb (created when null); returns sb. */
    public static StringBuilder encodeTo(double x, StringBuilder sb, boolean dropZeros) {
        if (Double.isNaN(x)) {
            return (sb == null ? new StringBuilder(3) : sb).append("NaN");
        }
        if (x == 0.0) {
            x = 0.0; // IEEE signed zero: R strips -0 (EncodeReal0)
        }
        if (x == Double.POSITIVE_INFINITY) {
            return (sb == null ? new StringBuilder(3) : sb).append("Inf");
        }
        if (x == Double.NEGATIVE_INFINITY) {
            return (sb == null ? new StringBuilder(4) : sb).append("-Inf");
        }

        Sci sci = scientific(x);
        int left = sci.kpower + 1;
        if (sci.roundingWidens) {
            left--;
        }
        int neg = sci.neg;
        int sleft = neg + ((left <= 0) ? 1 : left); // >= 1
        int right = sci.nsig - left;

        int rgt = Math.max(right, 0);
        int mxl = left;
        int mnl = left;
        int mxsl = sleft;
        int mxns = sci.nsig;

        if (mxl < 0) {
            mxsl = 1 + neg; // leading zero case
        }
        int wF = mxsl + rgt + (rgt != 0 ? 1 : 0);

        int e = (mxl > 100 || mnl <= -99) ? 2 : 1;
        int d = mxns - 1;
        int w = neg + (d > 0 ? 1 : 0) + d + 4 + e; // E-format width
        int scipen = 0;
        if (wF <= w + scipen) {
            e = 0;
            d = rgt; // nsmall = 0
        }
        if (sb == null) {
            sb = new StringBuilder(24);
        }
        appendEncoded(sb, x, d, e, dropZeros);
        return sb;
    }

    // ------------------------------------------------------------------
    // primitive helpers (unsigned 64-bit significand arithmetic)
    // ------------------------------------------------------------------

    private static final BigInteger ONE = BigInteger.ONE;
    private static final ConcurrentHashMap<Integer, BigInteger> P5 = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, SR> P10_SR = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, long[]> P10_ME = new ConcurrentHashMap<>();
    private static final long[] POW5_L = new long[19]; // 5^0 .. 5^18
    private static final long[] POW10_L = new long[19]; // 10^0 .. 10^18
    static {
        POW5_L[0] = 1;
        POW10_L[0] = 1;
        for (int i = 1; i < POW5_L.length; i++) {
            POW5_L[i] = POW5_L[i - 1] * 5;
            POW10_L[i] = POW10_L[i - 1] * 10;
        }
    }

    private static BigInteger pow5(int k) {
        BigInteger v = P5.get(k);
        if (v == null) {
            v = BigInteger.valueOf(5).pow(k);
            P5.put(k, v);
        }
        return v;
    }

    /** decompose v > 0 (subnormals included): v = out[0] * 2^out[1], out[0] &lt; 2^53. */
    private static long[] decompose(double v) {
        long bits = Double.doubleToRawLongBits(v);
        int exp = (int) ((bits >> 52) & 0x7ff);
        long frac = bits & 0x000fffffffffffffL;
        if (exp == 0) {
            return new long[]{frac, -1074};
        }
        return new long[]{frac | 0x0010000000000000L, exp - 1075};
    }

    /** high 64 bits of the unsigned 64x64 product. */
    private static long mulHiU(long a, long b) {
        return Math.multiplyHigh(a, b) + ((a >>> 63) * b) + ((b >>> 63) * a);
    }

    /**
     * Round the unsigned 128-bit value (hi, lo) * 2^e to a 64-bit
     * significand, half-even. Returns {M (unsigned long), E}.
     */
    private static long[] round64_128(long hi, long lo, int e) {
        int bl = hi != 0 ? 128 - Long.numberOfLeadingZeros(hi)
                : 64 - Long.numberOfLeadingZeros(lo);
        if (bl <= 64) {
            return new long[]{lo, e};
        }
        // m = (hi,lo) >> (drop+1) keeps the top 64 bits; droppedBit is the
        // 65th bit and sticky covers everything below it
        int drop = bl - 65; // 0..63 (bl <= 128)
        int drop1 = drop + 1; // 1..64
        long m = drop1 == 64 ? hi : (hi << (64 - drop1)) | (lo >>> drop1);
        boolean droppedBit = (lo >>> drop & 1L) != 0;
        boolean sticky = drop != 0 && (lo & ((1L << drop) - 1)) != 0;
        if (droppedBit && (sticky || (m & 1L) != 0)) {
            m += 1;
            if (m == 0) { // wrapped past 2^64
                m = Long.MIN_VALUE; // 2^63, the next 64-bit significand
                e += 1;
            }
        }
        return new long[]{m, e + drop1};
    }

    /** round_half_even((hi,lo) * 2^t) as a long; t &gt;= 0 (exact, must fit). */
    private static long shiftLeftToLong(long hi, long lo, int t) {
        // overflow -> Long.MIN_VALUE sentinel (caller falls back to BigInteger);
        // nlz(lo) >= t guarantees lo << t stays within a positive long
        if (hi != 0 || t >= 64 || t > Long.numberOfLeadingZeros(lo)) {
            return Long.MIN_VALUE;
        }
        return lo << t;
    }

    /** round_half_even((hi,lo) / 2^s) as a long (result must fit). */
    private static long roundShiftToLong(long hi, long lo, int s) {
        long q;
        boolean remBelowHalf; // any dropped bit below the tie position
        boolean tieBit;       // the tie bit (weight 2^(s-1))
        if (s >= 128) {
            return 0; // |value| < 2^127 rounded to integer; ties impossible (odd*2^t)
        }
        if (s >= 64) {
            int hs = s - 64;
            q = hs == 0 ? hi : hi >>> hs;
            remBelowHalf = lo != 0 || (hs != 0 && (hi & ((1L << (hs - 1)) - 1)) != 0);
            tieBit = hs != 0 && (hi >>> (hs - 1) & 1L) != 0;
        } else {
            q = (hi << (64 - s)) | (lo >>> s);
            remBelowHalf = (lo & ((1L << (s - 1)) - 1)) != 0;
            tieBit = (lo >>> (s - 1) & 1L) != 0;
        }
        if (tieBit && (remBelowHalf || (q & 1L) != 0)) {
            q += 1;
        }
        return q;
    }

    /** v = M(unsigned) * 2^E &lt; 1e14 (= 5^14 * 2^14)? */
    private static boolean lessThan14(long m, int e) {
        int s = 14 - e; // exponent gap to 5^14 * 2^14
        if (s > 64) {
            return true; // value < 2^(e+64) <= 2^13 < 1e14
        }
        if (s <= 0) {
            return false; // value >= 2^(e+52) >= 2^66 > 1e14 (m normalized >= 2^52)
        }
        long q = m >>> s; // s in [1, 63]
        boolean sticky = (m & ((1L << s) - 1)) != 0;
        return q < 6103515625L || (q == 6103515625L && !sticky); // 5^14
    }

    private static final BigInteger[] POW10 = new BigInteger[16];

    static {
        POW10[0] = ONE;
        for (int i = 1; i < POW10.length; i++) {
            POW10[i] = POW10[i - 1].multiply(BigInteger.TEN);
        }
    }

    /** v = M(unsigned) * 2^E &lt; 10^(digits-1)? (format.c: r_prec &lt; tbl[R_print.digits]) */
    private static boolean lessThanPow10(long m, int e, int digits) {
        BigInteger bound = POW10[digits - 1];
        BigInteger um = m >= 0 ? BigInteger.valueOf(m) : BigInteger.valueOf(m).add(ONE.shiftLeft(64));
        if (e >= 0) {
            return um.shiftLeft(e).compareTo(bound) < 0;
        }
        return um.compareTo(bound.shiftLeft(-e)) < 0;
    }

    /**
     * R's format(x, trim = TRUE) for a numeric vector with
     *getOption("digits") = digits (paste.c do_format, format.c formatReal,
     * printutils.c EncodeReal0): one fixed/scientific decision and one
     * number of decimals for the whole vector, trailing zeros kept.
     * NaN formats as "NA" (na.encode = TRUE), infinities as Inf / -Inf.
     */
    public static String[] formatVector(double[] x, int digits) {
        if (digits < 1 || digits > DIGITS) {
            throw new IllegalArgumentException("digits " + digits);
        }
        int neg = 0;
        int mnl = Integer.MAX_VALUE;
        int rgt = Integer.MIN_VALUE;
        int mxl = Integer.MIN_VALUE;
        int mxsl = Integer.MIN_VALUE;
        int mxns = Integer.MIN_VALUE;
        Sci[] scis = new Sci[x.length];
        for (int i = 0; i < x.length; i++) {
            if (!Double.isFinite(x[i])) {
                continue;
            }
            Sci s = scientific(x[i], digits);
            scis[i] = s;
            int left = s.kpower + 1;
            if (s.roundingWidens) {
                left--;
            }
            int sleft = s.neg + (left <= 0 ? 1 : left);
            int right = s.nsig - left;
            if (s.neg != 0) {
                neg = 1;
            }
            rgt = Math.max(rgt, right);
            mxl = Math.max(mxl, left);
            mnl = Math.min(mnl, left);
            mxsl = Math.max(mxsl, sleft);
            mxns = Math.max(mxns, s.nsig);
        }
        int e;
        int d;
        if (mxns == Integer.MIN_VALUE) { // no finite element
            e = 0;
            d = 0;
        } else {
            if (mxl < 0) {
                mxsl = 1 + neg;
            }
            if (rgt < 0) {
                rgt = 0;
            }
            int wF = mxsl + rgt + (rgt != 0 ? 1 : 0);
            e = (mxl > 100 || mnl <= -99) ? 2 : 1;
            d = mxns - 1;
            int w = neg + (d > 0 ? 1 : 0) + d + 4 + e;
            if (wF <= w) { // fixed point whenever it needs no more space (nsmall = 0)
                e = 0;
                d = rgt;
            }
        }
        String[] out = new String[x.length];
        for (int i = 0; i < x.length; i++) {
            if (Double.isNaN(x[i])) {
                out[i] = "NA";
            } else if (Double.isInfinite(x[i])) {
                out[i] = x[i] > 0 ? "Inf" : "-Inf";
            } else {
                StringBuilder sb = new StringBuilder(32);
                if (e != 0) {
                    appendEFormat(sb, x[i], d);
                } else {
                    appendEncoded(sb, x[i], d, 0, false);
                }
                out[i] = sb.toString();
            }
        }
        return out;
    }

    /**
     * glibc's %.#de / %.0e of x (EncodeReal0's scientific branch, no
     * post-processing): d decimals, exponent with at least two digits.
     */
    private static void appendEFormat(StringBuilder sb, double x, int d) {
        double ax = Math.abs(x);
        int exp10 = ax == 0.0 ? 0 : floorLog10(ax);
        BigInteger r = roundScaledBig(x, d - exp10); // in [10^d, 10^(d+1)]
        BigInteger powD1 = pow5(d + 1).shiftLeft(d + 1); // 10^(d+1)
        if (r.compareTo(powD1) >= 0) {
            exp10++;
            r = r.divide(BigInteger.TEN);
        }
        String digits = r.toString();
        while (digits.length() < d + 1) {
            digits = digits + "0";
        }
        if (x < 0) {
            sb.append('-');
        }
        sb.append(digits.charAt(0));
        if (d != 0) {
            sb.append('.');
            sb.append(digits, 1, digits.length());
        }
        sb.append('e');
        sb.append(exp10 < 0 ? '-' : '+');
        int ae = Math.abs(exp10);
        if (ae < 10) {
            sb.append('0');
        }
        sb.append(ae);
    }

    /** nearbyint(v): round-half-even of M(unsigned)*2^E to a long (|result| &lt; 1e16). */
    private static long nearbyintU(long m, int e) {
        if (e >= 0) {
            return m << e; // exact for our range (e < 11)
        }
        int s = -e;
        long q = m >>> s;
        boolean remBelowHalf = (m & ((1L << (s - 1)) - 1)) != 0;
        boolean tieBit = (m >>> (s - 1) & 1L) != 0;
        if (tieBit && (remBelowHalf || (q & 1L) != 0)) {
            q += 1;
        }
        return q;
    }

    /** A 64-bit-significand value: v = m * 2^e (m &gt; 0). */
    private static final class SR {
        final BigInteger m;
        final int e;

        SR(BigInteger m, int e) {
            this.m = m;
            this.e = e;
        }
    }

    /** Round n * 2^e (n >= 0) to a 64-bit significand, half-even (BigInteger path). */
    private static SR round64(BigInteger n, int e) {
        int bl = n.bitLength();
        if (bl <= 64) {
            return new SR(n, e);
        }
        int drop = bl - 65;
        BigInteger q = n.shiftRight(drop); // 65 bits, top bit set
        boolean sticky = n.getLowestSetBit() < drop;
        boolean up = q.testBit(0) && (sticky || q.testBit(1));
        BigInteger m = q.shiftRight(1);
        if (up) {
            m = m.add(ONE);
        }
        if (m.bitLength() > 64) {
            m = m.shiftRight(1);
            e += 1;
        }
        return new SR(m, e + drop + 1);
    }

    /** round64( (m1*2^e1) * (m2*2^e2) ) (BigInteger path). */
    private static SR mul64(BigInteger m1, int e1, BigInteger m2, int e2) {
        return round64(m1.multiply(m2), e1 + e2);
    }

    /**
     * round64( (m1*2^e1) / (m2*2^e2) ), m1,m2 &gt; 0 (BigInteger path). The shift
     * makes the quotient carry >= 66 bits, so the 65-bit window is covered.
     */
    private static SR div64(BigInteger m1, int e1, BigInteger m2, int e2) {
        int shift = Math.max(0, 66 + m2.bitLength() - m1.bitLength());
        BigInteger[] qr = m1.shiftLeft(shift).divideAndRemainder(m2);
        BigInteger w = qr[0];
        boolean sticky = qr[1].signum() != 0;
        int wb = w.bitLength();
        int wdrop = wb - 65;
        BigInteger q = w.shiftRight(wdrop);
        boolean stick = sticky || w.getLowestSetBit() < wdrop;
        boolean up = q.testBit(0) && (stick || q.testBit(1));
        BigInteger m = q.shiftRight(1);
        if (up) {
            m = m.add(ONE);
        }
        int e = e1 - e2 - shift + wdrop + 1;
        if (m.bitLength() > 64) {
            m = m.shiftRight(1);
            e += 1;
        }
        return new SR(m, e);
    }

    /** Memoized round64(10^e) as the X87 pow10 path supplies it. */
    private static SR pow10SR(int e) {
        SR c = P10_SR.get(e);
        if (c != null) {
            return c;
        }
        SR v;
        if (Math.abs(e) <= 27) {
            long[] de = decompose(Double.parseDouble("1e" + e)); // tbl[] double literal
            v = new SR(BigInteger.valueOf(de[0]), (int) de[1]);
        } else if (e > 0) {
            v = round64(pow5(e), e);
        } else {
            v = round64(pow5(-e), e);
        }
        P10_SR.put(e, v);
        return v;
    }

    /** 10^e decompositions for |e| <= 27, prebuilt: {m, e} (long fast path). */
    private static final long[][] P10_ME_ARR = new long[55][];
    static {
        for (int e = -27; e <= 27; e++) {
            long[] de = decompose(Double.parseDouble("1e" + e));
            P10_ME_ARR[e + 27] = new long[]{de[0], de[1]};
        }
    }

    /** Memoized round64(10^e) as {unsigned long m, int e} for the long fast path. */
    private static long[] pow10ME(int e) {
        if (e >= -27 && e <= 27) {
            return P10_ME_ARR[e + 27];
        }
        long[] c = P10_ME.get(e);
        if (c != null) {
            return c;
        }
        SR sr = pow10SR(e);
        long[] v = new long[]{sr.m.longValue(), sr.e}; // m fits unsigned 64
        P10_ME.put(e, v);
        return v;
    }

    // ------------------------------------------------------------------
    // format.c scientific() - long-double branch
    // ------------------------------------------------------------------

    private static Sci scientific(double xv) {
        return scientific(xv, DIGITS);
    }

    /** scientific() with R_print.digits = digits (format.c); digits <= 15. */
    private static Sci scientific(double xv, int digits) {
        if (digits < 1 || digits > DIGITS) {
            throw new IllegalArgumentException("digits " + digits);
        }
        Sci s = new Sci();
        if (xv == 0.0) {
            s.kpower = 0;
            s.nsig = 1;
            s.neg = 0;
            s.roundingWidens = false;
            return s;
        }
        double r = Math.abs(xv);
        s.neg = xv < 0.0 ? 1 : 0;

        int kp = (int) Math.floor(Math.log10(r)) - digits + 1;

        long[] de = decompose(r);
        long rm = de[0];
        int re = (int) de[1];
        long m;
        int e;
        if (kp > 0) {
            SR d = pow10SR(kp);
            SR rp = div64(BigInteger.valueOf(rm), re, d.m, d.e);
            m = rp.m.longValue(); // unsigned <= 2^64
            e = rp.e;
        } else if (kp < 0) {
            long[] p = pow10ME(-kp);
            long[] me = round64_128(mulHiU(rm, p[0]), rm * p[0], re + (int) p[1]);
            m = me[0];
            e = (int) me[1];
        } else {
            m = rm;
            e = re;
        }
        // tbl[R_print.digits - 1] == tbl[14] == 1e14
        if (lessThanPow10(m, e, digits)) {
            long[] me = round64_128(mulHiU(m, 5L), m * 5L, e + 1); // * 10.0
            m = me[0];
            e = (int) me[1];
            kp--;
        }
        long rounded = nearbyintU(m, e); // alpha = (double) R_nearbyintl(r_prec)

        // nsig loop replicated in integer arithmetic: alpha <= 1e15 < 2^53, so
        // alpha/10.0 is exact iff alpha % 10 == 0 (the loop's integral test),
        // and the trailing zeros are contiguous, so counting decimal trailing
        // zeros is equivalent to the successive division-by-10 comparisons.
        int nsig = digits;
        long a = rounded;
        while (nsig > 0 && a % 10 == 0) {
            a /= 10;
            nsig--;
        }
        if (nsig == 0 && digits > 0) {
            nsig = 1;
            kp += 1;
        }
        s.kpower = kp + digits - 1;
        s.nsig = nsig;

        int rgt = digits - s.kpower;
        rgt = rgt < 0 ? 0 : Math.min(rgt, KP_MAX);
        double fuzz = 0.5 / pow10Double(rgt);
        s.roundingWidens = s.kpower > 0 && s.kpower <= KP_MAX && r < pow10Double(s.kpower) - fuzz;
        return s;
    }

    // tbl[] as doubles: exact up to 1e22 (KP_MAX of the double table), Math.pow beyond
    private static final double[] TBL;

    static {
        double[] t = new double[23];
        for (int i = 0; i < t.length; i++) {
            t[i] = Double.parseDouble("1e" + i);
        }
        TBL = t;
    }

    private static double pow10Double(int e) {
        if (e <= 22) {
            return TBL[e];
        }
        return Math.pow(10.0, e);
    }

    // ------------------------------------------------------------------
    // printutils.c EncodeRealDrop0
    // ------------------------------------------------------------------

    /** Appends the EncodeRealDrop0 rendering of x (d decimals / E notation). */
    private static void appendEncoded(StringBuilder sb, double x, int d, int e,
            boolean dropZeros) {
        int bodyStart = sb.length();
        if (e != 0) {
            // %#.de / %.0e: d+1 significant digits, exponent form. Normalize
            // the exact value into [1,10) first, then round to d+1 digits
            // (rare path: exact big-integer arithmetic).
            int exp10 = floorLog10(Math.abs(x));
            BigInteger r = roundScaledBig(x, d - exp10); // in [10^d, 10^(d+1)]
            BigInteger powD1 = pow5(d + 1).shiftLeft(d + 1); // 10^(d+1)
            if (r.compareTo(powD1) >= 0) {
                // rounding bumped 9.99.. to 10.00..
                exp10++;
                r = r.divide(BigInteger.TEN);
            }
            String digits = r.toString();
            while (digits.length() < d + 1) {
                digits = digits + "0";
            }
            if (x < 0) {
                sb.append('-');
            }
            sb.append(digits.charAt(0));
            if (d != 0) {
                sb.append('.');
                sb.append(digits, 1, digits.length());
            }
            if (dropZeros) {
                dropTrailingZeros(sb, bodyStart);
            }
            sb.append('e');
            if (exp10 < 0) {
                sb.append('-');
            } else {
                sb.append('+');
            }
            int ae = Math.abs(exp10);
            if (e == 2 && ae < 100) {
                sb.append('0');
            }
            if (ae < 10) {
                sb.append('0');
            }
            sb.append(ae);
        } else {
            // %.*f: round the exact value to d decimals, half-even.
            // d = DIGITS - kpower (+0/1) by construction: for |x| < 1e16 the
            // result round(|x| * 10^d) < 10^18 runs long-only; larger |x| has
            // d = 0 and falls back to exact BigInteger printing.
            long r = roundScaledLong(x, d);
            if (r >= 0) {
                if (x < 0) {
                    sb.append('-');
                }
                long intpart = d == 0 ? r : r / POW10_L[d];
                sb.append(intpart);
                if (d > 0) {
                    sb.append('.');
                    String fs = Long.toString(r % POW10_L[d]);
                    for (int i = fs.length(); i < d; i++) {
                        sb.append('0');
                    }
                    sb.append(fs);
                }
            } else {
                String plain = new BigDecimal(roundScaledBig(x, d), d).toPlainString();
                if (x < 0) {
                    sb.append('-');
                }
                sb.append(plain);
            }
            if (dropZeros) {
                dropTrailingZeros(sb, bodyStart);
            }
        }
    }

    /** EncodeRealDrop0's trailing-zero strip over the body just appended. */
    private static void dropTrailingZeros(StringBuilder sb, int bodyStart) {
        int dot = -1;
        for (int i = bodyStart; i < sb.length(); i++) {
            if (sb.charAt(i) == '.') {
                dot = i;
                break;
            }
        }
        if (dot >= 0) {
            int last = sb.length() - 1;
            while (last > dot && sb.charAt(last) == '0') {
                last--;
            }
            sb.setLength(last == dot ? dot : last + 1);
        }
    }

    /** round_half_even(|x| * 10^j) as a long (long fast path). */
    private static long roundScaledLong(double x, int j) {
        long[] de = decompose(Math.abs(x));
        long m = de[0];
        if (m == 0) {
            return 0;
        }
        int ex = (int) de[1];
        if (j < 0 || j >= POW5_L.length) {
            return -1; // out of fast range -> caller falls back
        }
        long hi = mulHiU(m, POW5_L[j]);
        long lo = m * POW5_L[j];
        int t = ex + j;
        if (t >= 0) {
            return shiftLeftToLong(hi, lo, t);
        }
        return roundShiftToLong(hi, lo, -t);
    }

    /** Exact floor(log10 |v|) for finite v != 0. */
    private static int floorLog10(double v) {
        int l = (int) Math.floor(Math.log10(v));
        while (cmpPow10(v, l) < 0) {
            l--;
        }
        while (cmpPow10(v, l + 1) >= 0) {
            l++;
        }
        return l;
    }

    /** compare |v| (= m*2^e) with 10^l (= 5^l * 2^l), exactly. */
    private static int cmpPow10(double v, int l) {
        long[] de = decompose(v);
        BigInteger m = BigInteger.valueOf(de[0]);
        int e = (int) de[1];
        BigInteger lhs;
        if (l >= 0) {
            lhs = m;
        } else {
            lhs = m.multiply(pow5(-l));
        }
        // compare lhs * 2^e vs 5^max(l,0) * 2^l
        int se = e - l;
        if (se >= 0) {
            return lhs.shiftLeft(se).compareTo(l >= 0 ? pow5(l) : ONE);
        }
        BigInteger rhs = (l >= 0 ? pow5(l) : ONE).shiftLeft(-se);
        return lhs.compareTo(rhs);
    }

    /** round_half_even(|x| * 10^j) as a BigInteger (exact, any j). */
    private static BigInteger roundScaledBig(double x, int j) {
        long[] de = decompose(Math.abs(x));
        BigInteger m = BigInteger.valueOf(de[0]);
        int ex = (int) de[1];
        if (j >= 0) {
            // m * 5^j * 2^(ex+j)
            return roundHalfEvenPow2(m.multiply(pow5(j)), ex + j);
        }
        int nj = -j;
        int t = ex + j; // = ex - nj
        BigInteger d5 = pow5(nj);
        if (t >= 0) {
            BigInteger n = m.shiftLeft(t);
            BigInteger[] qr = n.divideAndRemainder(d5); // odd divisor: no ties
            if (qr[1].shiftLeft(1).compareTo(d5) > 0) {
                qr[0] = qr[0].add(ONE);
            }
            return qr[0];
        }
        BigInteger den = d5.shiftLeft(-t);
        BigInteger[] qr = m.divideAndRemainder(den);
        BigInteger q = qr[0];
        BigInteger rem2 = qr[1].shiftLeft(1);
        int cmp = rem2.compareTo(den);
        if (cmp > 0 || (cmp == 0 && q.testBit(0))) {
            q = q.add(ONE);
        }
        return q;
    }

    /** round n * 2^t to an integer, half-even (t may be negative). */
    private static BigInteger roundHalfEvenPow2(BigInteger n, int t) {
        if (t >= 0) {
            return n.shiftLeft(t);
        }
        int s = -t;
        BigInteger q = n.shiftRight(s);
        BigInteger rem = n.subtract(q.shiftLeft(s));
        BigInteger half = ONE.shiftLeft(s - 1);
        int cmp = rem.compareTo(half);
        if (cmp > 0 || (cmp == 0 && q.testBit(0))) {
            q = q.add(ONE);
        }
        return q;
    }

    /** R's StringFromInteger. */
    public static String encodeInt(int v) {
        return Integer.toString(v);
    }

    private static final class Sci {
        int neg;
        int kpower;
        int nsig;
        boolean roundingWidens;
    }

    private RFormat() {
    }
}
