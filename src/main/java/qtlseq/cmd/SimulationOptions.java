package qtlseq.cmd;

// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.Qtlseq;
import qtlseq.analysis.AnalysisChecks;
import qtlseq.analysis.TakagiSim;

/** Allocation/work checks of simulation options, before input IO or array allocation. */
final class SimulationOptions {
    static void preflight(int[] bulk, int depthCount, int replications, double[] intervals) {
        try {
            TakagiSim.validateSimulationResources(bulk, depthCount, replications, intervals.length);
        } catch (IllegalArgumentException e) {
            throw new Qtlseq.CliError("options --bulk-size/--depth/--replications/--intervals: " + e.getMessage());
        }
        AnalysisChecks.intervals(intervals);
    }

    static int depthCount(double lo, double hi) {
        try {
            return TakagiSim.checkedDepthCount(lo, hi);
        } catch (IllegalArgumentException e) {
            throw new Qtlseq.CliError("option --depth: " + e.getMessage());
        }
    }

    static void window(double value) {
        AnalysisChecks.window(value);
    }

    private SimulationOptions() {
    }
}
