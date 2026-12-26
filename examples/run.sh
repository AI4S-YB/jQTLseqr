#!/bin/sh
# Synthetic positive control: one high-frequency region on Chr3.
set -eu
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd -P)
cd "$root"
test -f target/qtlseq.jar || { printf '%s\n' 'Build first: mvn package' >&2; exit 1; }
out=$(mktemp -d target/example.XXXXXXXX)
run() { sh ./qtlseq "$@"; }
run import --gatk examples/gatk_qtl.table --high S1 --low S2 --internal "$out/raw.tsv"
run filter --in "$out/raw.tsv" --ref-allele-freq 0.2 --min-total-depth 20 \
    --max-total-depth 100 --min-sample-depth 10 --min-gq 30 --internal "$out/filtered.tsv"
run gprime --in "$out/filtered.tsv" --window-size 1000000 --outlier-filter deltaSNP \
    --filter-threshold 0.1 --count-policy bounded --strict --internal "$out/g.tsv" --out "$out/gprime.csv"
run qtlseq --in "$out/filtered.tsv" --window-size 1000000 --bulk-size 30 --pop-struc F2 \
    --replications 10000 --seed 7 --intervals 95,99 --count-policy bounded --strict \
    --internal "$out/q.tsv" --out "$out/qtlseq.csv"
run table --in "$out/g.tsv" --method Gprime --alpha 0.05 --strict --out "$out/QTL_Gprime.csv"
run table --in "$out/q.tsv" --method QTLseq --interval 99 --strict --out "$out/QTL_QTLseq.csv"
run plot-qtl-stats --in "$out/q.tsv" --var deltaSNP --intervals --equal-chroms --out "$out/delta.svg"
printf 'Results: %s/%s\n' "$root" "$out"
