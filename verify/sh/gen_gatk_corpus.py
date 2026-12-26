# Generate synthetic GATK VariantsToTable-style corpora (deterministic).
# Usage: python3 gen_gatk_corpus.py OUTDIR
import os
import random
import sys

outdir = sys.argv[1] if len(sys.argv) > 1 else "."
os.makedirs(outdir, exist_ok=True)

CHROMS = ["Chr1", "Chr2", "Chr3", "Chr10"]


def make_table(path, seed, n_per_chrom, qtl_chrom=None, qtl_pos=None):
    rng = random.Random(seed)
    with open(path, "w", newline="\n") as f:
        f.write("CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS1.GQ\tS2.AD\tS2.DP\tS2.GQ\n")
        for ci, chrom in enumerate(CHROMS):
            positions = sorted(rng.sample(range(1, 2_000_000), n_per_chrom))
            for pos in positions:
                # deltaSNP signal on the QTL window
                shift = 0.0
                if qtl_chrom == chrom and qtl_pos[0] <= pos <= qtl_pos[1]:
                    shift = 0.35
                # bulk allele depths from binomial-ish draws
                ref1 = rng.randint(2, 20)
                ref2 = rng.randint(2, 20)
                # high bulk enriched for ALT in the QTL
                alt1 = max(0, min(30, int(rng.gauss(10 - 8 * shift, 4))))
                alt2 = max(0, min(30, int(rng.gauss(10 + 8 * shift, 4))))
                dp1 = ref1 + alt1
                dp2 = ref2 + alt2
                gq1 = rng.randint(20, 99)
                gq2 = rng.randint(20, 99)
                f.write(f"{chrom}\t{pos}\tA\tG\t{ref1},{alt1}\t{dp1}\t{gq1}\t"
                        f"{ref2},{alt2}\t{dp2}\t{gq2}\n")


# main corpus: 4 chroms x 600 SNPs, a QTL window on Chr2
make_table(os.path.join(outdir, "gatk_main.table"), seed=101,
           n_per_chrom=600, qtl_chrom="Chr2", qtl_pos=(800_000, 1_200_000))
# small corpus
make_table(os.path.join(outdir, "gatk_small.table"), seed=202,
           n_per_chrom=40, qtl_chrom="Chr1", qtl_pos=(100_000, 400_000))


def make_strong_qtl_table(path, seed):
    """A corpus whose QTL tables are not empty: one strong, wide QTL on
    Chr3 (alt allele near 90 % in S1, 10 % in S2, dense SNPs, high depth)
    against a noisy background, so that getQTLTable reports regions with
    both methods."""
    rng = random.Random(seed)
    with open(path, "w", newline="\n") as f:
        f.write("CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS1.GQ\tS2.AD\tS2.DP\tS2.GQ\n")
        for chrom, n in (("Chr1", 500), ("Chr2", 500), ("Chr3", 900), ("Chr5", 500)):
            in_qtl = chrom == "Chr3"
            positions = sorted(rng.sample(range(1, 4_000_000), n))
            if in_qtl:
                # three quarters of the chromosome's SNPs inside the QTL window
                inside = sorted(rng.sample(range(1_600_000, 2_600_000), 3 * n // 4))
                outside = [p for p in positions if p < 1_500_000 or p > 2_700_000]
                positions = sorted(inside + outside[:n - len(inside)])
            for pos in positions:
                qtl = in_qtl and 1_600_000 <= pos <= 2_600_000
                dp1 = rng.randint(15, 45)
                dp2 = rng.randint(15, 45)
                p1, p2 = (0.9, 0.1) if qtl else (0.5, 0.5)
                alt1 = sum(rng.random() < p1 for _ in range(dp1))
                alt2 = sum(rng.random() < p2 for _ in range(dp2))
                gq1 = rng.randint(60, 99)
                gq2 = rng.randint(60, 99)
                f.write(f"{chrom}\t{pos}\tA\tG\t{dp1 - alt1},{alt1}\t{dp1}\t{gq1}\t"
                        f"{dp2 - alt2},{alt2}\t{dp2}\t{gq2}\n")


# non-empty QTL tables: the main corpus's tables come out empty (weak QTL),
# which verifies only their headers
make_strong_qtl_table(os.path.join(outdir, "gatk_qtl.table"), seed=303)
print("GATK_CORPUS_DONE")
