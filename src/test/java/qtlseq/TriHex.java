package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Hex dump of the port's locfit internals: pc, vertex values, predictions. */
public class TriHex {

    public static void main(String[] a) throws Exception {
        List<String> data = Files.readAllLines(Paths.get(a[0]), StandardCharsets.ISO_8859_1);
        int n = data.size();
        double[] pos = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            String[] p = data.get(i).split("\t");
            pos[i] = Double.parseDouble(p[0]);
            y[i] = Double.parseDouble(p[1]);
        }
        double h = Double.parseDouble(a[1]);
        qtlseq.rmath.Locfit.Fit fit = qtlseq.rmath.Locfit.fit(pos, y, h);
        System.out.println("PCHEX coef=" + Double.toHexString(fit.pcCoef));
        int vi = 0;
        for (qtlseq.rmath.Locfit.Vertex v : fit.vertices) {
            System.out.printf("v[%d] x=%.17g local=%a full=%a pseudo=%b%n",
                    vi++, v.x, v.value, v.value + fit.pcCoef, v.pseudo);
        }
        for (int i = 0; i < n; i++) {
            double jv = qtlseq.rmath.Locfit.predict(fit, pos[i]);
            System.out.printf("p[%d] x=%.0f pred=%a%n", i, pos[i], jv);
        }
    }
}
