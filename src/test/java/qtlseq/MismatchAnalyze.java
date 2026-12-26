package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Root-cause analysis of the rformat_big.txt mismatches against the corpus's
 * R side (Windows R 4.3.2): exact-arithmetic classification of every
 * mismatch, corpus-wide tie statistics, and an optional cross-check against
 * WSL R 4.1.2 outputs (the byte-comparison baseline).
 *
 * Usage: MismatchAnalyze <corpus> <dumpOut> [wslOutAlignedWithDump]
 */
public final class MismatchAnalyze {

    private static final BigInteger[] P5 = new BigInteger[1075];

    static {
        P5[0] = BigInteger.ONE;
        for (int i = 1; i < P5.length; i++) {
            P5[i] = P5[i - 1].multiply(BigInteger.valueOf(5));
        }
    }

    static BigDecimal exact(double v) {
        long bits = Double.doubleToRawLongBits(v);
        boolean neg = bits < 0;
        int exp = (int) ((bits >> 52) & 0x7ff);
        long frac = bits & 0x000fffffffffffffL;
        BigInteger u;
        int scale;
        if (exp == 0) {
            u = BigInteger.valueOf(frac).multiply(P5[1074]);
            scale = 1074;
        } else {
            u = BigInteger.valueOf(frac | 0x0010000000000000L);
            int k = exp - 1075;
            if (k >= 0) {
                u = u.shiftLeft(k);
                scale = 0;
            } else {
                u = u.multiply(P5[-k]);
                scale = -k;
            }
        }
        BigDecimal r = new BigDecimal(u, scale);
        return neg ? r.negate() : r;
    }

    /** parsed shape of an as.character output */
    static final class Shape {
        boolean expForm;
        int exp;          // exponent (exp form)
        int lastRank;     // absolute decimal rank (0 = units) of the last kept digit
        String digits;    // all kept digits, no sign, no dot
        BigDecimal value; // exact numeric value of the printed string
        int nsig;         // significant digits kept (after trailing-zero drop)
    }

    static Shape parse(String s) {
        Shape sh = new Shape();
        boolean neg = s.startsWith("-");
        String body = neg ? s.substring(1) : s;
        sh.value = new BigDecimal(s);
        int e = body.indexOf('e');
        if (e >= 0) {
            sh.expForm = true;
            sh.exp = Integer.parseInt(body.substring(e + 1));
            body = body.substring(0, e);
        }
        int dot = body.indexOf('.');
        String digits = body.replace(".", "");
        sh.digits = digits;
        int fracCount = dot >= 0 ? body.length() - dot - 1 : 0;
        sh.lastRank = sh.expForm ? sh.exp - fracCount : -fracCount;
        int first = 0;
        while (first < digits.length() - 1 && digits.charAt(first) == '0') {
            first++;
        }
        sh.nsig = digits.length() - first;
        return sh;
    }

    /** exact decimal digit at absolute rank r (0 = units, -1 tenths, 1 tens), '0' outside */
    static char digitAt(String plain, int pointAt, int r) {
        int idx = r >= 0 ? pointAt - 1 + r : pointAt - r;
        if (idx < 0 || idx >= plain.length() || idx == pointAt) {
            return '0';
        }
        return plain.charAt(idx);
    }

    /** round |v| to a multiple of 10^rank, half-even (the glibc-correct rounding) */
    static BigDecimal roundAtRank(BigDecimal v, int rank) {
        return v.abs().movePointLeft(rank).setScale(0, RoundingMode.HALF_EVEN).movePointRight(rank);
    }

    /** 10^k rounded to a p-bit significand, half-even (p=53 double, p=64 x87). */
    static BigDecimal pow10Rounded(int k, int p) {
        BigInteger n = P5[k]; // 10^k = 5^k * 2^k exactly
        int bl = n.bitLength();
        if (bl <= p) {
            return new BigDecimal(n.shiftLeft(k));
        }
        int drop = bl - p - 1;
        BigInteger q = n.shiftRight(drop); // p+1 bits, top bit set
        boolean sticky = n.getLowestSetBit() < drop;
        boolean up = q.testBit(0) && (sticky || q.testBit(1));
        BigInteger m = q.shiftRight(1);
        if (up) {
            m = m.add(BigInteger.ONE);
        }
        int e2 = k + drop + 1;
        // m * 2^e2
        BigDecimal r;
        if (e2 >= 0) {
            r = new BigDecimal(m.shiftLeft(e2));
        } else {
            r = new BigDecimal(m, -e2);
        }
        return r;
    }

    public static void main(String[] args) throws Exception {
        String corpus = args[0];
        String dumpPath = args[1];
        String wslPath = args.length > 2 ? args[2] : null;

        List<String[]> mism = new ArrayList<>(); // input, win, ours
        long tiesTotal = 0, tiesKEven = 0, tiesKOdd = 0;
        long tieMismatchKEven = 0, tieMismatchKOdd = 0;
        try (BufferedReader br = Files.newBufferedReader(Paths.get(corpus), StandardCharsets.ISO_8859_1)) {
            String line;
            while ((line = br.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab < 0) {
                    continue;
                }
                String in = line.substring(0, tab).replace("Inf", "Infinity").replace("inf", "infinity");
                double v = Double.parseDouble(in);
                String win = line.substring(tab + 1);
                String ours = qtlseq.rformat.RFormat.encodeDouble(v);
                if (!ours.equals(win)) {
                    mism.add(new String[]{in, win, ours});
                }
                if (Double.isFinite(v) && v != 0) {
                    Shape sh = parse(ours);
                    BigDecimal ex = exact(Math.abs(v));
                    String plain = ex.toPlainString();
                    int pointAt = plain.indexOf('.');
                    if (pointAt < 0) {
                        pointAt = plain.length();
                    }
                    int fracLen = pointAt >= 0 && plain.indexOf('.') >= 0 ? plain.length() - pointAt - 1 : 0;
                    int r = sh.lastRank - 1;
                    if (digitAt(plain, pointAt, r) == '5') {
                        boolean allZero = true;
                        for (int q = r - 1; q >= -fracLen; q--) {
                            if (digitAt(plain, pointAt, q) != '0') {
                                allZero = false;
                                break;
                            }
                        }
                        if (allZero) {
                            char kept = digitAt(plain, pointAt, sh.lastRank);
                            boolean even = (kept - '0') % 2 == 0;
                            tiesTotal++;
                            if (even) {
                                tiesKEven++;
                            } else {
                                tiesKOdd++;
                            }
                            if (!ours.equals(win)) {
                                if (even) {
                                    tieMismatchKEven++;
                                } else {
                                    tieMismatchKOdd++;
                                }
                            }
                        }
                    }
                }
            }
        }

        int shape = 0, tieAway = 0, tieWeird = 0, nonTie = 0;
        List<String> shapeCases = new ArrayList<>();
        List<String> nonTieCases = new ArrayList<>();
        List<String> tieWeirdCases = new ArrayList<>();
        for (String[] m : mism) {
            double v = Double.parseDouble(m[0].replace("Inf", "Infinity").replace("inf", "infinity"));
            String win = m[1], ours = m[2];
            Shape so = parse(ours), sw = parse(win);
            BigDecimal ex = exact(Math.abs(v));
            if (so.expForm != sw.expForm || so.nsig != sw.nsig
                    || (so.expForm && so.exp != sw.exp)) {
                shape++;
                // print tail at OUR precision: if it sits within ~0.01 of 0.5,
                // a printf boundary flip onto a trailing zero (then dropped)
                // explains the shorter windows string without any nsig change
                BigDecimal shifted = ex.movePointLeft(so.lastRank);
                BigDecimal tail = shifted.subtract(shifted.setScale(0, RoundingMode.FLOOR));
                shapeCases.add(m[0] + "\twin=" + win + "\tours=" + ours
                        + "\ttail@ours=" + tail.round(new MathContext(6)).toPlainString());
                continue;
            }
            String plain = ex.toPlainString();
            int pointAt = plain.indexOf('.');
            if (pointAt < 0) {
                pointAt = plain.length();
            }
            int fracLen = plain.indexOf('.') >= 0 ? plain.length() - pointAt - 1 : 0;
            int r = so.lastRank - 1;
            boolean tie = digitAt(plain, pointAt, r) == '5';
            if (tie) {
                for (int q = r - 1; q >= -fracLen; q--) {
                    if (digitAt(plain, pointAt, q) != '0') {
                        tie = false;
                        break;
                    }
                }
            }
            if (tie) {
                boolean winAway = sw.value.abs().compareTo(so.value.abs()) > 0;
                if (winAway) {
                    tieAway++;
                } else {
                    tieWeird++;
                    tieWeirdCases.add(m[0] + "\twin=" + win + "\tours=" + ours);
                }
            } else {
                nonTie++;
                BigDecimal correct = roundAtRank(ex, so.lastRank);
                String units;
                try {
                    units = sw.value.abs().subtract(correct).movePointLeft(so.lastRank)
                            .toBigIntegerExact().toString();
                } catch (ArithmeticException ae) {
                    units = "NONINT(sw=" + sw.value + ", correct=" + correct + ", rank=" + so.lastRank + ")";
                }
                // tail fraction beyond the round-down base, in last-digit units
                BigDecimal base = ex.movePointLeft(so.lastRank).setScale(0, RoundingMode.FLOOR)
                        .movePointRight(so.lastRank);
                BigDecimal tail = ex.subtract(base).movePointLeft(so.lastRank);
                nonTieCases.add(m[0] + "\twin=" + win + "\tours=" + ours
                        + "\ttail=" + tail.round(new MathContext(6)).toPlainString()
                        + "\twinErr=" + units + "u");
            }
        }

        try (BufferedWriter bw = Files.newBufferedWriter(Paths.get(dumpPath), StandardCharsets.ISO_8859_1)) {
            for (String[] m : mism) {
                bw.write(m[0] + "\t" + m[1] + "\t" + m[2] + "\n");
            }
        }

        String wslSummary = "(not provided)";
        if (wslPath != null) {
            long wslAgreeOurs = 0, wslAgreeWin = 0, wslNeither = 0;
            List<String> neither = new ArrayList<>();
            try (BufferedReader dm = Files.newBufferedReader(Paths.get(dumpPath), StandardCharsets.ISO_8859_1);
                 BufferedReader wm = Files.newBufferedReader(Paths.get(wslPath), StandardCharsets.ISO_8859_1)) {
                String dl, wl;
                while ((dl = dm.readLine()) != null && (wl = wm.readLine()) != null) {
                    String[] p = dl.split("\t", -1);
                    if (wl.equals(p[2])) {
                        wslAgreeOurs++;
                    } else if (wl.equals(p[1])) {
                        wslAgreeWin++;
                    } else {
                        wslNeither++;
                        neither.add(dl + "\twsl=" + wl);
                    }
                }
            }
            wslSummary = "wsl==ours: " + wslAgreeOurs + ", wsl==windows: " + wslAgreeWin
                    + ", wsl==neither: " + wslNeither
                    + (neither.isEmpty() ? "" : "\nNEITHER CASES:\n" + String.join("\n", neither.subList(0, Math.min(10, neither.size()))));
        }

        System.out.println("mismatches total: " + mism.size());
        System.out.println("  exact tie, windows rounded away-from-zero: " + tieAway);
        System.out.println("  exact tie, windows other direction: " + tieWeird
                + (tieWeirdCases.isEmpty() ? "" : "\n" + String.join("\n", tieWeirdCases.subList(0, Math.min(5, tieWeirdCases.size())))));
        System.out.println("  non-tie (conversion error): " + nonTie + " - first 8:");
        for (String s : nonTieCases.subList(0, Math.min(8, nonTieCases.size()))) {
            System.out.println("    " + s);
        }
        // tail-distance distribution for non-tie cases
        int nearHalf = 0;
        for (String s : nonTieCases) {
            int i = s.indexOf("tail=");
            BigDecimal t = new BigDecimal(s.substring(i + 5, s.indexOf("\t", i)));
            if (t.subtract(new BigDecimal("0.5")).abs().compareTo(new BigDecimal("0.01")) < 0) {
                nearHalf++;
            }
        }
        System.out.println("    (tails within 0.01 of the 0.5 boundary: " + nearHalf + "/" + nonTie + ")");
        System.out.println("  shape/nsig divergence: " + shape + " - all:");
        for (String s : shapeCases) {
            System.out.println("    " + s);
        }
        int shapeNearHalf = 0, shapeFar = 0;
        BigDecimal B01 = new BigDecimal("0.01");
        for (String s : shapeCases) {
            int i = s.indexOf("tail@ours=");
            BigDecimal t = new BigDecimal(s.substring(i + 10));
            if (t.subtract(new BigDecimal("0.5")).abs().compareTo(B01) < 0) {
                shapeNearHalf++;
            } else {
                shapeFar++;
            }
        }
        System.out.println("    (shape-case print tails within 0.01 of 0.5: " + shapeNearHalf
                + "/" + shape + "; farther: " + shapeFar + ")");
        // windows double-precision simulation: does it reproduce windows' nsig?
        int simWinN = 0, simOursN = 0, simNeither = 0, simTried = 0;
        for (String[] m : mism) {
            double v = Double.parseDouble(m[0].replace("Inf", "Infinity").replace("inf", "infinity"));
            if (!Double.isFinite(v) || v == 0) {
                continue;
            }
            simTried++;
            int sim = winSim(Math.abs(v)).nsig;
            int winN = parse(m[1]).nsig;
            int ourN = parse(m[2]).nsig;
            if (sim == winN) {
                simWinN++;
            } else if (sim == ourN) {
                simOursN++;
            } else {
                simNeither++;
            }
        }
        System.out.println();
        System.out.println("double-precision scientific() simulation over all mismatches:");
        System.out.println("  sim nsig == windows nsig: " + simWinN + "/" + simTried);
        System.out.println("  sim nsig == ours nsig:    " + simOursN + "/" + simTried);
        System.out.println("  sim nsig == neither:      " + simNeither + "/" + simTried);
        System.out.println();
        System.out.println("corpus ties at printed precision: " + tiesTotal
                + " (kept-digit even: " + tiesKEven + ", odd: " + tiesKOdd + ")");
        System.out.println("  tie mismatches with kept-digit even: " + tieMismatchKEven + "/" + tiesKEven);
        System.out.println("  tie mismatches with kept-digit odd:  " + tieMismatchKOdd + "/" + tiesKOdd);
        System.out.println();
        System.out.println(wslSummary);
    }

    /** For nsig-divergence cases: compare the exact 80-bit alpha computation
     * (our port / WSL x87) with the all-double computation (long double ==
     * double on Windows UCRT builds). */
    static String shapeAnalysis(double v, String win, String ours) {
        double r = Math.abs(v);
        int kp = (int) Math.floor(Math.log10(r)) - 15 + 1;
        StringBuilder sb = new StringBuilder();
        sb.append("in=").append(v).append("\twin=").append(win).append("\tours=").append(ours)
                .append("\tkp=").append(kp);
        try {
            WinSim s = winSim(r);
            sb.append("\tdoublePath: rPrec=").append(s.rPrec)
                    .append(" alpha=").append(s.alpha)
                    .append(" nsig=").append(s.nsig)
                    .append(" (win nsig=").append(parse(win).nsig)
                    .append(", ours nsig=").append(parse(ours).nsig).append(")");
        } catch (Exception e) {
            sb.append("\tsim failed: ").append(e);
        }
        return sb.toString();
    }

    static final class WinSim {
        double rPrec;
        double alpha;
        int nsig;
    }

    /** 10^k as R's tbl/powl supply it to a double-precision build. */
    static double pow10D(int k) {
        if (k <= 22) {
            return Double.parseDouble("1e" + k);
        }
        return Math.pow(10.0, (double) k);
    }

    /** decompose v>0: v = m * 2^e (subnormals included). */
    static long[] decomp(double v) {
        long bits = Double.doubleToRawLongBits(v);
        int exp = (int) ((bits >> 52) & 0x7ff);
        long frac = bits & 0x000fffffffffffffL;
        if (exp == 0) {
            return new long[]{frac, -1074};
        }
        return new long[]{frac | 0x0010000000000000L, exp - 1075};
    }

    /** round n*2^e to a p-bit significand (half-even); returns m,e with m in [2^(p-1), 2^p]. */
    static Object[] roundP(BigInteger n, int e, int p) {
        int bl = n.bitLength();
        if (bl <= p) {
            return new Object[]{n, e};
        }
        int drop = bl - p - 1;
        BigInteger q = n.shiftRight(drop);
        boolean sticky = n.getLowestSetBit() < drop;
        boolean up = q.testBit(0) && (sticky || q.testBit(1));
        BigInteger m = q.shiftRight(1);
        if (up) {
            m = m.add(BigInteger.ONE);
        }
        int e2 = e + drop + 1;
        if (m.bitLength() > p) {
            m = m.shiftRight(1);
            e2 += 1;
        }
        return new Object[]{m, e2};
    }

    static double toD(BigInteger m, int e) {
        return Double.longBitsToDouble(((long) (e + 1075) << 52) | (m.longValue() - (1L << 52)));
    }

    /** a*b with one correctly-rounded double result (exact product, then round53). */
    static double mulD(double a, double b) {
        long[] da = decomp(a), db = decomp(b);
        Object[] r = roundP(BigInteger.valueOf(da[0]).multiply(BigInteger.valueOf(db[0])),
                (int) (da[1] + db[1]), 53);
        return toD((BigInteger) r[0], (Integer) r[1]);
    }

    /** a/b with one correctly-rounded double result. */
    static double divD(double a, double b) {
        long[] da = decomp(a), db = decomp(b);
        BigInteger n1 = BigInteger.valueOf(da[0]);
        BigInteger n2 = BigInteger.valueOf(db[0]);
        int shift = Math.max(0, 66 + n2.bitLength() - n1.bitLength());
        BigInteger[] qr = n1.shiftLeft(shift).divideAndRemainder(n2);
        Object[] r = roundP(qr[0], (int) (da[1] - db[1] - shift), 53);
        return toD((BigInteger) r[0], (Integer) r[1]);
    }

    /** format.c scientific() compiled with long double == double. */
    static WinSim winSim(double r) {
        WinSim s = new WinSim();
        int kp = (int) Math.floor(Math.log10(r)) - 14;
        double rPrec;
        if (kp > 0) {
            rPrec = divD(r, pow10D(kp));
        } else if (kp < 0) {
            rPrec = mulD(r, pow10D(-kp));
        } else {
            rPrec = r;
        }
        if (rPrec < 1e14) {
            rPrec = mulD(rPrec, 10.0);
        }
        double alpha = Math.rint(rPrec);
        int nsig = 15;
        double a = alpha;
        for (int j = 1; j <= 15; j++) {
            a /= 10.0;
            if (a == Math.floor(a)) {
                nsig--;
            } else {
                break;
            }
        }
        if (nsig == 0) {
            nsig = 1;
        }
        s.rPrec = rPrec;
        s.alpha = alpha;
        s.nsig = nsig;
        return s;
    }

    private MismatchAnalyze() {
    }
}
