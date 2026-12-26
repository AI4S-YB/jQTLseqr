package qtlseq.rmath;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * The R Core Team's R is distributed under GPL-2.0-or-later, which permits
 * distributing this port as part of a GPL-3.0-only work.
 *
 * Port of R's nmath pnorm.c (pnorm5 / pnorm_both) and plnorm, from the R
 * 4.3.2 sources; the code is unchanged in the 4.1.2 reference baseline.
 */

/**
 * Port of R's nmath pnorm.c (pnorm5/pnorm_both) and plnorm, R 4.3.2.
 * Uses StrictMath for exp/log so results are deterministic; the remaining
 * divergence risk vs the R runtime is covered by the oracle tests in verify/.
 */
public final class RMath {


    /** Transcendental implementation switches (empirically matched to the
     *  R/UCRT baseline; see verify corpus tests). */
    public static boolean USE_CR_LOG = true;
    public static boolean USE_CR_EXP = true;

    static double rlog(double v) {
        return GlibcLogExp.log(v);
    }

    static double rexp(double v) {
        return GlibcLogExp.exp(v);
    }

    static double rlog1p(double v) {
        return rlog(1.0 + v);
    }


    private static final double M_SQRT_32 = 5.65685424949238019520675489683879;
    private static final double M_1_SQRT_2PI = 0.398942280401432677939946059934;

    /** plnorm(q, meanlog, sdlog) with lower_tail=TRUE, log_p=FALSE. */
    public static double plnorm(double q, double meanlog, double sdlog) {
        // plnorm.c: ANY NaN argument propagates BEFORE the bounds shortcut
        // (plnorm(0, NaN, 1) is NaN, not the q<=0 bound value)
        if (Double.isNaN(q) || Double.isNaN(meanlog) || Double.isNaN(sdlog)) {
            return q + meanlog + sdlog;
        }
        // R_P_bounds_01 (plnorm.c): the lognormal CDF is 0 at q <= 0 and 1
        // at +Inf - negative G' values get pvalue = 1, not NA
        if (q <= 0) {
            return 0.0;
        }
        if (q == Double.POSITIVE_INFINITY) {
            return 1.0;
        }
        return pnorm(rlog(q), meanlog, sdlog, true, false);
    }

    public static double pnorm(double x, double mu, double sigma, boolean lowerTail, boolean logP) {
        double p, cp;
        if (Double.isNaN(x) || Double.isNaN(mu) || Double.isNaN(sigma)) {
            return x + mu + sigma;
        }
        if (!isFinite(x) && mu == x) {
            return Double.NaN;
        }
        // R_DT_0 / R_DT_1: the 0/1 bound values FLIP with lower_tail
        // (sigma==0 and x=+Inf used to return the lower-tail answer even
        // when the caller asked for the upper tail)
        double dt0 = lowerTail ? (logP ? Double.NEGATIVE_INFINITY : 0.0)
                : (logP ? 0.0 : 1.0);
        double dt1 = lowerTail ? (logP ? 0.0 : 1.0)
                : (logP ? Double.NEGATIVE_INFINITY : 0.0);
        if (sigma <= 0) {
            if (sigma < 0) {
                return Double.NaN;
            }
            // sigma == 0
            return (x < mu) ? dt0 : dt1;
        }
        p = (x - mu) / sigma;
        if (!isFinite(p)) {
            return (x < mu) ? dt0 : dt1;
        }
        x = p;
        double[] cum = new double[1], ccum = new double[1];
        pnormBoth(x, cum, ccum, lowerTail ? 0 : 1, logP);
        return lowerTail ? cum[0] : ccum[0];
    }

    private static boolean isFinite(double v) {
        return !Double.isInfinite(v) && !Double.isNaN(v);
    }

    /** pnorm_both: i_tail 0=lower, 1=upper, 2=both. */
    public static void pnormBoth(double x, double[] cum, double[] ccum, int iTail, boolean logP) {
        double[] a = {
                2.2352520354606839287, 161.02823106855587881, 1067.6894854603709582,
                18154.981253343561249, 0.065682337918207449113
        };
        double[] b = {
                47.20258190468824187, 976.09855173777669322,
                10260.932208618978205, 45507.789335026729956
        };
        double[] c = {
                0.39894151208813466764, 8.8831497943883759412, 93.506656132177855979,
                597.27027639480026226, 2494.5375852903726711, 6848.1904505362823326,
                11602.651437647350124, 9842.7148383839780218, 1.0765576773720192317e-8
        };
        double[] d = {
                22.266688044328115691, 235.38790178262499861, 1519.377599407554805,
                6485.558298266760755, 18615.571640885098091, 34900.952721145977266,
                38912.003286093271411, 19685.429676859990727
        };
        double[] p = {
                0.21589853405795699, 0.1274011611602473639, 0.022235277870649807,
                0.001421619193227893466, 2.9112874951168792e-5, 0.02307344176494017303
        };
        double[] q = {
                1.28426009614491121, 0.468238212480865118, 0.0659881378689285515,
                0.00378239633202758244, 7.29751555083966205e-5
        };

        double xden, xnum, temp, del, eps, xsq, y;

        if (Double.isNaN(x)) {
            cum[0] = ccum[0] = x;
            return;
        }
        eps = 2.220446049250313e-16 * 0.5; // DBL_EPSILON * 0.5

        boolean lower = iTail != 1;
        boolean upper = iTail != 0;

        y = StrictMath.abs(x);
        if (y <= 0.67448975) {
            if (y > eps) {
                xsq = x * x;
                xnum = a[4] * xsq;
                xden = xsq;
                for (int i = 0; i < 3; ++i) {
                    xnum = (xnum + a[i]) * xsq;
                    xden = (xden + b[i]) * xsq;
                }
            } else {
                xnum = xden = 0.0;
            }
            temp = x * (xnum + a[3]) / (xden + b[3]);
            if (lower) {
                cum[0] = 0.5 + temp;
            }
            if (upper) {
                ccum[0] = 0.5 - temp;
            }
            if (logP) {
                if (lower) {
                    cum[0] = rlog(cum[0]);
                }
                if (upper) {
                    ccum[0] = rlog(ccum[0]);
                }
            }
        } else if (y <= M_SQRT_32) {
            xnum = c[8] * y;
            xden = y;
            for (int i = 0; i < 7; ++i) {
                xnum = (xnum + c[i]) * y;
                xden = (xden + d[i]) * y;
            }
            temp = (xnum + c[7]) / (xden + d[7]);

            // do_del(y)
            double X = y;
            xsq = Math.scalb(ctrunc(Math.scalb(X, 4)), -4);
            del = (X - xsq) * (X + xsq);
            if (logP) {
                cum[0] = (-xsq * half(xsq)) - half(del) + rlog(temp);
                if ((lower && x > 0.) || (upper && x <= 0.)) {
                    // R do_del: log1p(-exp(-u) * exp(-del/2) * temp) -
                    // log of (1 - tail_mass), NOT log of a negative product
                    ccum[0] = StrictMath.log1p(-(rexp(-xsq * half(xsq))
                            * rexp(-half(del)) * temp));
                }
            } else {
                cum[0] = rexp(-xsq * half(xsq)) * rexp(-half(del)) * temp;
                ccum[0] = 1.0 - cum[0];
            }
            // swap_tail
            if (x > 0.) {
                temp = cum[0];
                if (lower) {
                    cum[0] = ccum[0];
                }
                ccum[0] = temp;
            }
        } else if ((logP && y < 1e170)
                || (lower && -37.5193 < x && x < 8.2924)
                || (upper && -8.2924 < x && x < 37.5193)) {
            xsq = 1.0 / (x * x);
            xnum = p[5] * xsq;
            xden = xsq;
            for (int i = 0; i < 4; ++i) {
                xnum = (xnum + p[i]) * xsq;
                xden = (xden + q[i]) * xsq;
            }
            temp = xsq * (xnum + p[4]) / (xden + q[4]);
            temp = (M_1_SQRT_2PI - temp) / y;

            double X = x;
            xsq = Math.scalb(ctrunc(Math.scalb(X, 4)), -4);
            del = (X - xsq) * (X + xsq);
            if (logP) {
                cum[0] = (-xsq * half(xsq)) - half(del) + rlog(temp);
                if ((lower && x > 0.) || (upper && x <= 0.)) {
                    // R do_del: log1p(-exp(-u) * exp(-del/2) * temp) -
                    // log of (1 - tail_mass), NOT log of a negative product
                    ccum[0] = StrictMath.log1p(-(rexp(-xsq * half(xsq))
                            * rexp(-half(del)) * temp));
                }
            } else {
                cum[0] = rexp(-xsq * half(xsq)) * rexp(-half(del)) * temp;
                ccum[0] = 1.0 - cum[0];
            }
            if (x > 0.) {
                temp = cum[0];
                if (lower) {
                    cum[0] = ccum[0];
                }
                ccum[0] = temp;
            }
        } else {
            if (x > 0) {
                cum[0] = logP ? 0.0 : 1.0;
                ccum[0] = logP ? Double.NEGATIVE_INFINITY : 0.0;
            } else {
                cum[0] = logP ? Double.NEGATIVE_INFINITY : 0.0;
                ccum[0] = logP ? 0.0 : 1.0;
            }
        }
    }

    /** C trunc(): round toward zero. */
    private static double ctrunc(double v) {
        return v >= 0 ? Math.floor(v) : Math.ceil(v);
    }

    /** d_2(x) = ldexp(x,-1) == x/2 "perfectly". */
    private static double half(double v) {
        return Math.scalb(v, -1);
    }

    private RMath() {
    }
}
