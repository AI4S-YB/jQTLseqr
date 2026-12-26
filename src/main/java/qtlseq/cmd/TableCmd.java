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
import qtlseq.analysis.QtlTable;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.io.OutputTransaction;

/** getQTLTable (getSigRegions computes the same regions). */
public final class TableCmd {

    static final Cli.Opt STRICT = Cli.Opt.flag("--strict", "require positive genomic POS and at least one testable site before writing");

    public static final Qtlseq.Command CMD = new Qtlseq.Command("table",
            "getQTLTable      - summarize significant regions",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV of the gprime or qtlseq stage"),
                Cli.Opt.option("--method", "NAME", "Gprime or QTLseq (R: method)", "Gprime"),
                Cli.Opt.option("--alpha", "X", "false discovery rate for method Gprime (R: alpha)", "0.05",
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--interval", "P", "confidence interval for method QTLseq (R: interval)", "99",
                        Cli.Kind.NUMBER),
                STRICT,
                Cli.Opt.option("--out", "FILE.csv", ImportCmd.OUT_DESC, "QTL.csv")},
            a -> {
                AnalysisChecks.alpha(a.number("--alpha"));
                String method = a.get("--method");
                if (!"Gprime".equals(method) && !"QTLseq".equals(method)) {
                    throw new Qtlseq.CliError("option --method must be Gprime or QTLseq");
                }
                double interval = a.number("--interval");
                if (!Double.isFinite(interval) || interval < 1 || interval > 100) {
                    throw new Qtlseq.CliError("option --interval must be a finite percentile from 1 to 100");
                }
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                if (a.has("--strict")) QtlTable.requireTestable(df, method, interval);
                DataFrame table = QtlTable.qtlTable(df, method, a.number("--alpha"), interval);
                // R's getQTLTable(export = TRUE, fileName = ...) writes write.csv bytes
                try (OutputTransaction tx = OutputTransaction.open()) {
                    tx.csv(table, Paths.get(a.get("--out")));
                    tx.commit();
                }
            });

    private TableCmd() {
    }
}
