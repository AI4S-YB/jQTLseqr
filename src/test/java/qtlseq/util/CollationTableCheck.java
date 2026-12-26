package qtlseq.util;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Dev check: the table-driven comparator must reproduce the reference's
 * order of every folded single character, ties included (dump written by
 * verify/r/collation_extract.R: characters in the reference's rank order,
 * input having been ascending code points, plus a tied-with-previous flag).
 *
 * The dump is already sorted for the reference; a correct comparator is a
 * stable sort that leaves it in place (its ties are in ascending code point
 * order, which is what a stable sort of the same input produces here).
 *
 * Usage: CollationTableCheck ORDER_TXT [SHOW] [RESIDUAL_TXT]
 * RESIDUAL_TXT, when given, lists code points (hex, one per line) whose
 * order is a documented residual; mismatches on them are not counted.
 */
public final class CollationTableCheck {
    public static void main(String[] args) throws IOException {
        List<String> lines = Files.readAllLines(Paths.get(args[0]), StandardCharsets.UTF_8);
        int show = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        java.util.Set<Integer> residual = new java.util.HashSet<>();
        if (args.length > 2) {
            for (String l : Files.readAllLines(Paths.get(args[2]), StandardCharsets.UTF_8)) {
                if (!l.trim().isEmpty() && !l.startsWith("#")) {
                    residual.add(Integer.parseUnsignedInt(l.trim(), 16));
                }
            }
        }
        int n = lines.size();
        String[] folded = new String[n];
        int[] cp = new int[n];
        boolean[] tied = new boolean[n];
        for (int i = 0; i < n; i++) {
            String[] p = lines.get(i).split("\t");
            cp[i] = Integer.parseUnsignedInt(p[0], 16);
            folded[i] = decode(p[1]);
            tied[i] = p.length > 2 && p[2].equals("1");
        }
        BaselineCollation col = BaselineCollation.getInstance();
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
        }
        long t0 = System.nanoTime();
        Arrays.sort(idx, Comparator.<Integer, String>comparing(i -> folded[i], col::compareFolded));
        long t1 = System.nanoTime();
        int mism = 0;
        int tieBad = 0;
        int residualHits = 0;
        List<Integer> bad = new ArrayList<>();
        for (int r = 0; r < n; r++) {
            if (idx[r] != r && !(residual.contains(cp[idx[r]]) || residual.contains(cp[r]))) {
                mism++;
                bad.add(cp[idx[r]]);
                bad.add(cp[r]);
                if (bad.size() <= 2 * show) {
                    System.out.printf("ORDER rank %d: got U+%04X expected U+%04X%n", r, cp[idx[r]], cp[r]);
                }
            }
            if (r > 0) {
                int c = col.compareFolded(folded[r - 1], folded[r]);
                if ((c == 0) != tied[r] || c > 0) {
                    if (!(residual.contains(cp[r - 1]) || residual.contains(cp[r]))) {
                        tieBad++;
                        bad.add(cp[r - 1]);
                        bad.add(cp[r]);
                        if (tieBad <= show) {
                            System.out.printf("TIE rank %d: cmp=%d tied=%b between U+%04X and U+%04X%n", r,
                                    c, tied[r], cp[r - 1], cp[r]);
                        }
                    } else {
                        residualHits++;
                    }
                }
            }
        }
        java.util.Collections.sort(bad);
        StringBuilder sb = new StringBuilder("RESIDUAL_CPS");
        for (int c : new java.util.TreeSet<>(bad)) {
            sb.append(String.format(" %04X", c));
        }
        System.out.println(sb);
        System.out.printf("COLLATION_TABLE chars=%d order_mismatches=%d tie_errors=%d residual_listed=%d%n",
                n, mism, tieBad, residualHits);
        if (mism != 0 || tieBad != 0) {
            System.exit(1);
        }
    }

    static String decode(String hex) {
        if (hex.equals("-")) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String h : hex.split("\\.")) {
            sb.appendCodePoint(Integer.parseUnsignedInt(h, 16));
        }
        return sb.toString();
    }

    private CollationTableCheck() {
    }
}
