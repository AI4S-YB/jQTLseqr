package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of QTLseqr 0.7.5.2 by Ben Nathan Mansfeld
 * (https://github.com/bmansfeld/QTLseqr, GPL-3.0-only): translated from R to Java.
 * The R original's behaviour is the specification; the port was adapted to the byte-identical rewrite (verify/).
 *
 * Port of QTLseqr's getSigRegions and getQTLTable.
 */

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import qtlseq.io.DataFrame;
import qtlseq.rstats.RStats;
import qtlseq.util.RMessage;
import qtlseq.util.ReferenceCharacterOrder;

/**
 * Ports of getSigRegions and getQTLTable (R/export_functions.R).
 */
public final class QtlTable {

    /** One significant region: the SNP row indices + its qtl number. */
    public static final class Region {
        public final String chrom;
        public final int qtl;
        public final List<Integer> rows = new ArrayList<>();

        Region(String chrom, int qtl) {
            this.chrom = chrom;
            this.qtl = qtl;
        }
    }

    /** Strict preflight: lack of testable sites is not evidence of no significant regions. */
    public static void requireTestable(DataFrame snpset, String method, double interval) {
        String threshold = thresholdName(method, interval);
        if (snpset.has("POS")) {
            DataFrame.Column pos = GFunctions.analysisPositions(snpset);
            for (int i = 0; i < snpset.nrow(); i++) {
                if (pos.ints[i] <= 0) {
                    throw new IllegalArgumentException("--strict requires positive genomic POS at row " + (i + 1));
                }
            }
        }
        checkTestable(snpset, method, threshold, true);
    }

    private static String thresholdName(String method, double interval) {
        if ("Gprime".equals(method)) {
            return "qvalue";
        }
        if (!"QTLseq".equals(method)) {
            throw new IllegalArgumentException("method (--method) must be either \"Gprime\" or \"QTLseq\"");
        }
        AnalysisChecks.checkPercentile(interval, "interval (--interval)");
        return "CI_" + qtlIntervalName(interval);
    }

    // Require a usable pair on the same row. Keep this diagnostic independent
    // of the R comparisons below: e.g. a missing Gprime can still have a qvalue.
    private static void checkTestable(DataFrame snpset, String method, String threshold, boolean strict) {
        if (snpset.nrow() == 0) {
            if (strict) throw new IllegalArgumentException(method + ": no testable sites; empty input");
            return;
        }
        String statistic = "Gprime".equals(method) ? "Gprime" : "tricubeDeltaSNP";
        DataFrame.Column stat = snpset.colOrNull(statistic);
        DataFrame.Column cutoff = snpset.colOrNull(threshold);
        if (stat != null && cutoff != null && stat.type != DataFrame.Type.STRING && cutoff.type != DataFrame.Type.STRING) {
            for (int r = 0; r < snpset.nrow(); r++) {
                if (Double.isFinite(numeric(stat, r)) && Double.isFinite(numeric(cutoff, r))) {
                    return;
                }
            }
        }
        String message = method + ": no testable sites; no row has both finite " + statistic + " and " + threshold
                + ". An empty result does not imply absence of significant regions.";
        if (strict) {
            throw new IllegalArgumentException(message);
        }
        RMessage.emit("Warning: " + message, System.err);
    }

    // Region runs and AUC depend on input order, even though counts need not.
    private static void warnIfUnordered(DataFrame snpset) {
        DataFrame.Column chrom = snpset.col("CHROM"), pos = snpset.colOrNull("POS");
        if (pos == null || pos.type != DataFrame.Type.INT) return;
        java.util.Set<String> seen = new java.util.HashSet<>();
        String previous = null;
        for (int i = 0; i < snpset.nrow(); i++) {
            String current = chrom.na[i] ? null : chrom.strings[i];
            boolean same = i > 0 && java.util.Objects.equals(previous, current);
            if (same ? !pos.na[i] && !pos.na[i - 1] && pos.ints[i] < pos.ints[i - 1] : !seen.add(current)) {
                RMessage.emit("Warning: unordered CHROM/POS; region boundaries and AUC depend on input order.");
                return;
            }
            previous = current;
        }
    }

    /** Identify regions (shared logic of getSigRegions/getQTLTable). */
    public static List<Region> sigRegions(DataFrame snpset, String method, double alpha, double interval) {
        AnalysisChecks.alpha(alpha);
        String conf = thresholdName(method, interval);
        if (!snpset.has(conf)) {
            throw new IllegalArgumentException("Gprime".equals(method)
                    ? "Missing qvalue. Please first use runGprimeAnalysis to calculate q-values"
                    : "Cannot find the requested confidence interval " + conf
                            + ". Check --interval or first use runQTLseqAnalysis to calculate confidence intervals");
        }
        checkTestable(snpset, method, conf, false);
        warnIfUnordered(snpset);

        // getFDRThreshold + GprimeT computed in R but unused downstream (kept
        // out here; R computes them and leaves GprimeT unused)
        int n = snpset.nrow();
        DataFrame.Column chrom = snpset.col("CHROM");

        // The comparison itself is rowwise; CHROM NA is a real dplyr
        // group, not a reason to skip a row or dereference a null string.
        boolean[] passThresh = new boolean[n];
        for (int r = 0; r < n; r++) {
            if ("QTLseq".equals(method)) {
                double ciVal = numeric(snpset.col(conf), r);
                double tri = numeric(snpset.col("tricubeDeltaSNP"), r);
                passThresh[r] = Math.abs(tri) > Math.abs(ciVal);
            } else {
                passThresh[r] = numeric(snpset.col("qvalue"), r) <= alpha;
            }
        }

        // stage 1: 'run' = GLOBAL rle ids of passThresh over all rows in
        // table order (dplyr evaluates the grouped rle expression on the
        // whole table, so the counter does NOT reset per chromosome and
        // adjacent rows of different chromosomes sharing a passThresh value
        // continue the same run).
        // stage 2: keep the TRUE rows in table order; 'qtl' = GLOBAL rle of
        // the filtered rows' run ids (two chromosomes whose kept runs share
        // an id and are adjacent after filtering get the SAME qtl number).
        int[] runId = new int[n];
        int id = 0;
        Boolean prev = null;
        for (int i = 0; i < n; i++) {
            if (prev == null || passThresh[i] != prev) {
                id++;
                prev = passThresh[i];
            }
            runId[i] = id;
        }
        List<Region> regions = new ArrayList<>();
        int qtlId = 0;
        Integer prevRun = null;
        // R groups by (CHROM, qtl): interleaved blocks of the same
        // (chromosome, qtl id) collapse into ONE region whose rows keep
        // table order - building a fresh Region per block duplicated the
        // key and produced zero-length fragments
        Map<String, Map<Integer, Region>> byKey = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            if (!passThresh[i]) {
                continue;
            }
            if (prevRun == null || runId[i] != prevRun) {
                qtlId++;
                prevRun = runId[i];
            }
            String key = chrom.na[i] ? null : chrom.strings[i];
            Map<Integer, Region> chromosome = byKey.computeIfAbsent(key, k -> new LinkedHashMap<>());
            Region cur = chromosome.get(qtlId);
            if (cur == null) {
                cur = new Region(key, qtlId);
                chromosome.put(qtlId, cur);
                regions.add(cur);
            }
            cur.rows.add(i);
        }
        return regions;
    }

    /** getQTLTable: summarize regions into the R table (column order kept). */
    public static DataFrame qtlTable(DataFrame snpset, String method, double alpha,
                                     double interval) {
        List<Region> regions = sigRegions(snpset, method, alpha, interval);

        boolean gprime = "Gprime".equals(method);
        List<String> names = new ArrayList<>();
        names.add("CHROM");
        names.add("qtl");
        names.add("start");
        names.add("end");
        names.add("length");
        names.add("nSNPs");
        names.add("avgSNPs_Mb");
        names.add("peakDeltaSNP");
        names.add("posPeakDeltaSNP");
        names.add("avgDeltaSNP");
        if (gprime) {
            names.add("maxGprime");
            names.add("posMaxGprime");
            names.add("meanGprime");
            names.add("sdGprime");
            names.add("AUCaT");
            names.add("meanPval");
            names.add("meanQval");
        }

        // dplyr uses the supplied factor levels, including unused levels.
        // A character grouping column remains character, ordered lexically
        // under the reference locale; it must not be turned into mixedsort.
        DataFrame.Column inputChrom = snpset.col("CHROM");
        if (inputChrom.levels == null) {
            // A collation tie proceeds to qtl, even when the spellings are
            // distinct groups. Pre-ranking distinct CHROM strings would
            // incorrectly block this composite-key interleaving.
            regions.sort((a, b) -> {
                int c = ReferenceCharacterOrder.compare(a.chrom, b.chrom);
                return c != 0 ? c : Integer.compare(a.qtl, b.qtl);
            });
        } else {
            List<String> chromLevels = new ArrayList<>(java.util.Arrays.asList(inputChrom.levels));
            Map<String, Integer> levelIdx = new LinkedHashMap<>();
            for (int i = 0; i < chromLevels.size(); i++) {
                levelIdx.put(chromLevels.get(i), i);
            }
            levelIdx.put(null, chromLevels.size());
            regions.sort((a, b) -> {
                int ca = levelIdx.get(a.chrom), cb = levelIdx.get(b.chrom);
                if (ca != cb) {
                    return Integer.compare(ca, cb);
                }
                return Integer.compare(a.qtl, b.qtl);
            });
        }

        DataFrame out = new DataFrame(regions.size());
        DataFrame.Column chromCol = new DataFrame.Column(DataFrame.Type.STRING, regions.size());
        chromCol.levels = inputChrom.levels == null ? null : inputChrom.levels.clone();
        DataFrame.Column qtlCol = new DataFrame.Column(DataFrame.Type.INT, regions.size());
        for (int r = 0; r < regions.size(); r++) {
            chromCol.strings[r] = regions.get(r).chrom;
            chromCol.na[r] = regions.get(r).chrom == null;
            qtlCol.ints[r] = regions.get(r).qtl;
        }
        out.put("CHROM", chromCol);
        out.put("qtl", qtlCol);
        fillSummaries(out, snpset, regions, gprime, alpha);
        return out.select(names);
    }

    private static void fillSummaries(DataFrame out, DataFrame snpset, List<QtlTable.Region> regions,
                                      boolean gprime, double alpha) {
        int nr = regions.size();
        DataFrame.Column start = new DataFrame.Column(DataFrame.Type.INT, nr);
        DataFrame.Column end = new DataFrame.Column(DataFrame.Type.INT, nr);
        DataFrame.Column length = new DataFrame.Column(DataFrame.Type.INT, nr);
        DataFrame.Column nSnps = new DataFrame.Column(DataFrame.Type.INT, nr);
        DataFrame.Column avgMb = new DataFrame.Column(DataFrame.Type.DOUBLE, nr);
        DataFrame.Column peakDelta = new DataFrame.Column(DataFrame.Type.DOUBLE, nr);
        DataFrame.Column posPeakDelta = new DataFrame.Column(DataFrame.Type.INT, nr);
        DataFrame.Column avgDelta = new DataFrame.Column(DataFrame.Type.DOUBLE, nr);
        DataFrame.Column maxG = gprime ? new DataFrame.Column(DataFrame.Type.DOUBLE, nr) : null;
        DataFrame.Column posMaxG = gprime ? new DataFrame.Column(DataFrame.Type.INT, nr) : null;
        DataFrame.Column meanG = gprime ? new DataFrame.Column(DataFrame.Type.DOUBLE, nr) : null;
        DataFrame.Column sdG = gprime ? new DataFrame.Column(DataFrame.Type.DOUBLE, nr) : null;
        DataFrame.Column aucat = gprime ? new DataFrame.Column(DataFrame.Type.DOUBLE, nr) : null;
        DataFrame.Column meanP = gprime ? new DataFrame.Column(DataFrame.Type.DOUBLE, nr) : null;
        DataFrame.Column meanQ = gprime ? new DataFrame.Column(DataFrame.Type.DOUBLE, nr) : null;

        DataFrame.Column posCol = snpset.col("POS");
        DataFrame.Column triCol = snpset.col("tricubeDeltaSNP");
        // pvalue feeds only the Gprime AUCaT threshold; a QTLseq-only
        // pipeline (no runGprimeAnalysis) has no pvalue column and R's
        // getQTLTable succeeds without it
        double[] pvals = gprime ? allPvals(snpset) : null;
        DataFrame.Column gprimeCol = gprime ? snpset.col("Gprime") : null;
        DataFrame.Column pvalCol = gprime ? snpset.col("pvalue") : null;
        DataFrame.Column qvalCol = gprime ? snpset.col("qvalue") : null;
        // AUCaT threshold GprimeT = G' at EVERY row whose pvalue == fdrThreshold
        // depends only on the whole snpset + alpha, not on the region r.
        double[] gtArr = null;
        if (gprime && nr > 0) {
            double fdrT = GFunctions.getFDRThreshold(pvals, alpha);
            List<Double> gt = new ArrayList<>();
            int nrows = snpset.nrow();
            for (int i = 0; i < nrows; i++) {
                if (pvals[i] == fdrT) {
                    gt.add(numeric(gprimeCol, i));
                }
            }
            gtArr = new double[gt.size()];
            for (int i = 0; i < gtArr.length; i++) {
                gtArr[i] = gt.get(i);
            }
        }

        for (int r = 0; r < nr; r++) {
            QtlTable.Region reg = regions.get(r);
            int k = reg.rows.size();
            int[] rows = new int[k];
            for (int j = 0; j < k; j++) {
                rows[j] = reg.rows.get(j);
            }
            int mn = Integer.MAX_VALUE, mx = Integer.MIN_VALUE;
            boolean missingPos = false;
            double[] tri = new double[k];
            for (int j = 0; j < k; j++) {
                int row = rows[j];
                missingPos |= posCol.na[row];
                if (!posCol.na[row]) {
                    mn = Math.min(mn, posCol.ints[row]);
                    mx = Math.max(mx, posCol.ints[row]);
                }
                tri[j] = numeric(triCol, row);
            }
            start.na[r] = end.na[r] = missingPos;
            start.ints[r] = mn;
            end.ints[r] = mx;
            long span = (long) mx - mn;
            length.na[r] = missingPos || span <= Integer.MIN_VALUE || span > Integer.MAX_VALUE;
            length.ints[r] = (int) span;
            nSnps.ints[r] = k;
            avgMb.na[r] = length.na[r];
            avgMb.doubles[r] = length.na[r] ? Double.NaN : Math.rint(k / (double) span * 1e6);
            // peakDeltaSNP: ifelse(mean(tri) >= 0, max(tri), min(tri))
            double meanTri = RStats.mean(tri);
            double peak = Double.isNaN(meanTri) ? Double.NaN
                    : meanTri >= 0 ? RStats.maxDoubles(tri) : RStats.minDoubles(tri);
            peakDelta.doubles[r] = peak;
            // posPeakDeltaSNP = POS[which.max(abs(tri))]: which.max skips
            // NaN and yields NA when every element is NaN
            int absMax = whichMaxAbs(tri);
            if (absMax < 0) {
                posPeakDelta.na[r] = true;
            } else {
                posPeakDelta.ints[r] = posCol.ints[rows[absMax]];
                posPeakDelta.na[r] = posCol.na[rows[absMax]];
            }
            avgDelta.doubles[r] = meanTri;

            if (gprime) {
                double[] g = new double[k];
                double[] pv = new double[k];
                double[] qv = new double[k];
                for (int j = 0; j < k; j++) {
                    g[j] = numeric(gprimeCol, rows[j]);
                    pv[j] = numeric(pvalCol, rows[j]);
                    qv[j] = numeric(qvalCol, rows[j]);
                }
                int gMax = whichMax(g);
                maxG.doubles[r] = RStats.maxDoubles(g);
                if (gMax < 0) {
                    posMaxG.na[r] = true;
                } else {
                    posMaxG.ints[r] = posCol.ints[rows[gMax]];
                    posMaxG.na[r] = posCol.na[rows[gMax]];
                }
                meanG.doubles[r] = RStats.mean(g);
                boolean finiteG = true;
                for (double value : g) {
                    finiteG &= Double.isFinite(value);
                }
                sdG.doubles[r] = finiteG ? RStats.sd(g) : Double.NaN;
                // AUCaT = sum(diff(POS) * ((head(G,-1)+tail(G,-1))/2 - GprimeT))
                // where GprimeT = G' at EVERY row whose pvalue == fdrThreshold
                // (a vector: empty when no row matches, multi-row on pvalue
                // ties). R recycling: the product has max(k-1, m) terms
                // (0 terms when either side is empty -> sum == 0), diff and
                // the midpoints both cycle against GprimeT. sum() is R's
                // long-double sum.
                int segs = k - 1;
                int m = gtArr.length;
                double auc;
                if (m == 0 || segs == 0) {
                    auc = 0.0; // zero-length operand -> zero-length product
                } else {
                    int len = Math.max(segs, m);
                    double[] terms = new double[len];
                    for (int j = 0; j < len; j++) {
                        int jj = j % segs;
                        long difference = (long) posCol.ints[rows[jj + 1]] - posCol.ints[rows[jj]];
                        double seg = posCol.na[rows[jj + 1]] || posCol.na[rows[jj]]
                                || difference <= Integer.MIN_VALUE || difference > Integer.MAX_VALUE
                                ? Double.NaN : (double) difference;
                        terms[j] = seg * ((g[jj] + g[jj + 1]) / 2 - gtArr[j % m]);
                    }
                    auc = RStats.sum(terms);
                }
                aucat.doubles[r] = auc;
                meanP.doubles[r] = RStats.mean(pv);
                meanQ.doubles[r] = RStats.mean(qv);
            }
        }

        out.put("start", start);
        out.put("end", end);
        out.put("length", length);
        out.put("nSNPs", nSnps);
        out.put("avgSNPs_Mb", avgMb);
        out.put("peakDeltaSNP", peakDelta);
        out.put("posPeakDeltaSNP", posPeakDelta);
        out.put("avgDeltaSNP", avgDelta);
        if (gprime) {
            out.put("maxGprime", maxG);
            out.put("posMaxGprime", posMaxG);
            out.put("meanGprime", meanG);
            out.put("sdGprime", sdG);
            out.put("AUCaT", aucat);
            out.put("meanPval", meanP);
            out.put("meanQval", meanQ);
        }
    }

    /** Type-aware numeric read, with the R NA mask respected. */
    private static double numeric(DataFrame.Column column, int row) {
        if (column.na[row]) {
            return Double.NaN;
        }
        return column.type == DataFrame.Type.INT ? column.ints[row] : column.doubles[row];
    }

    private static double[] allPvals(DataFrame snpset) {
        DataFrame.Column p = snpset.col("pvalue");
        double[] out = new double[p.length()];
        for (int i = 0; i < out.length; i++) {
            out[i] = p.na[i] ? Double.NaN : p.doubles[i];
        }
        return out;
    }

    /** R which.max(): first index of the maximum, skipping NaN; -1 if all NaN. */
    private static int whichMaxAbs(double[] v) {
        int best = -1;
        for (int j = 0; j < v.length; j++) {
            if (Double.isNaN(v[j])) {
                continue;
            }
            if (best == -1 || Math.abs(v[j]) > Math.abs(v[best])) {
                best = j;
            }
        }
        return best;
    }

    private static int whichMax(double[] v) {
        int best = -1;
        for (int j = 0; j < v.length; j++) {
            if (Double.isNaN(v[j])) {
                continue;
            }
            if (best == -1 || v[j] > v[best]) {
                best = j;
            }
        }
        return best;
    }

    /** R write.csv renders the interval as e.g. CI_99 (numeric formatting). */
    static String qtlIntervalName(double interval) {
        return qtlseq.rformat.RFormat.encodeDouble(interval);
    }

    private QtlTable() {
    }
}
