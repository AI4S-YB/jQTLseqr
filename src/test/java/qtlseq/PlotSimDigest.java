package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import qtlseq.analysis.TakagiSim;

/**
 * Dev digest: the simulated confidence intervals behind plot-sim-thresholds
 * with the run_all arguments (seed 7, F2, bulk 30, depths 10..28, 1000
 * replications, filter 0.3, intervals 95 / 99), one line per depth with the
 * doubles as R's %a - the format verify/r/driver_sim_ci.R writes. Compared
 * with cmp by run_all (gate 2i).
 * Usage: PlotSimDigest OUT
 */
public final class PlotSimDigest {

    public static void main(String[] args) throws Exception {
        int[] depth = new int[19];
        for (int i = 0; i < depth.length; i++) {
            depth[i] = 10 + i;
        }
        TakagiSim.SimResult r = new TakagiSim(Integer.valueOf(7)).simulateConfInt("F2", new int[] {30},
                depth, 1000, Double.valueOf(0.3), new double[] {0.025, 0.005});
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(Paths.get(args[0]), StandardCharsets.UTF_8))) {
            for (int i = 0; i < depth.length; i++) {
                w.print(depth[i] + " " + a(r.ci[0][i]) + " " + a(r.ci[1][i]) + "\n");
            }
        }
        System.out.println("PLOT_SIM_DIGEST_DONE");
    }

    /** R's sprintf("%a") (glibc): the exponent always carries a sign. */
    static String a(double v) {
        String h = Double.toHexString(v);
        int p = h.lastIndexOf('p');
        if (p >= 0 && p + 1 < h.length() && h.charAt(p + 1) != '-') {
            h = h.substring(0, p + 1) + "+" + h.substring(p + 1);
        }
        return h;
    }

    private PlotSimDigest() {
    }
}
