package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.util.Random;

import qtlseq.analysis.GFunctions;

/** Time getG (X87 rowSums path) alone at 200k-row scale. */
public final class GPerf {

    public static void main(String[] args) {
        int n = 200_000;
        Random r = new Random(1);
        double[] e1 = new double[n], e2 = new double[n], e3 = new double[n],
                e4 = new double[n];
        for (int i = 0; i < n; i++) {
            e1[i] = 3 + r.nextInt(40);
            e2[i] = 3 + r.nextInt(40);
            e3[i] = 3 + r.nextInt(40);
            e4[i] = 3 + r.nextInt(40);
        }
        long t0 = System.nanoTime();
        double[] g = GFunctions.getG(e1, e2, e3, e4);
        long t1 = System.nanoTime();
        System.out.printf("getG %d rows: %.2f s (sum G = %.3f)%n", n,
                (t1 - t0) / 1e9, g[n / 2]);
    }

    private GPerf() {
    }
}
