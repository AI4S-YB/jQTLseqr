package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import qtlseq.analysis.PlotSpec;
import qtlseq.analysis.Plots;
import qtlseq.io.DataFrame;

/** Matrix driver: builds, renders, and dumps the exact same PlotSpec instance. */
public final class PlotLayers {
    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args[0]);
        List<String> cases = Files.readAllLines(dir.resolve("cases.tsv"), StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(1 << 20);
        put(sb, "PLOT_LAYERS", "2", cases.size());
        Path svgDir = dir.resolve("svg"), production = dir.resolve("production");
        Files.createDirectories(svgDir);
        Files.createDirectories(production);
        Plots renderer = new Plots();
        java.util.Set<String> rewritten = new java.util.HashSet<>();
        for (String line : cases) {
            String[] c = line.split("\t", -1);
            if (c.length != 14) { throw new IllegalArgumentException("Bad case manifest: " + line); }
            put(sb, "CASE", c[0], c[1], c[13]);
            PlotSpec spec;
            try {
                Path input = dir.resolve(c[2]);
                if (rewritten.add(c[2])) {
                    DataFrame fixture = PlotBuild.readTsv(input.toString());
                    // Actual production writer/reader roundtrip. The subsequent
                    // R oracle reads precisely these bytes, including factor
                    // levels; a test-only metadata side channel cannot pass.
                    qtlseq.io.CsvWriter.writeInternalTsv(fixture, production.resolve(c[2]));
                }
                DataFrame df = PlotBuild.readTsv(production.resolve(c[2]).toString());
                if ("gprime_dist".equals(c[1])) {
                    spec = PlotSpec.gprimeDist(df, c[10], 0.1, Double.parseDouble(c[11]));
                } else if ("qtl_stats".equals(c[1])) {
                    spec = PlotSpec.qtlStats(df, "-".equals(c[4]) ? null : Arrays.asList(c[4].split(",")),
                            c[3], "1".equals(c[5]), "1".equals(c[6]), "1".equals(c[7]),
                            "1".equals(c[8]), Double.parseDouble(c[9]));
                } else if ("sim_thresholds".equals(c[1])) {
                    int[] depth = df.col("depth").ints.clone();
                    String[] names = df.names().stream().filter(n -> !n.equals("depth")).toArray(String[]::new);
                    double[][] ci = new double[names.length][depth.length];
                    for (int k = 0; k < names.length; k++) {
                        DataFrame.Column col = df.col(names[k]);
                        for (int r = 0; r < depth.length; r++) {
                            ci[k][r] = col.na[r] ? PlotSpec.NA : col.doubles[r];
                        }
                    }
                    spec = PlotSpec.simThresholds(depth, ci, names);
                } else { throw new IllegalArgumentException("Unknown plot kind " + c[1]); }
            } catch (IllegalArgumentException e) {
                if ("ok".equals(c[12])) { throw new IllegalStateException(c[0] + ": unexpected Java error", e); }
                String expected;
                switch (c[12]) {
                    case "subset": expected = "not true chromosome names"; break;
                    case "variable": expected = "Please choose one of the following variables"; break;
                    case "position": expected = "Non-finite POS"; break;
                    case "threshold_vector": expected = "Aesthetics must be either length 1"; break;
                    case "dist_NA": case "dist_NaN": expected = "contains missing values"; break;
                    default: throw new IllegalStateException("Unclassified expected error " + c[12], e);
                }
                if (e.getMessage() == null || !e.getMessage().contains(expected)) {
                    throw new IllegalStateException(c[0] + ": wrong Java error path", e);
                }
                put(sb, "ERROR", c[12]);
                put(sb, "END", c[0]);
                continue;
            }
            if (!"ok".equals(c[12])) { throw new IllegalStateException(c[0] + ": expected Java error did not occur"); }
            // Rendering cannot silently use a different set of rows or scales.
            Files.write(svgDir.resolve(c[0] + ".svg"), renderer.render(spec).getBytes(StandardCharsets.UTF_8));
            dump(sb, spec);
            put(sb, "END", c[0]);
        }
        put(sb, "DONE", cases.size());
        Files.write(dir.resolve("j_layers.txt"), sb.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("PLOT_LAYERS_J_DONE " + cases.size() + " cases");
    }

    public static void dump(StringBuilder sb, PlotSpec spec) {
        put(sb, "PANELS", spec.panels.size());
        for (PlotSpec.Panel p : spec.panels) {
            put(sb, "PANEL", p.id, text(p.key), hex(p.weight), hex(p.relativeWidth));
            axis(sb, p.id, "X", p.x);
            axis(sb, p.id, "Y", p.y);
        }
        put(sb, "LAYERS", spec.layers.size());
        for (PlotSpec.Layer l : spec.layers) {
            put(sb, "LAYER", l.id, l.kind, l.key, l.rows.size());
            for (int i = 0; i < l.rows.size(); i++) {
                PlotSpec.Row r = l.rows.get(i);
                sb.append("ROW\t").append(l.id).append('\t').append(i + 1).append('\t')
                        .append(r.panel).append('\t').append(r.group).append('\t')
                        .append(text(r.key)).append('\t').append(text(r.colour));
                for (double v : r.values()) { sb.append('\t').append(hex(v)); }
                sb.append('\n');
                PlotSpec.Projection projected = r.project(spec.panels.get(r.panel - 1));
                sb.append("COORD\t").append(l.id).append('\t').append(i + 1).append('\t')
                        .append(r.panel).append('\t').append(r.group);
                for (double v : projected.values()) { sb.append('\t').append(hex(v)); }
                sb.append('\n');
            }
        }
        put(sb, "LEGENDS", spec.legends.size());
        for (int i = 0; i < spec.legends.size(); i++) {
            PlotSpec.Legend l = spec.legends.get(i);
            put(sb, "LEGEND", i + 1, l.aesthetic, text(l.title), l.reverse ? 1 : 0, l.keys.size());
            for (int k = 0; k < l.keys.size(); k++) {
                PlotSpec.LegendKey key = l.keys.get(k);
                put(sb, "KEY", i + 1, k + 1, text(key.key), text(key.label), text(key.colour));
            }
        }
    }

    private static void axis(StringBuilder sb, int panel, String which, PlotSpec.Axis a) {
        numbers(sb, panel, which, "RANGE", new double[] { a.lo, a.hi });
        numbers(sb, panel, which, "BREAKS", a.breaks());
        numbers(sb, panel, which, "MINOR", a.minor());
        String[] labels = a.labels();
        sb.append("AXIS\t").append(panel).append('\t').append(which).append("\tLABELS\t").append(labels.length);
        for (String label : labels) { sb.append('\t').append(text(label)); }
        sb.append('\n');
    }

    private static void numbers(StringBuilder sb, int panel, String which, String field, double[] v) {
        sb.append("AXIS\t").append(panel).append('\t').append(which).append('\t').append(field).append('\t').append(v.length);
        for (double x : v) { sb.append('\t').append(Double.isNaN(x) ? "NA" : hex(x)); }
        sb.append('\n');
    }

    private static void put(StringBuilder sb, Object... fields) {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) { sb.append('\t'); }
            sb.append(fields[i]);
        }
        sb.append('\n');
    }

    private static String text(String v) {
        if (v == null) { return "NA"; }
        if (v.isEmpty()) { return "\\E"; }
        if (v.equals("NA")) { return "\\N"; }
        return v.replace("\\", "\\\\").replace("\t", "\\t").replace("\r", "\\r").replace("\n", "\\n");
    }

    private static String hex(double v) {
        if (PlotSpec.isNA(v)) { return "NA"; }
        if (Double.isNaN(v)) { return "NaN"; }
        if (Double.isInfinite(v)) { return v > 0 ? "Inf" : "-Inf"; }
        return Double.toHexString(v);
    }

    private PlotLayers() {
    }
}
