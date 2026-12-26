package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

public class TriWay {
    public static void main(String[] a) throws Exception {
        List<String> data = Files.readAllLines(Paths.get(a[0]), StandardCharsets.ISO_8859_1);
        List<String> r = Files.readAllLines(Paths.get(a[1]), StandardCharsets.ISO_8859_1);
        List<String> o = Files.readAllLines(Paths.get(a[2]), StandardCharsets.ISO_8859_1);
        int n = data.size();
        double[] pos = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            String[] p = data.get(i).split("\t");
            pos[i] = Double.parseDouble(p[0]);
            y[i] = Double.parseDouble(p[1]);
        }
        double h = Double.parseDouble(a[3]);
        qtlseq.rmath.Locfit.Fit fit = qtlseq.rmath.Locfit.fit(pos, y, h);
        int oR = 0, oO = 0, oBoth = 0, oNone = 0;
        for (int i = 0; i < n; i++) {
            double jv = qtlseq.rmath.Locfit.predict(fit, pos[i]);
            double rv = Double.parseDouble(r.get(i));
            double ov = Double.parseDouble(o.get(i).replaceAll(".* y=", "").trim());
            boolean jR = Double.doubleToRawLongBits(jv) == Double.doubleToRawLongBits(rv);
            boolean jO = Double.doubleToRawLongBits(jv) == Double.doubleToRawLongBits(ov);
            if (jR && jO) oBoth++;
            else if (jR) oR++;
            else if (jO) oO++;
            else oNone++;
            if (!(jR && jO) && (oR + oO + oNone) <= 3) {
                System.out.printf("i=%d pos=%d R=%.17g O=%.17g J=%.17g ulpR=%d ulpO=%d%n",
                        i, (long) pos[i], rv, ov, jv,
                        Double.doubleToRawLongBits(jv) - Double.doubleToRawLongBits(rv),
                        Double.doubleToRawLongBits(jv) - Double.doubleToRawLongBits(ov));
            }
        }
        System.out.println("J==R only: " + oR + "  J==O only: " + oO
                + "  J==both: " + oBoth + "  J==neither: " + oNone);
    }
}
