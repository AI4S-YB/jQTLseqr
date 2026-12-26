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
import qtlseq.analysis.ImportFilter;
import qtlseq.analysis.ImportFilter.FilterParams;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** filterSNPs. */
public final class FilterCmd {

    static final String NO_DEFAULT = "; R's NULL default = no filter (give none for it)";

    public static final Qtlseq.Command CMD = new Qtlseq.Command("filter",
            "filterSNPs       - filter SNPs by depth / GQ / REF_FRQ",
            new Cli.Opt[] {
                Cli.Opt.required("--in", "FILE.tsv", "internal TSV of the import stage"),
                Cli.Opt.option("--ref-allele-freq", "X",
                        "keep SNPs with REF_FRQ > X and < 1 - X" + NO_DEFAULT, null, Cli.Kind.NUMBER),
                Cli.Opt.option("--filter-around-median-depth", "K",
                        "keep SNPs with total depth within K MADs of the median" + NO_DEFAULT, null, Cli.Kind.NUMBER),
                Cli.Opt.option("--min-total-depth", "N", "minimum DP.HIGH + DP.LOW" + NO_DEFAULT, null,
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--max-total-depth", "N", "maximum DP.HIGH + DP.LOW" + NO_DEFAULT, null,
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--min-sample-depth", "N", "minimum of DP.HIGH and DP.LOW" + NO_DEFAULT, null,
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--depth-difference", "N", "maximum |DP.HIGH - DP.LOW|" + NO_DEFAULT, null,
                        Cli.Kind.NUMBER),
                Cli.Opt.option("--min-gq", "N", "minimum GQ of both bulks" + NO_DEFAULT, null, Cli.Kind.NUMBER),
                Cli.Opt.flag("--quiet", "no progress messages (R: verbose = FALSE)"),
                Cli.Opt.option("--out", "FILE.csv",
                        ImportCmd.OUT_DESC + "; default SNPs.csv when --internal is absent", null),
                Cli.Opt.option("--internal", "FILE.tsv", ImportCmd.INTERNAL_DESC, null)},
            a -> {
                FilterParams p = new FilterParams();
                p.refAlleleFreq = a.nullableNumber("--ref-allele-freq");
                p.filterAroundMedianDepth = a.nullableNumber("--filter-around-median-depth");
                p.minTotalDepth = a.nullableNumber("--min-total-depth");
                p.maxTotalDepth = a.nullableNumber("--max-total-depth");
                p.minSampleDepth = a.nullableNumber("--min-sample-depth");
                p.depthDifference = a.nullableNumber("--depth-difference");
                p.minGQ = a.nullableNumber("--min-gq");
                p.verbose = !a.has("--quiet");
                DataFrame df = CsvWriter.readInternalTsv(Paths.get(a.get("--in")));
                DataFrame filtered = ImportFilter.filterSnps(df, p);
                ImportCmd.writeOutputs(filtered, a.get("--out"), a.get("--internal"), "SNPs.csv");
            });

    private FilterCmd() {
    }
}
