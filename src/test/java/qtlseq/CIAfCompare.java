package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import qtlseq.analysis.TakagiSim;
import qtlseq.analysis.TakagiSim.SimResult;
import qtlseq.rmath.RRng;
import qtlseq.rformat.RFormat;

public class CIAfCompare {
    public static void main(String[] args) throws Exception {
        // METHOD 1: via TakagiSim.simulateConfInt
        TakagiSim sim = new TakagiSim(7);
        int[] depth = new int[23];
        for (int i = 0; i < 23; i++) depth[i] = 10 + i;
        double[] quantiles = {(100 - 95.0) / 200, (100 - 99.0) / 200};
        SimResult res = sim.simulateConfInt("F2", new int[]{30, 30}, depth, 1000, 0.3, quantiles);
        System.out.println("Via TakagiSim: d=" + res.depth[0] + " CI95=" + res.ci[0][0] + " CI99=" + res.ci[1][0]);

        // METHOD 2: manual step-by-step (same as AfProbe)
        RRng rng = new RRng();
        rng.setSeed(7);
        int n = 30; int repl = 1000;
        double[] tf = new double[repl * 10];
        double[] tf2 = new double[repl * 10];
        for (int i = 0; i < repl * 10; i++) {
            int[] idx = rng.probSampleReplace(new double[]{1, 2, 1}, n);
            qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
            for (int j = 0; j < n; j++) s = s.add((idx[j] - 1) * 0.5);
            tf[i] = s.divide((double) n).toDouble();
        }
        for (int i = 0; i < repl * 10; i++) {
            int[] idx = rng.probSampleReplace(new double[]{1, 2, 1}, n);
            qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
            for (int j = 0; j < n; j++) s = s.add((idx[j] - 1) * 0.5);
            tf2[i] = s.divide((double) n).toDouble();
        }
        int[] i1 = rng.sampleReplace(tf.length, repl);
        double[] af1 = new double[repl];
        for (int i = 0; i < repl; i++) af1[i] = tf[i1[i] - 1];
        int[] i2 = rng.sampleReplace(tf2.length, repl);
        double[] af2 = new double[repl];
        for (int i = 0; i < repl; i++) af2[i] = tf2[i2[i] - 1];
        double[] siH = new double[repl], siL = new double[repl];
        for (int i = 0; i < repl; i++) siH[i] = rng.rbinom(10, af1[i]) / 10.0;
        for (int i = 0; i < repl; i++) siL[i] = rng.rbinom(10, af2[i]) / 10.0;
        double[] delta = new double[repl];
        int m = 0;
        for (int i = 0; i < repl; i++) {
            if (siH[i] >= 0.3 || siL[i] >= 0.3) { delta[m++] = siH[i] - siL[i]; }
        }
        double[] sorted = java.util.Arrays.copyOf(delta, m);
        java.util.Arrays.sort(sorted);
        double[] q = qtlseq.rstats.RStats.quantileType7(sorted, quantiles);
        System.out.println("Manual:         d=10 CI95=" + q[0] + " CI99=" + q[1]);
        System.out.println("R baseline:     d=10 CI95=-0.4 CI99=-0.6");
    }
}
