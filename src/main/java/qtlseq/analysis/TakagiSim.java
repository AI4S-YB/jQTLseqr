package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of QTLseqr 0.7.5.2 by Ben Nathan Mansfeld
 * (https://github.com/bmansfeld/QTLseqr, GPL-3.0-only): translated from R to Java.
 * The R original's behaviour is the specification; the port was adapted to the byte-identical rewrite (verify/).
 *
 * Port of QTLseqr's takagi_sim.R (simulateAlleleFreq, simulateSNPindex, ...)
 * and the runQTLseqAnalysis / simulateConfInt paths built on it.
 */

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import qtlseq.io.DataFrame;
import qtlseq.rmath.RRng;
import qtlseq.rformat.RFormat;
import qtlseq.rstats.RStats;
import qtlseq.util.RMessage;

/**
 * Ports of QTLseqr's takagi_sim.R: simulateAlleleFreq, simulateSNPindex,
 * simulateConfInt, runQTLseqAnalysis. The RNG is a bit-exact port of R's
 * Mersenne-Twister + sample/rbinom, so results match R given the same seed.
 */
public final class TakagiSim {

    /** Deterministic API budgets, not a promise to consume the entire VM heap. */
    public static final long MAX_SIMULATION_BYTES = 256L * 1024 * 1024;
    public static final long MAX_SIMULATION_WORK = 100_000_000L;
    public static final int MAX_DEPTH_VALUES = 100_000;
    private static final long MAX_ARRAY_LENGTH = Integer.MAX_VALUE - 8L;

    private final RRng rng;

    /** Resource preflight shared by the API and optional CLI pre-read checks.
     * Uses checked long arithmetic before any simulation allocation or RNG use. */
    public static void validateSimulationResources(int[] bulkSize, int depthCount,
            int replications, int intervalCount) {
        if (bulkSize == null || bulkSize.length == 0 || bulkSize.length > 2) {
            throw new IllegalArgumentException("bulkSize (--bulk-size) must contain one or two positive integers");
        }
        for (int size : bulkSize) {
            if (size <= 0) {
                throw new IllegalArgumentException("bulkSize (--bulk-size) values must be positive integers");
            }
        }
        if (replications <= 0) {
            throw new IllegalArgumentException("replications (--replications) must be positive");
        }
        if (depthCount <= 0 || depthCount > MAX_DEPTH_VALUES) {
            throw new IllegalArgumentException("depth count (--depth) must be between 1 and " + MAX_DEPTH_VALUES);
        }
        if (intervalCount <= 0) {
            throw new IllegalArgumentException("intervals (--intervals) must contain at least one value");
        }
        try {
            long pool = Math.multiplyExact((long) replications, 10L);
            long ciCells = Math.multiplyExact((long) depthCount, intervalCount);
            if (pool > MAX_ARRAY_LENGTH || ciCells > MAX_ARRAY_LENGTH) {
                throw new IllegalArgumentException("replications/depth/intervals exceed the supported array length");
            }
            long bulkSum = (long) bulkSize[0] + bulkSize[bulkSize.length == 1 ? 0 : 1];
            long work = Math.addExact(Math.multiplyExact(pool, bulkSum),
                    Math.multiplyExact(Math.multiplyExact((long) replications, depthCount), 2L));
            long bytes = Math.addExact(Math.multiplyExact((long) replications, 256L),
                    Math.addExact(Math.multiplyExact(ciCells, 8L),
                            Math.multiplyExact(Math.max(bulkSize[0], bulkSize[bulkSize.length == 1 ? 0 : 1]), 4L)));
            if (bytes > MAX_SIMULATION_BYTES) {
                throw new IllegalArgumentException("replications/depth/intervals/bulkSize exceed simulation allocation budget of "
                        + MAX_SIMULATION_BYTES + " bytes");
            }
            if (work > MAX_SIMULATION_WORK) {
                throw new IllegalArgumentException("replications/depth/bulkSize exceed simulation work budget of "
                        + MAX_SIMULATION_WORK + " draws");
            }
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("replications/depth/intervals/bulkSize overflow simulation resource accounting", e);
        }
    }

    /** Checked length of an inclusive automatic/CLI depth range. */
    public static int checkedDepthCount(double minimum, double maximum) {
        if (Double.isNaN(minimum) || Double.isNaN(maximum)) {
            throw new IllegalArgumentException("NA/NaN argument");
        }
        if (!Double.isFinite(minimum) || !Double.isFinite(maximum)
                || minimum <= Integer.MIN_VALUE || maximum > Integer.MAX_VALUE || maximum < minimum) {
            throw new IllegalArgumentException("depth range must be finite, ordered and within the supported integer range");
        }
        double count = Math.floor(maximum - minimum + 1e-7) + 1;
        if (count > MAX_DEPTH_VALUES) {
            throw new IllegalArgumentException("depth range exceeds " + MAX_DEPTH_VALUES + " values");
        }
        return (int) count;
    }

    public TakagiSim(Integer seed) {
        rng = new RRng();
        if (seed != null) {
            rng.setSeed(seed);
        } else {
            // original R code has no seed -> nondeterministic; derive one
            rng.setSeed((int) (System.nanoTime() & 0x7fffffff));
        }
    }

    /** simulateAlleleFreq(n, pop): mean of sampled genotype frequencies. */
    double simulateAlleleFreq(int n, String pop) {
        if ("F2".equals(pop)) {
            int[] idx = rng.probSampleReplace(new double[]{1, 2, 1}, n);
            // mean(sample(c(0, 0.5, 1), n, prob=c(1,2,1), replace=TRUE)) in LDOUBLE
            qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
            for (int i = 0; i < n; i++) {
                s = s.add((idx[i] - 1) * 0.5);
            }
            return s.divide((double) n).toDouble();
        }
        int[] idx = rng.probSampleReplace(new double[]{1, 1}, n);
        qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
        for (int i = 0; i < n; i++) {
            s = s.add((double) (idx[i] - 1));
        }
        return s.divide((double) n).toDouble();
    }

    /**
     * simulateSNPindex(depth, altFreq1, altFreq2, replicates, filter) with
     * R's exact RNG consumption order. R's simulateConfInt passes
     * altFreq1 = sample(tmp_freq, ...) and altFreq2 = sample(tmp_freq2, ...)
     * as LAZY arguments; the rbinom() R wrapper forces its prob promise at
     * the start of each call, so the real stream order is:
     * sample1 -> H counts -> sample2 -> L counts.
     */
    double[] simulateSnpindex(int depth, double[] pool1, double[] pool2,
                              int replicates, Double filter) {
        double[] altFreq1 = resample(pool1, replicates);
        double[] siH = new double[replicates];
        double[] cntH = new double[replicates];
        for (int i = 0; i < replicates; i++) {
            cntH[i] = rng.rbinom(depth, altFreq1[i]);
            siH[i] = cntH[i] / depth;
        }
        double[] altFreq2 = resample(pool2, replicates);
        double[] siL = new double[replicates];
        double[] cntL = new double[replicates];
        for (int i = 0; i < replicates; i++) {
            cntL[i] = rng.rbinom(depth, altFreq2[i]);
            siL[i] = cntL[i] / depth;
        }
        String tag = String.format("d%02d", depth);
        DebugDump.hex(tag + "_af1.txt", altFreq1);
        DebugDump.hex(tag + "_af2.txt", altFreq2);
        DebugDump.ints(tag + "_H.txt", cntH);
        DebugDump.ints(tag + "_L.txt", cntL);
        double[] out = new double[replicates];
        int m = 0;
        int[] keep = new int[replicates];
        for (int i = 0; i < replicates; i++) {
            double delta = siH[i] - siL[i];
            if (filter == null || siH[i] >= filter || siL[i] >= filter) {
                out[m++] = delta;
                keep[m - 1] = i + 1;
            }
        }
        DebugDump.ints(tag + "_keep.txt", DebugDump.toDoubles(keep, m));
        DebugDump.hex(tag + "_delta.txt", Arrays.copyOf(out, m));
        return Arrays.copyOf(out, m);
    }

    /** Optional debug dumps of the simulation internals (QTLSEQ_DUMP_DIR). */
    static final class DebugDump {
        static final String DIR = System.getenv("QTLSEQ_DUMP_DIR");

        static void hex(String name, double[] v) {
            if (DIR == null) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (double x : v) {
                sb.append(Double.toHexString(x)).append('\n');
            }
            write(name, sb);
        }

        static void ints(String name, double[] v) {
            if (DIR == null) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (double x : v) {
                sb.append((long) x).append('\n');
            }
            write(name, sb);
        }

        static double[] toDoubles(int[] v, int len) {
            double[] out = new double[len];
            for (int i = 0; i < len; i++) {
                out[i] = v[i];
            }
            return out;
        }

        private static void write(String name, StringBuilder sb) {
            try {
                java.nio.file.Files.write(java.nio.file.Paths.get(DIR, name),
                        sb.toString().getBytes("UTF-8"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * simulateConfInt(popStruc, bulkSize, depth, replications, filter,
     * intervals): returns column names + a depth x intervals matrix.
     */
    public SimResult simulateConfInt(String popStruc, int[] bulkSize, int[] depth,
                                     int replications, Double filter, double[] intervals) {
        AnalysisChecks.population(popStruc);
        AnalysisChecks.filter(filter);
        if (depth == null || intervals == null) {
            throw new IllegalArgumentException("depth (--depth) and intervals (--intervals) must not be null");
        }
        validateSimulationResources(bulkSize, depth.length, replications, intervals.length);
        for (double interval : intervals) {
            if (!Double.isFinite(interval) || interval < 0 || interval > 1) {
                throw new IllegalArgumentException("intervals (--intervals) quantiles must be finite values between 0 and 1");
            }
        }
        for (int value : depth) {
            if (value <= 0) {
                throw new IllegalArgumentException("depth (--depth) values must be positive integers");
            }
        }
        if (depth.length == 1 && intervals.length > 1) {
            // The original sapply/as.data.frame shape is a one-column vector;
            // assigning multiple interval names fails. Do not silently extend it.
            throw new IllegalArgumentException("'names' attribute [" + intervals.length
                    + "] must be the same length as the vector [1]");
        }
        // Reserve the actual R-formatted names before consuming the RNG. Even
        // different quantiles can map to one column after arithmetic/rounding.
        String[] names = new String[intervals.length];
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < intervals.length; i++) {
            names[i] = AnalysisChecks.uniqueName(seen, 100 - intervals[i] * 200);
        }
        if ("F2".equals(popStruc)) {
            String[] bs = new String[bulkSize.length];
            for (int i = 0; i < bulkSize.length; i++) {
                bs[i] = RFormat.encodeDouble((double) bulkSize[i]);
            }
            RMessage.emitParts("Assuming bulks selected from F2 population, with ",
                    String.join(" and ", bs), " individuals per bulk.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < bulkSize.length; i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(RFormat.encodeDouble((double) bulkSize[i]));
            }
            RMessage.emitParts("Assuming bulks selected from RIL population, with ",
                    sb.toString(), " individuals per bulk.");
        }
        if (bulkSize.length == 1) {
            RMessage.emitParts("The 'bulkSize' argument is of length 1, setting number of individuals in both bulks to: ",
                    RFormat.encodeDouble((double) bulkSize[0]));
            bulkSize = new int[]{bulkSize[0], bulkSize[0]};
        }

        int poolSize = Math.toIntExact(Math.multiplyExact((long) replications, 10L));
        double[] tmpFreq = new double[poolSize];
        for (int i = 0; i < poolSize; i++) {
            tmpFreq[i] = simulateAlleleFreq(bulkSize[0], popStruc);
        }
        double[] tmpFreq2 = new double[poolSize];
        for (int i = 0; i < poolSize; i++) {
            tmpFreq2[i] = simulateAlleleFreq(bulkSize[1], popStruc);
        }
        DebugDump.hex("tmp_freq.txt", tmpFreq);
        DebugDump.hex("tmp_freq2.txt", tmpFreq2);

        RMessage.emitParts("Simulating ", Integer.toString(replications),
                " SNPs with reads at each depth: ", Integer.toString(minDepth(depth)), "-",
                Integer.toString(maxDepth(depth)));
        if (filter != null) {
            // filter = NULL skips the message (and the filtering) in R;
            // unconditional formatting unboxed null and crashed
            RMessage.emitParts("Keeping SNPs with >= ", RFormat.encodeDouble(filter),
                    " SNP-index in at least one simulated bulk");
        }

        // CI matrix: rows = intervals, cols = depth (sapply over depth)
        double[][] ci = new double[intervals.length][depth.length];
        for (int di = 0; di < depth.length; di++) {
            int d = depth[di];
            double[] deltas = simulateSnpindex(d, tmpFreq, tmpFreq2, replications, filter);
            double[] q = RStats.quantileType7(deltas, intervals);
            for (int ii = 0; ii < intervals.length; ii++) {
                ci[ii][di] = q[ii];
            }
        }

        // Empty filtered samples yield NA for every quantile at that depth.
        if (Arrays.stream(ci[0]).noneMatch(Double::isFinite)) {
            RMessage.emit("Warning: no finite CI thresholds at any simulated depth; check --filter and --replications.",
                    System.err);
        }
        SimResult res = new SimResult();
        res.depth = depth;
        res.names = names;
        res.ci = ci;
        return res;
    }

    /** sample(tmp_freq, size=replications, replace=TRUE) - uniform. */
    private double[] resample(double[] pool, int size) {
        int[] idx = rng.sampleReplace(pool.length, size);
        double[] out = new double[size];
        for (int i = 0; i < size; i++) {
            out[i] = pool[idx[i] - 1];
        }
        return out;
    }

    private static int minDepth(int[] depth) {
        int mn = Integer.MAX_VALUE;
        for (int d : depth) {
            mn = Math.min(mn, d);
        }
        return mn;
    }

    private static int maxDepth(int[] depth) {
        int mx = Integer.MIN_VALUE;
        for (int d : depth) {
            mx = Math.max(mx, d);
        }
        return mx;
    }

    public static final class SimResult {
        public int[] depth;
        public String[] names;
        public double[][] ci; // [interval][depth]
    }

    /**
     * runQTLseqAnalysis: nSNPs, tricubeDeltaSNP, minDP, tricubeDP and the CI
     * columns joined by tricubeDP.
     */
    public DataFrame runQtlseqAnalysis(DataFrame snpset, double windowSize, String popStruc,
                                       int[] bulkSize, int[] depthArg, int replications,
                                       Double filter, double[] intervals) {
        return runQtlseqAnalysisWithPolicy(snpset, windowSize, popStruc, bulkSize, depthArg,
                replications, filter, intervals, GFunctions.CountPolicy.LEGACY_TAIL_EXTRA);
    }

    /** Same simulation and join, with an explicit SNP counting policy. */
    public DataFrame runQtlseqAnalysisWithPolicy(DataFrame snpset, double windowSize, String popStruc,
                                                 int[] bulkSize, int[] depthArg, int replications,
                                                 Double filter, double[] intervals, GFunctions.CountPolicy policy) {
        AnalysisChecks.population(popStruc);
        AnalysisChecks.filter(filter);
        AnalysisChecks.window(windowSize);
        validateSimulationResources(bulkSize, depthArg == null ? 1 : depthArg.length,
                replications, intervals == null ? 0 : intervals.length);
        AnalysisChecks.intervals(intervals);

        // CI columns belong to the previous run, including intervals not requested
        // this time. Project the input rather than dropping or replacing its columns.
        List<String> keep = snpset.names();
        if (keep.removeIf(name -> name.matches("CI_[0-9]+(?:[.][0-9]+)?"))) {
            snpset = snpset.select(keep);
        }
        RMessage.emitParts("Counting SNPs in each window...");
        DataFrame df = GFunctions.countSnpsByChromWithPolicy(snpset, windowSize, policy);

        RMessage.emitParts("Calculating tricube smoothed delta SNP index...");
        double[] pos = toDoubleNan(df.col("POS"));
        double[] deltaSnp = toDoubleNan(df.col("deltaSNP"));
        double[] tricubeDelta = GFunctions.tricubeStatPerChrom(df, deltaSnp, windowSize);
        df.putDouble("tricubeDeltaSNP", tricubeDelta);

        // Convert validated two-sided percentiles to lower-tail quantiles.
        String[] ivStr = new String[intervals.length];
        double[] quantiles = new double[intervals.length];
        for (int i = 0; i < intervals.length; i++) {
            ivStr[i] = RFormat.encodeDouble(intervals[i]);
            quantiles[i] = (100 - intervals[i]) / 200;
        }
        RMessage.emitParts("Returning the following two sided confidence intervals: ",
                String.join(", ", ivStr));

        // minDP = pmin(DP.LOW, DP.HIGH)
        int n = df.nrow();
        DataFrame.Column dpLow = df.col("DP.LOW");
        DataFrame.Column dpHigh = df.col("DP.HIGH");
        double[] minDp = new double[n];
        boolean[] minDpNa = new boolean[n];
        for (int i = 0; i < n; i++) {
            minDpNa[i] = dpLow.na[i] || dpHigh.na[i];
            if (!minDpNa[i]) {
                double low = dpLow.type == DataFrame.Type.INT ? dpLow.ints[i] : dpLow.doubles[i];
                double high = dpHigh.type == DataFrame.Type.INT ? dpHigh.ints[i] : dpHigh.doubles[i];
                minDp[i] = Math.min(low, high);
            }
        }
        DataFrame.Column minDpCol = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        minDpCol.doubles = minDp;
        minDpCol.na = minDpNa;
        df.put("minDP", minDpCol);

        // tricubeDP = floor(tricubeStat(POS, minDP, windowSize)) grouped by CHROM
        DataFrame.Column tricubeDp = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
        GFunctions.runPerChrom(df.col("CHROM"), idx -> {
            double[] gpos = new double[idx.length];
            double[] gmin = new double[idx.length];
            for (int j = 0; j < idx.length; j++) {
                gpos[j] = pos[idx[j]];
                gmin[j] = minDpNa[idx[j]] ? Double.NaN : minDp[idx[j]];
            }
            double[] smoothed = GFunctions.tricubeStat(gpos, gmin, windowSize); // per-chrom already
            for (int j = 0; j < idx.length; j++) {
                double v = StrictMath.floor(smoothed[j]);
                tricubeDp.doubles[idx[j]] = v;
                tricubeDp.na[idx[j]] = Double.isNaN(v);
            }
        });
        df.put("tricubeDP", tricubeDp);

        int[] depth = depthArg;
        if (depth == null) {
            double mn = Double.POSITIVE_INFINITY, mx = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < n; i++) {
                if (minDpNa[i] || Double.isNaN(minDp[i])) {
                    // R evaluates min(minDP):max(minDP), without na.rm.
                    throw new IllegalArgumentException("NA/NaN argument");
                }
                mn = Math.min(mn, minDp[i]);
                mx = Math.max(mx, minDp[i]);
            }
            int count = checkedDepthCount(mn, mx);
            if (mn != Math.rint(mn)) {
                // R's numeric ':' retains the fractional starting point;
                // rbinom(size = 10.5) is NA and quantile(na.rm=FALSE) errors.
                throw new IllegalArgumentException("missing values and NaN's not allowed if 'na.rm' is FALSE");
            }
            validateSimulationResources(bulkSize, count, replications, intervals.length);
            RMessage.emitParts("Variable 'depth' not defined, using min and max depth from data: ",
                    RFormat.encodeDouble(mn), "-", RFormat.encodeDouble(mx));
            depth = new int[count];
            for (int i = 0; i < depth.length; i++) {
                depth[i] = Math.toIntExact((long) mn + i);
            }
        }

        SimResult sim = simulateConfInt(popStruc, bulkSize, depth, replications, filter, quantiles);
        // The low-level API names quantiles by back-conversion; the analysis API
        // must preserve its requested percentiles even when 100 - 200*q rounds.
        for (int i = 0; i < ivStr.length; i++) sim.names[i] = "CI_" + ivStr[i];

        // left_join(df, CI, by = c("tricubeDP" = "depth")): a DUPLICATE depth
        // in the sim table matches each data row once per occurrence (R's
        // dplyr multi-match row expansion - 30 SNPs x depth=c(10,10) is 60
        // rows, each round carrying its own independently simulated CI).
        Map<Double, java.util.List<Integer>> depthRows = new LinkedHashMap<>();
        for (int i = 0; i < sim.depth.length; i++) {
            double d = sim.depth[i];
            depthRows.computeIfAbsent(d, k -> new java.util.ArrayList<>()).add(i);
        }
        long outputRows = 0;
        for (int i = 0; i < n; i++) {
            if (tricubeDp.na[i]) {
                outputRows++; // NA key: left_join keeps one row with NA CI columns
            } else {
                java.util.List<Integer> m = depthRows.get(tricubeDp.doubles[i]);
                outputRows = Math.addExact(outputRows, m == null ? 1L : (long) m.size());
            }
        }
        int outN = checkedJoinRows(outputRows, df.ncol() + sim.names.length);
        DataFrame joined;
        if (outN == n && allDepthsUnique(depthRows)) {
            joined = df; // fast path: 1:1, no expansion
        } else {
            joined = new DataFrame(outN);
            int[] srcRow = new int[outN];
            int[] simCol = new int[outN];
            boolean[] unmatched = new boolean[outN];
            int o = 0;
            for (int i = 0; i < n; i++) {
                if (tricubeDp.na[i]) {
                    srcRow[o] = i;
                    simCol[o] = -1;
                    unmatched[o] = true;
                    o++;
                } else {
                    java.util.List<Integer> m = depthRows.get(tricubeDp.doubles[i]);
                    if (m == null || m.isEmpty()) {
                        srcRow[o] = i;
                        simCol[o] = -1;
                        unmatched[o] = true;
                        o++;
                    } else {
                        for (int di : m) {
                            srcRow[o] = i;
                            simCol[o] = di;
                            o++;
                        }
                    }
                }
            }
            // copy every existing column of df, row-expanded
            for (String name : df.names()) {
                DataFrame.Column src = df.col(name);
                DataFrame.Column dst = new DataFrame.Column(src.type, outN);
                dst.levels = src.levels;
                for (int r = 0; r < outN; r++) {
                    int s = srcRow[r];
                    dst.na[r] = src.na[s];
                    if (!src.na[s]) {
                        switch (src.type) {
                            case STRING:
                                dst.strings[r] = src.strings[s];
                                break;
                            case INT:
                                dst.ints[r] = src.ints[s];
                                break;
                            default:
                                dst.doubles[r] = src.doubles[s];
                                break;
                        }
                    }
                }
                joined.put(name, dst);
            }
            for (int ii = 0; ii < sim.names.length; ii++) {
                DataFrame.Column col = new DataFrame.Column(DataFrame.Type.DOUBLE, outN);
                for (int r = 0; r < outN; r++) {
                    if (unmatched[r]) {
                        col.na[r] = true;
                    } else {
                        col.doubles[r] = sim.ci[ii][simCol[r]];
                    }
                }
                joined.put(sim.names[ii], col);
            }
            warnIfNoThresholds(joined, sim);
            return joined;
        }
        // 1:1 join: append CI columns in place
        for (int ii = 0; ii < sim.names.length; ii++) {
            DataFrame.Column col = new DataFrame.Column(DataFrame.Type.DOUBLE, n);
            for (int i = 0; i < n; i++) {
                if (tricubeDp.na[i]) {
                    col.na[i] = true;
                    continue;
                }
                Integer di = depthRows.get(tricubeDp.doubles[i]) == null || depthRows.get(tricubeDp.doubles[i]).isEmpty()
                        ? null
                        : depthRows.get(tricubeDp.doubles[i]).get(0);
                if (di == null) {
                    col.na[i] = true; // no match -> NA
                } else {
                    col.doubles[i] = sim.ci[ii][di];
                }
            }
            df.put(sim.names[ii], col);
        }
        warnIfNoThresholds(df, sim);
        return df;
    }

    private static void warnIfNoThresholds(DataFrame joined, SimResult sim) {
        // Every interval uses the same simulated sample and depth key, so the
        // finite/missing pattern is identical across all generated CI columns.
        DataFrame.Column ci = joined.col(sim.names[0]);
        for (int i = 0; i < joined.nrow(); i++) {
            if (!ci.na[i] && Double.isFinite(ci.doubles[i])) {
                return;
            }
        }
        // An entirely empty simulation has already emitted its own diagnostic.
        if (joined.nrow() > 0 && Arrays.stream(sim.ci[0]).anyMatch(Double::isFinite)) {
            RMessage.emit("Warning: no finite CI thresholds matched tricubeDP; check --depth and --filter.", System.err);
        }
    }

    /** Prevent duplicate-depth joins from wrapping row counts or allocating
     * an unbounded row-expanded frame before an error can be reported. */
    private static int checkedJoinRows(long rows, int columns) {
        try {
            long bytes = Math.multiplyExact(Math.multiplyExact(rows, Math.max(1, columns)), 16L);
            if (rows > MAX_ARRAY_LENGTH || bytes > MAX_SIMULATION_BYTES) {
                throw new IllegalArgumentException("depth join exceeds simulation allocation budget of "
                        + MAX_SIMULATION_BYTES + " bytes");
            }
            return Math.toIntExact(rows);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("depth join row allocation overflows resource accounting", e);
        }
    }

    private static boolean allDepthsUnique(Map<Double, java.util.List<Integer>> depthRows) {
        for (java.util.List<Integer> m : depthRows.values()) {
            if (m.size() != 1) {
                return false;
            }
        }
        return true;
    }

    private static double[] toDoubleInt(DataFrame.Column c) {
        double[] out = new double[c.length()];
        for (int i = 0; i < out.length; i++) {
            out[i] = c.ints[i];
        }
        return out;
    }

    private static double[] toDoubleNan(DataFrame.Column c) {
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
}
