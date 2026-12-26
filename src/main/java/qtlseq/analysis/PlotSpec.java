package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of the pre-render layer/scale semantics of QTLseqr 0.7.5.2
 * (Ben Nathan Mansfeld, GPL-3.0-only) and ggplot2 3.3.5 (MIT).
 * See THIRD-PARTY-NOTICES.md for the dependency notices.
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import qtlseq.io.DataFrame;
import qtlseq.rformat.RFormat;
import qtlseq.rmath.GlibcLogExp;
import qtlseq.rstats.RStats;
import qtlseq.util.ReferenceCharacterOrder;
import qtlseq.util.RMessage;

/**
 * Immutable, data-coordinate plot specification. Both the SVG renderer and
 * verification dumps consume these very layers, not a second approximation of
 * them. Missing/censored slots remain in their ordered layer. The shared coord
 * projection distinguishes missing slots from infinities squished to panel
 * edges; rendering draws its defined runs. Arrays never escape without a copy.
 */
public final class PlotSpec {
    /** R NA_real_, kept distinct from an ordinary NaN in layer dumps. */
    public static final double NA = Double.longBitsToDouble(0x7ff80000000007a2L);
    public static final List<String> FIELDS = Collections.unmodifiableList(Arrays.asList(
            "x", "y", "xmin", "xmax", "count", "ymin", "ymax", "width", "yintercept"));
    public static final List<String> POSITION_FIELDS = Collections.unmodifiableList(Arrays.asList(
            "x", "y", "xmin", "xmax", "ymin", "ymax", "yintercept"));

    public final String kind, title, xLabel, yLabel;
    public final boolean faceted;
    public final List<Panel> panels;
    public final List<Layer> layers;
    public final List<Legend> legends;
    public final Map<String, Double> statistics;

    private PlotSpec(String kind, String title, String xLabel, String yLabel,
            boolean faceted, List<Panel> panels, List<Layer> layers,
            List<Legend> legends, Map<String, Double> statistics) {
        this.kind = kind;
        this.title = title;
        this.xLabel = xLabel;
        this.yLabel = yLabel;
        this.faceted = faceted;
        this.panels = immutable(panels);
        this.layers = immutable(layers);
        this.legends = immutable(legends);
        this.statistics = Collections.unmodifiableMap(new LinkedHashMap<>(statistics));
    }

    private static <T> List<T> immutable(List<T> xs) {
        return Collections.unmodifiableList(new ArrayList<>(xs));
    }

    public static boolean isNA(double v) {
        return (Double.doubleToRawLongBits(v) & 0x7fffffffffffffffL) == 0x7ff80000000007a2L;
    }

    /** Expanded position scale with major slots, aligned labels, and minors. */
    public static final class Axis {
        public final double lo, hi;
        private final double[] breaks, minor;
        private final String[] labels;

        private Axis(double lo, double hi, double[] breaks, String[] labels, double[] minor) {
            this.lo = lo;
            this.hi = hi;
            this.breaks = breaks.clone();
            this.labels = labels.clone();
            this.minor = minor.clone();
        }

        public double[] breaks() { return breaks.clone(); }
        public String[] labels() { return labels.clone(); }
        public double[] minor() { return minor.clone(); }

        /** ggplot's trained-but-all-missing scale (not an empty stat layer). */
        private static Axis missing() {
            return new Axis(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                    new double[0], new String[0], new double[0]);
        }

        /** Empty/infinite-limit position scale has no breaks. */
        private static Axis empty() {
            return new Axis(-0.05, 1.05, new double[0], new String[0], new double[0]);
        }

        public static Axis of(double lo, double hi) {
            double[] pr = GgScales.panelRange(lo, hi);
            return finish(pr, GgScales.extendedTicks(pr[0], pr[1], 5), null);
        }

        public static Axis explicit(double lo, double hi, double[] breaks,
                java.util.function.DoubleFunction<String> labelFn) {
            return finish(GgScales.panelRange(lo, hi), breaks, labelFn);
        }

        private static Axis genomic(double lo, double hi, double[] breaks) {
            return finish(GgScales.panelRange(lo, hi), breaks, null, true);
        }

        private static Axis finish(double[] pr, double[] breaks,
                java.util.function.DoubleFunction<String> labelFn) {
            return finish(pr, breaks, labelFn, false);
        }

        private static Axis finish(double[] pr, double[] breaks,
                java.util.function.DoubleFunction<String> labelFn, boolean genomic) {
            double[] cen = GgScales.censor(breaks, pr[0], pr[1]);
            String[] labels = genomic ? GgScales.formatGenomic(cen)
                    : labelFn == null ? GgScales.rFormat(cen) : new String[cen.length];
            if (labelFn != null) {
                for (int i = 0; i < cen.length; i++) {
                    labels[i] = Double.isNaN(cen[i]) ? null : labelFn.apply(cen[i]);
                }
            }
            double[] finite = Arrays.stream(cen).filter(Double::isFinite).toArray();
            return new Axis(pr[0], pr[1], cen, labels,
                    GgScales.minorBreaks(finite, pr[0], pr[1]));
        }

        /**
         * CoordCartesian$transform: scales::rescale from the expanded panel
         * range to [0,1], THEN squish_infinite. NA stays missing; +/-Inf maps
         * to a panel edge only if rescaling still produced +/-Inf. An all-
         * nonfinite trained range can instead produce NaN, exactly as in R.
         */
        public double project(double value) {
            if (isNA(value)) { return NA; }
            if (Double.isNaN(value)) { return Double.NaN; }
            double scaled = GgScales.zeroRange(lo, hi) ? 0.5
                    : (value - lo) / (hi - lo) * 1.0 + 0.0;
            if (scaled == Double.NEGATIVE_INFINITY) { return 0.0; }
            if (scaled == Double.POSITIVE_INFINITY) { return 1.0; }
            return scaled;
        }

        public double at(double v, double p0, double p1) {
            return p0 + project(v) * (p1 - p0);
        }
    }

    public static final class Panel {
        public final int id;
        /** null denotes a missing CHROM, not a literal chromosome named NA. */
        public final String key;
        public final Axis x, y;
        public final double weight, relativeWidth;

        private Panel(int id, String key, Axis x, Axis y, double weight, double relativeWidth) {
            this.id = id;
            this.key = key;
            this.x = x;
            this.y = y;
            this.weight = weight;
            this.relativeWidth = relativeWidth;
        }
    }

    public static final class Row {
        public final int panel, group;
        public final String key, colour;
        private final double[] values;

        private Row(int panel, int group, String key, String colour, double[] values) {
            this.panel = panel;
            this.group = group;
            this.key = key;
            this.colour = colour;
            this.values = values.clone();
            // ScaleContinuous$map normalizes both NaN and NA to NA_real_.
            for (int i = 0; i < this.values.length; i++) {
                if (Double.isNaN(this.values[i])) { this.values[i] = NA; }
            }
        }

        public double value(String field) {
            int i = FIELDS.indexOf(field);
            if (i < 0) { throw new IllegalArgumentException("Unknown plot field: " + field); }
            return values[i];
        }
        public double[] values() { return values.clone(); }

        /** The same normalized coordinates the SVG renderer consumes. */
        public Projection project(Panel panel) {
            if (this.panel != panel.id) { throw new IllegalArgumentException("Projection panel does not match row"); }
            double[] projected = new double[POSITION_FIELDS.size()];
            for (int i = 0; i < projected.length; i++) {
                String field = POSITION_FIELDS.get(i);
                projected[i] = (field.startsWith("x") ? panel.x : panel.y).project(value(field));
            }
            return new Projection(projected);
        }
    }

    /** Immutable normalized coord-transform result, distinct from raw layer rows. */
    public static final class Projection {
        private final double[] values;
        private Projection(double[] values) { this.values = values.clone(); }
        public double value(String field) {
            int i = POSITION_FIELDS.indexOf(field);
            if (i < 0) { throw new IllegalArgumentException("Unknown projection field: " + field); }
            return values[i];
        }
        public double[] values() { return values.clone(); }
        public boolean drawablePoint() {
            return Double.isFinite(value("x")) && Double.isFinite(value("y"));
        }
    }

    public static final class Layer {
        public final int id;
        public final String kind, key;
        public final List<Row> rows;

        private Layer(int id, String kind, String key, List<Row> rows) {
            this.id = id;
            this.kind = kind;
            this.key = key;
            this.rows = immutable(rows);
        }
    }

    public static final class LegendKey {
        public final String key, label, colour;
        private LegendKey(String key, String label, String colour) {
            this.key = key;
            this.label = label;
            this.colour = colour;
        }
    }

    public static final class Legend {
        public final String aesthetic, title;
        public final boolean reverse;
        public final List<LegendKey> keys;
        private Legend(String aesthetic, String title, boolean reverse, List<LegendKey> keys) {
            this.aesthetic = aesthetic;
            this.title = title;
            this.reverse = reverse;
            this.keys = immutable(keys);
        }
    }

    private static Row point(int panel, int group, String key, String colour, double x, double y) {
        double[] v = new double[FIELDS.size()];
        Arrays.fill(v, NA);
        v[0] = x;
        v[1] = y;
        return new Row(panel, group, key, colour, v);
    }

    private static Row horizontal(int panel, double y, String key, String colour) {
        double[] v = new double[FIELDS.size()];
        Arrays.fill(v, NA);
        v[8] = y;
        return new Row(panel, -1, key, colour, v);
    }

    private static final Comparator<Row> LINE_ORDER = Comparator
            .comparingInt((Row r) -> r.panel).thenComparingInt(r -> r.group)
            .thenComparingDouble(r -> r.values[0]);

    private static double number(DataFrame.Column c, int r) {
        if (c.na[r]) { return NA; }
        return c.type == DataFrame.Type.INT ? c.ints[r] : c.doubles[r];
    }

    private static String chrom(DataFrame.Column c, int r) {
        return c.na[r] ? null : c.strings[r];
    }

    // ------------------------------------------------------------------
    // plotGprimeDist: stat_bin and stat_function, in actual layer order
    // ------------------------------------------------------------------

    public static PlotSpec gprimeDist(DataFrame df, String outlierFilter,
            double filterThreshold, double binwidth) {
        GFunctions.validateOutlierFilter(outlierFilter, filterThreshold);
        // ggplot2 treats zero width as a failed binning statistic, not a failed plot.
        if (!Double.isFinite(binwidth) || binwidth < 0) {
            throw new IllegalArgumentException("--binwidth must be nonnegative and finite");
        }
        double[] raw = new double[df.nrow()];
        double gmax = Double.NEGATIVE_INFINITY, finiteMax = Double.NEGATIVE_INFINITY;
        boolean missingLimit = false;
        for (int r = 0; r < raw.length; r++) {
            raw[r] = number(df.col("Gprime"), r);
            if (Double.isNaN(raw[r])) { missingLimit = true; }
            if (Double.isFinite(raw[r])) { finiteMax = Math.max(finiteMax, raw[r]); }
            gmax = Math.max(gmax, raw[r]);
        }
        double[] trim = trimGprime(df, outlierFilter, filterThreshold);
        if (trim.length == 0) {
            throw new IllegalArgumentException("No Gprime values remain after filtering");
        }
        for (double value : trim) {
            if (Double.isNaN(value)) { throw new IllegalArgumentException("argument 'x' contains missing values"); }
        }
        double median = RStats.median(trim, false);
        double mode = GFunctions.hsm(trim, 0.5);
        double mu = GlibcLogExp.log(median);
        double variance = Math.abs(mu - GlibcLogExp.log(mode));
        // An NA upper xlim is automatic, not an instruction to filter rows.
        // An infinite limit makes the ggplot stats fail with empty layers.
        double hi = missingLimit ? finiteMax : gmax + 1;
        boolean finiteRange = Double.isFinite(hi);
        double[] edges = new double[0];
        if (finiteRange && Double.isFinite(binwidth) && binwidth > 0) {
            try { edges = binBreaks(0, hi, binwidth); }
            catch (IllegalArgumentException e) { RMessage.emitParts(e.getMessage()); }
        }
        int[] rawCounts = edges.length == 0 ? new int[0] : binCounts(scaleMap(raw, 0, hi), edges);
        int[] trimCounts = edges.length == 0 ? new int[0] : binCounts(scaleMap(trim, 0, hi), edges);
        List<Layer> layers = new ArrayList<>();
        double upper = missingLimit ? Double.POSITIVE_INFINITY : hi;
        layers.add(new Layer(1, "bar", "raw", bars(rawCounts, edges, 0, upper, "Raw Data", "#00BFC4")));
        layers.add(new Layer(2, "bar", "filtered", bars(trimCounts, edges, 0, upper,
                "After filtering", "#F8766D")));
        double[] ys = finiteRange ? Plots.nullCurvePoints(0, hi, mu, Math.sqrt(variance), trim.length, binwidth)
                : new double[0];
        List<Row> curve = new ArrayList<>();
        double ymax = 0;
        for (int c : rawCounts) { ymax = Math.max(ymax, c); }
        for (int c : trimCounts) { ymax = Math.max(ymax, c); }
        for (int i = 0; i < ys.length; i++) {
            curve.add(point(1, 1, "black", "black", functionX(0, hi, i), ys[i]));
            if (Double.isFinite(ys[i])) { ymax = Math.max(ymax, ys[i]); }
        }
        layers.add(new Layer(3, "line", "null", curve));
        double axisHi = finiteRange ? hi : 1;
        if (missingLimit && edges.length > 0) { axisHi = Math.max(axisHi, edges[edges.length - 1]); }
        if (!finiteRange) { ymax = 1; }
        List<Legend> legends = new ArrayList<>();
        legends.add(new Legend("fill", "Distribution", true, rawCounts.length == 0 ? Collections.emptyList() : Arrays.asList(
                new LegendKey("After filtering", "After filtering", "#F8766D"),
                new LegendKey("Raw Data", "Raw Data", "#00BFC4"))));
        String expression = "~theta[\"G'\"] ~ \" ~ lnN(\" * " + rounded(mu)
                + " * \",\" * " + rounded(variance) + " * \")\"";
        legends.add(new Legend("colour", "Null distribution", false,
                curve.isEmpty() ? Collections.emptyList() : Collections.singletonList(new LegendKey("black", expression, "black"))));
        Map<String, Double> stats = new LinkedHashMap<>();
        stats.put("nTrim", (double) trim.length);
        stats.put("gmax", gmax);
        stats.put("medianTrim", median);
        stats.put("modeTrim", mode);
        stats.put("muE", mu);
        stats.put("varE", variance);
        stats.put("ymax", ymax);
        return new PlotSpec("gprime_dist", "Distribution of G prime values", "G' value", "count",
                false, Collections.singletonList(new Panel(1, "", finiteRange ? Axis.of(0, axisHi) : Axis.empty(),
                        finiteRange ? Axis.of(0, ymax) : Axis.empty(), 1, 1)), layers, legends, stats);
    }

    /** seq(lo, hi, length.out=101) sets both endpoints explicitly. */
    static double functionX(double lo, double hi, int i) {
        return i == 0 ? lo : i == 100 ? hi : lo + (hi - lo) / 100.0 * i;
    }

    private static String rounded(double v) {
        return RFormat.encodeDouble(Math.rint(v * 100) / 100);
    }

    private static double[] trimGprime(DataFrame df, String filter, double threshold) {
        double[] values = new double[df.nrow()];
        int n = 0;
        if ("deltaSNP".equals(filter)) {
            for (int r = 0; r < df.nrow(); r++) {
                double d = number(df.col("deltaSNP"), r);
                if (Double.isNaN(d)) {
                    throw new IllegalArgumentException("Missing deltaSNP produces missing trimmed Gprime");
                }
                if (Math.abs(d) < threshold) { values[n++] = number(df.col("Gprime"), r); }
            }
        } else {
            double[] ln = new double[df.nrow()];
            for (int r = 0; r < ln.length; r++) { ln[r] = GlibcLogExp.log(number(df.col("Gprime"), r)); }
            for (double v : ln) {
                if (Double.isNaN(v)) { throw new IllegalArgumentException("argument 'x' contains missing values"); }
            }
            double med = RStats.median(ln, false);
            double[] lower = new double[ln.length];
            int m = 0;
            for (double v : ln) { if (v <= med) { lower[m++] = Math.abs(v - med); } }
            double mad = RStats.median(Arrays.copyOf(lower, m), false);
            for (int r = 0; r < ln.length; r++) {
                if (ln[r] - med <= 5.2 * mad) { values[n++] = number(df.col("Gprime"), r); }
            }
        }
        return Arrays.copyOf(values, n);
    }

    private static double[] binBreaks(double lo, double hi, double width) {
        if (!Double.isFinite(width) || width <= 0 || !Double.isFinite(lo) || !Double.isFinite(hi)) {
            throw new IllegalArgumentException("Non-finite histogram dimension or invalid binwidth");
        }
        double boundary = width / 2;
        double origin = boundary + Math.floor((lo - boundary) / width) * width;
        double max = hi + (1 - 1e-8) * width;
        double length = (max - origin) / width;
        if (!Double.isFinite(length) || length > 1000000) {
            throw new IllegalArgumentException("The number of histogram bins must be less than 1,000,000");
        }
        int n = Math.max(1, (int) (length + 1e-10));
        double[] edges = new double[n + 1];
        for (int i = 0; i <= n; i++) { edges[i] = origin + width * i; }
        return edges;
    }

    /** Compatibility entry point for the original statBinCounts helper. */
    public static int[] statBinCounts(double[] values, double lo, double hi, double width) {
        return binCounts(values, binBreaks(lo, hi, width));
    }

    private static int[] binCounts(double[] values, double[] edges) {
        int n = edges.length - 1;
        double[] differences = new double[n];
        for (int i = 0; i < n; i++) { differences[i] = edges[i + 1] - edges[i]; }
        double fuzz = RStats.median(differences, false) * 1e-8;
        int[] counts = new int[n];
        for (double v : values) {
            if (!Double.isFinite(v) || v < edges[0] - fuzz || v > edges[n] + fuzz) { continue; }
            int lo = 0, hi = n;
            while (lo < hi) {
                int m = (lo + hi) >>> 1;
                double edge = m == 0 ? edges[0] - fuzz : edges[m] + fuzz;
                if (v <= edge) { hi = m; } else { lo = m + 1; }
            }
            counts[lo == 0 ? 0 : lo - 1]++;
        }
        return counts;
    }

    private static List<Row> bars(int[] counts, double[] edges, double lo, double hi,
            String key, String colour) {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            // bin_out then GeomBar$setup_data: the latter recomputes the
            // endpoints from x and width. Do not substitute original edges:
            // for widths such as .001 the rounding bits differ.
            double x = (edges[i] + edges[i + 1]) / 2;
            double width = edges[i + 1] - edges[i];
            double xmin = censor(x - width / 2, lo, hi);
            double xmax = censor(x + width / 2, lo, hi);
            rows.add(new Row(1, 1, key, colour, new double[] {
                    censor(x, lo, hi), counts[i], xmin, xmax, counts[i], 0, counts[i],
                    xmax - xmin, NA }));
        }
        return rows;
    }

    private static double censor(double v, double lo, double hi) {
        return Double.isFinite(v) && (v < lo || v > hi) ? NA : v;
    }

    private static double[] scaleMap(double[] values, double lo, double hi) {
        double[] mapped = values.clone();
        for (int i = 0; i < mapped.length; i++) { mapped[i] = censor(mapped[i], lo, hi); }
        return mapped;
    }

    // ------------------------------------------------------------------
    // plotQTLStats: factors, shared y training, sorted lines, repeated rows
    // ------------------------------------------------------------------

    public static PlotSpec qtlStats(DataFrame df, List<String> subset, String variable,
            boolean scaleChroms, boolean line, boolean plotThreshold, boolean plotIntervals, double q) {
        if (subset != null) {
            List<String> present = DataFrame.distinctInOrder(df.col("CHROM"));
            List<String> unknown = new ArrayList<>();
            for (String c : subset) { if (!present.contains(c)) { unknown.add(c); } }
            if (!unknown.isEmpty()) {
                throw new IllegalArgumentException("The following are not true chromosome names: "
                        + String.join(", ", unknown));
            }
        }
        if (!Arrays.asList("nSNPs", "deltaSNP", "Gprime", "negLog10Pval").contains(variable)) {
            throw new IllegalArgumentException("Please choose one of the following variables to plot: "
                    + "\"nSNPs\", \"deltaSNP\", \"Gprime\", \"negLog10Pval\"");
        }
        boolean delta = "deltaSNP".equals(variable);
        String column = delta ? "tricubeDeltaSNP" : variable;
        String yLabel = delta ? "\u0394(SNP-index)" : "Gprime".equals(variable) ? "G' value"
                : "negLog10Pval".equals(variable) ? "-log10(p-value)" : "Number of SNPs in window";
        if (plotThreshold && (delta || "nSNPs".equals(variable))) {
            RMessage.emitParts("FDR threshold is not plotted in deltaSNP or nSNPs plots");
            plotThreshold = false;
        }
        Map<String, Double> stats = new LinkedHashMap<>();
        List<Double> thresholds = new ArrayList<>();
        if (plotThreshold) {
            double[] p = new double[df.nrow()];
            for (int i = 0; i < p.length; i++) { p[i] = number(df.col("pvalue"), i); }
            double fdr = GFunctions.getFDRThreshold(p, q);
            stats.put("fdrT", fdr);
            stats.put("logFdrT", -GlibcLogExp.log10(fdr));
            if (Double.isNaN(fdr)) {
                RMessage.emitParts("The q threshold is too low. No threshold line will be drawn");
                plotThreshold = false;
            } else {
                for (int i = 0; i < p.length; i++) {
                    if (p[i] == fdr) { thresholds.add(number(df.col("Gprime"), i)); }
                }
                stats.put("GprimeT", thresholds.isEmpty() ? NA : thresholds.get(0));
                if (!"Gprime".equals(variable)) {
                    thresholds = new ArrayList<>(Collections.singletonList(-GlibcLogExp.log10(fdr)));
                }
            }
        }
        DataFrame.Column chrom = df.col("CHROM"), pos = df.col("POS");
        List<Integer> selected = new ArrayList<>();
        List<String> order = new ArrayList<>();
        double maxPos = Double.NEGATIVE_INFINITY;
        for (int r = 0; r < df.nrow(); r++) {
            String c = chrom(chrom, r);
            if (subset != null && !subset.contains(c)) { continue; }
            selected.add(r);
            if (!order.contains(c)) { order.add(c); }
            double p = number(pos, r);
            if (!Double.isFinite(p)) {
                throw new IllegalArgumentException("Non-finite POS cannot define explicit genomic breaks");
            }
            maxPos = Math.max(maxPos, p);
        }
        if (selected.isEmpty() || maxPos <= 0) {
            throw new IllegalArgumentException("No positive POS range for genomic breaks");
        }
        if (chrom.levels != null) {
            List<String> levels = new ArrayList<>();
            for (String c : chrom.levels) { if (order.contains(c)) { levels.add(c); } }
            for (String c : order) { if (!levels.contains(c)) { levels.add(c); } }
            order = levels;
        } else {
            // ggplot2's character levels use R's value shell sort, not
            // stable order(), mixedsort, or a lexical tie-break. Distinct
            // collation-equivalent spellings remain distinct facet keys.
            order = ReferenceCharacterOrder.sortedUnique(order);
        }
        if (plotThreshold && thresholds.size() != 1 && thresholds.size() != selected.size()) {
            throw new IllegalArgumentException("Aesthetics must be either length 1 or the same as the data: yintercept");
        }
        List<Layer> layers = new ArrayList<>();
        List<Legend> legends = new ArrayList<>();
        if (delta) {
            List<Row> zero = new ArrayList<>();
            for (int p = 1; p <= order.size(); p++) { zero.add(horizontal(p, 0, "zero", "black")); }
            layers.add(new Layer(layers.size() + 1, "hline", "zero", zero));
            if (plotIntervals) {
                List<String> cis = new ArrayList<>();
                // dplyr::matches is a case-insensitive, unanchored regex.
                for (String name : df.names()) {
                    if (name.toLowerCase(java.util.Locale.ROOT).contains("ci_")) { cis.add(name); }
                }
                Collections.sort(cis);
                String[] palette = huePalette(cis.size());
                legends.add(intervalLegend(cis, palette));
                for (int sign : new int[] { 1, -1 }) {
                    List<Row> rows = new ArrayList<>();
                    for (int k = 0; k < cis.size(); k++) {
                        for (int r : selected) {
                            double y = number(df.col(cis.get(k)), r);
                            if (!isNA(y)) { y = sign * y; }
                            rows.add(point(order.indexOf(chrom(chrom, r)) + 1, k + 1, cis.get(k),
                                    palette[k], number(pos, r), censor(y, -0.55, 0.55)));
                        }
                    }
                    rows.sort(LINE_ORDER);
                    layers.add(new Layer(layers.size() + 1, "line", sign == 1 ? "ci+" : "ci-", rows));
                }
            }
        }
        List<Row> main = new ArrayList<>();
        for (int r : selected) {
            double y = number(df.col(column), r);
            main.add(point(order.indexOf(chrom(chrom, r)) + 1, -1, column, "black", number(pos, r),
                    delta ? censor(y, -0.55, 0.55) : y));
        }
        if (line) { main.sort(LINE_ORDER); }
        layers.add(new Layer(layers.size() + 1, line ? "line" : "point", "main", main));
        if (plotThreshold) {
            List<Row> rows = new ArrayList<>();
            for (int i = 0; i < selected.size(); i++) {
                rows.add(horizontal(order.indexOf(chrom(chrom, selected.get(i))) + 1,
                        thresholds.get(thresholds.size() == 1 ? 0 : i), "threshold", "red"));
            }
            layers.add(new Layer(layers.size() + 1, "hline", "threshold", rows));
        }
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (Layer layer : layers) {
            for (Row row : layer.rows) {
                double v = row.value(layer.kind.equals("hline") ? "yintercept" : "y");
                if (Double.isFinite(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
            }
        }
        Axis y = delta ? Axis.of(-0.55, 0.55)
                : lo == Double.POSITIVE_INFINITY ? Axis.missing() : Axis.of(lo, hi);
        double step = Math.pow(10, Math.floor(GlibcLogExp.log10(maxPos)));
        int nBreaks = (int) (maxPos / step + 1e-10);
        double[] breaks = new double[nBreaks + 1];
        // seq.default clamps the final rounded multiple to 'to'. For
        // to=.6, by=.1, 6*.1 is one ulp above .6 and must not escape.
        for (int i = 0; i <= nBreaks; i++) { breaks[i] = Math.min(maxPos, step * i); }
        List<Axis> xs = new ArrayList<>();
        double[] weights = new double[order.size()];
        for (int p = 0; p < order.size(); p++) {
            double xmin = Double.POSITIVE_INFINITY, xmax = Double.NEGATIVE_INFINITY;
            for (int r : selected) {
                if (Objects.equals(order.get(p), chrom(chrom, r))) {
                    xmin = Math.min(xmin, number(pos, r));
                    xmax = Math.max(xmax, number(pos, r));
                }
            }
            Axis x = Axis.genomic(xmin, xmax, breaks);
            xs.add(x);
            weights[p] = scaleChroms ? x.hi - x.lo : 1;
        }
        double total = RStats.sum(weights);
        List<Panel> panels = new ArrayList<>();
        for (int p = 0; p < order.size(); p++) {
            panels.add(new Panel(p + 1, order.get(p), xs.get(p), y, weights[p], weights[p] / total));
        }
        return new PlotSpec("qtl_stats", yLabel, "Genomic Position (Mb)", yLabel,
                true, panels, layers, legends, stats);
    }

    // ------------------------------------------------------------------
    // plotSimulatedThresholds: the simulation is input, not repeated here
    // ------------------------------------------------------------------

    public static PlotSpec simThresholds(int[] depth, double[][] ci, String[] names) {
        if (depth.length == 0 || ci.length != names.length) {
            throw new IllegalArgumentException("Depth/CI dimensions do not match");
        }
        List<String> order = new ArrayList<>(Arrays.asList(names.clone()));
        Collections.sort(order);
        List<String> distinct = new ArrayList<>();
        for (String name : order) { if (!distinct.contains(name)) { distinct.add(name); } }
        String[] palette = huePalette(distinct.size());
        double xmin = Double.POSITIVE_INFINITY, xmax = Double.NEGATIVE_INFINITY;
        for (int x : depth) { xmin = Math.min(xmin, x); xmax = Math.max(xmax, x); }
        double ymin = Double.POSITIVE_INFINITY, ymax = Double.NEGATIVE_INFINITY;
        List<Layer> layers = new ArrayList<>();
        for (int sign : new int[] { 1, -1 }) {
            List<Row> rows = new ArrayList<>();
            for (int k = 0; k < ci.length; k++) {
                if (ci[k].length != depth.length) { throw new IllegalArgumentException("Depth/CI dimensions do not match"); }
                int group = distinct.indexOf(names[k]);
                for (int d = 0; d < depth.length; d++) {
                    double v = isNA(ci[k][d]) ? NA : sign * ci[k][d];
                    rows.add(point(1, group + 1, names[k], palette[group], depth[d], v));
                    if (Double.isFinite(v)) { ymin = Math.min(ymin, v); ymax = Math.max(ymax, v); }
                }
            }
            rows.sort(LINE_ORDER);
            layers.add(new Layer(layers.size() + 1, "line", sign == 1 ? "ci+" : "ci-", rows));
        }
        Axis y = ymin == Double.POSITIVE_INFINITY ? Axis.missing() : Axis.of(ymin, ymax);
        return new PlotSpec("sim_thresholds", "Simulated delta SNP-index confidence intervals",
                "Depth (DP)", "Delta(SNP-index)", false,
                Collections.singletonList(new Panel(1, "", Axis.of(xmin, xmax), y, 1, 1)),
                layers, Collections.singletonList(intervalLegend(distinct, palette)), Collections.emptyMap());
    }

    private static Legend intervalLegend(List<String> names, String[] colours) {
        List<LegendKey> keys = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) { keys.add(new LegendKey(names.get(i), names.get(i), colours[i])); }
        return new Legend("colour", "Interval", false, keys);
    }

    /** scales::hue_pal(): evenly spaced HCL(15..375, 100, 65), D65 sRGB. */
    public static String[] huePalette(int n) {
        String[] colours = new String[n];
        for (int i = 0; i < n; i++) {
            double h = (15 + (360.0 - 360.0 / n) / Math.max(1, n - 1) * i) * Math.PI / 180;
            double u = 100 * Math.cos(h), v = 100 * Math.sin(h), l = 65;
            double yn = Math.pow((l + 16) / 116, 3);
            double un = 0.19783982482140777 + u / (13 * l);
            double vn = 0.4683363029324097 + v / (13 * l);
            double x = 9 * yn * un / (4 * vn);
            double z = yn * (12 - 3 * un - 20 * vn) / (4 * vn);
            int r = channel(3.2404542 * x - 1.5371385 * yn - 0.4985314 * z);
            int g = channel(-0.9692660 * x + 1.8760108 * yn + 0.0415560 * z);
            int b = channel(0.0556434 * x - 0.2040259 * yn + 1.0572252 * z);
            colours[i] = String.format(java.util.Locale.ROOT, "#%02X%02X%02X", r, g, b);
        }
        return colours;
    }

    private static int channel(double v) {
        double s = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return (int) Math.round(255 * Math.max(0, Math.min(1, s)));
    }
}
