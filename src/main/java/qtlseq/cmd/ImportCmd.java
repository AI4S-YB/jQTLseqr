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

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

import qtlseq.Qtlseq;
import qtlseq.analysis.ImportFilter;
import qtlseq.analysis.ImportVcf;
import qtlseq.io.DataFrame;
import qtlseq.io.OutputTransaction;

/** importFromGATK / importFromTable / importFromVCF, and the stage-output writer. */
public final class ImportCmd {

    static final String OUT_DESC = "write.csv-format output (R's write.csv bytes)";
    static final String INTERNAL_DESC = "internal TSV for chaining CLI steps";
    static final String CHROMS_DESC = "chromosomes to keep, comma-separated (default: all)";

    public static final Qtlseq.Command GATK = new Qtlseq.Command("import",
            "importFromGATK   - import a GATK VariantsToTable .table",
            new Cli.Opt[] {
                Cli.Opt.required("--gatk", "FILE.table", "GATK VariantsToTable table"),
                Cli.Opt.alias("--file", "--gatk", "FILE.table", "second name of --gatk"),
                Cli.Opt.required("--high", "NAME", "name of the high bulk sample"),
                Cli.Opt.required("--low", "NAME", "name of the low bulk sample"),
                Cli.Opt.option("--chroms", "c1,c2", CHROMS_DESC, null),
                Cli.Opt.option("--out", "FILE.csv", OUT_DESC + "; default SNPs.csv when --internal is absent", null),
                Cli.Opt.option("--internal", "FILE.tsv", INTERNAL_DESC, null)},
            a -> {
                String file = a.get("--gatk");
                DataFrame df = ImportFilter.importFromGatk(Paths.get(file), a.get("--high"),
                        a.get("--low"), a.list("--chroms"));
                writeOutputs(df, a.get("--out"), a.get("--internal"), "SNPs.csv");
            });

    public static final Qtlseq.Command VCF = new Qtlseq.Command("importvcf",
            "importFromVCF   - import a multi-sample VCF (AD/DP/GQ)",
            new Cli.Opt[] {
                Cli.Opt.required("--vcf", "FILE", "VCF file, plain or gzip-compressed"),
                Cli.Opt.alias("--file", "--vcf", "FILE", "second name of --vcf"),
                Cli.Opt.required("--high", "NAME", "name of the high bulk sample"),
                Cli.Opt.required("--low", "NAME", "name of the low bulk sample"),
                Cli.Opt.option("--chroms", "c1,c2", CHROMS_DESC, null),
                Cli.Opt.option("--out", "FILE.csv", OUT_DESC + "; default SNPs.csv when --internal is absent", null),
                Cli.Opt.option("--internal", "FILE.tsv", INTERNAL_DESC, null)},
            a -> {
                String file = a.get("--vcf");
                // repaired semantics: the upstream function is broken as
                // shipped (see ImportVcf)
                DataFrame df = ImportVcf.importFromVcf(Paths.get(file), a.get("--high"), a.get("--low"),
                        a.list("--chroms"));
                writeOutputs(df, a.get("--out"), a.get("--internal"), "SNPs.csv");
            });

    public static final Qtlseq.Command TABLE = new Qtlseq.Command("import-table",
            "importFromTable  - import a delimited file with AD_REF/AD_ALT columns",
            new Cli.Opt[] {
                Cli.Opt.required("--file", "FILE", "delimited file with CHROM, POS, AD_REF.<bulk>, AD_ALT.<bulk>"),
                Cli.Opt.option("--high", "NAME", "name of the high bulk sample", "HIGH"),
                Cli.Opt.option("--low", "NAME", "name of the low bulk sample", "LOW"),
                Cli.Opt.option("--chroms", "c1,c2", CHROMS_DESC, null),
                Cli.Opt.option("--sep", "CHAR", "field separator, one character", ","),
                Cli.Opt.option("--out", "FILE.csv", OUT_DESC + "; default SNPs.csv when --internal is absent", null),
                Cli.Opt.option("--internal", "FILE.tsv", INTERNAL_DESC, null)},
            a -> {
                String sep = a.get("--sep");
                if (sep.length() != 1) {
                    throw new Qtlseq.CliError("option --sep must be a single character: '" + sep + "'");
                }
                DataFrame df = ImportFilter.importFromTable(Paths.get(a.get("--file")), a.get("--high"),
                        a.get("--low"), a.list("--chroms"), sep.charAt(0));
                writeOutputs(df, a.get("--out"), a.get("--internal"), "SNPs.csv");
            });

    /**
     * Writes a stage's CSV and internal TSV as one transaction (nothing is
     * left behind when either cannot be written); with neither given, the
     * CSV goes to defaultCsv in the working directory.
     */
    static void writeOutputs(DataFrame df, String out, String internal, String defaultCsv) throws IOException {
        long w0 = System.nanoTime();
        if (out == null && internal == null) {
            out = defaultCsv;
        }
        try (OutputTransaction tx = OutputTransaction.open()) {
            if (out != null) {
                tx.csv(df, Paths.get(out));
            }
            long w1 = System.nanoTime();
            if (internal != null) {
                tx.tsv(df, Paths.get(internal));
            }
            long w2 = System.nanoTime();
            tx.commit();
            if (Boolean.getBoolean("qtlseq.prof")) {
                System.err.printf("PROF writeCsv=%d writeTsv=%d%n", (w1 - w0) / 1000000, (w2 - w1) / 1000000);
            }
        }
    }

    private ImportCmd() {
    }
}
