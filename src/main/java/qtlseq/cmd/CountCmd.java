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

import qtlseq.Qtlseq;
import qtlseq.analysis.GFunctions;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.io.OutputTransaction;
import qtlseq.rformat.RFormat;

/** countSNPs_cpp exposed for verification: one column "nSNPs", R's as.character of each count. */
public final class CountCmd {

    static final Cli.Opt POLICY = Cli.Opt.option("--count-policy", "NAME",
            "bounded (actual sites) or legacy-tail-extra (historical extra at chromosome end)", "legacy-tail-extra");

    static GFunctions.CountPolicy policy(Cli.Values a) {
        switch (a.get("--count-policy")) {
            case "bounded": return GFunctions.CountPolicy.BOUNDED;
            case "legacy-tail-extra": return GFunctions.CountPolicy.LEGACY_TAIL_EXTRA;
            default: throw new Qtlseq.CliError("option --count-policy must be bounded or legacy-tail-extra");
        }
    }

    public static final Qtlseq.Command CMD = new Qtlseq.Command("count",
            "countSNPs_cpp    - sliding-window SNP counts",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV with CHROM and POS"),
                CountCmd.POLICY,
                Cli.Opt.option("--window-size", "N", "window size in bp (R: windowSize)", "1e6", Cli.Kind.NUMBER),
                Cli.Opt.option("--out", "FILE.csv", "output file: the nSNPs column", "nSNPs.csv")},
            a -> {
                GFunctions.CountPolicy policy = policy(a);
                SimulationOptions.window(a.number("--window-size"));
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                DataFrame counted = GFunctions.countSnpsByChromWithPolicy(df, a.number("--window-size"), policy);
                DataFrame.Column col = counted.col("nSNPs");
                StringBuilder sb = new StringBuilder("\"nSNPs\"\n");
                for (int i = 0; i < col.length(); i++) {
                    sb.append(RFormat.encodeDouble(col.doubles[i])).append('\n');
                }
                try (OutputTransaction tx = OutputTransaction.open()) {
                    tx.text(sb, Paths.get(a.get("--out")), StandardCharsets.ISO_8859_1);
                    tx.commit();
                }
            });

    private CountCmd() {
    }
}
