package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.analysis.PlotSpec;
import qtlseq.analysis.Plots;
import qtlseq.io.DataFrame;

/** Legacy digest gate, now driven only by the actual renderer's PlotSpec. */
public final class PlotDigest {
    public static void main(String[] args) throws Exception {
        DataFrame df = PlotBuild.readTsv(args[0]);
        StringBuilder sb = new StringBuilder();
        for (String filter : new String[] { "deltaSNP", "Hampel" }) {
            sb.append("== ").append(filter).append(" ==\n");
            sb.append(Plots.gprimeDistDigest(df, filter, 0.1, 0.5));
        }
        PlotSpec spec = PlotSpec.qtlStats(df, null, "Gprime", true, true, true, false, .05);
        for (String key : new String[] { "fdrT", "logFdrT", "GprimeT" }) {
            sb.append(key).append(' ').append(Double.toHexString(
                    spec.statistics.getOrDefault(key, Double.NaN))).append('\n');
        }
        sb.append("PLOT_DIGEST_DONE\n");
        System.out.print(sb);
    }

    private PlotDigest() {
    }
}
