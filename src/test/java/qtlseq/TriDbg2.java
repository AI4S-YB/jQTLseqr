package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

public class TriDbg2 {
    public static void main(String[] a) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(a[0]), StandardCharsets.ISO_8859_1);
        int n = lines.size();
        double[] pos = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            String[] p = lines.get(i).split("\t");
            pos[i] = Double.parseDouble(p[0]);
            y[i] = Double.parseDouble(p[1]);
        }
        double h = Double.parseDouble(a[1]);
        qtlseq.rmath.Locfit.Fit fit = qtlseq.rmath.Locfit.fit(pos, y, h);
        List<String> r = Files.readAllLines(Paths.get(a[2]), StandardCharsets.ISO_8859_1);
        int bad = 0;
        for (int i = 0; i < n; i++) {
            double jv = qtlseq.rmath.Locfit.predict(fit, pos[i]);
            double rv = Double.parseDouble(r.get(i));
            if (Double.doubleToRawLongBits(jv) != Double.doubleToRawLongBits(rv)) {
                bad++;
                if (bad <= 6) {
                    System.out.println("i=" + i + " pos=" + (long) pos[i]
                            + " r=" + qtlseq.rformat.RFormat.encodeDouble(rv)
                            + " j=" + qtlseq.rformat.RFormat.encodeDouble(jv)
                            + " ulp=" + (Double.doubleToRawLongBits(jv) - Double.doubleToRawLongBits(rv)));
                }
            }
        }
        System.out.println("diffs=" + bad + "/" + n);
    }
}
