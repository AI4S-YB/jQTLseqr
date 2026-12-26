package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import qtlseq.rmath.GlibcLogExp;

/** Try FMA-contraction variants of glibc's log against an R dump. */
public final class LogVariantTry {

    static double LN2HI = 0x1.62e42fefa3800p-1;
    static double LN2LO = 0x1.ef35793c76730p-45;
    static double[] A = { -0x1.0000000000001p-1, 0x1.555555551305bp-2,
            -0x1.fffffffeb459p-3, 0x1.999b324f10111p-3, -0x1.55575e506c89fp-3 };
    static long OFF = 0x3fe6000000000000L;

    // table accessors from the port
    static double[] invcTab = GlibcLogExp.logInvcTableForTest();
    static double[] logcTab = GlibcLogExp.logLogcTableForTest();

    static double fma(double a, double b, double c) {
        return Math.fma(a, b, c);
    }

    double ln2hi, ln2lo;

    double logVariant(double x, int variant) {
        long ix = Double.doubleToRawLongBits(x);
        long tmp = ix - OFF;
        int i = (int) ((tmp >>> (52 - 7)) % 128);
        long kk = tmp >> 52;
        long iz = ix - (tmp & (0xfffL << 52));
        double invc = invcTab[i];
        double logc = logcTab[i];
        double z = Double.longBitsToDouble(iz);
        if (x == 0.5) {
            System.out.printf("inside0: i=%d kk=%d iz=%s invc=%s logc=%s z=%s%n",
                    i, kk, Long.toHexString(iz), Double.toHexString(invc),
                    Double.toHexString(logc), Double.toHexString(z));
        }
        double r = Math.fma(z, invc, -1.0);
        double kd = (double) kk;
        double w = (variant & 1) != 0 ? fma(kd, ln2hi, logc) : kd * ln2hi + logc;
        double hi = w + r;
        double lo = (variant & 2) != 0 ? fma(kd, ln2lo, w - hi + r)
                : w - hi + r + kd * ln2lo;
        double r2 = r * r;
        if (x == 0.5) {
            double dbgYy = lo + r2 * A[0] + r * r2
                    * (A[1] + r * A[2] + r2 * (A[3] + r * A[4])) + hi;
            System.out.printf("inside2: ln2hi=%s ln2lo=%s r=%s w=%s hi=%s lo=%s yy=%s%n",
                    Double.toHexString(ln2hi), Double.toHexString(ln2lo),
                    Double.toHexString(r), Double.toHexString(w),
                    Double.toHexString(hi), Double.toHexString(lo),
                    Double.toHexString(dbgYy));
        }
        // y = lo + r2*A0 + r*r2*(A1 + r*A2 + r2*(A3 + r*A4)) + hi  (C grouping)
        double inner = (variant & 4) != 0
                ? fma(r2, fma(r, A[4], A[3]), fma(r, A[2], A[1]))
                : A[1] + r * A[2] + r2 * (A[3] + r * A[4]);
        double t1 = (variant & 8) != 0 ? fma(r2, A[0], lo) : lo + r2 * A[0];
        double yy;
        if ((variant & 16) != 0) {
            yy = fma(r * r2, inner, t1) + hi;
        } else {
            yy = t1 + r * r2 * inner + hi;
        }
        if (x == 0.5 && variant == 0) {
            System.out.printf("atReturn: yy=%s inner=%s%n",
                    Double.toHexString(yy), Double.toHexString(inner));
        }
        return yy;
    }

    public void runInit() {
        ln2hi = LN2HI;
        ln2lo = LN2LO;
    }

    void run(String[] args) throws Exception {
        List<String> in = Files.readAllLines(Paths.get(args[0]));
        List<String> ref = Files.readAllLines(Paths.get(args[1]));
        ln2hi = LN2HI;
        ln2lo = LN2LO;
        System.out.printf("ln2hi=%s ln2lo=%s ref0=%s parsed0=%s invc0=%s%n",
                Double.toHexString(ln2hi), Double.toHexString(ln2lo),
                ref.get(0), Double.toHexString(Double.parseDouble(ref.get(0).trim())),
                Double.toHexString(invcTab[80]));
        for (int v = 0; v < 32; v++) {
            int bad = 0;
            long firstAt = -1;
            String first = "";
            for (int i = 0; i < in.size(); i++) {
                double x = Double.parseDouble(in.get(i).trim());
                double got = logVariant(x, v);
                if (Double.doubleToRawLongBits(got) != Double
                        .doubleToRawLongBits(Double.parseDouble(ref.get(i).trim()))) {
                    bad++;
                    if (firstAt < 0) {
                        firstAt = i;
                        first = in.get(i).trim();
                        if (v == 0 && i == 0) {
                            System.out.printf("v0 x=0.5 got=%s ref=%s%n",
                                    Double.toHexString(got), ref.get(0).trim());
                        }
                    }
                }
            }
            System.out.printf("variant %2d: bad=%d/%d%s%n", v, bad, in.size(),
                    bad > 0 ? "  first x=" + first : "  <<< EXACT");
        }
    }

    public static void main(String[] args) throws Exception {
        new LogVariantTry().run(args);
    }
}
