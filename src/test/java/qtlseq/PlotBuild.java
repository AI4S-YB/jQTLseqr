package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import qtlseq.analysis.PlotSpec;
import qtlseq.io.DataFrame;

/** Dumps the actual renderer's immutable PlotSpec, never reconstructed scales. */
public final class PlotBuild {
    public static void main(String[] a) throws Exception {
        DataFrame g = readTsv(a[0]), q = readTsv(a[1]);
        StringBuilder sb = new StringBuilder(1 << 16);
        dump(sb, "gprime_dist", PlotSpec.gprimeDist(g, "deltaSNP", 0.1, 0.5));
        dump(sb, "gprime_dist_hampel", PlotSpec.gprimeDist(g, "Hampel", 0.1, 0.5));
        dump(sb, "qtl_stats_gprime", PlotSpec.qtlStats(g, null, "Gprime", true, true, true, false, 0.05));
        dump(sb, "qtl_stats_delta", PlotSpec.qtlStats(q, null, "deltaSNP", false, true, false, true, 0.05));
        Files.write(Paths.get(a[2]), sb.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("PLOT_BUILD_J_DONE");
    }

    public static void dump(StringBuilder sb, String tag, PlotSpec spec) {
        sb.append("PLOT\t").append(tag).append('\n');
        for (PlotSpec.Panel p : spec.panels) {
            numbers(sb, "XRANGE", p.id, new double[] { p.x.lo, p.x.hi });
            numbers(sb, "YRANGE", p.id, new double[] { p.y.lo, p.y.hi });
            numbers(sb, "XBREAKS", p.id, p.x.breaks());
            numbers(sb, "YBREAKS", p.id, p.y.breaks());
            numbers(sb, "XMINOR", p.id, p.x.minor());
            numbers(sb, "YMINOR", p.id, p.y.minor());
            labels(sb, "XLABELS", p.id, p.x.labels());
            labels(sb, "YLABELS", p.id, p.y.labels());
        }
    }

    private static void numbers(StringBuilder sb, String tag, int panel, double[] v) {
        sb.append(tag).append('\t').append(panel).append('\t');
        for (int i = 0; i < v.length; i++) {
            if (i != 0) { sb.append(' '); }
            sb.append(Double.isNaN(v[i]) ? "NA" : Double.toHexString(v[i]));
        }
        sb.append('\n');
    }

    private static void labels(StringBuilder sb, String tag, int panel, String[] v) {
        sb.append(tag).append('\t').append(panel).append('\t');
        for (int i = 0; i < v.length; i++) {
            if (i != 0) { sb.append(" | "); }
            sb.append(v[i] == null ? "NA" : v[i]);
        }
        sb.append('\n');
    }

    /** Use the real production typed reader, including in-file factor metadata. */
    public static DataFrame readTsv(String path) throws Exception {
        return qtlseq.io.CsvWriter.readInternalTsv(Paths.get(path));
    }

    private PlotBuild() {
    }
}
