package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.rmath.GlibcLogExp;

/** Decompose pnorm tail factors for the 2 deep-tail corpus cases. */
public final class PnormDiag {

    public static void main(String[] args) {
        double[] xs = { -26.614035087719298, -25.130325814536342 };
        for (double x : xs) {
            double X = x;
            double xsq = Math.scalb(ctrunc(Math.scalb(X, 4)), -4);
            double del = (X - xsq) * (X + xsq);
            double a1 = -(xsq * (xsq / 2));
            double a2 = -(del / 2);
            System.out.println("x=" + x);
            System.out.println("  xsq=" + Double.toHexString(xsq));
            System.out.println("  del=" + Double.toHexString(del));
            System.out.println("  a1=" + Double.toHexString(a1));
            System.out.println("  a2=" + Double.toHexString(a2));
            System.out.println("  exp(a1)=" + Double.toHexString(GlibcLogExp.exp(a1)));
            System.out.println("  exp(a2)=" + Double.toHexString(GlibcLogExp.exp(a2)));
        }
    }

    private static double ctrunc(double v) {
        return v >= 0 ? Math.floor(v) : Math.ceil(v);
    }

    private PnormDiag() {
    }
}
