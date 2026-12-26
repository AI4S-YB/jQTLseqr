package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import qtlseq.rmath.GlibcLogExp;

/** Try FMA-contracted variants of glibc's exp against an R dump. */
public final class ExpFmaTry {

    static double InvLn2N = 0x1.71547652b82fep0 * 128;
    static double NegLn2hi = -0x1.62e42fefa0000p-8;
    static double NegLn2lo = -0x1.cf79abc9e3b3ap-47;
    static double Shift = 0x1.8p52;
    static double C2 = 0x1.ffffffffffdbdp-2;
    static double C3 = 0x1.555555555543cp-3;
    static double C4 = 0x1.55555cf172b91p-5;
    static double C5 = 0x1.1111167a4d017p-7;
    static long[] TAB = GlibcLogExp.expTableForTest();

    static double fma(double a, double b, double c) {
        // exact round(a*b + c)
        BigDecimal p = new BigDecimal(a).multiply(new BigDecimal(b));
        return p.add(new BigDecimal(c)).doubleValue();
    }

    static double expA(double x) {
        // candidate A: GCC-style contraction
        double abstop = Double.toHexString(x).isEmpty() ? 0 : top12(x) & 0x7ff;
        double z = InvLn2N * x;
        double kd = z + Shift;
        long ki = Double.doubleToRawLongBits(kd);
        kd -= Shift;
        double r = fma(kd, NegLn2lo, fma(kd, NegLn2hi, x));
        int idx = (int) (2 * (Long.remainderUnsigned(ki, 128)));
        long top = ki << 45;
        double tail = Double.longBitsToDouble(TAB[idx]);
        long sbits = TAB[idx + 1] + top;
        double r2 = r * r;
        double t = fma(r2 * r2, fma(r, C5, C4),
                fma(r2, fma(r, C3, C2), tail + r));
        if (abstop == 0) {
            return Double.NaN; // not exercised in sweep
        }
        double scale = Double.longBitsToDouble(sbits);
        return fma(scale, t, scale);
    }

    static long top12(double x) {
        return Double.doubleToRawLongBits(x) >>> 52;
    }

    public static void main(String[] args) throws Exception {
        List<String> in = Files.readAllLines(Paths.get(args[0]));
        List<String> ref = Files.readAllLines(Paths.get(args[1]));
        int bad = 0;
        int firstBad = -1;
        for (int i = 0; i < in.size(); i++) {
            double x = Double.parseDouble(in.get(i).trim());
            String got = Double.toHexString(expA(x));
            if (!got.equalsIgnoreCase(ref.get(i).trim())) {
                bad++;
                if (firstBad < 0) {
                    firstBad = i;
                    System.out.println("first diff #" + i + " x=" + in.get(i).trim()
                            + " ref=" + ref.get(i).trim() + " got=" + got);
                }
            }
        }
        System.out.println("bad=" + bad + "/" + in.size());
    }

    private ExpFmaTry() {
    }
}
