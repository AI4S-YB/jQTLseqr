package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Explains only the upstream countSNPs_cpp out-of-bounds signature. Both
 * CSVs must have the same complete header and record widths; every other
 * field must be byte-identical. Within each chromosome the changed rows
 * must be a nonempty contiguous suffix, with finite integer counts j=r+1.
 * A classification is not a byte pass. Prints UB (exit 0) or REAL (exit 1).
 */
public final class CheckUbDiff {
    public static void main(String[] args) {
        try {
            if (args.length != 2) {
                throw new IllegalArgumentException("needs two CSV files");
            }
            requireSignature(Paths.get(args[0]), Paths.get(args[1]));
            System.out.println("UB");
        } catch (Exception e) {
            System.out.println("REAL (" + e.getMessage() + ")");
            System.exit(1);
        }
    }

    static void requireSignature(Path reference, Path java) throws Exception {
        String referenceText = Files.readString(reference, StandardCharsets.UTF_8);
        String javaText = Files.readString(java, StandardCharsets.UTF_8);
        List<String> referenceEndings = new ArrayList<>(), javaEndings = new ArrayList<>();
        List<List<String>> r = records(referenceText, referenceEndings);
        List<List<String>> j = records(javaText, javaEndings);
        if (!referenceEndings.equals(javaEndings)) {
            throw new IllegalArgumentException("record line endings differ");
        }
        if (r.size() < 2 || j.size() != r.size()) {
            throw new IllegalArgumentException("empty output or row count differs");
        }
        List<String> header = r.get(0);
        if (!header.equals(j.get(0))) {
            throw new IllegalArgumentException("header differs");
        }
        int counts = column(header, "nSNPs");
        int chromosomes = column(header, "CHROM");
        Set<String> changed = new HashSet<>();
        int differences = 0;
        for (int row = 1; row < r.size(); row++) {
            List<String> rr = r.get(row), jj = j.get(row);
            if (rr.size() != header.size() || jj.size() != header.size()) {
                throw new IllegalArgumentException("record width differs at row " + row);
            }
            String chromosome = rr.get(chromosomes);
            if (rr.equals(jj)) {
                if (changed.contains(chromosome)) {
                    throw new IllegalArgumentException("count differences are not a contiguous suffix of " + chromosome);
                }
                continue;
            }
            for (int col = 0; col < header.size(); col++) {
                if (col != counts && !rr.get(col).equals(jj.get(col))) {
                    throw new IllegalArgumentException("a non-count field differs at row " + row);
                }
            }
            double rn = Double.parseDouble(rr.get(counts));
            double jn = Double.parseDouble(jj.get(counts));
            if (!Double.isFinite(rn) || !Double.isFinite(jn) || rn < 0 || rn != Math.rint(rn)
                    || jn != Math.rint(jn) || jn != rn + 1) {
                throw new IllegalArgumentException("not the finite integer j=r+1 count signature at row " + row);
            }
            changed.add(chromosome);
            differences++;
        }
        if (differences == 0) {
            throw new IllegalArgumentException("no count differences");
        }
    }

    private static int column(List<String> header, String name) {
        int result = -1;
        for (int i = 0; i < header.size(); i++) {
            String field = header.get(i);
            if (field.equals(name) || field.equals("\"" + name + "\"")) {
                if (result >= 0) {
                    throw new IllegalArgumentException("duplicate " + name + " column");
                }
                result = i;
            }
        }
        if (result < 0) {
            throw new IllegalArgumentException("missing " + name + " column");
        }
        return result;
    }

    /** CSV-aware records retaining the lexical bytes of each field, including quoting. */
    static List<List<String>> records(String text) {
        return records(text, null);
    }

    /** Also retain the exact terminator of each record, excluding CR/LF inside quoted fields.
     * A caller-supplied list avoids a nested parser-result class: this classifier
     * must still compile into a single standalone CheckUbDiff.class artifact. */
    static List<List<String>> records(String text, List<String> recordEndings) {
        if (text.isEmpty()) {
            throw new IllegalArgumentException("empty CSV");
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        int start = 0;
        boolean quoted = false, closed = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        i++;
                    } else {
                        quoted = false;
                        closed = true;
                    }
                }
                continue;
            }
            if (c == '"') {
                if (i != start || closed) {
                    throw new IllegalArgumentException("malformed CSV quoting");
                }
                quoted = true;
            } else if (c == ',' || c == '\n' || c == '\r') {
                row.add(text.substring(start, i));
                closed = false;
                if (c != ',') {
                    String ending = String.valueOf(c);
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        ending = "\r\n";
                        i++;
                    }
                    if (recordEndings != null) {
                        recordEndings.add(ending);
                    }
                    rows.add(row);
                    row = new ArrayList<>();
                }
                start = i + 1;
            } else if (closed) {
                throw new IllegalArgumentException("characters after a quoted CSV field");
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("unterminated CSV field");
        }
        if (start != text.length() || !row.isEmpty()) {
            throw new IllegalArgumentException("truncated CSV record (missing final newline)");
        }
        return rows;
    }

    private CheckUbDiff() {
    }
}
