# jQTLseqr

**Bulk segregant analysis in Java 11.** jQTLseqr implements the G′ and QTL-seq methods from [QTLseqr 0.7.5.2](https://github.com/bmansfeld/QTLseqr). It reads paired bulk sequencing data, estimates significant intervals and writes SNP statistics, QTL tables and SVG plots. No R installation or native extensions are needed to run the analysis.

[中文使用指南](docs/USER-GUIDE.md) · [Java and CLI mapping](docs/api-mapping.md) · [Validation](docs/validation.md) · [Cite this software](CITATION.cff)

## Try it on a known signal

Use a **JDK 11** and Maven (tested with 3.9.3). The first build downloads the pinned dependencies. The command-line program and Maven artifact are named `qtlseq` and `qtlseq-java`, respectively.

```sh
git clone https://github.com/AI4S-YB/jQTLseqr.git
cd jQTLseqr
mvn package
java -jar target/qtlseq.jar --help
sh examples/run.sh
```

The last command uses a POSIX shell or Git Bash. On Windows, `qtlseq.cmd --help` also works after the build. The [example](examples/run.sh) runs both methods on [2,400 synthetic SNPs](examples/gatk_qtl.table) and prints a new output directory inside `target/`.

| Method | Output | Expected interval (bp) | Peak ΔSNP-index position (bp) |
|---|---|---|---:|
| G′, FDR 0.05 | `QTL_Gprime.csv` | Chr3:665,712–2,597,665 | 1,949,313 |
| QTL-seq, 99% interval | `QTL_QTLseq.csv` | Chr3:1,600,692–2,597,665 | 1,949,313 |

![Synthetic example: the smoothed ΔSNP-index rises above the simulated confidence limits on Chr3.](docs/example-delta.svg)

## Analyze your data

1. **Import** a GATK VariantsToTable file (`import`), a delimited allele-depth table (`import-table`) or plain/gzipped VCF (`importvcf`). Select samples by their exact names. ΔSNP-index is high bulk minus low bulk.
2. **Filter** by depth, allele frequency and quality. Keep each chromosome in one block, with positions in ascending order. Pass the internal TSV between commands; use CSV for reporting.
3. **Analyze** the filtered TSV with `gprime`, `qtlseq` or both independently. For QTL-seq, specify F2 or RIL, the actual bulk sizes and an explicit random seed. The example uses 10,000 replicates with seed 7.
4. **Summarize** with `table --method Gprime` or `table --method QTLseq`. Use `plot-qtl-stats`, `plot-gprime-dist` or `plot-sim-thresholds` for SVG output. Every command supports `--help`.

For new analyses, use `--count-policy bounded` on `count`, `gprime` and `qtlseq` for physical window counts. The default `legacy-tail-extra` preserves historical behavior and can add one SNP at a chromosome end. These per-site counts are not the region sizes in the final QTL tables. Add `--strict` to `gprime`, `qtlseq` and `table` to reject nonpositive genomic positions and untestable results instead of treating them as negative findings.

## Use from Java

Put the built `target/qtlseq.jar` on your classpath. To run a command in an existing JVM, use `Qtlseq.run`, not `main`, which exits the process. For example, inside a Java method:

```java
int status = qtlseq.Qtlseq.run(new String[] {
    "qtlseq", "--in", "filtered.tsv", "--bulk-size", "30", "--seed", "7",
    "--count-policy", "bounded", "--strict", "--out", "qtlseq.csv"
});
if (status != 0) throw new IllegalStateException("QTLseq failed; check stderr");
```

For in-memory analysis, see the [Java API mapping](docs/api-mapping.md) and the [end-to-end tests](src/test/java/qtlseq/AnalysisPipelineTest.java).

## Validation and citation

The Java patch `0.7.5.2-java.1` was compared with R 4.1.2 and QTLseqr 0.7.5.2. On the Yang tutorial dataset, both implementations reported **4 G′ and 8 QTL-seq intervals**, with identical region tables, membership, confidence thresholds and FDR threshold. The G′ detail file had the documented chromosome-end count difference. See [methods, checksums and limitations](docs/validation.md) for scope and reproduction instructions.

Please cite this implementation and [Mansfeld & Grumet (2018)](https://doi.org/10.3835/plantgenome2018.01.0006), plus the method used: [Magwene et al. (2011)](https://doi.org/10.1371/journal.pcbi.1002255) for G′ or [Takagi et al. (2013)](https://doi.org/10.1111/tpj.12105) for QTL-seq. Record the software version, revision, input, parameters and seed.

[GPL-3.0-only](LICENSE) · [Third-party notices](THIRD-PARTY-NOTICES.md) · [Software bill of materials](SBOM.md)
