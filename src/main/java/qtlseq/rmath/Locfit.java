package qtlseq.rmath;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * locfit is Copyright (c) 1996-2004 Catherine Loader and
 * Copyright (c) 1996-2001 Lucent Technologies, licensed GPL (>= 2);
 * this port is distributed under the project's GPL-3.0-only.
 *
 * Port of locfit 1.5-9.4 for the call pattern QTLseqr's tricubeStat uses.
 */

import java.util.ArrayList;
import java.util.List;

/**
 * Port of locfit 1.5-9.x for the exact call pattern QTLseqr's tricubeStat uses:
 *
 *   locfit(Stat ~ lp(POS, h = windowSize, deg = 0)) + predict(fit, POS)
 *
 * i.e. 1-D data, deg=0 (local constant), qgaussian family / identity link,
 * tricube kernel (WTCUB), spherical kernel type, scale=FALSE (sca=1),
 * alpha(nn)=0 with fixed bandwidth h, ETREE ("rbox") evaluation structure,
 * cut=0.8, maxk=100, mint=20, maxit=20.
 *
 * Reverse-engineered from the C sources and validated bit-for-bit against a
 * standalone C oracle built from those sources (third_party/locfit-oracle);
 * the oracle matches R's predict() on 498/498 query points at %.17g.
 */
public final class Locfit {

    private static final double CUT = 0.8;

    /** A fitted evaluation point (fitpt vertex). */
    public static final class Vertex {
        public final double x;
        public final double value;
        public final double h;
        public final int lo, hi; // parent vertex indices (findpt key)
        public final boolean pseudo;

        Vertex(double x, double value, double h, int lo, int hi, boolean pseudo) {
            this.x = x;
            this.value = value;
            this.h = h;
            this.lo = lo;
            this.hi = hi;
            this.pseudo = pseudo;
        }
    }

    /** Fitted evaluation structure + parametric constant. */
    public static final class Fit {
        public final List<Vertex> vertices = new ArrayList<>();
        public double pcCoef; // parametric component added back at prediction
        public boolean ord;   // data non-decreasing (nbhd fast-path condition)
        /** (min(lo,hi), max(lo,hi)) -> vertex index, for O(1) findpt in predict. */
        final java.util.HashMap<Long, Integer> childIndex = new java.util.HashMap<>();
        /** Frozen snapshot for the prediction hot path (predict is serial per fit). */
        Vertex[] vArr;
    }

    /** Fit in input order; sorted positions enable the lfd.ord fast path. */
    public static Fit fit(double[] pos, double[] y, double h) {
        if (!Double.isFinite(h) || h <= 0 || pos.length != y.length) {
            throw new IllegalArgumentException("locfit: expected a positive finite bandwidth and paired observations");
        }
        int n = pos.length;
        if (n == 0) {
            throw new IllegalArgumentException("locfit: no data");
        }
        Fit fit = new Fit();
        // startlf: lfd.ord = data is non-decreasing (nbhd fast-path condition)
        boolean ord = true;
        int descent = -1;
        for (int i = 1; i < n; i++) {
            if (pos[i] < pos[i - 1]) {
                ord = false;
                descent = i;
                break;
            }
        }
        fit.ord = ord;
        if (Boolean.getBoolean("qtlseq.debug") && descent >= 0) {
            System.err.println("DEBUG descent at " + descent + ": " + pos[descent - 1]
                    + " -> " + pos[descent]);
        }
        if (Boolean.getBoolean("qtlseq.debug")) {
            System.err.println("DEBUG Locfit.fit n=" + n + " ord=" + ord);
        }

        // ---- compparcomp: parametric component --------------------------
        // xbar = mean(POS); the pc fit sees ALL points at weight 1 in the
        // original order (locfit called with nb=0, so no nbhd selection).
        double sx = 0.0;
        for (int i = 0; i < n; i++) {
            if (!Double.isFinite(pos[i])) {
                throw new IllegalArgumentException("locfit: nonfinite POS at row " + (i + 1));
            }
            sx += pos[i];
        }
        double xbar = sx / n;
        {
            double s1 = 0.0, s0 = 0.0;
            for (int i = 0; i < n; i++) {
                s1 += y[i]; // s1 += w[i]*y[i], w = 1
                s0 += 1.0;
            }
            double cf0 = s1 / s0; // (s1-sb)/s0 with sb=0
            double tol = 1.0e-6 * s0;
            fit.pcCoef = newtonStep(y, null, null, cf0, tol, n);
        }

        // ---- atree_start: root cell = [min,max] over the WHOLE data.
        // Unordered POS is legal input (locfit's lfdata ord path scans the
        // full vector); pos[0]/pos[n-1] would silently truncate the fit
        // domain when the extremes sit mid-vector.
        double ll = pos[0], ur = pos[0];
        for (int i = 1; i < n; i++) {
            if (pos[i] < ll) {
                ll = pos[i];
            }
            if (pos[i] > ur) {
                ur = pos[i];
            }
        }
        // The fixed-bandwidth tree halves every cell until its span is at most CUT*h.
        // Bound the number of leaf cells before allocating a tree for an impractically small h.
        if ((ur - ll) / h > CUT * 131072) {
            throw new IllegalArgumentException("locfit: window too small for the coordinate span (over 131072 cells)");
        }
        // one neighborhood scratch pair + the persistent coefficient cell per
        // fit; every vertexValue fills them and consumes them before the next
        // vertex (single-threaded per fit). The C design struct's des->cf is
        // reused across vertex fits, so an empty-neighborhood vertex keeps
        // the PREVIOUS fit's coefficient.
        double[] w = new double[n];
        int[] ind = new int[n];
        double[] cfState = {Double.NaN};
        fit.vertices.add(new Vertex(ll, vertexValue(pos, y, ll, h, fit.pcCoef, ord, w, ind, cfState), h, 0, 0, false));
        fit.vertices.add(new Vertex(ur, vertexValue(pos, y, ur, h, fit.pcCoef, ord, w, ind, cfState), h, 0, 0, false));

        grow(fit, pos, y, h, ord, w, ind, cfState, new int[]{0, 1}, ll, ur);

        // findpt index: every vertex above the root carries its parent-cell
        // corner pair; pairs are unique (each cell is split exactly once)
        for (int i = 2; i < fit.vertices.size(); i++) {
            Vertex v = fit.vertices.get(i);
            int a = Math.min(v.lo, v.hi), b = Math.max(v.lo, v.hi);
            fit.childIndex.put(((long) a << 32) | (b & 0xffffffffL), i);
        }
        fit.vArr = fit.vertices.toArray(new Vertex[0]);
        return fit;
    }

    private static void grow(Fit fit, double[] pos, double[] y, double h, boolean ord,
                             double[] w, int[] ind, double[] cfState, int[] ce, double ll, double ur) {
        double[] le = new double[1];
        int ns = atreeSplit(fit, ce, le, ll, ur);
        if (ns == -1) {
            return;
        }
        // newsplit at the midpoint of the two cell vertices
        int i0 = ce[0], i1 = ce[1];
        Vertex v0 = fit.vertices.get(i0), v1 = fit.vertices.get(i1);
        double mx = (v0.x + v1.x) / 2.0;
        if (!(mx > ll && mx < ur)) {
            throw new IllegalArgumentException("locfit: window below coordinate precision");
        }
        boolean pv = le[ns] < CUT * Math.min(v0.h, v1.h);
        // newsplit ISWAPs i0/i1 before storing lo/hi
        int slo = Math.min(i0, i1), shi = Math.max(i0, i1);
        Vertex nv;
        if (pv) {
            nv = new Vertex(mx, (v0.value + v1.value) / 2.0, (v0.h + v1.h) / 2.0, slo, shi, true);
        } else {
            nv = new Vertex(mx, vertexValue(pos, y, mx, h, fit.pcCoef, ord, w, ind, cfState), h, slo, shi, false);
        }
        fit.vertices.add(nv);
        int nvIdx = fit.vertices.size() - 1;

        double z = ur;
        double mid = (z + ll) / 2;
        grow(fit, pos, y, h, ord, w, ind, cfState, new int[]{ce[0], nvIdx}, ll, mid);
        grow(fit, pos, y, h, ord, w, ind, cfState, new int[]{nvIdx, ce[1]}, mid, ur);
    }

    /** atree_split for the grow phase; hmin over the cell corner vertices. */
    private static int atreeSplit(Fit fit, int[] ce, double[] le, double ll, double ur) {
        Vertex v0 = fit.vertices.get(ce[0]);
        Vertex v1 = fit.vertices.get(ce[1]);
        double hmin = 0.0;
        double[] hs = {v0.h, v1.h};
        for (double hh : hs) {
            if ((hh > 0) && (hmin == 0 || hh < hmin)) {
                hmin = hh;
            }
        }
        le[0] = (ur - ll) / 1.0; // sca = 1
        double score = le[0] / hmin;
        if (CUT < score) {
            return 0;
        }
        return -1;
    }

    /** nbhd1 + reginit + one max_nr Newton step, minus the parametric constant. */
    static double vertexValue(double[] pos, double[] y, double x, double h, double pcCoef,
                              boolean ord, double[] w, int[] ind, double[] cfState) {
        int n = pos.length;
        // nbhd1: fixed bandwidth h (compbandwid returns fxh when nn==0)
        int m = 0;

        if (!ord) {
            // general nbhd path (unordered data): ascending full scan
            for (int i = 0; i < n; i++) {
                double di = Math.abs(pos[i] - x);
                double wt = tricube(di / h);
                if (wt > 0) {
                    w[m] = wt;
                    ind[m] = i;
                    m++;
                }
            }
            return finishVertexFit(y, pcCoef, w, ind, m, cfState);
        }

        // closest data point (locfit's exact binary search)
        int z;
        if (x <= pos[0]) {
            z = 0;
        } else if (x >= pos[n - 1]) {
            z = n - 1;
        } else {
            int l = 0, r = n - 1;
            int zi = 0;
            while (r - l > 1) {
                zi = (r + l) / 2;
                if (pos[zi] > x) {
                    r = zi;
                } else {
                    l = zi;
                }
            }
            if ((x - pos[l]) > (pos[r] - x)) {
                z = r;
            } else {
                z = l;
            }
        }
        if (pos[z] > x) {
            z--;
        }
        // look left
        for (int i = z; i >= 0; i--) {
            double di = x - pos[i];
            double wt = tricube(di / h);
            if (wt > 0) {
                w[m] = wt;
                ind[m] = i;
                m++;
            } else {
                break;
            }
        }
        // look right
        for (int i = z + 1; i < n; i++) {
            double di = pos[i] - x;
            double wt = tricube(di / h);
            if (wt > 0) {
                w[m] = wt;
                ind[m] = i;
                m++;
            } else {
                break;
            }
        }
        return finishVertexFit(y, pcCoef, w, ind, m, cfState);
    }

    /**
     * reginit + one Newton step - parametric constant, given the nbhd weights.
     * An empty neighborhood is locfit's LF_NOPT: procv() warns, leaves the
     * reused design struct's des->cf at the PREVIOUS fit's value and copies
     * it into the vertex coefficient, so the vertex inherits that value.
     */
    private static double finishVertexFit(double[] y, double pcCoef, double[] w,
                                          int[] ind, int m, double[] cfState) {
        if (m == 0) {
            return cfState[0] - pcCoef;
        }

        // reginit (LIDENT): cf0 = s1/s0 in des->ind order
        double s1 = 0.0, s0 = 0.0;
        for (int i = 0; i < m; i++) {
            s1 += w[i] * y[ind[i]];
            s0 += w[i];
        }
        double cf0 = s1 / s0;
        double tol = 1.0e-6 * s0;
        double cf = newtonStep(y, w, ind, cf0, tol, m);
        cfState[0] = cf;
        return cf - pcCoef;
    }

    /**
     * max_nr for p=1 with the EIGD jacobian (m_max.c), faithfully including
     * the OUTER iteration loop: for a quadratic loss one Newton step lands
     * on the optimum, but when the improvement |f-old_f| exceeds tol the C
     * runs a second iteration whose delta is the fp roundoff residual —
     * adding it shifts the vertex coefficient by +-1-2 ulps. Skipping that
     * iteration was the source of the tricube ulp class. dg is computed once
     * (jacob_dec caches it) and reused across iterations; F() overwrites both
     * f and f1 on every trial.
     */
    static double newtonStep(double[] y, double[] w, int[] ind, double cf0, double tol, int m) {
        // initial F(coef=cf0): like, grad and Z00 in one fused pass (same
        // per-accumulator order as the C's likereg)
        double f = 0.0, f1 = 0.0, Z00 = 0.0, s1v = 0.0;
        boolean trace = System.getenv("LOCFIT_TRACE") != null;
        for (int i = 0; i < m; i++) {
            double ww = (w == null ? 1.0 : w[i]);
            double yi = y[ind == null ? i : ind[i]];
            double z = yi - cf0;
            // famgaus ZLIK = -prwt*z*z/2 (prwt=1), likereg: lk += w*ZLIK —
            // the nbhd weight enters LINEARLY (see like())
            double zlik = ((-1.0) * z) * z / 2;
            f += ww * zlik;
            f1 += 1.0 * ww * z;
            s1v += ww * yi;
            Z00 += ww;
        }
        if (trace) {
            System.err.printf("VREG s0=%a s1=%a cf0=%a f=%a f1=%a m=%d%n", Z00, s1v, cf0, f, f1, m);
        }

        double dg = (Z00 <= 0) ? 0.0 : 1 / Math.sqrt(Z00);
        // jacob_dec (JAC_EIGD, p=1): Z' = Z00 * (dg*dg) — the in-place scaled
        // matrix whose eigen solve divides by (Z' is ~=1 but NOT exactly 1;
        // the division is a real rounding step)
        double zprime = Z00 * (dg * dg);

        double coef = cf0;
        int maxit = 20;
        for (int it = 0; it < maxit; it++) {
            double oldCoef = coef;
            double oldF = f;
            // jacob_solve (EIGD p=1): v = f1*dg; eig_solve: x = v/Z'; delta = x*dg
            double delta = ((f1 * dg) / zprime) * dg;
            if (trace) {
                System.err.printf("VNR it=%d old_f=%a delta=%a dg=%a%n", it, oldF, delta, dg);
            }
            if (dg == 0.0) {
                delta = -f / f1; // rank==0 fallback in max_nr
            }

            double lambda = 1.0;
            double nc = oldCoef * oldCoef;
            double nd = delta * delta;
            double cut = Math.sqrt(nc / nd);
            if (cut > 1.0) {
                cut = 1.0;
            }
            cut *= 0.0001;
            // do-while: F overwrites f AND f1 at every trial. like and grad
            // are fused into one pass - identical addends per accumulator in
            // identical order, so both sums stay bit-identical.
            do {
                coef = oldCoef + lambda * delta;
                double lk = 0.0;
                double g1 = 0.0;
                for (int i = 0; i < m; i++) {
                    double ww = (w == null ? 1.0 : w[i]);
                    double yi = y[ind == null ? i : ind[i]];
                    double z = yi - coef;
                    lk += ww * (((-1.0) * z) * z / 2);
                    g1 += 1.0 * ww * z;
                }
                f = lk;
                f1 = g1;
                lambda = lambda / 10.0;
            } while (lambda > cut && f <= oldF - 1.0e-3);

            if (trace) {
                System.err.printf("VNR end it=%d coef=%a f=%a f1=%a%n", it, coef, f, f1);
            }
            if (f < oldF - 1.0e-3) {
                return coef; // NR_NDIV
            }
            if (Math.abs(f - oldF) < tol) {
                return coef;
            }
            // else: next outer iteration re-solves at the current f1/coef
        }
        return coef; // NR_NCON after maxit
    }

    /**
     * likereg criterion exactly as the C computes it (family.c famgaus +
     * locfit.c likereg): res[ZLIK] = -prwt*z*z/2 with prwt = the LFD prior
     * weight = 1.0, then lk += nbhd_w * ZLIK — the neighborhood weight
     * enters LINEARLY (an earlier w-squared reading was a transcription
     * artifact; hex traces of the C confirm the linear form's f values).
     */
    private static double like(double cf, double[] y, double[] w, int[] ind, int m) {
        double lk = 0.0;
        for (int i = 0; i < m; i++) {
            double ww = (w == null ? 1.0 : w[i]);
            double yi = y[ind == null ? i : ind[i]];
            double z = yi - cf;
            double zlik = ((-1.0) * z) * z / 2;
            lk += ww * zlik;
        }
        return lk;
    }

    /** likereg gradient: f1 = sum (1.0*w*(y-cf)). */
    private static double grad(double cf, double[] y, double[] w, int[] ind, int m) {
        double f1 = 0.0;
        for (int i = 0; i < m; i++) {
            double ww = (w == null ? 1.0 : w[i]);
            double yi = y[ind == null ? i : ind[i]];
            double z = yi - cf;
            f1 += 1.0 * ww * z;
        }
        return f1;
    }

    /** W(u, WTCUB). */
    private static double tricube(double u) {
        u = Math.abs(u);
        if (u > 1) {
            return 0.0;
        }
        u = 1 - u * u * u;
        return u * u * u;
    }

    /**
     * predict(fit, x): A-tree descent with the true bandwidths, linear
     * interpolation between the terminal cell vertices, plus the parametric
     * constant (atree_int + rectcell_interp with nc=1).
     */
    public static double predict(Fit fit, double x) {
        Vertex[] vs = fit.vArr != null ? fit.vArr : fit.vertices.toArray(new Vertex[0]);
        int[] ce = new int[]{0, 1};
        double vv0 = vs[0].value;
        double vv1 = vs[1].value;

        int ns = 0;
        while (ns != -1) {
            Vertex cv0 = vs[ce[0]];
            Vertex cv1 = vs[ce[1]];
            double ll = cv0.x;
            double ur = cv1.x;
            ns = atreeSplitPair(fit, cv0.h, cv1.h, ll, ur, null);
            if (ns != -1) {
                int tk = 1 << ns;
                double h = ur - ll;
                int lo = (2 * (x - ll) < h) ? 1 : 0;
                for (int i = 0; i < 2; i++) {
                    if ((tk & i) == 0) {
                        int nv = findpt(fit, ce[i], ce[i + tk]);
                        if (nv == -1) {
                            throw new IllegalStateException("Descend tree problem");
                        }
                        Vertex nvv = vs[nv];
                        if (lo != 0) {
                            ce[i + tk] = nv;
                            if (i == 0) {
                                vv1 = nvv.pseudo ? (vv0 + vv1) / 2 : nvv.value; // exvvalpv nc==1
                            } else {
                                vv0 = nvv.pseudo ? (vv0 + vv1) / 2 : nvv.value;
                            }
                        } else {
                            ce[i] = nv;
                            if (i == 0) {
                                vv0 = nvv.pseudo ? (vv0 + vv1) / 2 : nvv.value;
                            } else {
                                vv1 = nvv.pseudo ? (vv0 + vv1) / 2 : nvv.value;
                            }
                        }
                    }
                }
            }
        }
        double ll = vs[ce[0]].x;
        double ur = vs[ce[1]].x;
        double f = linearInterp(x - ll, ur - ll, vv0, vv1);
        return f + fit.pcCoef;
    }

    /** atree_split given two corner vertices (prediction path). */
    private static int atreeSplitPair(Fit fit, double h0, double h1, double ll, double ur, double[] le) {
        double hmin = 0.0;
        double[] hs = {h0, h1};
        for (double hh : hs) {
            if ((hh > 0) && (hmin == 0 || hh < hmin)) {
                hmin = hh;
            }
        }
        double len = (ur - ll) / 1.0;
        if (le != null) {
            le[0] = len;
        }
        double score = hmin == 0 ? 2 * (ur - ll) / (dataRange > 0 ? dataRange : 1) : len / hmin;
        if (CUT < score) {
            return 0;
        }
        return -1;
    }

    static double dataRange = 0.0;

    /** findpt via the fit's child index (pairs are unique; -1 = absent). */
    private static int findpt(Fit fit, int i0, int i1) {
        if (i0 > i1) {
            int t = i0;
            i0 = i1;
            i1 = t;
        }
        Integer nv = fit.childIndex.get(((long) i0 << 32) | (i1 & 0xffffffffL));
        return nv == null ? -1 : nv;
    }

    private static double linearInterp(double hh, double d, double f0, double f1) {
        if (d == 0) {
            return f0;
        }
        return ((d - hh) * f0 + hh * f1) / d;
    }

    private Locfit() {
    }
}
