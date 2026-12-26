# THIRD-PARTY NOTICES

This file credits the third-party works that the Java sources of
qtlseq-java derive from or reproduce, states their licenses, and identifies
the upstream sources. Local reference paths and release-image checks describe
the development environment, not files included here. Each section lists the
Java files involved and whether code was transcribed (a derivative work) or
only behaviour was reproduced.

## 0. License of this project

**GPL-3.0-only** (see `LICENSE`). QTLseqr (§1) and modeest (§6) are licensed
under GPL version 3 only, so the combined work cannot be distributed under
GPL-2 or under "GPL-2.0-or-later". Every file under `src/main/java` carries
an `SPDX-License-Identifier: GPL-3.0-only` header together with its
provenance.

## 1. QTLseqr (the upstream R package being ported)

- Upstream: https://github.com/bmansfeld/QTLseqr (commit
  5e761379a805b65038c415c8d3ce7aa61abe89dc, version 0.7.5.2), by Ben
  Nathan Mansfeld and contributors. License: GPL-3 (GPL-3.0-only).
- Local reference source: `upstream/` (gitignored).
- Transcribed into (derivative work): `src/main/java/qtlseq/analysis/`
  - `GFunctions.java` - getG, tricubeStat, getPvals, getFDRThreshold,
    countSNPs_cpp
  - `QtlTable.java` - getSigRegions, getQTLTable
  - `TakagiSim.java` - takagi_sim.R (simulateAlleleFreq, simulateSNPindex)
    and the runQTLseqAnalysis / simulateConfInt paths
  - `ImportFilter.java` - importFromGATK, importFromTable, filterSNPs
  - `ImportVcf.java` - the internal importFromVCF (takagi_vcf.R)
  - `Plots.java` - plotGprimeDist, plotQTLStats, plotSimulatedThresholds
- Note: `importFromVCF` is non-functional upstream (references globals and
  a pre-1.16 vcfR column name); the port implements the repaired semantics
  documented in `docs/compatibility-contract.md` §2.
- Behaviour only (no code): vcfR 1.16.0 (Brian J. Knaus, Niklaus J.
  Grünwald and contributors; GPL-3) for genotype-field parsing, readr 2.1.2
  / vroom 1.5.7 (MIT) for `read_tsv` / `read_delim` column parsing
  (`io/TableReader.java`), dplyr 1.0.8 (MIT) for grouping and column order,
  base R `write.csv` output (`io/CsvWriter.java`).

## 2. R Project for Statistical Computing (R C sources)

- Upstream: https://cran.r-project.org/ (R 4.1.2 is the reference
  baseline), The R Core Team. License: GPL (>= 2), i.e. GPL-2.0-or-later
  (https://www.r-project.org/Licenses/). That license permits distributing
  these ports as part of this GPL-3.0-only work.
- Local reference source: `third_party/R-4.1.2/`, `third_party/R-4.3.2/`,
  `third_party/R-src/`.
- Transcribed into (derivative work):
  - `src/main/java/qtlseq/rstats/RStats.java` - median / mad / quantile
    (type 7) from summary.c and quantile.R; `mean()` from real_mean()
    (the LDOUBLE two-pass residual form); `sum()` clamp.
  - `src/main/java/qtlseq/rmath/RRng.java` - Mersenne Twister init /
    tempering / fixup, rbits, R_unif_index, rbinom (BTPEC, nmath/rbinom.c),
    ProbSampleReplace, sample (RNG.c, random.c).
  - `src/main/java/qtlseq/rmath/RMath.java` - pnorm (pnorm_both,
    nmath/pnorm.c) and plnorm bounds (R 4.3.2 sources, unchanged in 4.1.2).
  - `src/main/java/qtlseq/rformat/RFormat.java` - format.c scientific() /
    EncodeReal0 path (as.character / write.csv semantics).
  - `src/main/java/qtlseq/rmath/RStrtod.java` - the decimal branch of
    R_strtod5 (src/main/util.c), the conversion behind as.numeric().
  - `src/main/java/qtlseq/util/RCharacterSort.java` - the `ssort2` shell sort
    and `incs` gap sequence from R 4.1.2 `src/main/sort.c`, retaining R's
    tie movement for character value sorting. The source header preserves
    upstream authors, copyright, URL and SHA256
    `8468ce93b45bb197c2d2cb7de1b814ae4d774b3cd1f1e7ee68505aa7b629edc1`.
    This is an attributed GPL adaptation, not a clean-room claim.
- Original work supporting R semantics (no R code): `rformat/X87.java`,
  the x87 80-bit arithmetic emulation used by the R-derived classes.

## 3. glibc (GNU C Library) - exp / log implementations

- Upstream: https://sourceware.org/git/glibc.git (Ubuntu 22.04 ships
  glibc 2.35). Copyright (C) 2018-2022 Free Software Foundation, Inc.
  (e_log.c / e_exp.c, Szabolcs Nagy's implementations). License:
  LGPL-2.1-or-later (https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html).
  The files carry no per-file exception; LGPL 2.1 §3 permits using such
  code under the GPL, which is how the port is distributed.
- Local reference source: `third_party/e_log.c`, `third_party/e_exp.c`
  and the extracted data tables.
- Transcribed into: `src/main/java/qtlseq/rmath/GlibcLogExp.java` - the
  instruction-level transcription of __ieee754_log_fma / __ieee754_exp
  that gives bit-identical log / exp against the WSL baseline.

## 4. Observed reference character collation data

- **No upstream locale table or comparator code is copied into this resource.**
  `src/main/resources/qtlseq/util/collation-c-utf8.bin.gz` records weights
  observed by probing R in the reference environment: `collation_table.sh`
  supplies strings and records sort orders, ties and comparison signs.
  `util/BaselineCollation.java` and the table format are original work.
- Earlier descriptions attributed these observations solely to glibc
  C.UTF-8. The actual R 4.1.2 character comparator uses **ICU 70.1 root**;
  `LC_ALL=C.UTF-8` alone does not identify the comparator implementation.
  This observed folded-token table remains in NaturalOrder, with its named
  residual boundaries. The separately bundled ICU4J library is credited in §11.

## 5. locfit (C library)

- Upstream: CRAN locfit 1.5-9.4, Catherine Loader (with Jiayang Sun and
  Andy Liaw). Copyright (c) 1996-2004 Catherine Loader, (c) 1996-2001
  Lucent Technologies. License: GPL (>= 2) per the package DESCRIPTION
  (GPL-2.0-or-later).
- Local reference source: `third_party/locfit-src/`, oracle build in
  `third_party/locfit-oracle/`.
- Transcribed into: `src/main/java/qtlseq/rmath/Locfit.java` - the A-tree
  growth (ev_atree.c), neighborhood selection (lf_nbhd.c), Newton
  iteration (max_nr / likereg), parametric component (startlf.c), and
  rectcell_interp prediction.

## 6. modeest (R package) - hsm

- Upstream: CRAN modeest 2.4.0 (mlv / hsm, the Robertson-Cryer half-sample
  mode), Paul Poncet. License: GPL-3 (GPL-3.0-only).
- Local reference source: `third_party/modeest-src/`.
- Transcribed into: `src/main/java/qtlseq/analysis/GFunctions.java` (hsm).

## 7. ggplot2 / scales / labeling (R packages) - axis ticks and layer geometry

- ggplot2 3.3.5 - MIT, Copyright (c) 2020 ggplot2 authors.
- scales 1.1.1 - MIT, Copyright (c) 2010-2016 Hadley Wickham.
- labeling 0.4.2 - MIT | Unlimited, Copyright (c) 2020 Justin Talbot.
- Transcribed into: `src/main/java/qtlseq/analysis/GgScales.java`
  (labeling::extended, scales' censor / label_number / format_genomic,
  training, breaks) and the stat_bin / stat_function geometry in
  `Plots.java`.
- MIT notice (applies to the three packages above):

  Permission is hereby granted, free of charge, to any person obtaining a
  copy of this software and associated documentation files (the
  "Software"), to deal in the Software without restriction, including
  without limitation the rights to use, copy, modify, merge, publish,
  distribute, sublicense, and/or sell copies of the Software, and to
  permit persons to whom the Software is furnished to do so, subject to
  the following conditions:

  The above copyright notice and this permission notice shall be included
  in all copies or substantial portions of the Software.

  THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
  IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
  FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL
  THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
  LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
  FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
  DEALINGS IN THE SOFTWARE.

## 8. gtools (R package) - not distributed

- gtools 3.9.2 (mixedsort / mixedorder by Gregory R. Warnes and
  contributors) is licensed GPL-2-only. An earlier revision of this
  project contained `util/MixedSort.java`, a transcription of
  `mixedsort.R`; it was removed because a GPL-2-only component cannot be
  combined with this GPL-3.0-only work.
- Its replacement, `util/NaturalOrder.java`, is a behavioural
  re-implementation written against a specification derived by black-box
  observation of the reference (verify/r/mixedorder_oracle.R and the
  probe scripts); no gtools source code is included. Caveat stated for
  the record: the author had read the gtools source while writing the
  earlier transcription, so this is not a certified clean-room
  development. The committed fixtures in `src/test/resources/naturalorder/`
  record the tested behaviour.
- gtools itself is still invoked by the verification scripts, as the test
  oracle, against the R installation of the reference environment.

## 9. Bundled runtime (jlink images)

No runtime is shipped in this source repository. The separately tested local
release image uses the exact pinned Ubuntu OpenJDK 11 JMODs/tools.
Actual `jdeps` roots and their complete module closure determine the image;
the earlier java.base-only assumption is no longer valid for bundled ICU.
Each included module's complete legal files and hashes are retained.
OpenJDK uses GPLv2 with the Classpath Exception and Assembly Exception where
applicable. Exact corresponding OpenJDK sources accompany the binary, with
signed Ubuntu source-index, package-version and `.dsc` hashes checked.
The default local Oracle JDK 11.0.16.1 is a development compiler, not a runtime
approved for redistribution. Build-info identifies actual vendor/modules,
source package and all runtime pins; see `docs/CORRESPONDING-SOURCE.md`.

## 10. Test-only and verification-only dependencies

- JUnit Jupiter 5.10.2 (EPL-2.0) - test scope, not shipped.
- The scripts under `verify/` run against the reference environment's R
  4.1.2 installation and its GPL-licensed packages (QTLseqr, modeest,
  vcfR, gtools, locfit) and MIT-licensed packages (ggplot2, scales,
  labeling, readr, vroom, tidyr, dplyr). They are verification tooling
  and are not part of the distributed artifact.

## 11. ICU4J 70.1 (bundled)

- Upstream: Unicode/ICU project, ICU release 70.1;
  Maven coordinate `com.ibm.icu:icu4j:70.1`.
- Original artifact URL:
  https://repo.maven.apache.org/maven2/com/ibm/icu/icu4j/70.1/icu4j-70.1.jar
- Original artifact SHA256:
  `2b4d8d4e098e86aa5f905ec81c46751d218b16afd3f7fc02b64f80dd20fffa20`.
  This pins the bytes; a publisher PGP signature was not verified.
- License: Unicode/ICU permissive terms, including the complete third-party
  notices bundled by upstream. The full 21,091-byte original `LICENSE` is
  copied verbatim to `docs/ICU-LICENSE`, retained as the shaded jar's root
  `LICENSE`, and supplied under `legal/icu4j-70.1/LICENSE` in the release.
  Its SHA256 is
  `861671f8c712aa046f8f5ac89239e6c33821636516c5d0cc8c4e1973085f27a6`.
  These upstream files retain their license; they are not relabeled as GPL.
- The original 5,227 file hashes are recorded in
  `verify/dependencies/icu4j-70.1.json`. Shading retains the 5,226 non-manifest
  files byte-for-byte, without relocation or minimization; only the original
  `META-INF/MANIFEST.MF` is replaced by the standalone application's manifest.
  Validation rejects unknown classes/resources and an external Class-Path.
- `util/ReferenceCharacterOrder.java` configures the frozen ICU root comparator;
  the separate R sorting adaptation is credited in §2. This change does not
  claim arbitrary ICU/Unicode/locale versions are interchangeable.
