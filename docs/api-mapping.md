# API mapping: QTLseqr 0.7.5.2 → qtlseq-java

The formal, parameter-by-parameter correspondence between the R package and
the port. Every formal of the 14 exported functions and the 6 internal
helpers has a row: its default as installed on the reference R, the Java
parameter that carries it, the CLI option that sets it, the CLI default and
its status. Rows that end in **not supported** are the complete list of what
the port does not reproduce.

The tables are checked against both sides by `verify/sh/check_api_mapping.py`:
the R side is regenerated from the installed package
(`verify/r/dump_formals.R` → `verify/baseline/r-formals.tsv`), the Java side
from the running code (`qtlseq.ApiShape`: method parameter types by
reflection, CLI option tables). A formal added upstream, a renamed Java
parameter or a changed CLI default fails the check.

Conventions:

- **R default**: the installed default verbatim (`required` = no formal
  default). R reports "argument is missing" only if the missing promise is
  evaluated; functions such as `filterSNPs` deliberately test `missing()` and
  skip an omitted filter instead. `none` marks the `...` formal.
- **Java parameter**: `Type name` is one parameter of the Java method named
  in the section title, in order; `Type Class.field` is a field of a
  parameter object; `none` = no counterpart.
- **CLI option / CLI default**: `none` = no CLI option carries this formal;
  `required` = must be given; a value in backticks = the default the command
  applies (the help text shows the same value).
- **Status**: `supported` = the reference semantics are reproduced and
  verified; `mapped` = carried, with the stated difference in form;
  `not supported` = the reference accepts it, the port does not.

## Commands and the R function they reproduce

| CLI command | R function | Java entry point |
|---|---|---|
| `import` | `importFromGATK` | `ImportFilter.importFromGatk` |
| `importvcf` | `importFromVCF` (repaired) | `ImportVcf.importFromVcf` |
| `import-table` | `importFromTable` | `ImportFilter.importFromTable` |
| `filter` | `filterSNPs` | `ImportFilter.filterSnps` |
| `gprime` | `runGprimeAnalysis` | `GFunctions.runGprimeAnalysis` |
| `qtlseq` | `runQTLseqAnalysis` | `TakagiSim.runQtlseqAnalysis` |
| `table` | `getQTLTable` | `QtlTable.qtlTable` |
| `count` | `countSNPs_cpp` | `GFunctions.countSnpsByChrom` |
| `plot-gprime-dist` | `plotGprimeDist` | `Plots.gprimeDist` |
| `plot-qtl-stats` | `plotQTLStats` | `Plots.qtlStats` |
| `plot-sim-thresholds` | `plotSimulatedThresholds` | `TakagiSim.simulateConfInt` + `Plots.simThresholds` |

## runQTLseqAnalysis — export — Java `TakagiSim.runQtlseqAnalysis` — CLI `qtlseq`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame snpset` | `--in` | required | supported |
| `windowSize` | `1e+06` | `double windowSize` | `--window-size` | `1e6` | supported |
| `popStruc` | `"F2"` | `String popStruc` | `--pop-struc` | `F2` | supported |
| `bulkSize` | required | `int[] bulkSize` | `--bulk-size` | required | supported (one or two values) |
| `depth` | `NULL` | `int[] depthArg` | `--depth` | none | supported; absent = every depth from min to max of the data, as R |
| `replications` | `10000` | `int replications` | `--replications` | `10000` | supported |
| `filter` | `0.3` | `Double filter` | `--filter` | `0.3` | supported; `none` is R's NULL |
| `intervals` | `c(95, 99)` | `double[] intervals` | `--intervals` | `95,99` | supported (two-sided percentiles) |
| `...` | none | none | none | none | not supported: locfit arguments of `tricubeStat` |

Java-only options of `qtlseq`: `--count-policy`, `--strict`, `--seed` (set.seed before the call), `--out`, `--internal`.

## importFromTable — export — Java `ImportFilter.importFromTable` — CLI `import-table`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `file` | required | `Path file` | `--file` | required | supported |
| `highBulk` | `"HIGH"` | `String highBulk` | `--high` | `HIGH` | supported |
| `lowBulk` | `"LOW"` | `String lowBulk` | `--low` | `LOW` | supported |
| `chromList` | `NULL` | `List chromList` | `--chroms` | none | supported |
| `sep` | `","` | `char sep` | `--sep` | `,` | supported (one character) |

Java-only options of `import-table`: `--out`, `--internal`.

## runGprimeAnalysis — export — Java `GFunctions.runGprimeAnalysis` — CLI `gprime`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame snpset` | `--in` | required | supported |
| `windowSize` | `1e+06` | `double windowSize` | `--window-size` | `1e6` | supported |
| `outlierFilter` | `"deltaSNP"` | `String outlierFilter` | `--outlier-filter` | `deltaSNP` | supported |
| `filterThreshold` | `0.1` | `double filterThreshold` | `--filter-threshold` | `0.1` | supported |
| `...` | none | none | none | none | not supported: locfit arguments of `tricubeStat` |

Java-only options of `gprime`: `--count-policy`, `--strict`, `--out`, `--internal`.

## importFromGATK — export — Java `ImportFilter.importFromGatk` — CLI `import`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `file` | required | `Path file` | `--gatk` (alias `--file`) | required | supported |
| `highBulk` | `character()` | `String highBulk` | `--high` | required | supported: R's empty default fails inside the body ("required fields missing"); the CLI refuses it up front |
| `lowBulk` | `character()` | `String lowBulk` | `--low` | required | supported (as `highBulk`) |
| `chromList` | `NULL` | `List chromList` | `--chroms` | none | supported |

Java-only options of `import`: `--out`, `--internal`.

## getQTLTable — export — Java `QtlTable.qtlTable` — CLI `table`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame snpset` | `--in` | required | supported |
| `method` | `"Gprime"` | `String method` | `--method` | `Gprime` | supported |
| `alpha` | `0.05` | `double alpha` | `--alpha` | `0.05` | supported |
| `interval` | `99` | `double interval` | `--interval` | `99` | supported |
| `export` | `FALSE` | none | `--out` | `QTL.csv` | mapped: the command always writes, as `export = TRUE` |
| `fileName` | `"QTL.csv"` | none | `--out` | `QTL.csv` | mapped: the file `--out` names; R's default name is kept |

Java-only options of `table`: `--strict`.

## countSNPs_cpp — export — Java `GFunctions.countSnpsByChrom` — CLI `count`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `POS` | required | `DataFrame df` | `--in` | required | supported outside the out-of-bounds domain (contract section 2); `countSnpsByChrom` runs `countSNPs(double[] pos, double windowSize)` per chromosome |
| `windowSize` | required | `double windowSize` | `--window-size` | `1e6` | supported; the CLI default is Java-defined (R has none) |

Java-only options of `count`: `--count-policy`, `--out` (the output file).

## getSigRegions — export — Java `QtlTable.sigRegions` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame snpset` | none | none | supported (Java API, `List<Region>`); `table` computes the same regions |
| `method` | `"Gprime"` | `String method` | none | none | supported |
| `alpha` | `0.05` | `double alpha` | none | none | supported |
| `interval` | `99` | `double interval` | none | none | supported |

## plotSimulatedThresholds — export — Java `TakagiSim.simulateConfInt` — CLI `plot-sim-thresholds`

The plot draws the `simulateConfInt` result; the rendering is `Plots.simThresholds(int[] depth, double[][] ci, String[] ciNames)`.

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | `NULL` | none | `--in` | none | supported: with `--in` and no `--depth`, the depths are min..max of `minDP`, as R |
| `popStruc` | `"F2"` | `String popStruc` | `--pop` | `F2` | supported |
| `bulkSize` | required | `int[] bulkSize` | `--bulk-size` | `30` | supported (one value); the CLI default is Java-defined |
| `depth` | `NULL` | `int[] depth` | `--depth` | none | supported (`LO,HI` range) |
| `replications` | `10000` | `int replications` | `--replications` | `10000` | supported |
| `filter` | `0.3` | `Double filter` | `--filter` | `0.3` | supported; `none` is R's NULL |
| `intervals` | `c(95, 99)` | `double[] intervals` | `--intervals` | `95,99` | supported: percentiles, converted to quantiles as R does |

Java-only options of `plot-sim-thresholds`: `--out` (the SVG file), `--seed` (set.seed before the call).

## filterSNPs — export — Java `ImportFilter.filterSnps` — CLI `filter`

The filters travel in `FilterParams p`; R gives none of them a default (a
missing argument is an error), the command treats an absent option as R's
NULL, i.e. no filter of that kind.

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame df` | `--in` | required | supported |
| `refAlleleFreq` | required | `FilterParams p.refAlleleFreq` | `--ref-allele-freq` | none | supported; absent = no filter (R: missing argument) |
| `filterAroundMedianDepth` | required | `FilterParams p.filterAroundMedianDepth` | `--filter-around-median-depth` | none | supported; absent = no filter |
| `minTotalDepth` | required | `FilterParams p.minTotalDepth` | `--min-total-depth` | none | supported; absent = no filter |
| `maxTotalDepth` | required | `FilterParams p.maxTotalDepth` | `--max-total-depth` | none | supported; absent = no filter |
| `minSampleDepth` | required | `FilterParams p.minSampleDepth` | `--min-sample-depth` | none | supported; absent = no filter |
| `depthDifference` | required | `FilterParams p.depthDifference` | `--depth-difference` | none | supported; absent = no filter |
| `minGQ` | required | `FilterParams p.minGQ` | `--min-gq` | none | supported; absent = no filter |
| `verbose` | `TRUE` | `FilterParams p.verbose` | `--quiet` | none | supported (inverted: `--quiet` is `verbose = FALSE`) |

Java-only options of `filter`: `--out`, `--internal`.

## getFDRThreshold — export — Java `GFunctions.getFDRThreshold` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `pvalues` | required | `double[] pvalues` | none | none | supported (Java API; reached through `table` and `plot-qtl-stats --threshold`) |
| `alpha` | `0.01` | `double alpha` | none | none | supported |

## getPvals — export — Java `GFunctions.getPvals` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `Gprime` | required | `double[] gprime` | none | none | supported (reached through `gprime`) |
| `deltaSNP` | `NULL` | `double[] deltaSnp` | none | none | supported |
| `outlierFilter` | `c("deltaSNP", "Hampel")` | `String outlierFilter` | none | none | supported; R's two-element default selects `deltaSNP` (the first element) |
| `filterThreshold` | required | `double filterThreshold` | none | none | supported |

## plotGprimeDist — export — Java `Plots.gprimeDist` — CLI `plot-gprime-dist`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame df` | `--in` | required | supported |
| `outlierFilter` | `c("deltaSNP", "Hampel")` | `String outlierFilter` | `--outlier-filter` | `deltaSNP` | supported; R's two-element default selects `deltaSNP` |
| `filterThreshold` | `0.1` | `double filterThreshold` | `--filter-threshold` | `0.1` | supported |
| `binwidth` | `0.5` | `double binwidth` | `--binwidth` | `0.5` | supported |

Java-only options of `plot-gprime-dist`: `--out` (the SVG file), `--digest` (print the plot-driving numbers instead of drawing).

## simulateConfInt — export — Java `TakagiSim.simulateConfInt` — CLI `plot-sim-thresholds`

There is no command that writes the simulated intervals as a table; the
`qtlseq` chain and the `plot-sim-thresholds` data are where they are
verified.

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `popStruc` | `"F2"` | `String popStruc` | `--pop` | `F2` | supported |
| `bulkSize` | required | `int[] bulkSize` | `--bulk-size` | `30` | supported; the CLI default is Java-defined |
| `depth` | `1:100` | `int[] depth` | `--depth` | none | supported (`LO,HI`); absent with `--in` = min..max of `minDP` |
| `replications` | `10000` | `int replications` | `--replications` | `10000` | supported |
| `filter` | `0.3` | `Double filter` | `--filter` | `0.3` | supported; `none` is R's NULL |
| `intervals` | `c(0.05, 0.025)` | `double[] intervals` | `--intervals` | `95,99` | mapped: Java takes quantiles like R; the command takes the plot function's percentiles and converts them |

## plotQTLStats — export — Java `Plots.qtlStats` — CLI `plot-qtl-stats`

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `SNPset` | required | `DataFrame df` | `--in` | required | supported |
| `subset` | `NULL` | `List subset` | `--chroms` | none | supported; unknown chromosome names are refused with R's message |
| `var` | `"nSNPs"` | `String varName` | `--var` | `nSNPs` | supported |
| `scaleChroms` | `TRUE` | `boolean scaleChroms` | `--equal-chroms` | none | supported (inverted: `--equal-chroms` is `scaleChroms = FALSE`, equal panel widths) |
| `line` | `TRUE` | `boolean line` | `--points` | none | supported (inverted: `--points` is `line = FALSE`) |
| `plotThreshold` | `FALSE` | `boolean plotThreshold` | `--threshold` | none | supported |
| `plotIntervals` | `FALSE` | `boolean plotIntervals` | `--intervals` | none | supported |
| `q` | `0.05` | `double q` | `--q` | `0.05` | supported |
| `...` | none | none | none | none | not supported: geom_line / geom_point aesthetics |

Java-only options of `plot-qtl-stats`: `--out` (the SVG file).

## getG — helper — Java `GFunctions.getG` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `LowRef` | required | `double[] lowRef` | none | none | supported (through `gprime`) |
| `HighRef` | required | `double[] highRef` | none | none | supported |
| `LowAlt` | required | `double[] lowAlt` | none | none | supported |
| `HighAlt` | required | `double[] highAlt` | none | none | supported |

## tricubeStat — helper — Java `GFunctions.tricubeStat` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `POS` | required | `double[] pos` | none | none | supported (through `gprime` and `qtlseq`) |
| `Stat` | required | `double[] stat` | none | none | supported |
| `windowSize` | `2e+06` | `double windowSize` | none | none | supported; the pipeline functions pass their own `windowSize` |
| `...` | none | none | none | none | not supported: locfit arguments |

## simulateAlleleFreq — helper — Java `TakagiSim.simulateAlleleFreq` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `n` | required | `int n` | none | none | supported (through `qtlseq`) |
| `pop` | `"F2"` | `String pop` | none | none | supported |

## simulateSNPindex — helper — Java `TakagiSim.simulateSnpindex` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `depth` | required | `int depth` | none | none | supported (through `qtlseq`) |
| `altFreq1` | required | `double[] pool1` | none | none | supported |
| `altFreq2` | required | `double[] pool2` | none | none | supported |
| `replicates` | `10000` | `int replicates` | none | none | supported |
| `filter` | `NULL` | `Double filter` | none | none | supported |

## importFromVCF — helper — Java `ImportVcf.importFromVcf` — CLI `importvcf`

Not exported by the package and broken as shipped (it reads globals
`LowBulk` / `HighBulk` instead of its formals and expects vcfR's key column
under another name). The port implements the repaired semantics; the
reference for the byte comparison is the minimally patched function
(contract section 2).

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `file` | required | `Path file` | `--vcf` (alias `--file`) | required | supported (plain and gzip-compressed VCF) |
| `highBulk` | `character()` | `String high` | `--high` | required | supported |
| `lowBulk` | `character()` | `String low` | `--low` | required | supported |
| `chromList` | `NULL` | `List chromList` | `--chroms` | none | supported |

Java-only options of `importvcf`: `--out`, `--internal`.

## format_genomic — helper — Java `GgScales.formatGenomic` — CLI none

| R formal | R default | Java parameter | CLI option | CLI default | Status |
|---|---|---|---|---|---|
| `...` | none | none | none | none | not supported: `format()` arguments; the facet labels use the defaults |

The function R returns takes one argument, `x`; `GgScales.formatGenomic(double[] x)` is that function.

## Summary

91 named formals on the R side (14 exports, 6 helpers) plus the `...` of
five functions. Not supported: those five `...` formals (locfit arguments,
geom aesthetics, `format()` arguments). Everything else is carried, and the result files the formals influence are
checked against the reference in the full development suite. The [public validation subset](validation.md) covers the analysis pipeline. The counts are
printed by the check (`API_MAPPING_OK ...`) and must match this paragraph.
