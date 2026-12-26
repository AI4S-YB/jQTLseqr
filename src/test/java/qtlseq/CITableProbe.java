package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.analysis.TakagiSim;
import qtlseq.analysis.TakagiSim.SimResult;

public class CITableProbe {
    public static void main(String[] args) {
        TakagiSim sim = new TakagiSim(7);
        int[] depth = new int[23];
        for (int i = 0; i < 23; i++) depth[i] = 10 + i;
        double[] quantiles = {(100 - 95.0) / 200, (100 - 99.0) / 200};
        SimResult res = sim.simulateConfInt("F2", new int[]{30, 30}, depth, 1000, 0.3, quantiles);
        for (int i = 0; i < res.depth.length; i++) {
            System.out.printf("%d,%.17g,%.17g%n", res.depth[i],
                    res.ci[0][i], res.ci[1][i]);
        }
    }
}
