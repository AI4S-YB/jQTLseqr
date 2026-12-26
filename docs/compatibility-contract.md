# Compatibility and limits

## 1. Target

jQTLseqr targets the analysis workflow of [QTLseqr 0.7.5.2](https://github.com/bmansfeld/QTLseqr/tree/5e761379a805b65038c415c8d3ce7aa61abe89dc) under R 4.1.2. Java arrays, data frames and SVG plots are not R objects. The [mapping](api-mapping.md) covers 14 exported functions and six helpers; arbitrary `...` extensions, alternative locfit settings and arbitrary R RNG kinds are not supported. See [validation](validation.md) for tested conditions.

## 2. Input and counting policies

- The upstream VCF helper requires repairs for bulk selection and the vcfR `VariantKey` name. The Java path uses named sample columns, permits gzip and retains only `FILTER=PASS`. `PASS` alone does not make a record a biallelic SNP. For GATK and VCF input, alternate depth is `DP − AD_REF`, not the read count of a particular alternate allele. Filter multiallelic variants and indels before analysis when that distinction matters.
- Bulk names are literal and case-sensitive. GATK and delimited tables require two distinct bulks. VCF allows a single sample in both roles for compatibility only. Reference and alternate alleles are strings, including a column containing only `T`.
- POS is converted at analysis time. Missing values, non-integer coordinates, overflow and the R integer NA sentinel `−2147483648` are rejected. The default accepts signed offsets for reference comparisons. For real genomic data use `--strict` on `gprime`, `qtlseq` and `table` to require positive coordinates and testable results.
- `--count-policy bounded` counts actual records in `(x−w/2, x+w/2]`, including repeated positions. The default `legacy-tail-extra` models an out-of-bounds read in upstream `countSNPs_cpp`: a window reaching the last position counts one additional site. R itself can give different counts across otherwise identical runs. The comparator permits only a contiguous chromosome suffix of integer `Java = R + 1` differences in `nSNPs`, with all other fields unchanged. This is **not** byte identity.
- Window counts are displayed in SNP density plots, but they are not used to determine G′, q-values, confidence thresholds or significant intervals. The final table counts records in each region independently. An external analysis that filters on window density should explicitly choose the bounded policy.

## 3. Analysis and output

Use contiguous chromosome blocks and nondecreasing positions within each block. Counting can sort a copy and map values back. Fitting and region summaries preserve original row order. Interleaving chromosomes or reversing positions can change region boundaries and AUC. Use `(CHROM, qtl)` as the region key.

Use explicit seeds and fixed bulk sizes, population (`F2` or `RIL`), replicate count, filters, requested intervals and simulation depth order. `qtlseq --depth 10,20` requests two depths, not a range. Unmatched depths give missing thresholds; repeated depths may expand the join. Automatic depths cover the observed range. The one-depth/multiple-interval error follows the reference. A new QTL-seq analysis replaces previously derived CI columns.

An empty results table is not proof that a test was possible. In compatibility mode, check warnings. With `--strict`, a summary requires at least one finite statistic and corresponding finite threshold on the same row. That is not a guarantee that every row was testable. Java's resource budgets also reject overly large simulations or joins. An explicit command failure returns a nonzero exit code; do not use an old output as a new result.

Use the internal TSV for chaining, not a re-read of a rounded CSV. Plots are SVG; font metrics, margins and legends may differ from R renderers. No cross-platform pixel identity is promised.
