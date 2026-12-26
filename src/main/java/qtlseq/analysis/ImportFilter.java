package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of QTLseqr 0.7.5.2 by Ben Nathan Mansfeld
 * (https://github.com/bmansfeld/QTLseqr, GPL-3.0-only): translated from R to Java.
 * The R original's behaviour is the specification; the port was adapted to the byte-identical rewrite (verify/).
 *
 * Port of QTLseqr's importFromGATK, importFromTable and filterSNPs (readr
 * column handling and dplyr-style grouping reproduced from observed
 * behaviour).
 */

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import qtlseq.io.DataFrame;
import qtlseq.io.TableReader;
import qtlseq.rformat.RFormat;
import qtlseq.rstats.RStats;
import qtlseq.util.NaturalOrder;
import qtlseq.util.RMessage;

/**
 * Ports of QTLseqr's importFromGATK, importFromTable and filterSNPs
 * (R/Import_Filter.R), including the exact dplyr/tidyr column ordering and
 * message texts.
 */
public final class ImportFilter {

    // ------------------------------------------------------------------
    // importFromGATK
    // ------------------------------------------------------------------

    public static DataFrame importFromGatk(Path file, String highBulk, String lowBulk,
                                           List<String> chromList) throws IOException {
        requireDistinctBulks(highBulk, lowBulk);
        Map<String, TableReader.ColType> explicit = defaultTableTypes();
        for (String name : TableReader.readHeader(file)) {
            // Only the final field identifies the type; a sample itself can contain e.g. ".AD".
            if (name.endsWith(".DP") || name.endsWith(".GQ")) {
                explicit.put(name, TableReader.ColType.INT);
            } else if (name.endsWith(".AD")) {
                explicit.put(name, TableReader.ColType.STRING);
            }
        }

        TableReader.Parsed parsed = TableReader.read(file, '\t', explicit, 10000);
        DataFrame SNPset = parsed.df;
        emitProblemsIfAny(parsed);

        List<String> required = Arrays.asList("CHROM", "POS",
                highBulk + ".AD", lowBulk + ".AD", highBulk + ".DP", lowBulk + ".DP");
        for (String r : required) {
            if (!SNPset.has(r)) {
                throw new QtlseqCli("Missing or ambiguous required GATK column '" + r + "'.");
            }
        }

        SNPset = renameBulkColumns(SNPset, highBulk, lowBulk, true);

        if (chromList != null) {
            List<String> uniq = DataFrame.distinctInOrder(SNPset.col("CHROM"));
            List<String> removed = new ArrayList<>();
            for (String c : uniq) {
                if (!chromList.contains(c)) {
                    removed.add(c);
                }
            }
            RMessage.emitParts("Removing the following chromosomes: ", String.join(", ", removed));
            List<Integer> keep = new ArrayList<>();
            DataFrame.Column chrom = SNPset.col("CHROM");
            for (int i = 0; i < SNPset.nrow(); i++) {
                if (chromList.contains(chrom.strings[i])) {
                    keep.add(i);
                }
            }
            SNPset = SNPset.subsetRows(keep.stream().mapToInt(Integer::intValue).toArray());
        }

        // factor(CHROM, levels = mixedsort(unique(CHROM)))
        DataFrame.Column chrom = SNPset.col("CHROM").copyRows(rowIdx(SNPset.nrow()));
        chrom = chrom.withLevels(NaturalOrder.sorted(DataFrame.distinctInOrder(chrom)).toArray(new String[0]));
        SNPset.put("CHROM", chrom);

        SNPset = separateAd(SNPset, "AD.LOW", "AD_REF.LOW");
        SNPset = separateAd(SNPset, "AD.HIGH", "AD_REF.HIGH");

        // dplyr::mutate
        int n = SNPset.nrow();
        DataFrame.Column adRefHigh = SNPset.col("AD_REF.HIGH");
        DataFrame.Column adRefLow = SNPset.col("AD_REF.LOW");
        DataFrame.Column dpHigh = SNPset.col("DP.HIGH");
        DataFrame.Column dpLow = SNPset.col("DP.LOW");

        DataFrame.Column adAltHigh = depthArithmetic(dpHigh, adRefHigh, true);
        DataFrame.Column adAltLow = depthArithmetic(dpLow, adRefLow, true);
        DataFrame.Column siHigh = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        DataFrame.Column siLow = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        DataFrame.Column refFrq = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        DataFrame.Column deltaSnp = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        for (int i = 0; i < n; i++) {
            // SNPindex = AD_ALT / DP (double division)
            siHigh.na[i] = adAltHigh.na[i] || dpHigh.na[i];
            if (!siHigh.na[i]) {
                siHigh.doubles[i] = num(adAltHigh, i) / num(dpHigh, i);
            }
            siLow.na[i] = adAltLow.na[i] || dpLow.na[i];
            if (!siLow.na[i]) {
                siLow.doubles[i] = num(adAltLow, i) / num(dpLow, i);
            }
            // REF_FRQ = (AD_REF.HIGH + AD_REF.LOW) / (DP.HIGH + DP.LOW)
            // REF_FRQ: R computes (AD_REF.HIGH + AD_REF.LOW) /
            // (DP.HIGH + DP.LOW) in INTEGER arithmetic - a 3e9 denominator
            // overflows to NA and propagates
            refFrq.na[i] = adRefHigh.na[i] || adRefLow.na[i] || dpHigh.na[i] || dpLow.na[i];
            if (!refFrq.na[i]) {
                double numerator = addR(adRefHigh, adRefLow, i);
                double denominator = addR(dpHigh, dpLow, i);
                if (Double.isNaN(numerator) || Double.isNaN(denominator)) {
                    refFrq.na[i] = true;
                } else {
                    refFrq.doubles[i] = numerator / denominator;
                }
            }
            // deltaSNP = SNPindex.HIGH - SNPindex.LOW
            deltaSnp.na[i] = siHigh.na[i] || siLow.na[i];
            if (!deltaSnp.na[i]) {
                deltaSnp.doubles[i] = siHigh.doubles[i] - siLow.doubles[i];
            }
        }
        SNPset.put("AD_ALT.HIGH", adAltHigh);
        SNPset.put("AD_ALT.LOW", adAltLow);
        SNPset.put("SNPindex.HIGH", siHigh);
        SNPset.put("SNPindex.LOW", siLow);
        SNPset.put("REF_FRQ", refFrq);
        SNPset.put("deltaSNP", deltaSnp);

        return selectPipelineOrder(SNPset);
    }

    // ------------------------------------------------------------------
    // importFromTable
    // ------------------------------------------------------------------

    public static DataFrame importFromTable(Path file, String highBulk, String lowBulk,
                                            List<String> chromList, char sep) throws IOException {
        requireDistinctBulks(highBulk, lowBulk);
        TableReader.Parsed parsed = TableReader.read(file, sep, defaultTableTypes(), 10000);
        DataFrame SNPset = parsed.df;
        emitProblemsIfAny(parsed);

        if (!SNPset.has("CHROM")) {
            throw new QtlseqCli("No 'CHROM' coloumn found.");
        }
        if (!SNPset.has("POS")) {
            throw new QtlseqCli("No 'POS' coloumn found.");
        }
        if (!SNPset.has("AD_REF." + highBulk)) {
            throw new QtlseqCli(
                    "No High Bulk AD_REF coloumn found. Column should be named 'AD_REF.highBulkName'.");
        }
        if (!SNPset.has("AD_REF." + lowBulk)) {
            throw new QtlseqCli("No Low Bulk AD_REF coloumn found. Column should be named 'AD_REF.lowBulkName'.");
        }
        if (!SNPset.has("AD_ALT." + highBulk)) {
            throw new QtlseqCli(
                    "No High Bulk AD_REF coloumn found. Column should be named 'AD_ALT.highBulkName'.");
        }
        if (!SNPset.has("AD_ALT." + lowBulk)) {
            throw new QtlseqCli("No Low Bulk AD_ALT coloumn found. Column should be named 'AD_ALT.lowBulkName'.");
        }

        if (chromList != null) {
            List<String> uniq = DataFrame.distinctInOrder(SNPset.col("CHROM"));
            List<String> removed = new ArrayList<>();
            for (String c : uniq) {
                if (!chromList.contains(c)) {
                    removed.add(c);
                }
            }
            RMessage.emitParts("Removing the following chromosomes: ", String.join(", ", removed));
            List<Integer> keep = new ArrayList<>();
            DataFrame.Column chrom = SNPset.col("CHROM");
            for (int i = 0; i < SNPset.nrow(); i++) {
                if (chromList.contains(chrom.strings[i])) {
                    keep.add(i);
                }
            }
            SNPset = SNPset.subsetRows(keep.stream().mapToInt(Integer::intValue).toArray());
        }
        DataFrame.Column chrom = SNPset.col("CHROM").copyRows(rowIdx(SNPset.nrow()));
        chrom = chrom.withLevels(NaturalOrder.sorted(DataFrame.distinctInOrder(chrom)).toArray(new String[0]));
        SNPset.put("CHROM", chrom);

        SNPset = renameBulkColumns(SNPset, highBulk, lowBulk, false);

        int n = SNPset.nrow();
        DataFrame.Column adRefHigh = SNPset.col("AD_REF.HIGH");
        DataFrame.Column adAltHigh = SNPset.col("AD_ALT.HIGH");
        DataFrame.Column adRefLow = SNPset.col("AD_REF.LOW");
        DataFrame.Column adAltLow = SNPset.col("AD_ALT.LOW");

        DataFrame.Column dpHigh = depthArithmetic(adRefHigh, adAltHigh, false);
        DataFrame.Column dpLow = depthArithmetic(adRefLow, adAltLow, false);
        DataFrame.Column siHigh = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        DataFrame.Column siLow = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        DataFrame.Column refFrq = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        DataFrame.Column deltaSnp = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        for (int i = 0; i < n; i++) {
            siHigh.na[i] = adAltHigh.na[i] || dpHigh.na[i];
            if (!siHigh.na[i]) {
                siHigh.doubles[i] = num(adAltHigh, i) / num(dpHigh, i);
            }
            siLow.na[i] = adAltLow.na[i] || dpLow.na[i];
            if (!siLow.na[i]) {
                siLow.doubles[i] = num(adAltLow, i) / num(dpLow, i);
            }
            // integer arithmetic like R: an overflowing denominator (or
            // numerator) becomes NA and REF_FRQ follows
            refFrq.na[i] = adRefHigh.na[i] || adRefLow.na[i] || dpHigh.na[i] || dpLow.na[i];
            if (!refFrq.na[i]) {
                double numerator = addR(adRefHigh, adRefLow, i);
                double denominator = addR(dpHigh, dpLow, i);
                if (Double.isNaN(numerator) || Double.isNaN(denominator)) {
                    refFrq.na[i] = true;
                } else {
                    refFrq.doubles[i] = numerator / denominator;
                }
            }
            deltaSnp.na[i] = siHigh.na[i] || siLow.na[i];
            if (!deltaSnp.na[i]) {
                deltaSnp.doubles[i] = siHigh.doubles[i] - siLow.doubles[i];
            }
        }
        SNPset.put("DP.HIGH", dpHigh);
        SNPset.put("DP.LOW", dpLow);
        SNPset.put("SNPindex.HIGH", siHigh);
        SNPset.put("SNPindex.LOW", siLow);
        SNPset.put("REF_FRQ", refFrq);
        SNPset.put("deltaSNP", deltaSnp);

        return selectPipelineOrder(SNPset);
    }

    private static Map<String, TableReader.ColType> defaultTableTypes() {
        Map<String, TableReader.ColType> m = new LinkedHashMap<>();
        m.put("CHROM", TableReader.ColType.STRING);
        m.put("POS", TableReader.ColType.INT);
        m.put("REF", TableReader.ColType.STRING);
        m.put("ALT", TableReader.ColType.STRING);
        return m;
    }

    // ------------------------------------------------------------------
    // filterSNPs
    // ------------------------------------------------------------------

    public static final class FilterParams {
        public Double refAlleleFreq;
        public Double filterAroundMedianDepth;
        public Double minTotalDepth;
        public Double maxTotalDepth;
        public Double minSampleDepth;
        public Double depthDifference;
        public Double minGQ;
        public boolean verbose = true;
    }

    public static DataFrame filterSnps(DataFrame df, FilterParams p) {
        for (Double threshold : new Double[] {p.refAlleleFreq, p.filterAroundMedianDepth, p.minTotalDepth,
                p.maxTotalDepth, p.minSampleDepth, p.depthDifference, p.minGQ}) {
            if (threshold != null && !Double.isFinite(threshold)) {
                throw new IllegalArgumentException("Filter thresholds must be finite or null");
            }
        }
        int orgCount = df.nrow();
        int count = orgCount;
        // running row selection over the ORIGINAL rows; each filter narrows it
        // and only the final selection is materialized (row order unchanged)
        int[] idx = null; // null = identity

        if (p.refAlleleFreq != null) {
            if (p.verbose) {
                RMessage.emitParts("Filtering by reference allele frequency: ",
                        RFormat.encodeDouble(p.refAlleleFreq),
                        " < REF_FRQ < ",
                        RFormat.encodeDouble(1 - p.refAlleleFreq));
            }
            DataFrame.Column refFrq = df.col("REF_FRQ");
            int[] cur = idx == null ? rowIdx(orgCount) : idx;
            int[] next = new int[cur.length];
            int m = 0;
            for (int j = 0; j < cur.length; j++) {
                int i = cur[j];
                if (refFrq.na[i]) {
                    continue;
                }
                double v = refFrq.doubles[i];
                if (v < 1 - p.refAlleleFreq && v > p.refAlleleFreq) {
                    next[m++] = i;
                }
            }
            idx = java.util.Arrays.copyOf(next, m);
            if (p.verbose) {
                RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
            }
            count = m;
        }

        if (p.filterAroundMedianDepth != null) {
            DataFrame.Column dpHigh = df.col("DP.HIGH");
            DataFrame.Column dpLow = df.col("DP.LOW");
            int[] cur = idx == null ? rowIdx(orgCount) : idx;
            double[] totalDp = new double[cur.length];
            boolean[] na = new boolean[cur.length];
            for (int j = 0; j < cur.length; j++) {
                int i = cur[j];
                na[j] = dpHigh.na[i] || dpLow.na[i];
                if (!na[j]) {
                    totalDp[j] = addR(dpHigh, dpLow, i);
                }
            }
            double madDp = RStats.mad(totalDp, na, 1.0);
            double medianDp = RStats.median(totalDp, na, true);
            double maxDp = medianDp + p.filterAroundMedianDepth * madDp;
            double minDp = medianDp - p.filterAroundMedianDepth * madDp;

            int[] next = new int[cur.length];
            int m = 0;
            for (int j = 0; j < cur.length; j++) {
                if (na[j]) {
                    continue;
                }
                if (totalDp[j] <= maxDp && totalDp[j] >= minDp) {
                    next[m++] = cur[j];
                }
            }
            idx = java.util.Arrays.copyOf(next, m);
            if (p.verbose) {
                RMessage.emitParts("Filtering by total read depth: ",
                        RFormat.encodeDouble(p.filterAroundMedianDepth),
                        " MADs arround the median: ",
                        RFormat.encodeDouble(minDp), " <= Total DP <= ", RFormat.encodeDouble(maxDp));
                RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
            }
            count = m;
        }

        if (p.minTotalDepth != null) {
            if (p.verbose) {
                RMessage.emitParts("Filtering by total sample read depth: Total DP >= ",
                        RFormat.encodeDouble(p.minTotalDepth));
            }
            DataFrame.Column dpHigh = df.col("DP.HIGH");
            DataFrame.Column dpLow = df.col("DP.LOW");
            int[] cur = idx == null ? rowIdx(orgCount) : idx;
            int[] next = new int[cur.length];
            int m = 0;
            for (int j = 0; j < cur.length; j++) {
                int i = cur[j];
                if (dpHigh.na[i] || dpLow.na[i]) {
                    continue;
                }
                // R: (DP.HIGH + DP.LOW) >= minTotalDepth with integer
                // overflow -> NA -> dplyr drops the row
                if (addR(dpHigh, dpLow, i) >= p.minTotalDepth) {
                    next[m++] = i;
                }
            }
            idx = java.util.Arrays.copyOf(next, m);
            if (p.verbose) {
                RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
            }
            count = m;
        }

        if (p.maxTotalDepth != null) {
            if (p.verbose) {
                RMessage.emitParts("Filtering by total sample read depth: Total DP <= ",
                        RFormat.encodeDouble(p.maxTotalDepth));
            }
            DataFrame.Column dpHigh = df.col("DP.HIGH");
            DataFrame.Column dpLow = df.col("DP.LOW");
            int[] cur = idx == null ? rowIdx(orgCount) : idx;
            int[] next = new int[cur.length];
            int m = 0;
            for (int j = 0; j < cur.length; j++) {
                int i = cur[j];
                if (dpHigh.na[i] || dpLow.na[i]) {
                    continue;
                }
                if (addR(dpHigh, dpLow, i) <= p.maxTotalDepth) {
                    next[m++] = i;
                }
            }
            idx = java.util.Arrays.copyOf(next, m);
            if (p.verbose) {
                RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
            }
            count = m;
        }

        if (p.minSampleDepth != null) {
            if (p.verbose) {
                RMessage.emitParts("Filtering by per sample read depth: DP >= ",
                        RFormat.encodeDouble(p.minSampleDepth));
            }
            DataFrame.Column dpHigh = df.col("DP.HIGH");
            DataFrame.Column dpLow = df.col("DP.LOW");
            int[] cur = idx == null ? rowIdx(orgCount) : idx;
            int[] next = new int[cur.length];
            int m = 0;
            for (int j = 0; j < cur.length; j++) {
                int i = cur[j];
                if (dpHigh.na[i] || dpLow.na[i]) {
                    continue;
                }
                if (num(dpHigh, i) >= p.minSampleDepth && num(dpLow, i) >= p.minSampleDepth) {
                    next[m++] = i;
                }
            }
            idx = java.util.Arrays.copyOf(next, m);
            if (p.verbose) {
                RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
            }
            count = m;
        }

        if (p.minGQ != null) {
            if (df.has("GQ.LOW") && df.has("GQ.HIGH")) {
                if (p.verbose) {
                    RMessage.emitParts("Filtering by Genotype Quality: GQ >= ",
                            RFormat.encodeDouble(p.minGQ));
                }
                DataFrame.Column gqLow = df.col("GQ.LOW");
                DataFrame.Column gqHigh = df.col("GQ.HIGH");
                int[] cur = idx == null ? rowIdx(orgCount) : idx;
                int[] next = new int[cur.length];
                int m = 0;
                for (int j = 0; j < cur.length; j++) {
                    int i = cur[j];
                    if (gqLow.na[i] || gqHigh.na[i]) {
                        continue;
                    }
                    if (num(gqLow, i) >= p.minGQ && num(gqHigh, i) >= p.minGQ) {
                        next[m++] = i;
                    }
                }
                idx = java.util.Arrays.copyOf(next, m);
                if (p.verbose) {
                    RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
                }
                count = m;
            } else {
                RMessage.emitParts("GQ columns not found. Skipping...");
            }
        }

        if (p.depthDifference != null) {
            if (p.verbose) {
                RMessage.emitParts("Filtering by difference between bulks <= ",
                        RFormat.encodeDouble(p.depthDifference));
            }
            DataFrame.Column dpHigh = df.col("DP.HIGH");
            DataFrame.Column dpLow = df.col("DP.LOW");
            int[] cur = idx == null ? rowIdx(orgCount) : idx;
            int[] next = new int[cur.length];
            int m = 0;
            for (int j = 0; j < cur.length; j++) {
                int i = cur[j];
                if (dpHigh.na[i] || dpLow.na[i]) {
                    continue;
                }
                if (Math.abs(num(dpHigh, i) - num(dpLow, i)) <= p.depthDifference) {
                    next[m++] = i;
                }
            }
            idx = java.util.Arrays.copyOf(next, m);
            if (p.verbose) {
                RMessage.emitParts("...Filtered ", Integer.toString(count - m), " SNPs");
            }
            count = m;
        }

        if (p.verbose) {
            RMessage.emitParts("Original SNP number: ", Integer.toString(orgCount),
                    ", Filtered: ", Integer.toString(orgCount - count),
                    ", Remaining: ", Integer.toString(count));
        }
        return idx == null ? df : df.subsetRows(idx);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    static void emitProblemsIfAny(TableReader.Parsed parsed) {
        // readr prints a parsing-problems warning block; the exact wording is a
        // documented divergence (see README) - count only, to stderr.
        if (parsed.problems > 0) {
            RMessage.emitParts("Warning: ", Integer.toString(parsed.problems),
                    " parsing issue(s). NA values introduced.");
        }
    }

    private static int[] rowIdx(int n) {
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
        }
        return idx;
    }

    private static void requireDistinctBulks(String high, String low) {
        if (high == null || low == null || high.isBlank() || low.isBlank() || high.equals(low)) {
            throw new QtlseqCli("GATK and table imports require two distinct, non-empty bulk sample names.");
        }
    }

    /** Match original sample names once, never aliases produced by another rename.
     * GATK has sample.field; table has field.sample. Only the sample can contain dots. */
    private static DataFrame renameBulkColumns(DataFrame df, String high, String low, boolean gatk) {
        DataFrame out = new DataFrame(df.nrow());
        List<String> renamedHigh = new ArrayList<>();
        List<String> renamedLow = new ArrayList<>();
        for (String name : df.names()) {
            int dot = gatk ? name.lastIndexOf('.') : name.indexOf('.');
            String target = name;
            if (dot > 0 && dot < name.length() - 1) {
                String field = gatk ? name.substring(dot + 1) : name.substring(0, dot);
                String sample = gatk ? name.substring(0, dot) : name.substring(dot + 1);
                if (sample.equals(high)) {
                    renamedHigh.add(name);
                    sample = "HIGH";
                } else if (sample.equals(low)) {
                    renamedLow.add(name);
                    sample = "LOW";
                } else if (field.equals("GQ") && (sample.equals("HIGH") || sample.equals("LOW"))) {
                    // An unselected GQ must not silently supply an optional filter column.
                    throw new QtlseqCli("Unselected column '" + name + "' conflicts with GQ." + sample + ".");
                }
                target = field + "." + sample;
            }
            if (out.has(target)) {
                throw new QtlseqCli("Multiple input columns map to '" + target + "'.");
            }
            out.put(target, df.col(name));
        }
        // Separate/mutate also create columns, and DataFrame.put would replace an existing one.
        List<String> derived = new ArrayList<>(List.of("SNPindex.HIGH", "SNPindex.LOW", "REF_FRQ", "deltaSNP"));
        derived.addAll(gatk ? List.of("AD_REF.HIGH", "AD_REF.LOW", "AD_ALT.HIGH", "AD_ALT.LOW")
                : List.of("DP.HIGH", "DP.LOW"));
        for (String target : derived) {
            if (out.has(target)) {
                throw new QtlseqCli("Input column conflicts with calculated column '" + target + "'.");
            }
        }
        if (!gatk) {
            RMessage.emitParts("Renaming the following columns: ", String.join(", ", renamedHigh));
            RMessage.emitParts("Renaming the following columns: ", String.join(", ", renamedLow));
        }
        return out;
    }

    /** tidyr::separate on an "r,a" character column, extra="drop",
     * convert=TRUE: a column whose every cell parses as an integer becomes
     * INTEGER (R's type_convert); any fractional cell promotes the WHOLE
     * column to DOUBLE with the integer cells widened - R never NAs a
     * parseable numeric here (the old int-only parse NA'd "1.5,2.5"
     * entirely). */
    private static DataFrame separateAd(DataFrame df, String colName, String intoName) {
        DataFrame.Column col = df.col(colName);
        int n = df.nrow();
        boolean anyDouble = false;
        for (int i = 0; i < n && !anyDouble; i++) {
            if (col.na[i]) {
                continue;
            }
            String v = col.strings[i];
            int comma = v.indexOf(',');
            String head = comma >= 0 ? v.substring(0, comma) : v;
            if (!head.isEmpty() && !head.equals("NA")
                    && parseIntR(head) == null
                    && parseDoubleR(head) != null) {
                anyDouble = true;
            }
        }
        DataFrame.Column out = new DataFrame.Column(
                anyDouble ? DataFrame.Type.DOUBLE : DataFrame.Type.INT, n);
        List<String> names = df.names();
        DataFrame replaced = new DataFrame(n);
        for (String nm : names) {
            if (nm.equals(colName)) {
                for (int i = 0; i < n; i++) {
                    if (col.na[i]) {
                        out.na[i] = true;
                        continue;
                    }
                    String v = col.strings[i];
                    int comma = v.indexOf(',');
                    String head = comma >= 0 ? v.substring(0, comma) : v;
                    if (head.isEmpty() || head.equals("NA")) {
                        out.na[i] = true;
                    } else if (anyDouble) {
                        Double parsed = parseDoubleR(head);
                        if (parsed == null) {
                            out.na[i] = true; // convert=TRUE failure -> NA
                        } else {
                            out.doubles[i] = parsed;
                        }
                    } else {
                        Integer parsed = parseIntR(head);
                        if (parsed == null) {
                            out.na[i] = true; // convert=TRUE failure -> NA (type_convert)
                        } else {
                            out.ints[i] = parsed;
                        }
                    }
                }
                replaced.put(intoName, out);
            } else {
                replaced.put(nm, df.col(nm));
            }
        }
        return replaced;
    }


    /** R widens each bulk independently. INT_MIN is reserved for integer NA. */
    private static DataFrame.Column depthArithmetic(DataFrame.Column a, DataFrame.Column b, boolean subtract) {
        boolean wide = a.type == DataFrame.Type.DOUBLE || b.type == DataFrame.Type.DOUBLE;
        DataFrame.Column result = new DataFrame.Column(wide ? DataFrame.Type.DOUBLE : DataFrame.Type.INT, a.na.length);
        for (int i = 0; i < result.na.length; i++) {
            if (a.na[i] || b.na[i]) {
                result.na[i] = true;
            } else if (wide) {
                result.doubles[i] = subtract ? num(a, i) - num(b, i) : num(a, i) + num(b, i);
            } else {
                long value = subtract ? (long) a.ints[i] - b.ints[i] : (long) a.ints[i] + b.ints[i];
                if (value <= Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                    result.na[i] = true;
                } else {
                    result.ints[i] = (int) value;
                }
            }
        }
        return result;
    }

    /** R integer a + b with overflow -> NaN (R warns "NAs produced by
     * integer overflow" and the sum becomes NA); DOUBLE operands widen. */
    static double addR(DataFrame.Column a, DataFrame.Column b, int i) {
        if (a.type == DataFrame.Type.INT && b.type == DataFrame.Type.INT) {
            long sum = (long) a.ints[i] + (long) b.ints[i];
            if (sum > Integer.MAX_VALUE || sum <= Integer.MIN_VALUE) {
                return Double.NaN;
            }
            return sum;
        }
        return num(a, i) + num(b, i);
    }

    /** Numeric read of a column cell for type-agnostic arithmetic
     * (INT columns widen exactly; NA must be masked by the caller). */
    static double num(DataFrame.Column c, int i) {
        return c.type == DataFrame.Type.DOUBLE ? c.doubles[i] : c.ints[i];
    }

    /** R's double parse for separate(convert=TRUE); NaN tokens are NA. */
    private static Double parseDoubleR(String s) {
        try {
            double d = Double.parseDouble(s);
            return Double.isNaN(d) ? null : d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseIntR(String v) {
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** R integer / integer division: exact double result (Inf/NaN on zero denominator). */
    static double intDivDouble(int num, int den) {
        return (double) num / (double) den;
    }

    /**
     * The dplyr::select(...) reordering shared by both import functions:
     *   -contains("HIGH"), -contains("LOW"), -one_of("deltaSNP","REF_FRQ"),
     *   matches("AD.*.LOW"), contains("LOW"), matches("AD.*.HIGH"),
     *   contains("HIGH"), everything()
     * Observed with tidyselect 1.2.1 (first selector negative; probed with
     * randomized column layouts against the R baseline):
     *   1. columns referenced by NO explicit selector (only everything)
     *      come FIRST, in data order;
     *   2. columns referenced by the positive selectors follow in
     *      first-reference order (selector order, data order within);
     *   3. columns referenced only by the negatives (contains HIGH/LOW or
     *      one_of deltaSNP/REF_FRQ but never positive-referenced) come
     *      last, in data order.
     */
    static DataFrame selectPipelineOrder(DataFrame df) {
        List<String> names = df.names();
        // referenced sets per positive selector, in selector order
        List<String> refLow = new ArrayList<>(), cntLow = new ArrayList<>(),
                refHigh = new ArrayList<>(), cntHigh = new ArrayList<>();
        for (String nm : names) {
            if (nm.matches("(?i).*AD.*.LOW.*")) {
                refLow.add(nm);
            }
            if (nm.toLowerCase().contains("low")) {
                cntLow.add(nm);
            }
            if (nm.matches("(?i).*AD.*.HIGH.*")) {
                refHigh.add(nm);
            }
            if (nm.toLowerCase().contains("high")) {
                cntHigh.add(nm);
            }
        }
        // referenced in selector order; within a selector, data order
        java.util.Set<String> referenced = new java.util.LinkedHashSet<>();
        List<String> refOrder = new ArrayList<>();
        for (List<String> g : Arrays.asList(refLow, cntLow, refHigh, cntHigh)) {
            for (String nm : g) {
                if (referenced.add(nm)) {
                    refOrder.add(nm);
                }
            }
        }
        // negative-only: matching contains HIGH/LOW or one_of but never referenced
        List<String> negOnly = new ArrayList<>();
        for (String nm : names) {
            boolean negMatch = nm.toLowerCase().contains("high")
                    || nm.toLowerCase().contains("low")
                    || nm.equals("deltaSNP") || nm.equals("REF_FRQ");
            if (negMatch && !referenced.contains(nm)) {
                negOnly.add(nm);
            }
        }
        List<String> order = new ArrayList<>();
        for (String nm : names) {
            if (!referenced.contains(nm) && !negOnly.contains(nm)) {
                order.add(nm); // unreferenced: everything()-only, data order
            }
        }
        order.addAll(refOrder);
        order.addAll(negOnly);
        return df.select(order);
    }

    public static class QtlseqCli extends RuntimeException {
        public QtlseqCli(String msg) {
            super(msg);
        }
    }

    private ImportFilter() {
    }
}
