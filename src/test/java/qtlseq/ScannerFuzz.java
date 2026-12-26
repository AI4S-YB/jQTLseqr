package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.lang.reflect.Method;
import java.util.Random;

/** Property test: fast scanners must agree with the original regexes. */
public final class ScannerFuzz {

    public static void main(String[] args) throws Exception {
        System.exit(run() ? 0 : 1);
    }

    /** Runs the 400k-string property check; true iff no mismatch. */
    static boolean run() throws Exception {
        Class<?> cls = Class.forName("qtlseq.io.TableReader");
        Method isInt = cls.getDeclaredMethod("isIntFast", String.class);
        Method isDbl = cls.getDeclaredMethod("isDoubleFast", String.class);
        isInt.setAccessible(true);
        isDbl.setAccessible(true);
        java.util.regex.Pattern INT_RE = java.util.regex.Pattern
                .compile("^[+-]?[0-9]+$");
        java.util.regex.Pattern DOUBLE_RE = java.util.regex.Pattern
                .compile("^[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?$");

        String[] tokens = { "0", "1", "-1", "+1", "123456789", "1.5", ".5", "5.",
                "-.25", "1e5", "1E-5", "1.5e+3", ".5e0", "+.5", "+5.", "1e", "e5",
                "1.2.3", ".", "-", "+", "", "NA", "NaN", "Inf", "-Inf", "infinity",
                "1e999999", "0.0.0", "1 ", " 1", "1_000", "0x1p3", "--1", "1-",
                "1.5e", "1.5e5.5", "٢٣", "1٢", "٠" };
        Random r = new Random(7);
        long checked = 0;
        for (int iter = 0; iter < 400000; iter++) {
            String s;
            if (iter < tokens.length * 8) {
                s = tokens[iter % tokens.length];
                if (r.nextBoolean()) {
                    s = s + (char) ('0' + r.nextInt(10));
                }
                if (r.nextBoolean()) {
                    s = (r.nextBoolean() ? "-" : "+") + s;
                }
            } else {
                StringBuilder b = new StringBuilder();
                int len = 1 + r.nextInt(8);
                String alpha = "0123456789.eE+-  ";
                for (int i = 0; i < len; i++) {
                    b.append(alpha.charAt(r.nextInt(alpha.length())));
                }
                s = b.toString();
            }
            boolean expInt = INT_RE.matcher(s).matches();
            boolean gotInt = (Boolean) isInt.invoke(null, s);
            boolean expDbl = DOUBLE_RE.matcher(s).matches();
            boolean gotDbl = (Boolean) isDbl.invoke(null, s);
            if (expInt != gotInt || expDbl != gotDbl) {
                System.out.println("MISMATCH int(exp=" + expInt + " got=" + gotInt
                        + ") dbl(exp=" + expDbl + " got=" + gotDbl + ") s=[" + s + "]");
                return false;
            }
            checked++;
        }
        System.out.println("SCANNER_FUZZ_OK " + checked + " strings");
        return true;
    }

    private ScannerFuzz() {
    }
}
