package qtlseq.io;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Table reader reproducing readr::read_tsv / read_delim parsing as observed
 * on the reference environment (readr 2.1.2 / vroom 1.5.7, MIT); no readr or
 * vroom source code was copied.
 */

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reader mirroring readr::read_tsv / read_delim as used by QTLseqr:
 * first-line header, explicit col_types for some columns, type guessing
 * (guess_max = 10000) for the rest, NA strings {"", "NA"}.
 *
 * Parsing failures turn the value into NA and are counted as "problems"
 * (readr prints a warning block at the end; the exact wording of that block
 * is listed in the README divergence notes when triggered).
 */
public final class TableReader {

    public enum ColType { STRING, INT, DOUBLE, LOGICAL }

    private static final Pattern INT_RE = Pattern.compile("^[+-]?[0-9]+$");
    private static final Pattern DOUBLE_RE =
            Pattern.compile("^[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?$");
    private static final Pattern INF_RE = Pattern.compile("^[+-]?Inf(inity)?$");
    private static final Pattern LOGICAL_RE = Pattern.compile("^(TRUE|FALSE|T|F|true|false|t|f)$");

    /** Fast scanner identical to INT_RE's language: ^[+-]?[0-9]+$. */

    /** readr's integer-NA sentinel: "-2147483648" parses to NA under
     * col_integer and fails the integer type guess (falls to double). */
    private static boolean isIntMinLiteral(String v) {
        return v.length() == 11 && v.charAt(0) == '-'
                && v.regionMatches(1, "2147483648", 0, 10);
    }

    private static boolean isIntFast(String v) {
        int n = v.length();
        int i = 0;
        if (i < n && (v.charAt(i) == '+' || v.charAt(i) == '-')) {
            i++;
        }
        if (i >= n) {
            return false;
        }
        for (; i < n; i++) {
            char c = v.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /** readr's integer guess requires a representable, non-NA R integer,
     * not merely a token matching the integer regular expression. */
    private static boolean isGuessableInteger(String value) {
        if (!isIntFast(value)) {
            return false;
        }
        try {
            return Integer.parseInt(value) != Integer.MIN_VALUE;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Fast scanner identical to DOUBLE_RE's language:
     * ^[+-]?([0-9]+(\.[0-9]*)?|\.[0-9]+)([eE][+-]?[0-9]+)?$
     */
    private static boolean isDoubleFast(String v) {
        int n = v.length();
        int i = 0;
        if (i < n && (v.charAt(i) == '+' || v.charAt(i) == '-')) {
            i++;
        }
        boolean mantissaDigits = false;
        while (i < n && v.charAt(i) >= '0' && v.charAt(i) <= '9') {
            i++;
            mantissaDigits = true;
        }
        if (i < n && v.charAt(i) == '.') {
            i++;
            while (i < n && v.charAt(i) >= '0' && v.charAt(i) <= '9') {
                i++;
                mantissaDigits = true;
            }
        }
        if (!mantissaDigits) {
            return false;
        }
        if (i < n && (v.charAt(i) == 'e' || v.charAt(i) == 'E')) {
            i++;
            if (i < n && (v.charAt(i) == '+' || v.charAt(i) == '-')) {
                i++;
            }
            boolean expDigits = false;
            while (i < n && v.charAt(i) >= '0' && v.charAt(i) <= '9') {
                i++;
                expDigits = true;
            }
            if (!expDigits) {
                return false;
            }
        }
        return i == n;
    }

    /** Result of a field split mirroring vroom's quoting handling. */
    private static List<String> splitLine(String line, char delim) {
        List<String> out = new ArrayList<>();
        splitInto(line, delim, out);
        return out;
    }

    /** splitLine variant appending into a caller-owned list. */
    private static void splitInto(String line, char delim, List<String> out) {
        out.clear();
        // fast path: no quotes anywhere -> plain scan
        if (line.indexOf('"') < 0) {
            int start = 0;
            int idx;
            while ((idx = line.indexOf(delim, start)) >= 0) {
                out.add(line.substring(start, idx));
                start = idx + 1;
            }
            out.add(line.substring(start));
            return;
        }
        StringBuilder cur = new StringBuilder(32);
        boolean inQuotes = false;
        boolean quoted = false;
        int i = 0;
        int n = line.length();
        while (i < n) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i += 2;
                        continue;
                    }
                    inQuotes = false;
                    i++;
                    continue;
                }
                cur.append(c);
                i++;
                continue;
            }
            if (c == '"' && cur.length() == 0 && !quoted) {
                inQuotes = true;
                quoted = true;
                i++;
                continue;
            }
            if (c == delim) {
                out.add(cur.toString());
                cur.setLength(0);
                quoted = false;
                i++;
                continue;
            }
            cur.append(c);
            i++;
        }
        out.add(cur.toString());
    }

    public static final class Parsed {
        public final DataFrame df;
        public final int problems;

        Parsed(DataFrame df, int problems) {
            this.df = df;
            this.problems = problems;
        }
    }

    /**
     * @param explicitTypes column name -> type for columns with explicit col_types
     * @param delim         '\t' for read_tsv, other chars for read_delim
     * @param guessMax      number of rows used for guessing (10000)
     *
     * Single-pass row-major parse: lines are kept raw, types are guessed by
     * splitting only the first guessMax lines, then every line is split once
     * into a reused field list and written straight into the typed columns.
     */
    public static Parsed read(Path file, char delim, Map<String, ColType> explicitTypes, int guessMax)
            throws IOException {
        // RFC4180-style record scan: a quoted field may contain the record
        // delimiter AND newlines - a physical-line reader splits one record
        // into two rows. The scanner mirrors splitInto's field rules
        // (a quote opens a quoted field only at field start; "" escapes).
        byte[] bytes = java.nio.file.Files.readAllBytes(file);
        String text = new String(bytes, StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        StringBuilder rec = new StringBuilder(128);
        boolean inQuotes = false;
        boolean fieldStart = true; // at record start or right after a delimiter
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        // escaped quote: keep BOTH characters - splitInto
                        // re-parses the raw record and applies its own
                        // unescaping
                        rec.append(c);
                        rec.append(text.charAt(i + 1));
                        i++;
                    } else {
                        inQuotes = false;
                        rec.append(c);
                    }
                } else {
                    rec.append(c);
                }
                continue;
            }
            if (c == '"' && fieldStart) {
                inQuotes = true;
                rec.append(c);
                fieldStart = false;
                continue;
            }
            if (c == '\n') {
                // strip the CR of a CRLF terminator (never a quoted CR)
                if (rec.length() > 0 && rec.charAt(rec.length() - 1) == '\r') {
                    rec.setLength(rec.length() - 1);
                }
                lines.add(rec.toString());
                rec.setLength(0);
                fieldStart = true;
                continue;
            }
            if (c == delim) {
                fieldStart = true;
            } else if (c != '\r') {
                fieldStart = false;
            }
            rec.append(c);
        }
        if (rec.length() > 0) {
            lines.add(rec.toString()); // final record without newline
        }
        if (!lines.isEmpty()) {
            // Decode once as UTF-8; a BOM is one character, not three bytes
            // transported inside a Java string.
            String first = lines.get(0);
            if (first.startsWith("\uFEFF")) {
                lines.set(0, first.substring(1));
            }
        }
        // readr drops a final line that lacks the terminating newline AND is
        // short (fewer fields than the header) - a truncated writer artifact
        boolean endsWithNewline = false;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file.toFile(), "r")) {
            long len = raf.length();
            if (len > 0) {
                raf.seek(len - 1);
                int last = raf.read();
                endsWithNewline = last == 0x0A || last == 0x0D;
            }
        } catch (java.io.IOException ignore) {
            endsWithNewline = true;
        }
        List<String> raw = new ArrayList<>();
        List<String> header = null;

        for (String line : lines) {
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (header == null) {
                header = splitLine(line, delim);
                // vroom/readr name repair: EVERY occurrence of a name that
                // appears more than once becomes name...<column position>
                // (EXTRA,EXTRA -> EXTRA...3,EXTRA...4); an empty name gets
                // ...<position>. Unique names are untouched.
                java.util.Map<String, Integer> seen = new java.util.HashMap<>();
                for (String h : header) {
                    seen.merge(h, 1, Integer::sum);
                }
                for (int c = 0; c < header.size(); c++) {
                    String h = header.get(c);
                    if (h.isEmpty()) {
                        header.set(c, "..." + (c + 1));
                    } else if (seen.get(h) > 1) {
                        header.set(c, h + "..." + (c + 1));
                    }
                }
                continue;
            }
            if (line.isEmpty()) {
                continue; // vroom skips blank lines
            }
            raw.add(line);
        }
        if (!endsWithNewline && !raw.isEmpty()
                && splitLine(raw.get(raw.size() - 1), delim).size() < header.size()) {
            raw.remove(raw.size() - 1); // truncated writer artifact, readr drops it
        }
        if (header == null) {
            throw new QtlseqCliError("file has no header: " + file);
        }

        int ncol = header.size();
        int nrow = raw.size();

        // assign types: explicit first, then guess over first guessMax lines
        ColType[] types = new ColType[ncol];
        for (int c = 0; c < ncol; c++) {
            types[c] = explicitTypes.get(header.get(c)); // null -> guess
        }
        int guessRows = Math.min(nrow, guessMax);
        guessColumns(raw, types, guessRows, delim, ncol);

        // allocate typed columns
        DataFrame df = new DataFrame(nrow);
        DataFrame.Column[] cols = new DataFrame.Column[ncol];
        DataFrame.Type[] jtypes = new DataFrame.Type[ncol];
        for (int c = 0; c < ncol; c++) {
            DataFrame.Type jt;
            switch (types[c]) {
                case STRING:
                    jt = DataFrame.Type.STRING;
                    break;
                case DOUBLE:
                    jt = DataFrame.Type.DOUBLE;
                    break;
                default:
                    jt = DataFrame.Type.INT; // INT and LOGICAL
                    break;
            }
            jtypes[c] = jt;
            cols[c] = new DataFrame.Column(jt, nrow);
            df.put(header.get(c), cols[c]);
        }

        // row-major parse: one splitLine per line, reused field list
        int[] problems = new int[1];
        ArrayList<String> fields = new ArrayList<>(ncol + 8);
        for (int r = 0; r < nrow; r++) {
            String line = raw.get(r);
            fields.clear();
            splitInto(line, delim, fields);
            int nf = fields.size();
            for (int c = 0; c < ncol; c++) {
                String v = c < nf ? fields.get(c) : "";
                DataFrame.Column col = cols[c];
                if (v.isEmpty() || v.equals("NA")) {
                    col.na[r] = true;
                    continue;
                }
                switch (types[c]) {
                    case STRING:
                        col.strings[r] = v;
                        break;
                    case INT:
                        if (isIntMinLiteral(v)) {
                            col.na[r] = true; // readr col_integer: INT_MIN is the NA sentinel
                            problems[0]++;
                        } else if (isIntFast(v)) {
                            try {
                                int value = Integer.parseInt(v);
                                if (value == Integer.MIN_VALUE) {
                                    col.na[r] = true;
                                    problems[0]++;
                                } else {
                                    col.ints[r] = value;
                                }
                            } catch (NumberFormatException e) {
                                col.na[r] = true; // R integer overflow -> NA
                                problems[0]++;
                            }
                        } else {
                            col.na[r] = true;
                            problems[0]++;
                        }
                        break;
                    case DOUBLE: {
                        Double d = parseDoubleReadr(v);
                        if (d == null) {
                            col.na[r] = true;
                            problems[0]++;
                        } else {
                            col.doubles[r] = d;
                        }
                        break;
                    }
                    case LOGICAL:
                        if (v.equalsIgnoreCase("TRUE") || v.equals("T") || v.equals("t")) {
                            col.ints[r] = 1;
                        } else if (v.equalsIgnoreCase("FALSE") || v.equals("F") || v.equals("f")) {
                            col.ints[r] = 0;
                        } else {
                            col.na[r] = true;
                            problems[0]++;
                        }
                        break;
                }
            }
        }
        return new Parsed(df, problems[0]);
    }

    private static Double parseDoubleReadr(String v) {
        if (isDoubleFast(v)) {
            return Double.parseDouble(v);
        }
        if (INF_RE.matcher(v).matches()) {
            return v.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        if (v.equals("NaN")) {
            return Double.NaN;
        }
        return null;
    }

    /**
     * Type guessing over the first guessRows lines, one split per line
     * (same per-value predicates as the previous per-column re-scan).
     */
    private static void guessColumns(List<String> raw, ColType[] types, int guessRows,
                                     char delim, int ncol) {
        int needCount = 0;
        boolean[] saw = new boolean[ncol];
        boolean[] logical = new boolean[ncol];
        boolean[] allInt = new boolean[ncol];
        boolean[] allDouble = new boolean[ncol];
        for (int c = 0; c < ncol; c++) {
            if (types[c] == null) {
                needCount++;
                logical[c] = true;
                allInt[c] = true;
                allDouble[c] = true;
            }
        }
        ArrayList<String> fields = new ArrayList<>(ncol + 8);
        for (int r = 0; r < guessRows && needCount > 0; r++) {
            splitInto(raw.get(r), delim, fields);
            int nf = fields.size();
            for (int c = 0; c < ncol; c++) {
                if (types[c] != null) {
                    continue;
                }
                String v = c < nf ? fields.get(c) : "";
                if (v.isEmpty() || v.equals("NA")) {
                    continue;
                }
                saw[c] = true;
                if (!LOGICAL_RE.matcher(v).matches()) {
                    logical[c] = false;
                }
                if (!isGuessableInteger(v)) {
                    // Out-of-range integer-looking values (including R's
                    // INT_MIN NA sentinel) promote the entire column to DOUBLE.
                    allInt[c] = false;
                }
                if (!(isDoubleFast(v) || INF_RE.matcher(v).matches() || v.equals("NaN"))) {
                    allDouble[c] = false;
                }
                if (!logical[c] && !allInt[c] && !allDouble[c]) {
                    types[c] = ColType.STRING;
                    needCount--;
                }
            }
        }
        for (int c = 0; c < ncol; c++) {
            if (types[c] != null) {
                continue;
            }
            if (!saw[c]) {
                types[c] = ColType.STRING; // readr guesses character for all-NA columns
            } else if (logical[c]) {
                types[c] = ColType.LOGICAL;
            } else if (allInt[c]) {
                types[c] = ColType.INT;
            } else if (allDouble[c]) {
                types[c] = ColType.DOUBLE;
            } else {
                types[c] = ColType.STRING;
            }
        }
    }

    /** Convenience: read only the header line (read.delim(nrows=1)). */
    public static List<String> readHeader(Path file) throws IOException {
        String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        int nl = content.indexOf('\n');
        String first = nl >= 0 ? content.substring(0, nl) : content;
        if (first.endsWith("\r")) {
            first = first.substring(0, first.length() - 1);
        }
        return splitLine(first, '\t');
    }

    public static Map<String, ColType> explicitTypes() {
        return new LinkedHashMap<>();
    }

    public static class QtlseqCliError extends RuntimeException {
        public QtlseqCliError(String msg) {
            super(msg);
        }
    }
}
