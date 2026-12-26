package qtlseq.rmath;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * The R Core Team's R is distributed under GPL-2.0-or-later, which permits
 * distributing this port as part of a GPL-3.0-only work.
 *
 * Port of R's default RNG stack (src/main/RNG.c, src/main/random.c,
 * src/nmath/rbinom.c and the sample() paths in src/main/random.c), from the R
 * 4.3.2 sources; the code is unchanged in the 4.1.2 reference baseline.
 */

import java.util.Arrays;

/**
 * Bit-exact port of R's default RNG stack (R 4.3.2):
 * - Mersenne-Twister (RNG.c MT_sgenrand/MT_genrand + fixup)
 * - unif_rand, rbits, R_unif_index (sample.kind = "Rejection")
 * - sample() with and without probabilities (random.c do_sample paths)
 * - rbinom (nmath/rbinom.c incl. the static psave/nsave parameter cache)
 */
public final class RRng {

    private static final int N = 624;
    // R 4.1.2: RNG_kind + 100 * N01_kind + 10000 * Sample_kind.
    // Only the port's default stack is supported: MT(3)/Inversion(4)/Rejection(1).
    private static final int R_DEFAULT_KINDS = 10403;
    private static final int M = 397;
    private static final int MATRIX_A = 0x9908b0df;
    private static final int UPPER_MASK = 0x80000000;
    private static final int LOWER_MASK = 0x7fffffff;
    private static final double I2_32M1 = 2.328306437080797e-10; /* 1/(2^32-1) */

    private final int[] mt = new int[N];
    private int mti = N + 1;
    /** total unif_rand draws (diagnostics) */
    public long drawCount = 0;

    // rbinom static state (must persist across calls like the C statics)
    private double rc, rfm, rnpq, rp1, rp2, rp3, rp4, rqn;
    private double rxl, rxll, rxlr, rxm, rxr;
    private double psave = -1.0;
    private int nsave = -1;
    private int rm;

    public void setSeed(int seed) {
        // RNG.c RNG_Init + FixupSeeds: 50 rounds of the 69069 LCG scramble,
        // then fill the 625 i_seed words (i_seed[0] = mti, [1..624] = mt) with
        // the same LCG. MT_sgenrand is only the uninitialized-state fallback.
        int s = seed;
        for (int j = 0; j < 50; j++) {
            s = 69069 * s + 1;
        }
        int[] iSeed = new int[1 + N];
        for (int j = 0; j <= N; j++) {
            s = 69069 * s + 1;
            iSeed[j] = s;
        }
        iSeed[0] = 624; // FixupSeeds(initial): I1 = mti = 624
        System.arraycopy(iSeed, 1, mt, 0, N);
        mti = iSeed[0];
        // rbinom's parameter cache is NOT reset by set.seed in R (static C vars)
    }

    /** MT_genrand + fixup: unif_rand in (0,1). */
    public double unifRand() {
        drawCount++;
        int y;
        if (mti >= N) {
            if (mti == N + 1) {
                setSeed(4357);
            }
            int kk;
            for (kk = 0; kk < N - M; kk++) {
                y = (mt[kk] & UPPER_MASK) | (mt[kk + 1] & LOWER_MASK);
                mt[kk] = mt[kk + M] ^ (y >>> 1) ^ ((y & 0x1) != 0 ? MATRIX_A : 0);
            }
            for (; kk < N - 1; kk++) {
                y = (mt[kk] & UPPER_MASK) | (mt[kk + 1] & LOWER_MASK);
                mt[kk] = mt[kk + (M - N)] ^ (y >>> 1) ^ ((y & 0x1) != 0 ? MATRIX_A : 0);
            }
            y = (mt[N - 1] & UPPER_MASK) | (mt[0] & LOWER_MASK);
            mt[N - 1] = mt[M - 1] ^ (y >>> 1) ^ ((y & 0x1) != 0 ? MATRIX_A : 0);
            mti = 0;
        }
        y = mt[mti++];
        y ^= (y >>> 11);
        y ^= (y << 7) & 0x9d2c5680;
        y ^= (y << 15) & 0xefc60000;
        y ^= (y >>> 18);
        double v = (y & 0xFFFFFFFFL) * 2.3283064365386963e-10; // unsigned Int32
        // fixup
        if (v <= 0.0) {
            return 0.5 * I2_32M1;
        }
        if ((1.0 - v) <= 0.0) {
            return 1.0 - 0.5 * I2_32M1;
        }
        return v;
    }

    /** rbits(bits): draw an integer in [0, 2^bits). */
    private long rbits(int bits) {
        long v = 0;
        for (int nn = 0; nn <= bits; nn += 16) {
            int v1 = (int) StrictMath.floor(unifRand() * 65536);
            v = 65536 * v + v1;
        }
        return v & ((1L << bits) - 1);
    }

    /** R_unif_index with sample.kind = "Rejection". */
    public double unifIndex(double dn) {
        if (dn <= 0) {
            return 0.0;
        }
        int bits = (int) Math.ceil(log2(dn));
        double dv;
        do {
            dv = rbits(bits);
        } while (dn <= dv);
        return dv;
    }

    private static double log2(double v) {
        return StrictMath.log(v) / StrictMath.log(2.0);
    }

    /**
     * sample.int(n, size, replace=TRUE): indices 1..n.
     * do_sample uniform path: (int)(R_unif_index(n) + 1).
     */
    public int[] sampleReplace(int n, int size) {
        int[] out = new int[size];
        for (int i = 0; i < size; i++) {
            out[i] = (int) (unifIndex(n) + 1);
        }
        return out;
    }

    /**
     * Restore an initialized R 4.1.2 default-stack .Random.seed integer vector
     * (layout: [10403, mti, mt[0..623]] - 626 ints). Payload words are raw
     * signed 32-bit patterns, including Integer.MIN_VALUE, not NA masks.
     *
     * R's FixupSeeds maps an imported cursor 0 to 624; ordinary saved cursors
     * are 1..624. Cursor 625 is MT's uninitialized sentinel, which would ignore
     * the supplied words and initialize another stream, so it is not accepted
     * as a saved state. R randomizes an all-zero payload from the clock; this
     * strict, reproducible loader instead rejects it. Unsupported kinds and
     * malformed states fail before changing the current stream or draw count.
     * Loading, like R's GetRNGstate, does not reset rbinom's parameter cache.
     */
    public void loadState(int[] randomSeed) {
        if (randomSeed == null) {
            throw new IllegalArgumentException(".Random.seed must not be null");
        }
        if (randomSeed.length != 2 + N) {
            throw new IllegalArgumentException(
                    ".Random.seed length " + randomSeed.length + " != " + (2 + N));
        }
        // Validate and copy a snapshot so the caller never owns the live MT array.
        int[] state = Arrays.copyOf(randomSeed, randomSeed.length);
        if (state[0] != R_DEFAULT_KINDS) {
            throw new IllegalArgumentException(".Random.seed kinds " + state[0]
                    + " unsupported; expected 10403 (Mersenne-Twister/Inversion/Rejection)");
        }
        int cursor = state[1];
        if (cursor < 0 || cursor > N) {
            throw new IllegalArgumentException(".Random.seed mti " + cursor
                    + " outside initialized range 0..624 (625 is an uninitialized sentinel)");
        }
        boolean nonzero = false;
        for (int i = 2; i < state.length; i++) {
            nonzero |= state[i] != 0;
        }
        if (!nonzero) {
            throw new IllegalArgumentException(".Random.seed MT state must not be all zero");
        }
        System.arraycopy(state, 2, mt, 0, N);
        mti = cursor == 0 ? N : cursor;
    }

    /**
     * sample(x, size, replace=TRUE, prob): unequal-probability sampling with
     * replacement. nc = #{n*p[i] > 0.1}; nc > 200 -> walker, else
     * ProbSampleReplace (revsort = heapsort descending + cumulative scan).
     */
    public int[] probSampleReplace(double[] p0, int size) {
        int n = p0.length;
        double[] p = Arrays.copyOf(p0, n);
        int[] perm = new int[n];
        for (int i = 0; i < n; i++) {
            perm[i] = i + 1;
        }
        // FixupProb
        double sum = 0.0;
        int npos = 0;
        for (int i = 0; i < n; i++) {
            if (!isFinite(p[i])) {
                throw new IllegalArgumentException("NA in probability vector");
            }
            if (p[i] < 0.0) {
                throw new IllegalArgumentException("negative probability");
            }
            if (p[i] > 0.0) {
                npos++;
                sum += p[i];
            }
        }
        if (npos == 0) {
            throw new IllegalArgumentException("too few positive probabilities");
        }
        for (int i = 0; i < n; i++) {
            p[i] /= sum;
        }

        int nc = 0;
        for (int i = 0; i < n; i++) {
            if (n * p[i] > 0.1) {
                nc++;
            }
        }
        int[] out = new int[size];
        if (nc > 200) {
            walkerProbSampleReplace(p, out);
            return out;
        }
        revsort(p, perm, n);
        for (int i = 1; i < n; i++) {
            p[i] += p[i - 1];
        }
        int nm1 = n - 1;
        for (int i = 0; i < size; i++) {
            double rU = unifRand();
            int j;
            for (j = 0; j < nm1; j++) {
                if (rU <= p[j]) {
                    break;
                }
            }
            out[i] = perm[j];
        }
        return out;
    }

    private void walkerProbSampleReplace(double[] p, int[] ans) {
        int n = p.length;
        double[] q = new double[n];
        int[] a = new int[n];
        int[] HL = new int[n];
        int hIdx = -1, lIdx = n; // H = HL-1 grows up from -1; L = HL+n grows down
        for (int i = 0; i < n; i++) {
            q[i] = p[i] * n;
            if (q[i] < 1.) {
                HL[++hIdx] = i;
            } else {
                HL[--lIdx] = i;
            }
        }
        if (hIdx >= 0 && lIdx < n) {
            for (int k = 0; k < n - 1; k++) {
                int i = HL[k];
                int j = HL[lIdx];
                a[i] = j;
                q[j] += q[i] - 1;
                if (q[j] < 1.) {
                    lIdx++;
                }
                if (lIdx >= n) {
                    break;
                }
            }
        }
        for (int i = 0; i < n; i++) {
            q[i] += i;
        }
        for (int i = 0; i < ans.length; i++) {
            double k = unifIndex(n);
            int ki = (int) k;
            double rU = ki + unifRand();
            ans[i] = (rU < q[ki]) ? ki + 1 : a[ki] + 1;
        }
    }

    /** revsort (sort.c): heapsort descending, carrying perm along. */
    private static void revsort(double[] a, int[] ib, int n) {
        if (n <= 1) {
            return;
        }
        int l, j, ir, i;
        double ra;
        int ii;
        l = (n >> 1) + 1;
        ir = n;
        for (;;) {
            if (l > 1) {
                l = l - 1;
                ra = a[l - 1];
                ii = ib[l - 1];
            } else {
                ra = a[ir - 1];
                ii = ib[ir - 1];
                a[ir - 1] = a[0];
                ib[ir - 1] = ib[0];
                if (--ir == 1) {
                    a[0] = ra;
                    ib[0] = ii;
                    return;
                }
            }
            i = l;
            j = l << 1;
            while (j <= ir) {
                if (j < ir && a[j - 1] > a[j]) {
                    ++j;
                }
                if (ra > a[j - 1]) {
                    a[i - 1] = a[j - 1];
                    ib[i - 1] = ib[j - 1];
                    j += (i = j);
                } else {
                    j = ir + 1;
                }
            }
            a[i - 1] = ra;
            ib[i - 1] = ii;
        }
    }

    /** rbinom(n, p) - port of nmath/rbinom.c including static caching. */
    public double rbinom(double nin, double pp) {
        double f, f1, f2, u, v, w, w2, x, x1, x2, z, z2;
        double p, q, np, g, r, al, alv, amaxp, ffm, ynorm;
        int i, ix, k, n;

        if (!isFinite(nin)) {
            return Double.NaN;
        }
        r = rForceint(nin);
        if (r != nin) {
            return Double.NaN;
        }
        if (!isFinite(pp) || r < 0 || pp < 0. || pp > 1.) {
            return Double.NaN;
        }
        if (r == 0 || pp == 0.) {
            return 0;
        }
        if (pp == 1.) {
            return r;
        }
        if (r >= Integer.MAX_VALUE) {
            throw new IllegalStateException("rbinom: n >= INT_MAX unsupported");
        }
        n = (int) r;

        p = Math.min(pp, 1. - pp);
        q = 1. - p;
        np = n * p;
        r = p / q;
        g = r * (n + 1);

        if (pp != psave || n != nsave) {
            psave = pp;
            nsave = n;
            if (np < 30.0) {
                rqn = intPow(q, n);
                // L_np_small
                for (;;) {
                    ix = 0;
                    f = rqn;
                    u = unifRand();
                    for (;;) {
                        if (u < f) {
                            return finishBinom(ix, pp, n);
                        }
                        if (ix > 110) {
                            break;
                        }
                        u -= f;
                        ix++;
                        f *= (g / ix - r);
                    }
                }
            } else {
                ffm = np + p;
                rm = (int) ffm;
                rfm = rm;
                rnpq = np * q;
                rp1 = (int) (2.195 * Math.sqrt(rnpq) - 4.6 * q) + 0.5;
                rxm = rfm + 0.5;
                rxl = rxm - rp1;
                rxr = rxm + rp1;
                rc = 0.134 + 20.5 / (15.3 + rfm);
                al = (ffm - rxl) / (ffm - rxl * p);
                rxll = al * (1.0 + 0.5 * al);
                al = (rxr - ffm) / (rxr * q);
                rxlr = al * (1.0 + 0.5 * al);
                rp2 = rp1 * (1.0 + rc + rc);
                rp3 = rp2 + rc / rxll;
                rp4 = rp3 + rc / rxlr;
            }
        } else if (n == nsave) {
            if (np < 30.0) {
                for (;;) {
                    ix = 0;
                    f = rqn;
                    u = unifRand();
                    for (;;) {
                        if (u < f) {
                            return finishBinom(ix, pp, n);
                        }
                        if (ix > 110) {
                            break;
                        }
                        u -= f;
                        ix++;
                        f *= (g / ix - r);
                    }
                }
            }
        }

        // np >= 30 main loop
        for (;;) {
            u = unifRand() * rp4;
            v = unifRand();
            if (u <= rp1) {
                ix = (int) (rxm - rp1 * v + u);
                return finishBinom(ix, pp, n);
            }
            if (u <= rp2) {
                x = rxl + (u - rp1) / rc;
                v = v * rc + 1.0 - Math.abs(rxm - x) / rp1;
                if (v > 1.0 || v <= 0.) {
                    continue;
                }
                ix = (int) x;
            } else {
                if (u > rp3) {
                    ix = (int) (rxr - StrictMath.log(v) / rxlr);
                    if (ix > n) {
                        continue;
                    }
                    v = v * (u - rp3) * rxlr;
                } else {
                    ix = (int) (rxl + StrictMath.log(v) / rxll);
                    if (ix < 0) {
                        continue;
                    }
                    v = v * (u - rp2) * rxll;
                }
            }
            k = Math.abs(ix - rm);
            if (k <= 20 || k >= rnpq / 2 - 1) {
                f = 1.0;
                if (rm < ix) {
                    for (i = rm + 1; i <= ix; i++) {
                        f *= (g / i - r);
                    }
                } else if (rm != ix) {
                    for (i = ix + 1; i <= rm; i++) {
                        f /= (g / i - r);
                    }
                }
                if (v <= f) {
                    return finishBinom(ix, pp, n);
                }
            } else {
                amaxp = (k / rnpq) * ((k * (k / 3. + 0.625) + 0.1666666666666) / rnpq + 0.5);
                ynorm = -k * k / (2.0 * rnpq);
                alv = StrictMath.log(v);
                if (alv < ynorm - amaxp) {
                    return finishBinom(ix, pp, n);
                }
                if (alv <= ynorm + amaxp) {
                    x1 = ix + 1;
                    f1 = rfm + 1.0;
                    z = n + 1 - rfm;
                    w = n - ix + 1.0;
                    z2 = z * z;
                    x2 = x1 * x1;
                    f2 = f1 * f1;
                    w2 = w * w;
                    if (alv <= rxm * StrictMath.log(f1 / x1) + (n - rm + 0.5) * StrictMath.log(z / w)
                            + (ix - rm) * StrictMath.log(w * p / (x1 * q))
                            + (13860.0 - (462.0 - (132.0 - (99.0 - 140.0 / f2) / f2) / f2) / f2) / f1 / 166320.0
                            + (13860.0 - (462.0 - (132.0 - (99.0 - 140.0 / z2) / z2) / z2) / z2) / z / 166320.0
                            + (13860.0 - (462.0 - (132.0 - (99.0 - 140.0 / x2) / x2) / x2) / x2) / x1 / 166320.0
                            + (13860.0 - (462.0 - (132.0 - (99.0 - 140.0 / w2) / w2) / w2) / w2) / w / 166320.) {
                        return finishBinom(ix, pp, n);
                    }
                }
            }
        }
    }

    private static double finishBinom(int ix, double pp, int n) {
        if (pp > 0.5) {
            ix = n - ix;
        }
        return ix;
    }

    private static boolean isFinite(double v) {
        return !Double.isInfinite(v) && !Double.isNaN(v);
    }

    private static double rForceint(double v) {
        return Math.rint(v); // R_forceint = nearbyint-ish (round half even)
    }

    private static double intPow(double base, int exp) {
        // R_pow_di
        double result = 1.0;
        while (exp != 0) {
            if ((exp & 1) == 1) {
                result *= base;
            }
            exp >>= 1;
            if (exp == 0) {
                break;
            }
            base *= base;
        }
        return result;
    }

    /** Create an RNG stream; setSeed() must be called before first use. */
    public RRng() {
    }
}
