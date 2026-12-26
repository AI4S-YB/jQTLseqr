# SBOM - qtlseq-java 0.7.5.2-java.1

This Java patch still targets upstream QTLseqr **0.7.5.2**. The new
`qtlseq/analysis/AnalysisChecks.java` is project code, not a new dependency.
The scientific comparison uses R, Python and a separately supplied Yang2013data
table for verification only; none is a bundled runtime dependency. See
`CITATION.cff` for citation metadata and [validation](docs/validation.md)
for the reference results. Paths to local upstream checkouts and runtime images
refer to the development environment, not to content in this source distribution.

Software bill of materials. Project license: **GPL-3.0-only** (see
THIRD-PARTY-NOTICES.md §0 for why it cannot be "or-later" or GPL-2).
Maven runtime dependency: **com.ibm.icu:icu4j:70.1**, shaded into the
standalone jar without minimization or relocation. JUnit 5 is test-scope only.
The embedded/transcribed components are described in THIRD-PARTY-NOTICES.md;
this inventory distinguishes bundled third-party bytes from project Java
adaptations. Project source files under `src/main/java` carry an
`SPDX-License-Identifier: GPL-3.0-only` header; ICU retains its upstream license.

## Build inputs

| Component | Version / commit | License | Role |
|---|---|---|---|
| JDK (build) | Oracle 11.0.16.1 / Ubuntu OpenJDK 11.0.33.1 | Oracle OTN (not bundled) / GPLv2+CE | Windows compile / Linux jlink |
| Maven + plugins | 3.9.3 / compiler 3.13.0, surefire 3.2.5, shade 3.6.1, dependency 3.8.1, antrun 3.1.0 | Apache-2.0 | build; exact artifact checksum and reproducible shading |
| JUnit Jupiter | 5.10.2 | EPL-2.0 | test-only, not shipped |

## Bundled runtime dependency

| Component | Artifact | License / notices | Pin and retained files |
|---|---|---|---|
| ICU4J | `com.ibm.icu:icu4j:70.1` | Unicode/ICU permissive terms plus bundled third-party notices; exact full text in `docs/ICU-LICENSE` | original SHA256 `2b4d8d4e098e86aa5f905ec81c46751d218b16afd3f7fc02b64f80dd20fffa20`; 5,227 original file hashes in `verify/dependencies/icu4j-70.1.json`; 5,226 retained byte-identical files, original manifest merged |

The upstream jar is 13,708,936 bytes; it contains no native binaries and has no
transitive runtime dependencies. Its root `LICENSE` is retained byte-for-byte
(SHA256 `861671f8c712aa046f8f5ac89239e6c33821636516c5d0cc8c4e1973085f27a6`),
including all bundled notices, with a package copy under `legal/icu4j-70.1/`.
The artifact SHA is a content pin; a publisher PGP signature was **not** verified.
ICU4J models the frozen R ICU 70.1 root comparator. `ReferenceCharacterOrder`
freezes the actual configuration; `RCharacterSort` separately adapts R sorting.

## Embedded (transcribed) components

| Component | Files | Upstream license | Source snapshot |
|---|---|---|---|
| QTLseqr 0.7.5.2 (Ben Nathan Mansfeld) | qtlseq/analysis/{GFunctions,QtlTable,TakagiSim,ImportFilter,ImportVcf,Plots}.java | GPL-3.0-only | upstream/ @5e76137 |
| R 4.1.2 (The R Core Team) | rstats/RStats.java, rmath/{RRng,RMath,RStrtod}.java, rformat/RFormat.java, util/RCharacterSort.java | GPL-2.0-or-later (distributed here under GPL-3.0-only) | named upstream files/version/URL/hash in source headers; original development references third_party/R-4.1.2, R-4.3.2 |
| glibc 2.35 e_log / e_exp (FSF) | rmath/GlibcLogExp.java | LGPL-2.1-or-later, no per-file exception (used under the GPL per LGPL 2.1 §3) | third_party/e_{log,exp}*.c |
| Frozen R C.UTF-8 collation probes (behaviour record only, no upstream table/code) | util/BaselineCollation.java, resources/qtlseq/util/collation-c-utf8.bin.gz | table/comparator are original work; actual R comparator is ICU 70.1 root, not inferred from libc locale | generated from R collation probes; preserved NaturalOrder folded-token path |
| locfit 1.5-9.4 (Catherine Loader; Lucent Technologies) | rmath/Locfit.java | GPL-(>=2) (distributed here under GPL-3.0-only) | third_party/locfit-src |
| modeest 2.4.0 hsm (Paul Poncet) | analysis/GFunctions.java (hsm) | GPL-3.0-only | third_party/modeest-src |
| ggplot2 3.3.5, scales 1.1.1, labeling 0.4.2 | analysis/GgScales.java, Plots.java (geometry) | MIT (MIT \| Unlimited for labeling); notice in THIRD-PARTY-NOTICES §7 | WSL-installed packages |

## Behaviour-only references (no code transcribed)

| Component | Version | License | Reproduced in |
|---|---|---|---|
| vcfR | 1.16.0 | GPL-3 | ImportVcf (genotype field parsing) |
| readr / vroom | 2.1.2 / 1.5.7 | MIT | io/TableReader.java (read_tsv / read_delim parsing) |
| dplyr | 1.0.8 | MIT | grouping and column order in analysis/ |
| base R write.csv / write.table | 4.1.2 | GPL-2.0-or-later | io/CsvWriter.java |
| gtools mixedsort (reference of NaturalOrder) | 3.9.2 | GPL-2-only | util/NaturalOrder.java is a behavioural re-implementation; gtools code is **not** included (THIRD-PARTY-NOTICES §8) |

## Generated data

| Resource | Produced by | Content |
|---|---|---|
| src/main/resources/qtlseq/util/collation-c-utf8.bin.gz | R probes + Python | character order, fold mapping and multi-level weights observed on the reference locale |

## Redistribution gates

1. jlink runtime images must be built from an OpenJDK build
   (`QTLSEQ_JDK=/usr/lib/jvm/java-11-openjdk-amd64`); the dev-machine
   Oracle JDK images are not redistributable.
2. The GPL-2-only gtools transcription was removed; NaturalOrder.java carries
   no gtools code. The development-history caveat in NOTICES §8 remains.
3. Shaded ICU entries/license must match the independently pinned artifact
   inventory. Source/cache substitution or arbitrary extra classes fail closed.
4. Runtime modules are actual `jdeps` roots plus their complete pinned JMOD
   closure, with every included module's legal files. The old java.base-only
   packaging assumption does not apply to the ICU fat jar.
5. Corresponding project and pinned OpenJDK sources accompany local release
   binaries; the exact source-index/package authentication is in build-info.
   Final package validation, not this inventory alone, establishes signoff.
