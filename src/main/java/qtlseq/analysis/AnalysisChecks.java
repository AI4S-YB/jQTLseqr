package qtlseq.analysis;
// SPDX-License-Identifier: GPL-3.0-only

import java.util.HashSet;
import java.util.Set;

import qtlseq.rformat.RFormat;

/** Parameter checks shared by the CLI and the public analysis entry points. */
public final class AnalysisChecks {
    private AnalysisChecks() {
    }

    public static String population(String popStruc) {
        if (!"F2".equals(popStruc) && !"RIL".equals(popStruc)) {
            throw new IllegalArgumentException("popStruc (--pop-struc) must be F2 or RIL");
        }
        return popStruc;
    }

    public static String outlier(String outlierFilter) {
        if (!"deltaSNP".equals(outlierFilter) && !"Hampel".equals(outlierFilter)) {
            throw new IllegalArgumentException("outlierFilter (--outlier-filter) must be deltaSNP or Hampel");
        }
        return outlierFilter;
    }

    /** null disables the simulated SNP-index filter. */
    public static Double filter(Double filter) {
        if (filter != null && (!Double.isFinite(filter) || filter < 0 || filter > 1)) {
            throw new IllegalArgumentException("filter (--filter) must be null or a finite value between 0 and 1");
        }
        return filter;
    }

    public static double window(double windowSize) {
        if (!Double.isFinite(windowSize) || windowSize <= 0) {
            throw new IllegalArgumentException("windowSize (--window-size) must be positive and finite");
        }
        return windowSize;
    }

    public static double alpha(double alpha) {
        if (!Double.isFinite(alpha) || alpha < 0 || alpha > 1) {
            throw new IllegalArgumentException("alpha (--alpha) must be a finite value between 0 and 1");
        }
        return alpha;
    }

    /** Two-sided percentiles, not the raw quantile probabilities used by simulateConfInt. */
    public static double[] intervals(double[] intervals) {
        if (intervals == null || intervals.length == 0) {
            throw new IllegalArgumentException("intervals (--intervals) must contain at least one value");
        }
        Set<String> names = new HashSet<>();
        for (double interval : intervals) {
            checkPercentile(interval, "intervals (--intervals)");
            uniqueName(names, interval);
        }
        return intervals;
    }

    static void checkPercentile(double value, String parameter) {
        if (!Double.isFinite(value) || value < 1 || value > 100) {
            throw new IllegalArgumentException(parameter + " must be a finite two-sided percentile between 1 and 100");
        }
    }

    /** Check the actual R-formatted column labels, not just the underlying doubles. */
    static String uniqueName(Set<String> names, double interval) {
        String name = "CI_" + RFormat.encodeDouble(interval);
        if (!names.add(name)) {
            throw new IllegalArgumentException("intervals (--intervals) produce duplicate confidence interval column " + name);
        }
        return name;
    }
}
