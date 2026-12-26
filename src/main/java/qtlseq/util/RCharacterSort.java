package qtlseq.util;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Java adaptation of R 4.1.2 src/main/sort.c, ssort2 and incs.
 * Copyright (C) 1998-2020 The R Core Team;
 * Copyright (C) 1995, 1996 Robert Gentleman and Ross Ihaka;
 * Copyright (C) 2004 The R Foundation.
 * R original: GPL-2.0-or-later. This adaptation selects GPL version 3.
 * Source: https://svn.r-project.org/R/tags/R-4-1-2/src/main/sort.c
 * Source SHA-256: 8468ce93b45bb197c2d2cb7de1b814ae4d774b3cd1f1e7ee68505aa7b629edc1
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** R's unnamed character value sort; unlike order(), its collation ties are unstable. */
final class RCharacterSort {
    private static final int[] GAPS = {
        1073790977, 268460033, 67121153, 16783361, 4197377, 1050113,
        262913, 65921, 16577, 4193, 1073, 281, 77, 23, 8, 1
    };

    static List<String> sorted(List<String> input, Comparator<String> compare,
            boolean decreasing, boolean retainMissing) {
        List<String> present = new ArrayList<>(input.size());
        int missing = 0;
        for (String s : input) {
            if (s == null) { missing++; } else { present.add(s); }
        }
        String[] x = present.toArray(new String[0]);
        // sort.int strips NA first, affecting both the gap choice and tie movement.
        for (int h : GAPS) {
            if (h > x.length) { continue; }
            for (int i = h; i < x.length; i++) {
                String v = x[i];
                int j = i;
                while (j >= h) {
                    int c = compare.compare(x[j - h], v);
                    if (decreasing ? c >= 0 : c <= 0) { break; }
                    x[j] = x[j - h];
                    j -= h;
                }
                x[j] = v;
            }
        }
        List<String> result = new ArrayList<>(Arrays.asList(x));
        if (retainMissing) {
            for (int i = 0; i < missing; i++) { result.add(null); }
        }
        return result;
    }

    private RCharacterSort() { }
}
