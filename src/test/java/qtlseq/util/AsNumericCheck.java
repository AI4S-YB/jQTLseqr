package qtlseq.util;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * Dev study: compare the baseline's as.numeric (%a hex dumped by R) with
 * Double.parseDouble and with the R_strtod5 port on random tokens.
 *
 * Usage: AsNumericCheck TOKENS_AND_HEX
 */
public final class AsNumericCheck {
    public static void main(String[] args) throws IOException {
        List<String> lines = Files.readAllLines(Paths.get(args[0]), StandardCharsets.UTF_8);
        int mism = 0;
        int mismR = 0;
        for (String line : lines) {
            int tab = line.indexOf('\t');
            String tok = line.substring(0, tab);
            String hex = line.substring(tab + 1);
            if (hex.equals("NA")) {
                continue;
            }
            double r = parseHex(hex);
            double j = Double.parseDouble(tok);
            double q = qtlseq.rmath.RStrtod.parse(tok);
            if (Double.doubleToRawLongBits(r) != Double.doubleToRawLongBits(j)) {
                if (mism < 8) {
                    System.out.printf("PARSEDOUBLE MISMATCH %s: r=%s j=%s%n", tok, hex,
                            Double.toHexString(j));
                }
                mism++;
            }
            if (Double.doubleToRawLongBits(r) != Double.doubleToRawLongBits(q)) {
                if (mismR < 40) {
                    System.out.printf("RSTRTOD MISMATCH %s: r=%s q=%s%n", tok, hex,
                            Double.toHexString(q));
                }
                mismR++;
            }
        }
        System.out.println("tokens=" + lines.size() + " parseDouble mismatches=" + mism
                + " RStrtod mismatches=" + mismR);
    }

    static double parseHex(String s) {
        if (s.equals("Inf")) {
            return Double.POSITIVE_INFINITY;
        }
        if (s.equals("-Inf")) {
            return Double.NEGATIVE_INFINITY;
        }
        if (s.equals("NaN")) {
            return Double.NaN;
        }
        // %a form: [-]0x1.<hex>p<exp>
        boolean neg = s.startsWith("-");
        if (neg) {
            s = s.substring(1);
        }
        int p = s.indexOf('p');
        long exp = Long.parseLong(s.substring(p + 1));
        String mant = s.substring(0, p);
        mant = mant.substring(mant.indexOf('x') + 1);
        int dot = mant.indexOf('.');
        String intPart = dot < 0 ? mant : mant.substring(0, dot);
        String fracPart = dot < 0 ? "" : mant.substring(dot + 1);
        long m = Long.parseLong(intPart, 16);
        double f = 0;
        long scale = 16;
        for (int i = 0; i < fracPart.length(); i++) {
            f += (long) Character.digit(fracPart.charAt(i), 16) / (double) scale;
            scale <<= 4;
        }
        double v = (m + f) * Math.pow(2, exp);
        return neg ? -v : v;
    }

    private AsNumericCheck() {
    }
}
