package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import qtlseq.rformat.RFormat;

/** Dumps RFormat.scientific() internals for diagnosis. */
public class RFormatDiag {

    public static void main(String[] args) throws Exception {
        double[] tests = {
                Double.parseDouble("4.94065645841247e-324"),
                Double.parseDouble("1.2539472132899101e-09"),
                Double.parseDouble("-8.156868170703913e-09"),
        };
        Method sci = RFormat.class.getDeclaredMethod("scientific", double.class);
        sci.setAccessible(true);
        Class<?> sciCls = Class.forName("qtlseq.rformat.RFormat$Sci");
        for (double v : tests) {
            Object s = sci.invoke(null, v);
            System.out.printf("input %.17g log10=%.17g floor=%d ->%n", v,
                    StrictMath.log10(v), (int) StrictMath.floor(StrictMath.log10(v)));
            for (Field f : sciCls.getDeclaredFields()) {
                f.setAccessible(true);
                System.out.println("  " + f.getName() + " = " + f.get(s));
            }
            System.out.println("  encode = " + RFormat.encodeDouble(v));
        }
    }
}
