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
import qtlseq.analysis.GFunctions;
import qtlseq.analysis.QtlTable;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** runGprimeAnalysis. */
public final class GprimeCmd {

    public static final Qtlseq.Command CMD = new Qtlseq.Command("gprime",
            "runGprimeAnalysis- G statistic, tricube smoothing, p / q values",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV of the filter stage"),
                CountCmd.POLICY,
                Cli.Opt.option("--window-size", "N", "window size in bp (R: windowSize)", "1e6", Cli.Kind.NUMBER),
                Cli.Opt.option("--outlier-filter", "NAME", "deltaSNP or Hampel (R: outlierFilter)", "deltaSNP"),
                Cli.Opt.option("--filter-threshold", "X", "outlier filter threshold (R: filterThreshold)", "0.1",
                        Cli.Kind.NUMBER),
                TableCmd.STRICT,
                Cli.Opt.option("--out", "FILE.csv",
                        ImportCmd.OUT_DESC + "; default SNPs.csv when --internal is absent", null),
                Cli.Opt.option("--internal", "FILE.tsv", ImportCmd.INTERNAL_DESC, null)},
            a -> {
                GFunctions.CountPolicy policy = CountCmd.policy(a);
                SimulationOptions.window(a.number("--window-size"));
                GFunctions.validateOutlierFilter(a.get("--outlier-filter"), a.number("--filter-threshold"));
                long t0 = System.nanoTime();
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                long t1 = System.nanoTime();
                DataFrame result = GFunctions.runGprimeAnalysisWithPolicy(df, a.number("--window-size"),
                        a.get("--outlier-filter"), a.number("--filter-threshold"), policy);
                if (a.has("--strict")) QtlTable.requireTestable(result, "Gprime", 99);
                long t2 = System.nanoTime();
                ImportCmd.writeOutputs(result, a.get("--out"), a.get("--internal"), "SNPs.csv");
                long t3 = System.nanoTime();
                if (Boolean.getBoolean("qtlseq.prof")) {
                    System.err.printf("PROF read=%d compute=%d write=%d total=%d%n",
                            (t1 - t0) / 1000000, (t2 - t1) / 1000000, (t3 - t2) / 1000000,
                            (t3 - t0) / 1000000);
                }
            });

    private GprimeCmd() {
    }
}
