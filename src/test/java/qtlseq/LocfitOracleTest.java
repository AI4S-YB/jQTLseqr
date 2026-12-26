package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

import qtlseq.rmath.Locfit;

/**
 * Compares the Java Locfit port against the reference corpus generated from R
 * (third_party/locfit-oracle/{input.txt,expected_r.txt}).
 */
public class LocfitOracleTest {

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : "third_party/locfit-oracle";
        BufferedReader in = new BufferedReader(new FileReader(dir + "/input.txt"));
        String[] header = in.readLine().trim().split(" ");
        int n = Integer.parseInt(header[0]);
        double h = Double.parseDouble(header[1]);
        double[] pos = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            String[] parts = in.readLine().trim().split(" ");
            pos[i] = Double.parseDouble(parts[0]);
            y[i] = Double.parseDouble(parts[1]);
        }
        int m = Integer.parseInt(in.readLine().trim());
        double[] qx = new double[m];
        for (int i = 0; i < m; i++) {
            qx[i] = Double.parseDouble(in.readLine().trim());
        }
        in.close();

        Locfit.Fit fit = Locfit.fit(pos, y, h);
        List<String> expected = new ArrayList<>();
        BufferedReader er = new BufferedReader(new FileReader(dir + "/expected_r.txt"));
        String line;
        while ((line = er.readLine()) != null) {
            if (line.startsWith("p[")) {
                expected.add(line);
            }
        }
        er.close();

        int exact = 0;
        for (int i = 0; i < m; i++) {
            double v = Locfit.predict(fit, qx[i]);
            // bit-level compare (Java's %g formatting is not correctly rounded,
            // so string comparison would produce false mismatches)
            String[] parts = expected.get(i).split(" ");
            double expY = Double.parseDouble(parts[2].substring(2));
            double expX = Double.parseDouble(parts[1].substring(2));
            if (qx[i] == expX && Double.doubleToRawLongBits(v) == Double.doubleToRawLongBits(expY)) {
                exact++;
            } else if (i < 3 || i == m - 1) {
                System.out.printf("DIFF i=%d got=%.17g (%s) expected=%.17g (%s)%n", i, v,
                        Double.toHexString(v), expY, Double.toHexString(expY));
            }
        }
        System.out.println("EXACT " + exact + " / " + m);
        if (exact != m) {
            System.exit(1);
        }
    }
}
