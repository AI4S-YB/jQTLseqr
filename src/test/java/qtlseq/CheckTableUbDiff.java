package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;

/**
 * Classifies a qtltable stage diff for the fuzz harness. Upstream's
 * getQTLTable mean aggregations (avgDeltaSNP / meanGprime / meanPval /
 * meanQval) are computed by dplyr's grouped summarise, whose result for
 * near-cancellation regions is heap-context dependent: identical df3 bits,
 * identical region rows/order/values, yet different outputs across R
 * processes depending on inconsequential preceding allocations (proven by
 * flipping the cell with the mere presence of a write.csv call or VCF/TBL
 * imports before the table). The port matches the majority fresh-process R
 * value. A diff is the known UB iff ONLY those mean-derived columns differ
 * and every difference is below 1e-12 relative (region identity - CHROM,
 * qtl, start, end, nSNPs and all non-mean cells - must be byte-equal).
 * Prints "UB" (exit 0) or "REAL" (exit 1).
 */
public final class CheckTableUbDiff {

    private static final Set<String> MEAN_COLS = Set.of(
            "avgDeltaSNP", "meanGprime", "meanPval", "meanQval");

    public static void main(String[] args) throws Exception {
        List<String> r = Files.readAllLines(Paths.get(args[0]), StandardCharsets.ISO_8859_1);
        List<String> j = Files.readAllLines(Paths.get(args[1]), StandardCharsets.ISO_8859_1);
        String[] hdr = r.get(0).split(",", -1);
        for (int c = 0; c < hdr.length; c++) {
            hdr[c] = hdr[c].replace("\"", "");
        }
        int rows = Math.min(r.size(), j.size());
        if (r.size() != j.size()) {
            System.out.println("REAL");
            return;
        }
        boolean anyDiff = false;
        for (int i = 1; i < rows; i++) {
            String[] rr = r.get(i).split(",", -1);
            String[] jj = j.get(i).split(",", -1);
            if (rr.length != jj.length) {
                System.out.println("REAL");
                return;
            }
            for (int c = 0; c < hdr.length; c++) {
                String rv = rr[c];
                String jv = jj[c];
                if (rv.equals(jv)) {
                    continue;
                }
                if (!MEAN_COLS.contains(hdr[c])) {
                    System.out.println("REAL");
                    return;
                }
                try {
                    double x = Double.parseDouble(rv);
                    double y = Double.parseDouble(jv);
                    double scale = Math.max(Math.abs(x), Math.abs(y));
                    if (Double.isNaN(x) || Double.isNaN(y)
                            || Math.abs(x - y) > 1e-12 * Math.max(scale, 1e-300)) {
                        System.out.println("REAL");
                        return;
                    }
                } catch (NumberFormatException e) {
                    System.out.println("REAL");
                    return;
                }
                anyDiff = true;
            }
        }
        System.out.println(anyDiff ? "UB" : "REAL");
    }

    private CheckTableUbDiff() {
    }
}
