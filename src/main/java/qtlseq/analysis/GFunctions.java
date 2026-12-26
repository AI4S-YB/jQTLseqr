package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of QTLseqr 0.7.5.2 by Ben Nathan Mansfeld
 * (https://github.com/bmansfeld/QTLseqr, GPL-3.0-only): translated from R to Java.
 * The R original's behaviour is the specification; the port was adapted to the byte-identical rewrite (verify/).
 *
 * Port of QTLseqr's getG, tricubeStat, getPvals, getFDRThreshold and
 * countSNPs_cpp.
 * The hsm mode estimator follows modeest 2.4.0 (Paul Poncet, GPL-3.0-only).
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import qtlseq.io.DataFrame;
import qtlseq.rmath.Locfit;
import qtlseq.rmath.RMath;
import qtlseq.rstats.RStats;
import qtlseq.util.RMessage;

/**
 * Ports of QTLseqr's getG, tricubeStat, getPvals, getFDRThreshold and
 * runGprimeAnalysis (R/G_functions.R), including modeest::mlv(hsm).
 */
public final class GFunctions {

    /** getG: G = 2 * rowSums(obs * log(obs/exp)), 4-term long-double sums. */
    public static double[] getG(double[] lowRef, double[] highRef, double[] lowAlt, double[] highAlt) {
        int n = lowRef.length;
        double[] G = new double[n];
        double[][] rows = new double[n][4];
        for (int i = 0; i < n; i++) {
            double LR = lowRef[i], HR = highRef[i], LA = lowAlt[i], HA = highAlt[i];
            double total = LR + HR + LA + HA;
            // exp vector, element order matches the R source
            double e1 = (LR + HR) * (LR + LA) / total;
            double e2 = (LR + HR) * (HR + HA) / total;
            double e3 = (LR + LA) * (LA + HA) / total;
            double e4 = (LA + HA) * (HR + HA) / total;
            // obs * log(obs/exp), rowSums in long-double (4-term X87 sums)
            rows[i][0] = LR * rlog(LR / e1);
            rows[i][1] = HR * rlog(HR / e2);
            rows[i][2] = LA * rlog(LA / e3);
            rows[i][3] = HA * rlog(HA / e4);
        }
        double[] sums = RStats.rowSums4(rows);
        for (int i = 0; i < n; i++) {
            G[i] = 2 * sums[i];
        }
        return G;
    }

    static double rlogGlibc(double v) {
        return qtlseq.rmath.GlibcLogExp.log(v);
    }

    private static double rlog(double v) {
        return qtlseq.rmath.GlibcLogExp.log(v);
    }

    /** tricubeStat under dplyr's grouped mutate: one locfit PER CHROMOSOME
     * (sorted rows, nbhd fast path), reassembled in row order. Chromosome
     * fits are independent and write disjoint output slots, so they run on
     * a fixed thread pool without affecting the (deterministic) results. */
    public static double[] tricubeStatPerChrom(DataFrame df, double[] stat, double windowSize) {
        double[] out = new double[df.nrow()];
        DataFrame.Column posCol = analysisPositions(df);
        runPerChrom(df.col("CHROM"), idx -> {
            double[] gpos = new double[idx.length];
            double[] gstat = new double[idx.length];
            for (int j = 0; j < idx.length; j++) {
                gpos[j] = posCol.ints[idx[j]];
                gstat[j] = stat[idx[j]];
            }
            double[] smoothed = tricubeStat(gpos, gstat, windowSize);
            for (int j = 0; j < idx.length; j++) {
                out[idx[j]] = smoothed[j];
            }
        });
        return out;
    }

    /** Consumer of one chromosome-group's row indices. */
    interface ChromTask {
        void run(int[] idx);
    }

    /** Run a task per chromosome group on a fixed pool; each task writes
     * only its own slots, so results stay deterministic. */
    static void runPerChrom(DataFrame.Column chrom, ChromTask task) {
        java.util.Map<String, int[]> groups = DataFrame.groupIndicesByString(chrom);
        if (groups.size() <= 1) {
            for (int[] idx : groups.values()) {
                task.run(idx);
            }
            return;
        }
        int threads = Math.min(groups.size(), Runtime.getRuntime().availableProcessors());
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(threads, r -> {
                    Thread t = new Thread(r, "qtlseq-chrom");
                    t.setDaemon(true);
                    return t;
                });
        try {
            java.util.List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int[] idx : groups.values()) {
                futures.add(pool.submit(() -> {
                    task.run(idx);
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> f : futures) {
                f.get();
            }
        } catch (java.lang.InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new RuntimeException(e.getCause());
        } finally {
            pool.shutdown();
        }
    }

    /**
     * tricubeStat(POS, Stat, windowSize): locfit deg=0 + predict at POS.
     * R's locfit receives the data through a model frame with the default
     * na.action = na.exclude, so rows with NaN Stat are dropped before the
     * fit but still get predictions (the predictions are NaN there because
     * Stat is NaN in the output data.frame).
     */
    public static double[] tricubeStat(double[] pos, double[] stat, double windowSize) {
        AnalysisChecks.window(windowSize);
        if (pos.length != stat.length) {
            throw new IllegalArgumentException("POS and statistic lengths differ");
        }
        for (double x : pos) {
            if (!Double.isFinite(x)) throw new IllegalArgumentException("Nonfinite POS in smoothing input");
        }
        int keep = 0;
        for (double v : stat) {
            if (!Double.isNaN(v)) {
                keep++;
            }
        }
        double[] fitPos = new double[keep];
        double[] fitY = new double[keep];
        int j = 0;
        for (int i = 0; i < stat.length; i++) {
            if (!Double.isNaN(stat[i])) {
                fitPos[j] = pos[i];
                fitY[j] = stat[i];
                j++;
            }
        }
        Locfit.Fit fit = Locfit.fit(fitPos, fitY, windowSize);
        double[] out = new double[pos.length];
        for (int i = 0; i < pos.length; i++) {
            out[i] = Locfit.predict(fit, pos[i]);
        }
        return out;
    }

    /** getPvals (outlierFilter = deltaSNP or Hampel). */
    public static double[] getPvals(double[] gprime, double[] deltaSnp, String outlierFilter,
                                    double filterThreshold) {
        validateOutlierFilter(outlierFilter, filterThreshold);
        double[] trimGprime;
        if ("deltaSNP".equals(outlierFilter)) {
            RMessage.emitParts("Using deltaSNP-index to filter outlier regions with a threshold of ",
                    RFormatStatic(filterThreshold));
            List<Double> keep = new ArrayList<>();
            for (int i = 0; i < gprime.length; i++) {
                // x[abs(deltaSNP) < abs(threshold)]; NA indexes propagate as NA
                boolean na = Double.isNaN(deltaSnp[i]);
                if (na) {
                    keep.add(Double.NaN); // R: Gprime[NA] = NA
                } else if (Math.abs(deltaSnp[i]) < Math.abs(filterThreshold)) {
                    keep.add(gprime[i]);
                }
            }
            trimGprime = new double[keep.size()];
            for (int i = 0; i < keep.size(); i++) {
                trimGprime[i] = keep.get(i);
            }
            if (Boolean.getBoolean("qtlseq.debug")) {
                System.err.println("DEBUG trim count=" + trimGprime.length);
                StringBuilder sb = new StringBuilder("DEBUG kept idx:");
                int shown = 0;
                for (int i = 0; i < gprime.length && shown < 40; i++) {
                    boolean na = Double.isNaN(deltaSnp[i]);
                    boolean kept = (!na) && Math.abs(deltaSnp[i]) < Math.abs(filterThreshold);
                    if (kept) {
                        sb.append(' ').append(i);
                        shown++;
                    }
                }
                System.err.println(sb);
            }
        } else {
            RMessage.emitParts("Using Hampel's rule to filter outlier regions");
            double[] lnGprime = new double[gprime.length];
            for (int i = 0; i < gprime.length; i++) {
                lnGprime[i] = StrictMath.log(gprime[i]);
            }
            double medianLogGprime = RStats.median(lnGprime, false);
            // MAD <- median(medianLogGprime - lnGprime[lnGprime <= medianLogGprime])
            List<Double> lhs = new ArrayList<>();
            for (double v : lnGprime) {
                if (!(v > medianLogGprime)) { // <= median (NA/NaN excluded by comparison)
                    lhs.add(medianLogGprime - v);
                }
            }
            double[] lhsArr = new double[lhs.size()];
            for (int i = 0; i < lhs.size(); i++) {
                lhsArr[i] = lhs.get(i);
            }
            double mad = RStats.median(lhsArr, false);
            List<Double> keep = new ArrayList<>();
            for (int i = 0; i < gprime.length; i++) {
                if (lnGprime[i] - medianLogGprime <= 5.2 * mad) {
                    keep.add(gprime[i]);
                }
            }
            trimGprime = new double[keep.size()];
            for (int i = 0; i < keep.size(); i++) {
                trimGprime[i] = keep.get(i);
            }
        }

        double medianTrimGprime = RStats.median(trimGprime, false);

        RMessage.emitParts("Estimating the mode of a trimmed G prime set using the 'modeest' package...");
        double modeTrimGprime = hsm(trimGprime, 0.5);

        double muE = rlogGlibc(medianTrimGprime);
        double varE = Math.abs(muE - rlogGlibc(modeTrimGprime));
        RMessage.emitParts("Calculating p-values...");
        double[] pval = new double[gprime.length];
        for (int i = 0; i < gprime.length; i++) {
            pval[i] = 1 - RMath.plnorm(gprime[i], muE, Math.sqrt(varE));
        }
        return pval;
    }

    /**
     * modeest::mlv(x, bw=0.5, method="hsm")[1] -> hsm(x, bw=0.5):
     * mlv.default drops non-finite values (and stops on NA with na.rm=FALSE),
     * then Robertson-Cryer half-sample mode.
     */
    public static double hsm(double[] x, double bw) {
        // mlv.default: NA -> stop; non-finite dropped
        List<Double> fin = new ArrayList<>();
        for (double v : x) {
            if (Double.isNaN(v)) {
                throw new IllegalArgumentException("argument 'x' contains missing values");
            }
            if (!Double.isInfinite(v)) {
                fin.add(v);
            }
        }
        double[] y = new double[fin.size()];
        for (int i = 0; i < y.length; i++) {
            y[i] = fin.get(i);
        }
        Arrays.sort(y);

        while (y.length >= 4) {
            int ny = y.length;
            int k = (int) StrictMath.ceil(bw * ny) - 1;
            int nInf = y.length - k;
            double[] diffs = new double[nInf];
            for (int i = 0; i < nInf; i++) {
                diffs[i] = y[i + k] - y[i];
            }
            double minDiff = Double.POSITIVE_INFINITY;
            for (double d : diffs) {
                if (d < minDiff) {
                    minDiff = d;
                }
            }
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < nInf; i++) {
                if (diffs[i] == minDiff) {
                    idx.add(i);
                }
            }
            int i;
            if (idx.size() > 1) {
                // tie.action "mean": mean(i) - fractional index truncates on use
                double mean = 0;
                for (int v : idx) {
                    mean += v + 1; // R 1-based indices
                }
                mean /= idx.size();
                i = (int) Math.floor(mean); // R fractional index truncates
                i = Math.max(1, i); // y[0.5] -> y[1] in R? floor(0.5)=0 -> R index truncation gives 0?
            } else {
                i = idx.get(0) + 1; // R 1-based
            }
            // R tests diffs[i] at the tie-RESOLVED index i (the mean of tied
            // indices, truncated): when the tie set is e.g. {1,3}, i = 2 and
            // diffs[2] may be nonzero even though the tied diffs are all 0 -
            // the else branch then keeps y[i..i+k]
            if (diffs[i - 1] == 0) {
                double[] ny2 = {y[i - 1]};
                y = ny2;
            } else {
                double[] ny2 = new double[k + 1];
                for (int j = 0; j <= k; j++) {
                    ny2[j] = y[i - 1 + j];
                }
                y = ny2;
            }
        }
        if (y.length == 3) {
            double z = 2. * y[1] - y[0] - y[2];
            int sign = z > 0 ? 1 : (z < 0 ? -1 : (z == 0 ? 0 : Integer.MIN_VALUE));
            if (sign == -1) {
                return RStats.mean(y, 0, 2);
            }
            if (sign == 1) {
                return RStats.mean(y, 1, 2);
            }
            if (sign == 0) {
                return y[1];
            }
            return Double.NaN; // z NaN (cannot happen: finite input)
        }
        return RStats.mean(y);
    }

    private static String RFormatStatic(double v) {
        return qtlseq.rformat.RFormat.encodeDouble(v);
    }

    /** getFDRThreshold(pvalues, alpha): BH-adjusted, max p with q < alpha. */
    public static double getFDRThreshold(double[] pvalues, double alpha) {
        AnalysisChecks.alpha(alpha);
        double[] sorted = Arrays.copyOf(pvalues, pvalues.length);
        Arrays.sort(sorted);
        double[] pAdj = RStats.pAdjustBH(sorted);
        double fdrThreshold = Double.NaN;
        boolean any = false;
        int maxIdx = -1;
        for (int i = 0; i < pAdj.length; i++) {
            if (pAdj[i] < alpha) {
                any = true;
                maxIdx = i;
            }
        }
        if (any) {
            fdrThreshold = sorted[maxIdx];
        }
        return fdrThreshold;
    }

    /**
     * runGprimeAnalysis: adds nSNPs, tricubeDeltaSNP, G, Gprime, pvalue,
     * negLog10Pval, qvalue columns.
     */
    public static DataFrame runGprimeAnalysis(DataFrame snpset, double windowSize,
                                              String outlierFilter, double filterThreshold) {
        return runGprimeAnalysisWithPolicy(snpset, windowSize, outlierFilter, filterThreshold, CountPolicy.LEGACY_TAIL_EXTRA);
    }

    public static void validateOutlierFilter(String method, double threshold) {
        AnalysisChecks.outlier(method);
        if (!Double.isFinite(threshold) || ("deltaSNP".equals(method) && Math.abs(threshold) >= 0.5)) {
            throw new IllegalArgumentException("--filter-threshold must be finite and have magnitude below 0.5 for deltaSNP");
        }
    }

    public static DataFrame runGprimeAnalysisWithPolicy(DataFrame snpset, double windowSize,
            String outlierFilter, double filterThreshold, CountPolicy policy) {
        validateOutlierFilter(outlierFilter, filterThreshold);
        RMessage.emitParts("Counting SNPs in each window...");
        DataFrame withN = countSnpsByChromWithPolicy(snpset, windowSize, policy);

        RMessage.emitParts("Calculating tricube smoothed delta SNP index...");
        double[] deltaSnp = toDoubleNan(withN.col("deltaSNP"));
        double[] tricubeDelta = tricubeStatPerChrom(withN, deltaSnp, windowSize);

        RMessage.emitParts("Calculating G and G' statistics...");
        double[] G = getG(
                toDoubleNan(withN.col("AD_REF.LOW")),
                toDoubleNan(withN.col("AD_REF.HIGH")),
                toDoubleNan(withN.col("AD_ALT.LOW")),
                toDoubleNan(withN.col("AD_ALT.HIGH")));
        double[] gprime = tricubeStatPerChrom(withN, G, windowSize);

        double[] pvalue = getPvals(gprime, deltaSnp, outlierFilter, filterThreshold);
        double[] negLog10 = new double[pvalue.length];
        for (int i = 0; i < pvalue.length; i++) {
            negLog10[i] = -qtlseq.rmath.GlibcLogExp.log10(pvalue[i]);
        }
        double[] qvalue = RStats.pAdjustBH(pvalue);

        withN.putDouble("tricubeDeltaSNP", tricubeDelta);
        // G: rows whose input depths are NA propagate NA (R: NA, not NaN)
        DataFrame.Column gCol = new DataFrame.Column(DataFrame.Type.DOUBLE, withN.nrow());
        DataFrame.Column adrl = withN.col("AD_REF.LOW");
        DataFrame.Column adrh = withN.col("AD_REF.HIGH");
        DataFrame.Column adal = withN.col("AD_ALT.LOW");
        DataFrame.Column adah = withN.col("AD_ALT.HIGH");
        for (int i = 0; i < withN.nrow(); i++) {
            gCol.doubles[i] = G[i];
            gCol.na[i] = adrl.na[i] || adrh.na[i] || adal.na[i] || adah.na[i];
        }
        withN.put("G", gCol);
        withN.putDouble("Gprime", gprime);
        withN.putDouble("pvalue", pvalue);
        withN.putDouble("negLog10Pval", negLog10);
        withN.putDouble("qvalue", qvalue);
        if (qvalue.length > 0 && Arrays.stream(qvalue).noneMatch(Double::isFinite)) {
            RMessage.emit("Warning: no finite q-values; the null distribution is not estimable. Check the input and outlier filter.");
        }
        return withN;
    }

    public enum CountPolicy { LEGACY_TAIL_EXTRA, BOUNDED }

    // VCF keeps the original POS text for the import CSV. Convert only at the
    // analysis boundary; never mutate the caller's frame or read a masked zero.
    static DataFrame.Column analysisPositions(DataFrame df) {
        DataFrame.Column src = df.col("POS");
        DataFrame.Column pos = src.type == DataFrame.Type.INT ? src : new DataFrame.Column(DataFrame.Type.INT, df.nrow());
        for (int i = 0; i < df.nrow(); i++) {
            if (src.na[i]) throw new IllegalArgumentException("Missing POS at row " + (i + 1));
            if (src.type == DataFrame.Type.STRING) {
                try {
                    pos.ints[i] = Integer.parseInt(src.strings[i]);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid integer POS at row " + (i + 1));
                }
            } else if (src.type == DataFrame.Type.DOUBLE) {
                double x = src.doubles[i];
                if (x != (int) x) throw new IllegalArgumentException("Invalid integer POS at row " + (i + 1));
                pos.ints[i] = (int) x;
            }
            // R reserves INT_MIN as the integer NA sentinel; other signed coordinates are retained.
            if (pos.ints[i] == Integer.MIN_VALUE) throw new IllegalArgumentException("Missing POS at row " + (i + 1));
        }
        return pos;
    }

    /** group_by(CHROM) + mutate(nSNPs = countSNPs_cpp(POS, windowSize)). */
    public static DataFrame countSnpsByChrom(DataFrame df, double windowSize) {
        return countSnpsByChromWithPolicy(df, windowSize, CountPolicy.LEGACY_TAIL_EXTRA);
    }

    public static DataFrame countSnpsByChromWithPolicy(DataFrame df, double windowSize, CountPolicy policy) {
        AnalysisChecks.window(windowSize);
        if (policy == null) throw new IllegalArgumentException("Missing count policy");
        DataFrame.Column pos = analysisPositions(df);
        DataFrame.Column out = new DataFrame.Column(DataFrame.Type.DOUBLE, df.nrow());
        runPerChrom(df.col("CHROM"), idx -> {
            double[] groupPos = new double[idx.length];
            for (int j = 0; j < idx.length; j++) {
                groupPos[j] = pos.ints[idx[j]];
            }
            double[] counts = countSNPsWithPolicy(groupPos, windowSize, policy);
            for (int j = 0; j < idx.length; j++) {
                out.doubles[idx[j]] = counts[j];
            }
        });
        DataFrame result = df.select(df.names());
        result.put("POS", pos);
        result.put("nSNPs", out);
        return result;
    }

    /** Historical deterministic approximation of the upstream out-of-bounds read. */
    public static double[] countSNPs(double[] pos, double windowSize) {
        return countSNPsWithPolicy(pos, windowSize, CountPolicy.LEGACY_TAIL_EXTRA);
    }

    /** Count (x - width/2, x + width/2]. Preserve row order even for unordered input. */
    public static double[] countSNPsWithPolicy(double[] pos, double windowSize, CountPolicy policy) {
        AnalysisChecks.window(windowSize);
        if (policy == null) throw new IllegalArgumentException("Missing count policy");
        boolean ordered = true;
        for (int i = 0; i < pos.length; i++) {
            if (!Double.isFinite(pos[i])) throw new IllegalArgumentException("Nonfinite POS at row " + (i + 1));
            if (i > 0 && pos[i] < pos[i - 1]) ordered = false;
        }
        double[] orderedPos = pos;
        if (!ordered) {
            orderedPos = pos.clone();
            Arrays.sort(orderedPos);
        }
        int left = 0, right = 0;
        double[] counts = new double[pos.length];
        for (int i = 0; i < pos.length; i++) {
            double x = orderedPos[i];
            while (right < pos.length && orderedPos[right] <= x + windowSize / 2) right++;
            while (left < pos.length && orderedPos[left] <= x - windowSize / 2) left++;
            counts[i] = right - left;
            if (policy == CountPolicy.LEGACY_TAIL_EXTRA && right == pos.length) counts[i]++;
        }
        if (ordered) return counts;
        // Duplicate positions always have the same count. Never sort the fit or region inputs.
        double[] original = new double[pos.length];
        for (int i = 0; i < pos.length; i++) original[i] = counts[Arrays.binarySearch(orderedPos, pos[i])];
        return original;
    }

    static double[] toDoubleNan(DataFrame.Column c) {
        double[] out = new double[c.length()];
        for (int i = 0; i < out.length; i++) {
            if (c.na[i]) {
                out[i] = Double.NaN;
            } else if (c.type == DataFrame.Type.INT) {
                out[i] = c.ints[i];
            } else {
                out[i] = c.doubles[i];
            }
        }
        return out;
    }

    private GFunctions() {
    }
}
