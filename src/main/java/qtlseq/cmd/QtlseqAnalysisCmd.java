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

import java.nio.file.Paths;

import qtlseq.Qtlseq;
import qtlseq.analysis.AnalysisChecks;
import qtlseq.analysis.GFunctions;
import qtlseq.analysis.QtlTable;
import qtlseq.analysis.TakagiSim;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** runQTLseqAnalysis. */
public final class QtlseqAnalysisCmd {

    public static final Qtlseq.Command CMD = new Qtlseq.Command("qtlseq",
            "runQTLseqAnalysis- Takagi simulated delta SNP-index CIs",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV of the filter or gprime stage"),
                Cli.Opt.required("--bulk-size", "N[,N]",
                        "individuals per bulk, one or two values (R: bulkSize)", Cli.Kind.INT_LIST),
                CountCmd.POLICY,
                Cli.Opt.option("--window-size", "N", "window size in bp (R: windowSize)", "1e6", Cli.Kind.NUMBER),
                Cli.Opt.option("--pop-struc", "NAME", "F2 or RIL (R: popStruc)", "F2"),
                Cli.Opt.option("--depth", "N[,N...]",
                        "read depths to simulate (R default: NULL = every depth from min to max of the data)", null,
                        Cli.Kind.INT_LIST),
                Cli.Opt.option("--replications", "N", "simulation replications (R: replications)", "10000",
                        Cli.Kind.INTEGER),
                Cli.Opt.option("--filter", "X", "minimum simulated SNP-index kept (R: filter; none = R's NULL)", "0.3",
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--intervals", "P[,P...]",
                        "two-sided confidence intervals in percent (R: intervals)", "95,99", Cli.Kind.NUMBER_LIST),
                Cli.Opt.option("--seed", "N", "RNG seed (set.seed before the call); absent = time-based seed", null,
                        Cli.Kind.INTEGER),
                TableCmd.STRICT,
                Cli.Opt.option("--out", "FILE.csv",
                        ImportCmd.OUT_DESC + "; default SNPs.csv when --internal is absent", null),
                Cli.Opt.option("--internal", "FILE.tsv", ImportCmd.INTERNAL_DESC, null)},
            a -> {
                int[] bulk = a.intList("--bulk-size");
                int[] depth = a.intList("--depth");
                int replications = a.integer("--replications");
                double[] intervals = a.numberList("--intervals");
                GFunctions.CountPolicy policy = CountCmd.policy(a);
                AnalysisChecks.population(a.get("--pop-struc"));
                AnalysisChecks.filter(a.nullableNumber("--filter"));
                SimulationOptions.window(a.number("--window-size"));
                SimulationOptions.preflight(bulk, depth == null ? 1 : depth.length, replications, intervals);
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                TakagiSim sim = new TakagiSim(a.integer("--seed"));
                DataFrame result = sim.runQtlseqAnalysisWithPolicy(df, a.number("--window-size"), a.get("--pop-struc"),
                        bulk, depth, replications, a.nullableNumber("--filter"), intervals, policy);
                if (a.has("--strict")) {
                    for (double interval : intervals) QtlTable.requireTestable(result, "QTLseq", interval);
                }
                ImportCmd.writeOutputs(result, a.get("--out"), a.get("--internal"), "SNPs.csv");
            });

    private QtlseqAnalysisCmd() {
    }
}
