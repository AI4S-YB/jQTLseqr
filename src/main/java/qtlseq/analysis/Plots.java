package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of QTLseqr 0.7.5.2 by Ben Nathan Mansfeld
 * (https://github.com/bmansfeld/QTLseqr, GPL-3.0-only): translated from R to Java.
 * The R original's behaviour is the specification; the port was adapted to the byte-identical rewrite (verify/).
 *
 * The pre-render ggplot2 layer geometry lives in PlotSpec (ggplot2 3.3.5,
 * Copyright (c) 2020 ggplot2 authors, MIT).
 */

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import qtlseq.io.DataFrame;
import qtlseq.rmath.GlibcLogExp;

/**
 * Self-contained SVG rendering of QTLseqr's three plots. PlotSpec is the single
 * source of data, scale, facet, layer, and legend semantics; rendering only maps
 * those immutable data coordinates to pixels. SVG bytes are not ggplot bytes.
 */
public final class Plots {
    private final StringBuilder svg = new StringBuilder(1 << 16);
    private final int width = 900, height = 580;
    private final int left = 72, right = 20, legendW = 180, top = 22, bottom = 56;

    public Plots() {
    }

    public String gprimeDist(DataFrame df, String outlierFilter,
            double filterThreshold, double binwidth) {
        return render(PlotSpec.gprimeDist(df, outlierFilter, filterThreshold, binwidth));
    }

    public String qtlStats(DataFrame df, List<String> subset, String varName, boolean scaleChroms,
            boolean line, boolean plotThreshold, boolean plotIntervals, double q) {
        return render(PlotSpec.qtlStats(df, subset, varName, scaleChroms, line,
                plotThreshold, plotIntervals, q));
    }

    public String simThresholds(int[] depth, double[][] ci, String[] ciNames) {
        return render(PlotSpec.simThresholds(depth, ci, ciNames));
    }

    /** Render the same specification that the verification tools inspect. */
    public String render(PlotSpec spec) {
        begin(spec.title);
        double avail = width - right - left - legendWidth(spec);
        double cursor = left;
        for (PlotSpec.Panel panel : spec.panels) {
            double pX0 = cursor, pX1 = cursor + panel.relativeWidth * avail;
            double pY0 = height - bottom, pY1 = top;
            axisGg(panel.x, panel.y, pX0, pX1, "", spec.yLabel, panel.id == 1);
            if (spec.faceted) {
                rect(pX0, pY1 - 18, pX1 - pX0, 18, "#D9D9D9", 1);
                text((pX0 + pX1) / 2, pY1 - 5, panel.key == null ? "NA" : panel.key,
                        "#1A1A1A", 11, "middle");
            }
            svg.append("<clipPath id=\"panel").append(panel.id).append("\"><rect x=\"")
                    .append(fmt(pX0)).append("\" y=\"").append(fmt(pY1)).append("\" width=\"")
                    .append(fmt(pX1 - pX0)).append("\" height=\"").append(fmt(pY0 - pY1))
                    .append("\"/></clipPath>\n<g clip-path=\"url(#panel").append(panel.id).append(")\">\n");
            for (PlotSpec.Layer layer : spec.layers) {
                renderLayer(layer, panel, pX0, pX1, pY0, pY1);
            }
            svg.append("</g>\n");
            cursor = pX1;
        }
        // facet_grid has one shared x title, not one per narrow facet.
        text(left + avail / 2, height - 12, spec.xLabel, "#000000", 12, "middle");
        renderLegends(spec, left + avail + 26);
        return end();
    }

    private void renderLayer(PlotSpec.Layer layer, PlotSpec.Panel panel,
            double x0, double x1, double y0, double y1) {
        if ("line".equals(layer.kind)) {
            StringBuilder path = new StringBuilder();
            int group = Integer.MIN_VALUE;
            String colour = null;
            int run = 0;
            double previousX = 0, previousY = 0;
            for (PlotSpec.Row row : layer.rows) {
                if (row.panel != panel.id) { continue; }
                if (group != row.group) {
                    linePath(path, colour, "null".equals(layer.key) ? 1.1 : 0.9);
                    path.setLength(0);
                    group = row.group;
                    colour = row.colour;
                    run = 0;
                }
                PlotSpec.Projection projected = row.project(panel);
                // CoordCartesian squishes projected +/-Inf to panel edges.
                // Only a missing/undefined projected slot breaks the path;
                // dropping raw Inf here erased real peaks despite correct
                // ggplot_build layer dumps.
                if (!projected.drawablePoint()) { run = 0; continue; }
                double px = x0 + projected.value("x") * (x1 - x0);
                double py = y0 + projected.value("y") * (y1 - y0);
                if (run == 1) {
                    path.append(" M ").append(fmt(previousX)).append(',').append(fmt(previousY));
                }
                if (run >= 1) {
                    path.append(" L ").append(fmt(px)).append(',').append(fmt(py));
                }
                previousX = px;
                previousY = py;
                run++;
            }
            linePath(path, colour, "null".equals(layer.key) ? 1.1 : 0.9);
            return;
        }
        List<Long> intercepts = new ArrayList<>();
        for (PlotSpec.Row row : layer.rows) {
            if (row.panel != panel.id) { continue; }
            PlotSpec.Projection projected = row.project(panel);
            if ("bar".equals(layer.kind)) {
                double xmin = projected.value("xmin"), xmax = projected.value("xmax");
                double ymin = projected.value("ymin"), ymax = projected.value("ymax");
                // GeomBar removes the boundary bins whose endpoint was censored
                // by xlim; it does NOT clip them into partial bars.
                if (!Double.isFinite(xmin) || !Double.isFinite(xmax)
                        || !Double.isFinite(ymin) || !Double.isFinite(ymax) || ymax == ymin) { continue; }
                double px0 = x0 + xmin * (x1 - x0), px1 = x0 + xmax * (x1 - x0);
                double py0 = y0 + ymin * (y1 - y0), py1 = y0 + ymax * (y1 - y0);
                rect(px0, py1, px1 - px0, py0 - py1, row.colour, 1);
            } else if ("point".equals(layer.kind)) {
                if (projected.drawablePoint()) {
                    circle(x0 + projected.value("x") * (x1 - x0),
                            y0 + projected.value("y") * (y1 - y0), 1.6, row.colour, 0.85);
                }
            } else if ("hline".equals(layer.kind)) {
                double t = projected.value("yintercept");
                long bits = Double.doubleToRawLongBits(row.value("yintercept"));
                if (!Double.isFinite(t) || intercepts.contains(bits)) { continue; }
                intercepts.add(bits); // GeomHline draws unique rows, not repeated alpha overlays.
                double py = y0 + t * (y1 - y0);
                svg.append("<line x1=\"").append(fmt(x0)).append("\" y1=\"").append(fmt(py))
                        .append("\" x2=\"").append(fmt(x1)).append("\" y2=\"").append(fmt(py))
                        .append("\" stroke=\"").append(row.colour)
                        .append("\" stroke-opacity=\"0.4\" stroke-width=\"")
                        .append("threshold".equals(layer.key) ? "1.1" : "1")
                        .append("\"/>\n");
            }
        }
    }

    private void linePath(StringBuilder path, String colour, double strokeWidth) {
        if (path.length() == 0) { return; }
        svg.append("<path d=\"").append(path).append("\" fill=\"none\" stroke=\"")
                .append(colour).append("\" stroke-width=\"").append(strokeWidth).append("\"/>\n");
    }

    private double legendWidth(PlotSpec spec) {
        if (spec.legends.isEmpty()) { return 0; }
        double needed = 0;
        for (PlotSpec.Legend legend : spec.legends) {
            if (legend.keys.isEmpty()) { continue; }
            needed = Math.max(needed, Math.max(legendW, 26 + legend.title.length() * 7.2));
            for (PlotSpec.LegendKey key : legend.keys) {
                needed = Math.max(needed, 54 + legendLabel(spec, legend, key).length() * 7.2);
            }
        }
        return needed;
    }

    private String legendLabel(PlotSpec spec, PlotSpec.Legend legend, PlotSpec.LegendKey key) {
        if ("Null distribution".equals(legend.title)) {
            return String.format(java.util.Locale.ROOT, "\u03B8G' ~ lnN(%.2f, %.2f)",
                    spec.statistics.get("muE"), spec.statistics.get("varE"));
        }
        return key.label;
    }

    private void renderLegends(PlotSpec spec, double x) {
        double y = top + 14;
        for (PlotSpec.Legend legend : spec.legends) {
            if (legend.keys.isEmpty()) { continue; }
            text(x, y, legend.title, "#222222", 12, "start");
            List<PlotSpec.LegendKey> keys = new ArrayList<>(legend.keys);
            if (legend.reverse) { Collections.reverse(keys); }
            for (PlotSpec.LegendKey key : keys) {
                y += 24;
                if ("fill".equals(legend.aesthetic)) {
                    rect(x, y - 11, 14, 14, key.colour, 1);
                } else {
                    hline(x, x + 22, y - 4, key.colour, 1.1);
                }
                text(x + 28, y, legendLabel(spec, legend, key), "#222222", 12, "start");
            }
            y += 34;
        }
    }

    // ------------------------------------------------------------------
    // Backwards-compatible helpers: these all delegate to the shared model
    // ------------------------------------------------------------------

    public static int[] statBinCounts(double[] values, double rangeLo,
            double rangeHi, double binwidth) {
        return PlotSpec.statBinCounts(values, rangeLo, rangeHi, binwidth);
    }

    /** Returns {medianTrim, modeTrim, gmax, ymax, nTrim}. */
    public static double[] distStats(DataFrame df, String outlierFilter,
            double filterThreshold, double binwidth) {
        PlotSpec spec = PlotSpec.gprimeDist(df, outlierFilter, filterThreshold, binwidth);
        return new double[] { spec.statistics.get("medianTrim"), spec.statistics.get("modeTrim"),
                spec.statistics.get("gmax"), spec.statistics.get("ymax"), spec.statistics.get("nTrim") };
    }

    /** Digest of the actual stat_bin layers, including censored boundary slots. */
    public static String gprimeDistDigest(DataFrame df, String outlierFilter,
            double filterThreshold, double binwidth) {
        PlotSpec spec = PlotSpec.gprimeDist(df, outlierFilter, filterThreshold, binwidth);
        StringBuilder out = new StringBuilder();
        for (String name : new String[] { "nTrim", "gmax", "medianTrim", "modeTrim", "muE", "varE" }) {
            out.append(name).append(' ').append("nTrim".equals(name)
                    ? Integer.toString(spec.statistics.get(name).intValue())
                    : Double.toHexString(spec.statistics.get(name))).append('\n');
        }
        List<PlotSpec.Row> raw = spec.layers.get(0).rows, filtered = spec.layers.get(1).rows;
        out.append("bins ").append(raw.size()).append('\n');
        for (int b = 0; b < raw.size(); b++) {
            out.append("bin ").append(b).append(' ').append((int) raw.get(b).value("count"))
                    .append(' ').append((int) filtered.get(b).value("count")).append('\n');
        }
        return out.toString();
    }

    /** Compatibility view of an Axis. Arrays are copies, never PlotSpec storage. */
    public static final class GgAxis {
        public final double lo, hi;
        public final double[] breaks, minor;
        public final String[] labels;
        private GgAxis(PlotSpec.Axis axis) {
            lo = axis.lo;
            hi = axis.hi;
            breaks = axis.breaks();
            minor = axis.minor();
            labels = axis.labels();
        }
        public static GgAxis of(double limLo, double limHi) {
            return new GgAxis(PlotSpec.Axis.of(limLo, limHi));
        }
        public static GgAxis explicit(double limLo, double limHi, double[] breaks,
                java.util.function.DoubleFunction<String> labelFn) {
            return new GgAxis(PlotSpec.Axis.explicit(limLo, limHi, breaks, labelFn));
        }
        double at(double v, double p0, double p1) {
            return p0 + (v - lo) / (hi - lo) * (p1 - p0);
        }
    }

    /** R dlnorm(x, meanlog, sdlog) * n * bw, exact 101-point arithmetic. */
    public static double[] nullCurvePoints(double lo, double hi, double muE,
            double sdE, double nTrim, double binwidth) {
        double[] ys = new double[101];
        for (int i = 0; i <= 100; i++) {
            double xv = PlotSpec.functionX(lo, hi, i);
            double dens;
            if (Double.isNaN(muE) || Double.isNaN(sdE) || sdE < 0) {
                dens = Double.NaN;
            } else if (xv <= 0) {
                dens = 0;
            } else if (sdE == 0) {
                dens = GlibcLogExp.log(xv) == muE ? Double.POSITIVE_INFINITY : 0;
            } else {
                double z = (GlibcLogExp.log(xv) - muE) / sdE;
                dens = (0.39894228040143268 * GlibcLogExp.exp(-0.5 * z * z)) / (xv * sdE);
            }
            ys[i] = dens * nTrim * binwidth;
        }
        return ys;
    }

    // ------------------------------------------------------------------
    // SVG primitives and the theme_grey position axes
    // ------------------------------------------------------------------

    private void begin(String title) {
        svg.setLength(0);
        svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
                .append(width).append("\" height=\"").append(height)
                .append("\" viewBox=\"0 0 ").append(width).append(' ').append(height).append("\">\n")
                .append("<rect width=\"100%\" height=\"100%\" fill=\"white\"/>\n")
                .append("<text x=\"").append(left).append("\" y=\"16\" ")
                .append("font-family=\"Helvetica,Arial,sans-serif\" font-size=\"14\" ")
                .append("fill=\"#222222\">").append(esc(title)).append("</text>\n");
    }

    private String end() {
        svg.append("</svg>\n");
        return svg.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String fmt(double v) {
        if (!Double.isFinite(v)) {
            throw new IllegalArgumentException("Non-finite SVG coordinate: " + v);
        }
        return Double.toString(Math.round(v * 100.0) / 100.0);
    }

    private void rect(double x, double y, double w, double h, String fill, double opacity) {
        svg.append("<rect x=\"").append(fmt(x)).append("\" y=\"").append(fmt(y))
                .append("\" width=\"").append(fmt(w)).append("\" height=\"").append(fmt(h))
                .append("\" fill=\"").append(fill).append("\" fill-opacity=\"").append(opacity).append("\"/>\n");
    }

    private void circle(double cx, double cy, double r, String fill, double opacity) {
        svg.append("<circle cx=\"").append(fmt(cx)).append("\" cy=\"").append(fmt(cy))
                .append("\" r=\"").append(r).append("\" fill=\"").append(fill)
                .append("\" fill-opacity=\"").append(opacity).append("\"/>\n");
    }

    private void text(double x, double y, String s, String fill, int size, String anchor) {
        svg.append("<text x=\"").append(fmt(x)).append("\" y=\"").append(fmt(y))
                .append("\" font-family=\"Helvetica,Arial,sans-serif\" font-size=\"").append(size)
                .append("\" fill=\"").append(fill).append("\" text-anchor=\"").append(anchor).append("\">")
                .append(esc(s)).append("</text>\n");
    }

    private void axisGg(PlotSpec.Axis x, PlotSpec.Axis y, double pX0, double pX1,
            String xLabel, String yLabel, boolean drawY) {
        double pY0 = height - bottom, pY1 = top;
        rect(pX0, pY1, pX1 - pX0, pY0 - pY1, "#EBEBEB", 1);
        for (double v : x.minor()) { vline(x.at(v, pX0, pX1), pY1, pY0, "#FFFFFF", 0.6); }
        for (double v : y.minor()) { hline(pX0, pX1, y.at(v, pY0, pY1), "#FFFFFF", 0.6); }
        double[] xb = x.breaks(), yb = y.breaks();
        String[] xl = x.labels(), yl = y.labels();
        for (double v : xb) {
            if (Double.isFinite(v)) { vline(x.at(v, pX0, pX1), pY1, pY0, "#FFFFFF", 1.2); }
        }
        for (double v : yb) {
            if (Double.isFinite(v)) { hline(pX0, pX1, y.at(v, pY0, pY1), "#FFFFFF", 1.2); }
        }
        for (int i = 0; i < xb.length; i++) {
            if (!Double.isFinite(xb[i]) || xl[i] == null) { continue; }
            double px = x.at(xb[i], pX0, pX1);
            vline(px, pY0, pY0 + 3.5, "#333333", 1);
            text(px, pY0 + 16, xl[i], "#4D4D4D", 11, "middle");
        }
        if (drawY) {
            for (int i = 0; i < yb.length; i++) {
                if (!Double.isFinite(yb[i]) || yl[i] == null) { continue; }
                double py = y.at(yb[i], pY0, pY1);
                hline(pX0 - 3.5, pX0, py, "#333333", 1);
                text(pX0 - 6, py + 4, yl[i], "#4D4D4D", 11, "end");
            }
            svg.append("<text transform=\"translate(14,").append(fmt((pY0 + pY1) / 2))
                    .append(") rotate(-90)\" font-family=\"Helvetica,Arial,sans-serif\" ")
                    .append("font-size=\"12\" fill=\"#000000\" text-anchor=\"middle\">")
                    .append(esc(yLabel)).append("</text>\n");
        }
    }

    private void vline(double x, double y0, double y1, String color, double w) {
        svg.append("<line x1=\"").append(fmt(x)).append("\" y1=\"").append(fmt(y0))
                .append("\" x2=\"").append(fmt(x)).append("\" y2=\"").append(fmt(y1))
                .append("\" stroke=\"").append(color).append("\" stroke-width=\"").append(w).append("\"/>\n");
    }

    private void hline(double x0, double x1, double y, String color, double w) {
        svg.append("<line x1=\"").append(fmt(x0)).append("\" y1=\"").append(fmt(y))
                .append("\" x2=\"").append(fmt(x1)).append("\" y2=\"").append(fmt(y))
                .append("\" stroke=\"").append(color).append("\" stroke-width=\"").append(w).append("\"/>\n");
    }
}
