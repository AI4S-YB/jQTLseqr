# Validation of 0.7.5.2-java.1

This repository contains the Java application, build inputs, tests, an example and selected independent R comparison tools. It does not distribute a JDK, compiled release bundles, development history or the Yang input dataset. The public source is an independently versioned snapshot, not the original private Git history.

## Reproduce the build

Use a JDK 11 and Maven. `mvn package` runs the self-contained suite, including saved R outputs for numeric primitives, RNG, formatting, import and QTL summaries. No R or WSL installation is required for this step. The development launchers use `JAVA_HOME` when set and `java` on the PATH otherwise.

The reference build used Oracle JDK 11.0.16.1 on Windows amd64, Maven 3.9.3 and the timestamp below. The tested binary was reproduced from the same Java sources, resources and POM in this repository. Other toolchains and timestamps need not give the same archive hash.

```sh
mvn -Dproject.build.outputTimestamp=1798291368 package
sha256sum target/qtlseq.jar
```

Expected SHA-256: `37d484f05bf53ee3d3efa5e9e70337e3cd943d3014e8a75496ebc39be44be8a8`.

The original build executed the same 243 tests on Linux (243 passed) and Windows (238 passed, five POSIX/symlink capability skips). Its two independent builds and distributed-source rebuild produced identical JARs. The 40 release checks reported 38 passes, zero failures and two named chromosome-end count differences. This is not a claim of unconditional byte identity. No performance claim is made for this patch.

## Scientific comparison

The [Java driver](../verify/sh/scientific_validation.py) and [R reference](../verify/r/scientific_reference.R) start with the same raw input independently. The reference used R 4.1.2, QTLseqr 0.7.5.2 and its dependencies on Ubuntu 22.04, `C.UTF-8`, with the default Mersenne-Twister/Inversion/Rejection stream. The comparison uses the legacy count policy. Each case uses 10,000 replicates, a 1 Mb window, G′ FDR 0.01 and a 99% QTL-seq threshold. These settings differ from the small [quick-start example](../examples/run.sh).

| Comparison record | Population | Seed | High / low bulk sizes | G′ regions | QTL-seq regions |
|---|---|---:|---:|---:|---:|
| [Synthetic positive](../verify/results/positive.tsv) | F2 | 7 | 30 / 30 | 2 | 2 |
| [Population contrast](../verify/results/ril.tsv) | RIL | 7 | 30 / 30 | 2 | 2 |
| [Seed contrast](../verify/results/second_seed.tsv) | F2 | 42 | 30 / 30 | 2 | 2 |
| [Unequal bulks](../verify/results/unequal.tsv) | F2 | 7 | 25 / 45 | 2 | 2 |
| [Yang et al.](../verify/results/yang.tsv) | F2 | 7 | 385 / 430 | 4 | 8 |

Of 50 comparisons (40 CSV and 10 binary), 49 were byte-identical. Only the Yang G′ detail CSV had a named count difference. The final tables, per-region membership lists, joined 95% and 99% confidence thresholds and FDR thresholds all matched. This tests implementation agreement, not independent biological truth or statistical power.

The [Yang et al. study](https://doi.org/10.1371/journal.pone.0068433) tutorial input comes from [Yang2013data](https://github.com/bmansfeld/Yang2013data). The script selects `SRR834931` (high), `SRR834927` (low), chromosomes `Chr1`–`Chr12`, depth 100–400, minimum sample depth 40, minimum GQ 99, depth difference 100 and reference allele frequency cutoff 0.2. It imports 969,487 rows and retains 517,351. The two methods identify 68,496 and 95,615 region-member rows respectively.

To rerun from the repository root on Linux, first build with Maven. Supply Python 3.10+, JDK 11, the R reference environment and the original `inst/extdata/Yang_et_al_2013.table` separately. Allow several GB of memory and temporary disk space. The script verifies the input SHA-256, generates the synthetic controls and prints a new temporary results directory.

```sh
python3 -I verify/sh/scientific_validation.py --jar target/qtlseq.jar \
  --test-classes target/test-classes --data /path/to/Yang_et_al_2013.table
```

Here `--strict` on the **comparison script** means every byte must match. In the **Java CLI** it instead validates genomic positions and testability. To check the [API mapping](api-mapping.md) against saved R formals, use the commands below (use `;` instead of `:` in a Windows Java classpath). With the reference R environment installed, add `--regen` to the Python command to check the installed formals too.

```sh
java -cp 'target/qtlseq.jar:target/test-classes' qtlseq.ApiShape > target/apishape.txt
python3 -I verify/sh/check_api_mapping.py docs/api-mapping.md verify/baseline/r-formals.tsv target/apishape.txt
```
