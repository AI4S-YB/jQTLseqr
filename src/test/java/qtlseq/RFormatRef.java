package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.rformat.X87;

/**
 * Snapshot of the pre-rewrite RFormat implementation, kept only as a
 * reference oracle for the RFormatSweep harness (old vs new must agree).
 */
public final class RFormatRef {

    private static final int DIGITS = 15; // DBL_DIG
    private static final int KP_MAX = 27;

    public static String encodeDouble(double x) {
        if (Double.isNaN(x)) {
            return "NaN";
        }
        if (x == 0.0) {
            x = 0.0;
        }
        if (x == Double.POSITIVE_INFINITY) {
            return "Inf";
        }
        if (x == Double.NEGATIVE_INFINITY) {
            return "-Inf";
        }

        Sci sci = scientific(x);
        int left = sci.kpower + 1;
        if (sci.roundingWidens) {
            left--;
        }
        int neg = sci.neg;
        int sleft = neg + ((left <= 0) ? 1 : left);
        int right = sci.nsig - left;

        int rgt = Math.max(right, 0);
        int mxl = left;
        int mnl = left;
        int mxsl = sleft;
        int mxns = sci.nsig;

        if (mxl < 0) {
            mxsl = 1 + neg;
        }
        int wF = mxsl + rgt + (rgt != 0 ? 1 : 0);

        int e = (mxl > 100 || mnl <= -99) ? 2 : 1;
        int d = mxns - 1;
        int w = neg + (d > 0 ? 1 : 0) + d + 4 + e;
        int scipen = 0;
        if (wF <= w + scipen) {
            e = 0;
            d = rgt;
        }
        return encodeRealDrop0(x, d, e);
    }

    private static Sci scientific(double xv) {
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

        int kp = (int) Math.floor(Math.log10(r)) - DIGITS + 1;

        X87 rPrec = X87.of(r);
        if (Math.abs(kp) <= KP_MAX) {
            if (kp > 0) {
                rPrec = rPrec.divide(X87.pow10(kp));
            } else if (kp < 0) {
                rPrec = rPrec.multiply(X87.pow10(-kp));
            }
        } else {
            rPrec = rPrec.divide(X87.pow10(kp));
        }
        if (rPrec.lessThanPow10(DIGITS - 1)) {
            rPrec = rPrec.multiply(X87.of(10.0));
            kp--;
        }
        long rounded = rPrec.nearbyint();
        double alpha = (double) rounded;

        int nsig = DIGITS;
        for (int j = 1; j <= DIGITS; j++) {
            alpha /= 10.0;
            if (alpha == Math.floor(alpha)) {
                nsig--;
            } else {
                break;
            }
        }
        if (nsig == 0 && DIGITS > 0) {
            nsig = 1;
            kp += 1;
        }
        s.kpower = kp + DIGITS - 1;
        s.nsig = nsig;

        int rgt = DIGITS - s.kpower;
        rgt = rgt < 0 ? 0 : Math.min(rgt, KP_MAX);
        double fuzz = 0.5 / pow10Double(rgt);
        s.roundingWidens = s.kpower > 0 && s.kpower <= KP_MAX && r < pow10Double(s.kpower) - fuzz;
        return s;
    }

    private static double pow10Double(int e) {
        if (e <= 22) {
            return Double.parseDouble("1e" + e);
        }
        return Math.pow(10.0, e);
    }

    private static String encodeRealDrop0(double x, int d, int e) {
        String buff;
        if (e != 0) {
            java.math.BigDecimal a = exactDecimal(x).abs();
            boolean neg = exactDecimal(x).signum() < 0;
            int exp10 = a.precision() - a.scale() - 1;
            java.math.BigDecimal scaled = a.scaleByPowerOfTen(-exp10);
            while (scaled.compareTo(java.math.BigDecimal.TEN) >= 0) {
                exp10++;
                scaled = scaled.scaleByPowerOfTen(-1);
            }
            while (scaled.compareTo(java.math.BigDecimal.ONE) < 0) {
                exp10--;
                scaled = scaled.scaleByPowerOfTen(1);
            }
            java.math.BigDecimal r = scaled.round(new java.math.MathContext(d + 1,
                    java.math.RoundingMode.HALF_EVEN));
            if (r.compareTo(java.math.BigDecimal.TEN) >= 0) {
                exp10++;
                r = r.scaleByPowerOfTen(-1);
            }
            String digits = r.unscaledValue().toString();
            while (digits.length() < d + 1) {
                digits = digits + "0";
            }
            StringBuilder sb = new StringBuilder();
            if (neg) {
                sb.append('-');
            }
            sb.append(digits.charAt(0));
            if (d != 0) {
                sb.append('.');
                sb.append(digits, 1, digits.length());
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
            buff = sb.toString();
        } else {
            java.math.BigDecimal r = exactDecimal(x).setScale(d, java.math.RoundingMode.HALF_EVEN);
            buff = r.toPlainString();
        }
        int dot = buff.indexOf('.');
        if (dot >= 0) {
            int p = dot + 1;
            int replace = dot;
            while (p < buff.length() && buff.charAt(p) >= '0' && buff.charAt(p) <= '9') {
                if (buff.charAt(p) != '0') {
                    replace = p + 1;
                }
                p++;
            }
            if (replace != p) {
                buff = buff.substring(0, replace) + buff.substring(p);
            }
        }
        return buff;
    }

    private static java.math.BigDecimal exactDecimal(double x) {
        long bits = Double.doubleToRawLongBits(x);
        boolean neg = bits < 0;
        int exp = (int) ((bits >> 52) & 0x7ff);
        long frac = bits & 0x000fffffffffffffL;
        java.math.BigInteger unscaled;
        int scale;
        if (exp == 0) {
            unscaled = java.math.BigInteger.valueOf(frac)
                    .multiply(java.math.BigInteger.valueOf(5).pow(1074));
            scale = 1074;
        } else {
            unscaled = java.math.BigInteger.valueOf(frac | 0x0010000000000000L);
            int k = exp - 1075;
            if (k >= 0) {
                unscaled = unscaled.shiftLeft(k);
                scale = 0;
            } else {
                unscaled = unscaled.multiply(java.math.BigInteger.valueOf(5).pow(-k));
                scale = -k;
            }
        }
        java.math.BigDecimal r = new java.math.BigDecimal(unscaled, scale);
        return neg ? r.negate() : r;
    }

    private static final class Sci {
        int neg;
        int kpower;
        int nsig;
        boolean roundingWidens;
    }

    private RFormatRef() {
    }
}
