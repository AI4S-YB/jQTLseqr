package qtlseq.io;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Column-oriented table used by the port.
 */

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A minimal column-oriented data frame mirroring the R data.frame semantics
 * that QTLseqr relies on: typed columns (character / integer / double),
 * per-value NA, factor levels kept for CHROM, and R-style integer arithmetic.
 */
public final class DataFrame {
    public enum Type { STRING, INT, DOUBLE }

    public static final class Column {
        public final Type type;
        public String[] strings;
        public int[] ints;
        public double[] doubles;
        /** na[i] == true marks R's NA for the column's type (for doubles this
         *  is NA_real_, distinct from NaN). */
        public boolean[] na;
        /** Factor level order (R factor(CHROM, levels=mixedsort(...))); null when not a factor. */
        public String[] levels;

        public Column(Type type, int n) {
            this.type = type;
            this.strings = type == Type.STRING ? new String[n] : null;
            this.ints = type == Type.INT ? new int[n] : null;
            this.doubles = type == Type.DOUBLE ? new double[n] : null;
            this.na = new boolean[n];
        }

        public Column(Type type, String[] s, int[] i, double[] d, boolean[] na) {
            this.type = type;
            this.strings = s;
            this.ints = i;
            this.doubles = d;
            this.na = na;
        }

        public int length() {
            return na.length;
        }

        public Column withLevels(String[] levels) {
            Column c = new Column(type, strings, ints, doubles, na);
            c.levels = levels;
            return c;
        }

        public Column copyRows(int[] idx) {
            int n = idx.length;
            Column c = new Column(type, n);
            for (int r = 0; r < n; r++) {
                int s = idx[r];
                c.na[r] = na[s];
                if (strings != null) c.strings[r] = strings[s];
                if (ints != null) c.ints[r] = ints[s];
                if (doubles != null) c.doubles[r] = doubles[s];
            }
            c.levels = levels;
            return c;
        }
    }

    private final LinkedHashMap<String, Column> columns = new LinkedHashMap<>();
    private int nrow;

    public DataFrame(int nrow) {
        this.nrow = nrow;
    }

    public int nrow() {
        return nrow;
    }

    public int ncol() {
        return columns.size();
    }

    public List<String> names() {
        return new ArrayList<>(columns.keySet());
    }

    public boolean has(String name) {
        return columns.containsKey(name);
    }

    public Column col(String name) {
        Column c = columns.get(name);
        if (c == null) {
            throw new QtlseqMissingColumn(name);
        }
        return c;
    }

    public Column colOrNull(String name) {
        return columns.get(name);
    }

    public void put(String name, Column c) {
        if (c.length() != nrow) {
            throw new IllegalStateException("column length mismatch for " + name);
        }
        columns.put(name, c);
    }

    public void putDouble(String name, double[] v) {
        Column c = new Column(Type.DOUBLE, nrow);
        c.doubles = v;
        put(name, c);
    }

    public void putInt(String name, int[] v) {
        Column c = new Column(Type.INT, nrow);
        c.ints = v;
        put(name, c);
    }

    /** dplyr::select-style column reorder/keep by names (no drops by name used in the pipeline). */
    public DataFrame select(List<String> order) {
        DataFrame out = new DataFrame(nrow);
        for (String name : order) {
            out.put(name, columns.get(name));
        }
        return out;
    }

    public DataFrame subsetRows(int[] idx) {
        DataFrame out = new DataFrame(idx.length);
        for (Map.Entry<String, Column> e : columns.entrySet()) {
            out.put(e.getKey(), e.getValue().copyRows(idx));
        }
        return out;
    }

    /** Distinct values of a string column in order of first appearance. */
    public static List<String> distinctInOrder(Column c) {
        LinkedHashMap<String, Boolean> seen = new LinkedHashMap<>();
        for (int i = 0; i < c.length(); i++) {
            if (!c.na[i]) {
                seen.putIfAbsent(c.strings[i], Boolean.TRUE);
            }
        }
        return new ArrayList<>(seen.keySet());
    }

    /**
     * Single-pass grouping: row indices per distinct string value, in
     * first-appearance order, each group's indices ascending. This matches
     * dplyr::group_by(CHROM) iteration order. One shared map carries
     * (count, cursor) per key; both scans stay allocation-light.
     */
    public static Map<String, int[]> groupIndicesByString(Column c) {
        // single pass with growable buffers: same insertion-ordered groups and
        // the same ascending index arrays as the previous three-pass version
        int n = c.length();
        LinkedHashMap<String, int[]> groups = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            String key = c.na[i] ? null : c.strings[i];
            int[] g = groups.get(key);
            if (g == null) {
                groups.put(key, new int[]{1, i}); // g[0] = fill count, g[1..] = indices
            } else {
                int k = g[0] + 1; // g[0] = filled count so far
                if (k >= g.length) {
                    int[] ng = new int[g.length * 2];
                    System.arraycopy(g, 1, ng, 1, g[0]);
                    groups.put(key, ng);
                    g = ng;
                }
                g[0] = k;
                g[k] = i;
            }
        }
        for (Map.Entry<String, int[]> e : groups.entrySet()) {
            int[] g = e.getValue();
            e.setValue(java.util.Arrays.copyOfRange(g, 1, g[0] + 1));
        }
        return groups;
    }

    public static final class QtlseqMissingColumn extends RuntimeException {
        public QtlseqMissingColumn(String name) {
            super(name);
        }
    }
}
