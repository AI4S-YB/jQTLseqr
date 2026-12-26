package qtlseq.cmd;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Command wrapper; the pipeline step lives in qtlseq.analysis.
 */

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.List;

import qtlseq.Qtlseq;
import qtlseq.analysis.AnalysisChecks;
import qtlseq.analysis.GFunctions;
import qtlseq.analysis.Plots;
import qtlseq.analysis.TakagiSim;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.io.OutputTransaction;
import qtlseq.rformat.RFormat;
import qtlseq.util.RMessage;

/**
 * The three QTLseqr plot functions, rendered as SVG. The plot data
 * (trim set, HSM mode, lognormal null, FDR thresholds, simulated CI
 * envelopes) reuses the byte-verified analysis ports; the rendering
 * itself is Java-defined SVG (ggplot2 output is not byte-reproducible
 * across languages).
 */
public final class PlotCmd {

    public static final Qtlseq.Command GPRIME_DIST = new Qtlseq.Command("plot-gprime-dist",
            "plotGprimeDist          - G' histogram with the lognormal null (SVG)",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV of the gprime stage"),
                Cli.Opt.option("--out", "FILE.svg", "SVG output file (not needed with --digest)", null),
                Cli.Opt.option("--outlier-filter", "NAME", "deltaSNP or Hampel (R: outlierFilter)", "deltaSNP"),
                Cli.Opt.option("--filter-threshold", "X", "outlier filter threshold (R: filterThreshold)", "0.1",
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--binwidth", "X", "histogram bin width (R: binwidth)", "0.5", Cli.Kind.NUMBER),
                Cli.Opt.flag("--digest", "print the plot-driving numbers (verified against R) instead of drawing")},
            a -> {
                GFunctions.validateOutlierFilter(a.get("--outlier-filter"), a.number("--filter-threshold"));
                // --digest runs after the whole line is validated, whatever
                // the option order
                if (!a.has("--digest") && !a.has("--out")) {
                    throw new Qtlseq.CliError("option --out is required (the SVG file), unless --digest is given");
                }
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                String filter = a.get("--outlier-filter");
                double threshold = a.number("--filter-threshold");
                double binwidth = a.number("--binwidth");
                if (a.has("--digest")) {
                    System.out.print(Plots.gprimeDistDigest(df, filter, threshold, binwidth));
                    return;
                }
                writeSvg(new Plots().gprimeDist(df, filter, threshold, binwidth), a.get("--out"));
            });

    public static final Qtlseq.Command QTL_STATS = new Qtlseq.Command("plot-qtl-stats",
            "plotQTLStats            - per-chromosome tracks with the FDR line (SVG)",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV of the gprime or qtlseq stage"),
                Cli.Opt.required("--out", "FILE.svg", "SVG output file"),
                Cli.Opt.option("--var", "NAME", "nSNPs, deltaSNP, Gprime or negLog10Pval (R: var)", "nSNPs"),
                Cli.Opt.option("--chroms", "c1,c2", "chromosomes to draw (R: subset)", null),
                Cli.Opt.flag("--equal-chroms", "draw every chromosome panel equally wide (R: scaleChroms = FALSE)"),
                Cli.Opt.flag("--points", "draw points instead of a line (R: line = FALSE)"),
                Cli.Opt.flag("--threshold", "draw the FDR threshold line (R: plotThreshold = TRUE)"),
                Cli.Opt.flag("--intervals", "draw the confidence intervals (R: plotIntervals = TRUE)"),
                Cli.Opt.option("--q", "X", "false discovery rate of the threshold line (R: q)", "0.05",
                        Cli.Kind.NUMBER)},
            a -> {
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                // the chromosome list is null when --chroms is absent: no subset
                List<String> chroms = a.list("--chroms");
                writeSvg(new Plots().qtlStats(df, chroms, a.get("--var"), !a.has("--equal-chroms"),
                        !a.has("--points"), a.has("--threshold"), a.has("--intervals"), a.number("--q")),
                        a.get("--out"));
            });

    public static final Qtlseq.Command SIM_THRESHOLDS = new Qtlseq.Command("plot-sim-thresholds",
            "plotSimulatedThresholds - simulated CI envelopes against depth (SVG)",
            new Cli.Opt[] {
                Cli.Opt.required("--out", "FILE.svg", "SVG output file"),
                Cli.Opt.option("--pop", "NAME", "F2 or RIL (R: popStruc)", "F2"),
                Cli.Opt.option("--bulk-size", "N", "individuals per bulk (R: bulkSize)", "30", Cli.Kind.INTEGER),
                Cli.Opt.option("--seed", "N", "RNG seed (set.seed before the call); absent = time-based seed", null,
                        Cli.Kind.INTEGER),
                Cli.Opt.option("--replications", "N", "simulation replications (R: replications)", "10000",
                        Cli.Kind.INTEGER),
                Cli.Opt.option("--filter", "X", "minimum simulated SNP-index kept (R: filter; none = R's NULL)", "0.3",
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--intervals", "P[,P...]",
                        "two-sided confidence intervals in percent (R: intervals)", "95,99", Cli.Kind.NUMBER_LIST),
                Cli.Opt.option("--depth", "LO,HI", "read depths LO..HI to simulate (R: depth)", null,
                        Cli.Kind.INT_LIST),
                Cli.Opt.option("--in", "FILE.tsv",
                        "internal TSV whose min..max depth sets --depth (R: SNPset)", null)},
            a -> {
                AnalysisChecks.population(a.get("--pop"));
                AnalysisChecks.filter(a.nullableNumber("--filter"));
                int[] given = a.intList("--depth");
                double[] intervals = a.numberList("--intervals");
                int replications = a.integer("--replications");
                int[] bulk = {a.integer("--bulk-size")};
                if (given != null && (given.length != 2 || given[1] < given[0])) {
                    throw new Qtlseq.CliError("option --depth must be LO,HI (two integers, LO <= HI)");
                }
                int count = given == null ? 1 : SimulationOptions.depthCount(given[0], given[1]);
                SimulationOptions.preflight(bulk, count, replications, intervals);
                int[] depth;
                if (given == null) {
                    if (!a.has("--in")) {
                        throw new Qtlseq.CliError("either --depth LO,HI or --in FILE.tsv is required");
                    }
                    depth = depthRange(CsvWriter.readInternalTsv(Paths.get(a.get("--in"))));
                } else {
                    if (given.length != 2 || given[1] < given[0]) {
                        throw new Qtlseq.CliError("option --depth must be LO,HI (two integers, LO <= HI)");
                    }
                    // R's depth = LO:HI - every depth from LO to HI, not the two ends
                    depth = new int[count];
                    for (int k = 0; k < depth.length; k++) {
                        depth[k] = given[0] + k;
                    }
                }
                SimulationOptions.preflight(bulk, depth.length, replications, intervals);
                double[] quantiles = new double[intervals.length];
                String[] ivStr = new String[intervals.length];
                for (int k = 0; k < intervals.length; k++) {
                    ivStr[k] = RFormat.encodeDouble(intervals[k]);
                    quantiles[k] = (100 - intervals[k]) / 200;
                }
                RMessage.emitParts("Returning the following two sided confidence intervals: ",
                        String.join(", ", ivStr));
                TakagiSim sim = new TakagiSim(a.integer("--seed"));
                TakagiSim.SimResult res = sim.simulateConfInt(a.get("--pop"), bulk,
                        depth, replications, a.nullableNumber("--filter"), quantiles);
                writeSvg(new Plots().simThresholds(res.depth, res.ci, res.names), a.get("--out"));
            });

    /** LO..HI over the non-missing minDP column (R: depth = min(SNPset$minDP):max(SNPset$minDP)). */
    static int[] depthRange(DataFrame df) {
        double mn = Double.POSITIVE_INFINITY;
        double mx = Double.NEGATIVE_INFINITY;
        DataFrame.Column c = df.col("minDP");
        for (int i = 0; i < df.nrow(); i++) {
            if (c.na[i]) {
                throw new Qtlseq.CliError("option --in: NA/NaN argument in automatic depth range");
            }
            double value = c.type == DataFrame.Type.INT ? c.ints[i] : c.doubles[i];
            mn = Math.min(mn, value);
            mx = Math.max(mx, value);
        }
        int count = SimulationOptions.depthCount(mn, mx);
        if (mn != Math.rint(mn)) {
            throw new Qtlseq.CliError("option --in: automatic depth range starts at a non-integer depth");
        }
        int[] depth = new int[count];
        for (int k = 0; k < depth.length; k++) {
            depth[k] = (int) mn + k;
        }
        return depth;
    }

    private static void writeSvg(String svg, String out) throws Exception {
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.text(svg, Paths.get(out), StandardCharsets.UTF_8);
            tx.commit();
        }
    }

    private PlotCmd() {
    }
}
