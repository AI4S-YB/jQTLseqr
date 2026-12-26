package qtlseq.io;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * CSV writer reproducing base R write.csv() output as observed on the
 * reference environment; no R source code was copied.
 */

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import qtlseq.rformat.RFormat;

/**
 * Mirrors base R's write.csv(x, file, row.names = FALSE):
 * - header names always quoted
 * - character/factor columns quoted, internal quotes doubled (qmethod="double")
 * - integers plain, doubles via R's as.character (15 significant digits)
 * - NA and NaN -> NA, Inf -> Inf
 * - LF line endings (WSL/Linux R write.csv), trailing newline on the last row
 */
public final class CsvWriter {

    private static final int FLUSH_THRESHOLD = 1 << 20;
    private static final byte[] MIN_INT_BYTES = "-2147483648".getBytes(StandardCharsets.ISO_8859_1);
    private static final double[] POW10_D = {
        1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10,
        1e11, 1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22
    };
    private static final long MAX_EXACT_MANTISSA = (1L << 53) - 1;
    private static final long MAX_MANTISSA_BEFORE_DIGIT = MAX_EXACT_MANTISSA / 10;

    public static void writeCsv(DataFrame df, Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file)) {
            int ncol = df.ncol();
            int nrow = df.nrow();
            String[] names = df.names().toArray(new String[0]);
            DataFrame.Column[] cols = new DataFrame.Column[ncol];
            for (int c = 0; c < ncol; c++) {
                cols[c] = df.col(names[c]);
            }
            ByteSink sink = new ByteSink(out, initialBufferSize(nrow, ncol));
            StringBuilder scratch = new StringBuilder(32);
            boolean hasDouble = false;
            for (int c = 0; c < ncol; c++) {
                if (cols[c].type == DataFrame.Type.DOUBLE) {
                    hasDouble = true;
                    break;
                }
            }
            long[] dblBits = hasDouble && nrow >= 64 ? new long[1024] : null;
            byte[][] dblBytes = hasDouble && nrow >= 64 ? new byte[1024][] : null;

            for (int c = 0; c < ncol; c++) {
                if (c > 0) {
                    sink.writeByte(',');
                }
                sink.writeQuotedCsv(names[c]);
            }
            sink.writeByte('\n');

            for (int r = 0; r < nrow; r++) {
                for (int c = 0; c < ncol; c++) {
                    if (c > 0) {
                        sink.writeByte(',');
                    }
                    DataFrame.Column col = cols[c];
                    if (col.na[r]) {
                        sink.writeNA();
                    } else if (col.type == DataFrame.Type.INT) {
                        sink.writeInt(col.ints[r]);
                    } else if (col.type == DataFrame.Type.DOUBLE) {
                        double v = col.doubles[r];
                        // R's EncodeReal2 writes "NA" for BOTH NA_real_ AND NaN (ISNAN macro)
                        if (Double.isNaN(v)) {
                            sink.writeNA();
                        } else if (dblBytes != null) {
                            if (v == 0.0) {
                                v = 0.0; // R strips -0.0 in EncodeReal0
                            }
                            long bits = Double.doubleToRawLongBits(v);
                            int slot = (((int) (bits ^ (bits >>> 32))) * 0x9E3779B9) & 1023;
                            byte[] cached = dblBytes[slot];
                            if (cached != null && dblBits[slot] == bits) {
                                sink.writeBytes(cached, 0, cached.length);
                            } else {
                                scratch.setLength(0);
                                RFormat.encodeForWrite(v, scratch);
                                int len = scratch.length();
                                byte[] formatted = new byte[len];
                                for (int i = 0; i < len; i++) {
                                    formatted[i] = (byte) scratch.charAt(i);
                                }
                                dblBits[slot] = bits;
                                dblBytes[slot] = formatted;
                                sink.writeBytes(formatted, 0, len);
                            }
                        } else {
                            // write.csv prints via EncodeReal0/EncodeReal2 without the
                            // EncodeRealDrop0 pass: trailing zeros at the 15-digit
                            // precision are KEPT (unlike as.character)
                            scratch.setLength(0);
                            RFormat.encodeForWrite(v, scratch);
                            sink.writeAscii(scratch);
                        }
                    } else {
                        sink.writeQuotedCsv(col.strings[r]);
                    }
                }
                sink.writeByte('\n');
                if (sink.pos >= FLUSH_THRESHOLD) {
                    sink.flush();
                }
            }
            sink.flush();
        }
    }

    /** Internal-TSV string escaping (write side): backslash, TAB, LF, CR,
     * the empty string and a literal "NA" are escaped so every cell is a
     * single unambiguous field; plain ASCII cells are untouched (the
     * format stays byte-identical for the existing corpora). */
    static String escapeInternal(String v) {
        if (v.isEmpty()) {
            return "\\E";
        }
        if (v.equals("NA")) {
            return "\\N";
        }
        if (v.indexOf('\\') < 0 && v.indexOf('\t') < 0
                && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) {
            return v; // fast path: nothing to escape
        }
        StringBuilder sb = new StringBuilder(v.length() + 8);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '\t': sb.append("\\t"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Internal-TSV unescape (read side) - inverse of escapeInternal. */
    static String unescapeInternal(String v) {
        if (v.indexOf('\\') < 0) {
            return v;
        }
        if (v.equals("\\E")) {
            return "";
        }
        if (v.equals("\\N")) {
            return "NA";
        }
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\' && i + 1 < v.length()) {
                char n2 = v.charAt(++i);
                switch (n2) {
                    case '\\': sb.append('\\'); break;
                    case 't': sb.append('\t'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    default: sb.append('\\').append(n2);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int initialBufferSize(int nrow, int ncol) {
        long est = Math.max(8192L, (long) Math.max(nrow, 1) * Math.max(ncol, 1) * 16L);
        return (int) Math.min(FLUSH_THRESHOLD + 4096L, est);
    }

    /** Buffered direct UTF-8 byte sink avoiding StringBuilder->scan->copy overhead. */
    private static final class ByteSink {
        private final OutputStream out;
        private byte[] buf;
        int pos;
        private final byte[] intScratch = new byte[12];

        ByteSink(OutputStream out, int capacity) {
            this.out = out;
            this.buf = new byte[Math.max(8192, capacity)];
        }

        private void ensure(int need) throws IOException {
            if (pos + need <= buf.length) {
                return;
            }
            if (pos > 0) {
                out.write(buf, 0, pos);
                pos = 0;
            }
            if (need > buf.length) {
                buf = new byte[Math.max(need, buf.length * 2)];
            }
        }

        void writeByte(int b) throws IOException {
            if (pos == buf.length) {
                out.write(buf, 0, pos);
                pos = 0;
            }
            buf[pos++] = (byte) b;
        }

        void writeBytes(byte[] src, int off, int len) throws IOException {
            if (len <= 0) {
                return;
            }
            if (pos + len <= buf.length) {
                System.arraycopy(src, off, buf, pos, len);
                pos += len;
                return;
            }
            if (pos > 0) {
                out.write(buf, 0, pos);
                pos = 0;
            }
            if (len >= buf.length) {
                out.write(src, off, len);
            } else {
                System.arraycopy(src, off, buf, 0, len);
                pos = len;
            }
        }

        void writeNA() throws IOException {
            ensure(2);
            buf[pos++] = 'N';
            buf[pos++] = 'A';
        }

        void writeNaN() throws IOException {
            ensure(3);
            buf[pos++] = 'N';
            buf[pos++] = 'a';
            buf[pos++] = 'N';
        }

        void writeAscii(CharSequence s) throws IOException {
            int n = s.length();
            ensure(n);
            for (int i = 0; i < n; i++) {
                buf[pos++] = (byte) s.charAt(i);
            }
        }

        void writeInt(int v) throws IOException {
            if (v == Integer.MIN_VALUE) {
                writeBytes(MIN_INT_BYTES, 0, MIN_INT_BYTES.length);
                return;
            }
            ensure(11);
            if (v < 0) {
                buf[pos++] = '-';
                v = -v;
            }
            if (v < 10) {
                buf[pos++] = (byte) ('0' + v);
                return;
            }
            int k = 12;
            while (v > 0) {
                int q = v / 10;
                intScratch[--k] = (byte) ('0' + (v - q * 10));
                v = q;
            }
            int len = 12 - k;
            System.arraycopy(intScratch, k, buf, pos, len);
            pos += len;
        }

        void writeQuotedCsv(String s) throws IOException {
            writeByte('"');
            int n = s.length();
            for (int i = 0; i < n; i++) {
                char c = s.charAt(i);
                if (c == '"') {
                    ensure(2);
                    buf[pos++] = '"';
                    buf[pos++] = '"';
                } else if (c <= 0x7F) {
                    if (pos == buf.length) {
                        out.write(buf, 0, pos);
                        pos = 0;
                    }
                    buf[pos++] = (byte) c;
                } else {
                    writeQuotedCsvRemainder(s, i);
                    break;
                }
            }
            writeByte('"');
        }

        private void writeQuotedCsvRemainder(String s, int start) throws IOException {
            StringBuilder sb = new StringBuilder(s.length() - start + 8);
            for (int i = start; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"') {
                    sb.append("\"\"");
                } else {
                    sb.append(c);
                }
            }
            byte[] utf8 = sb.toString().getBytes(StandardCharsets.UTF_8);
            writeBytes(utf8, 0, utf8.length);
        }

        void writeEscapedInternal(String s) throws IOException {
            int n = s.length();
            if (n == 0) {
                ensure(2);
                buf[pos++] = '\\';
                buf[pos++] = 'E';
                return;
            }
            if (n == 2 && s.charAt(0) == 'N' && s.charAt(1) == 'A') {
                ensure(2);
                buf[pos++] = '\\';
                buf[pos++] = 'N';
                return;
            }
            for (int i = 0; i < n; i++) {
                char c = s.charAt(i);
                if (c <= 0x7F) {
                    if (c == '\\' || c == '\t' || c == '\n' || c == '\r') {
                        ensure(2);
                        buf[pos++] = '\\';
                        buf[pos++] = (byte) (c == '\\' ? '\\' : c == '\t' ? 't' : c == '\n' ? 'n' : 'r');
                    } else {
                        if (pos == buf.length) {
                            out.write(buf, 0, pos);
                            pos = 0;
                        }
                        buf[pos++] = (byte) c;
                    }
                } else {
                    writeEscapedInternalRemainder(s, i);
                    return;
                }
            }
        }

        private void writeEscapedInternalRemainder(String s, int start) throws IOException {
            StringBuilder sb = new StringBuilder(s.length() - start + 8);
            for (int i = start; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '\\': sb.append("\\\\"); break;
                    case '\t': sb.append("\\t"); break;
                    case '\n': sb.append("\\n"); break;
                    case '\r': sb.append("\\r"); break;
                    default: sb.append(c);
                }
            }
            byte[] utf8 = sb.toString().getBytes(StandardCharsets.UTF_8);
            writeBytes(utf8, 0, utf8.length);
        }

        void flush() throws IOException {
            if (pos > 0) {
                out.write(buf, 0, pos);
                pos = 0;
            }
        }
    }

    /**
     * Versioned Java stage exchange format, not an R byte target. The first
     * line is #qtlseq-internal, version 2, rows, columns (tab separated),
     * followed by escaped column names, c/i/d type codes and factor metadata.
     * A metadata cell is ~ (no levels) or COUNT: followed by comma-separated
     * base64 UTF-8 levels (0: is an explicitly empty level array). Data rows
     * use escapeInternal, integer text and Double.toString; NA is a mask,
     * distinct from a NaN double or the escaped literal string NA.
     */
    public static void writeInternalTsv(DataFrame df, Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file)) {
            int ncol = df.ncol();
            int nrow = df.nrow();
            String[] names = df.names().toArray(new String[0]);
            DataFrame.Column[] cols = new DataFrame.Column[ncol];
            for (int c = 0; c < ncol; c++) {
                cols[c] = df.col(names[c]);
            }
            ByteSink sink = new ByteSink(out, initialBufferSize(nrow, ncol));
            StringBuilder scratch = new StringBuilder(32);

            sink.writeAscii("#qtlseq-internal\t2\t");
            sink.writeInt(nrow);
            sink.writeByte('\t');
            sink.writeInt(ncol);
            sink.writeByte('\n');

            for (int c = 0; c < ncol; c++) {
                if (c > 0) {
                    sink.writeByte('\t');
                }
                sink.writeEscapedInternal(names[c]);
            }
            sink.writeByte('\n');

            for (int c = 0; c < ncol; c++) {
                if (c > 0) {
                    sink.writeByte('\t');
                }
                sink.writeByte(cols[c].type == DataFrame.Type.STRING ? 'c'
                        : cols[c].type == DataFrame.Type.INT ? 'i' : 'd');
            }
            sink.writeByte('\n');

            Base64.Encoder encoder = Base64.getEncoder();
            for (int c = 0; c < ncol; c++) {
                if (c > 0) {
                    sink.writeByte('\t');
                }
                String[] levels = cols[c].levels;
                if (levels == null) {
                    sink.writeByte('~');
                } else {
                    if (cols[c].type != DataFrame.Type.STRING) {
                        throw new IOException("factor levels on a non-character column: " + names[c]);
                    }
                    sink.writeInt(levels.length);
                    sink.writeByte(':');
                    Set<String> unique = new HashSet<>();
                    for (int i = 0; i < levels.length; i++) {
                        if (levels[i] == null || !unique.add(levels[i])) {
                            throw new IOException("null or duplicate factor level: " + names[c]);
                        }
                        if (i > 0) {
                            sink.writeByte(',');
                        }
                        sink.writeAscii(encoder.encodeToString(levels[i].getBytes(StandardCharsets.UTF_8)));
                    }
                }
            }
            sink.writeByte('\n');

            boolean hasDouble = false;
            for (int c = 0; c < ncol; c++) {
                if (cols[c].type == DataFrame.Type.DOUBLE) {
                    hasDouble = true;
                    break;
                }
            }
            long[] dblBits = hasDouble && nrow >= 64 ? new long[1024] : null;
            byte[][] dblBytes = hasDouble && nrow >= 64 ? new byte[1024][] : null;

            for (int r = 0; r < nrow; r++) {
                for (int c = 0; c < ncol; c++) {
                    if (c > 0) {
                        sink.writeByte('\t');
                    }
                    DataFrame.Column col = cols[c];
                    if (col.na[r]) {
                        sink.writeNA();
                    } else if (col.type == DataFrame.Type.INT) {
                        sink.writeInt(col.ints[r]);
                    } else if (col.type == DataFrame.Type.DOUBLE) {
                        double v = col.doubles[r];
                        if (Double.isNaN(v)) {
                            sink.writeNaN();
                        } else if (dblBytes != null) {
                            // Keep -0.0 and +0.0 raw bits distinct in internal TSV.
                            long bits = Double.doubleToRawLongBits(v);
                            int slot = (((int) (bits ^ (bits >>> 32))) * 0x9E3779B9) & 1023;
                            byte[] cached = dblBytes[slot];
                            if (cached != null && dblBits[slot] == bits) {
                                sink.writeBytes(cached, 0, cached.length);
                            } else {
                                scratch.setLength(0);
                                scratch.append(v);
                                int len = scratch.length();
                                byte[] formatted = new byte[len];
                                for (int i = 0; i < len; i++) {
                                    formatted[i] = (byte) scratch.charAt(i);
                                }
                                dblBits[slot] = bits;
                                dblBytes[slot] = formatted;
                                sink.writeBytes(formatted, 0, len);
                            }
                        } else {
                            scratch.setLength(0);
                            scratch.append(v);
                            sink.writeAscii(scratch);
                        }
                    } else {
                        sink.writeEscapedInternal(col.strings[r]);
                    }
                }
                sink.writeByte('\n');
                if (sink.pos >= FLUSH_THRESHOLD) {
                    sink.flush();
                }
            }
            sink.flush();
        }
    }

    /** Reads v2 metadata and legacy two-header TSV, after checking the output transaction. */
    public static DataFrame readInternalTsv(Path file) throws IOException {
        byte[] data = OutputTransaction.readVerifiedBytes(file);
        int totalLen = data.length;
        if (totalLen == 0 || data[totalLen - 1] != '\n') {
            throw new IOException("truncated internal TSV: " + file);
        }
        // Validate strict UTF-8 identically to CharsetDecoder.REPORT; pure ASCII
        // takes the fast scan path without allocating a full-file String.
        boolean allAscii = true;
        for (int i = 0; i < totalLen; i++) {
            if (data[i] < 0) {
                allAscii = false;
                break;
            }
        }
        if (!allAscii) {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data));
        }

        // Read header lines (up to 4 for v2, 2 for legacy).
        int[] lineEnds = new int[4];
        int headerLinesRead = 0;
        int pos = 0;
        while (pos < totalLen && headerLinesRead < 4) {
            int nl = indexOfByte(data, pos, totalLen, (byte) '\n');
            lineEnds[headerLinesRead++] = nl;
            pos = nl + 1;
            if (headerLinesRead == 1 && !startsWithMagic(data, 0, lineEnds[0])) {
                // Legacy two-header format: read at most 2 header lines.
                if (pos < totalLen) {
                    int nl2 = indexOfByte(data, pos, totalLen, (byte) '\n');
                    lineEnds[headerLinesRead++] = nl2;
                    pos = nl2 + 1;
                }
                break;
            }
        }

        boolean versioned = startsWithMagic(data, 0, lineEnds[0]);
        int startLines = versioned ? 4 : 2;
        if (headerLinesRead < startLines) {
            throw new IOException("incomplete internal TSV headers: " + file);
        }

        String line0 = decodeLine(data, 0, lineEnds[0]);
        String line1 = decodeLine(data, lineEnds[0] + 1, lineEnds[1]);
        String line2 = versioned ? decodeLine(data, lineEnds[1] + 1, lineEnds[2]) : null;
        String line3 = versioned ? decodeLine(data, lineEnds[2] + 1, lineEnds[3]) : null;

        int dataStart = lineEnds[startLines - 1] + 1;
        int nrow = 0;
        for (int i = dataStart; i < totalLen; i++) {
            if (data[i] == '\n') {
                nrow++;
            }
        }

        String headerLine = versioned ? line1 : line0;
        String typeLine = versioned ? line2 : line1;
        String[] names = headerLine.split("\t", -1);
        String[] types = typeLine.split("\t", -1);
        int ncol = names.length;
        if (versioned) {
            String[] magic = line0.split("\t", -1);
            if (magic.length != 4 || !magic[1].equals("2")) {
                throw new IOException("unsupported internal TSV version: " + line0);
            }
            try {
                ncol = Integer.parseInt(magic[3]);
                if (Integer.parseInt(magic[2]) != nrow || ncol < 0) {
                    throw new IOException("internal TSV row/column counts differ: " + file);
                }
            } catch (NumberFormatException e) {
                throw new IOException("invalid internal TSV dimensions", e);
            }
            if (ncol == 0 && headerLine.isEmpty() && typeLine.isEmpty()) {
                names = new String[0];
                types = new String[0];
            }
        }
        if (names.length != ncol || types.length != ncol) {
            throw new IOException("internal TSV header width differs: " + file);
        }
        String[] metadata = versioned ? line3.split("\t", -1) : null;
        if (versioned && ncol == 0 && line3.isEmpty()) {
            metadata = new String[0];
        }
        if (versioned && metadata.length != ncol) {
            throw new IOException("internal TSV metadata width differs: " + file);
        }

        DataFrame df = new DataFrame(nrow);
        DataFrame.Column[] cols = new DataFrame.Column[ncol];
        @SuppressWarnings("unchecked")
        Set<String>[] levelSets = new Set[ncol];
        for (int c = 0; c < ncol; c++) {
            String name = versioned ? strictUnescape(names[c]) : names[c];
            if (df.has(name)) {
                throw new IOException("duplicate internal TSV column: " + name);
            }
            DataFrame.Type type;
            switch (types[c]) {
                case "i": type = DataFrame.Type.INT; break;
                case "d": type = DataFrame.Type.DOUBLE; break;
                case "c": type = DataFrame.Type.STRING; break;
                default: throw new IOException("unknown internal TSV type: " + types[c]);
            }
            cols[c] = new DataFrame.Column(type, nrow);
            if (versioned && !metadata[c].equals("~")) {
                if (type != DataFrame.Type.STRING) {
                    throw new IOException("factor metadata on non-character column: " + name);
                }
                String[] levels = parseLevels(metadata[c]);
                cols[c].levels = levels;
                levelSets[c] = new HashSet<>(Arrays.asList(levels));
            }
            df.put(name, cols[c]);
        }

        String[] lastStr = new String[ncol];
        double[] lastDbl = new double[ncol];
        int[] lastOff = new int[ncol];
        int[] lastLen = new int[ncol];
        Arrays.fill(lastLen, -1);

        pos = dataStart;
        for (int r = 0; r < nrow; r++) {
            int lineEnd = indexOfByte(data, pos, totalLen, (byte) '\n');
            int effEnd = (lineEnd > pos && data[lineEnd - 1] == '\r') ? lineEnd - 1 : lineEnd;
            if (ncol == 0) {
                if (effEnd != pos) {
                    throw new IOException("internal TSV record width differs at row " + (r + 1));
                }
                pos = lineEnd + 1;
                continue;
            }
            int fs = pos;
            for (int c = 0; c < ncol; c++) {
                int fe = indexOfByte(data, fs, effEnd, (byte) '\t');
                if (c < ncol - 1) {
                    if (fe < 0) {
                        throw new IOException("internal TSV record width differs at row " + (r + 1));
                    }
                } else {
                    if (fe >= 0) {
                        throw new IOException("internal TSV record width differs at row " + (r + 1));
                    }
                    fe = effEnd;
                }
                int flen = fe - fs;
                DataFrame.Column col = cols[c];
                if ((flen == 2 && data[fs] == 'N' && data[fs + 1] == 'A')
                        || (!versioned && flen == 0)) {
                    col.na[r] = true;
                } else {
                    try {
                        if (col.type == DataFrame.Type.INT) {
                            col.ints[r] = parseAsciiInt(data, fs, fe);
                        } else if (col.type == DataFrame.Type.DOUBLE) {
                            if (lastLen[c] == flen
                                    && Arrays.equals(data, fs, fe, data, lastOff[c], lastOff[c] + flen)) {
                                col.doubles[r] = lastDbl[c];
                            } else {
                                double v = parseAsciiDouble(data, fs, fe);
                                col.doubles[r] = v;
                                lastDbl[c] = v;
                                lastOff[c] = fs;
                                lastLen[c] = flen;
                            }
                        } else {
                            String value;
                            if (flen > 0 && isPlainCanonicalAscii(data, fs, fe)) {
                                if (lastLen[c] == flen
                                        && Arrays.equals(data, fs, fe, data, lastOff[c], lastOff[c] + flen)) {
                                    value = lastStr[c];
                                } else {
                                    value = new String(data, fs, flen, StandardCharsets.ISO_8859_1);
                                    if (levelSets[c] != null && !levelSets[c].contains(value)) {
                                        throw new IOException("factor value absent from levels: " + value);
                                    }
                                    lastStr[c] = value;
                                    lastOff[c] = fs;
                                    lastLen[c] = flen;
                                }
                            } else {
                                String raw = new String(data, fs, flen, StandardCharsets.UTF_8);
                                value = versioned ? strictUnescape(raw) : unescapeInternal(raw);
                                if (levelSets[c] != null && !levelSets[c].contains(value)) {
                                    throw new IOException("factor value absent from levels: " + value);
                                }
                            }
                            col.strings[r] = value;
                        }
                    } catch (NumberFormatException e) {
                        throw new IOException("invalid internal TSV number at row " + (r + 1), e);
                    }
                }
                fs = fe + 1;
            }
            pos = lineEnd + 1;
        }
        return df;
    }

    private static int indexOfByte(byte[] data, int from, int to, byte target) {
        for (int i = from; i < to; i++) {
            if (data[i] == target) {
                return i;
            }
        }
        return -1;
    }

    private static final byte[] MAGIC_PREFIX = "#qtlseq-internal\t".getBytes(StandardCharsets.ISO_8859_1);

    private static boolean startsWithMagic(byte[] data, int from, int lineEnd) {
        int effEnd = (lineEnd > from && data[lineEnd - 1] == '\r') ? lineEnd - 1 : lineEnd;
        if (effEnd - from < MAGIC_PREFIX.length) {
            return false;
        }
        for (int i = 0; i < MAGIC_PREFIX.length; i++) {
            if (data[from + i] != MAGIC_PREFIX[i]) {
                return false;
            }
        }
        return true;
    }

    private static String decodeLine(byte[] data, int from, int lineEnd) {
        int effEnd = (lineEnd > from && data[lineEnd - 1] == '\r') ? lineEnd - 1 : lineEnd;
        return new String(data, from, effEnd - from, StandardCharsets.UTF_8);
    }

    /** True when slice is pure ASCII with no backslash or embedded CR (cannot need escaping; caller already handled empty & "NA"). */
    private static boolean isPlainCanonicalAscii(byte[] data, int s, int e) {
        for (int i = s; i < e; i++) {
            byte b = data[i];
            if (b < 0 || b == '\\' || b == '\r') {
                return false;
            }
        }
        return true;
    }

    /** Zero-allocation base-10 integer parser matching Integer.parseInt exactly. */
    static int parseAsciiInt(byte[] data, int s, int e) {
        if (s >= e) {
            throw new NumberFormatException("empty");
        }
        boolean negative = false;
        int i = s;
        int limit = -Integer.MAX_VALUE;
        byte first = data[i];
        if (first < '0') {
            if (first == '-') {
                negative = true;
                limit = Integer.MIN_VALUE;
            } else if (first != '+') {
                throw new NumberFormatException("invalid sign");
            }
            if (++i == e) {
                throw new NumberFormatException("sign only");
            }
        }
        int multmin = limit / 10;
        int result = 0;
        while (i < e) {
            int digit = data[i++] - '0';
            if (digit < 0 || digit > 9 || result < multmin) {
                throw new NumberFormatException("invalid int");
            }
            result *= 10;
            if (result < limit + digit) {
                throw new NumberFormatException("int overflow");
            }
            result -= digit;
        }
        return negative ? result : -result;
    }

    /**
     * Fast bit-exact IEEE-754 ASCII double parser with Double.parseDouble fallback.
     * Fast path accepts only exact significands <= 2^53 - 1 and |exp10| <= 22 so
     * both operands are exact IEEE-754 doubles and a single multiply/divide is
     * guaranteed correctly rounded.
     */
    static double parseAsciiDouble(byte[] data, int s, int e) {
        if (s < e) {
            int i = s;
            boolean neg = false;
            if (data[i] == '-') {
                neg = true;
                i++;
            }
            if (i < e) {
                long mantissa = 0;
                int fracDigits = 0;
                boolean sawDot = false;
                boolean sawDigit = false;
                boolean overflow = false;
                while (i < e) {
                    byte b = data[i];
                    if (b >= '0' && b <= '9') {
                        sawDigit = true;
                        int d = b - '0';
                        if (mantissa == 0 && d == 0) {
                            if (sawDot && ++fracDigits > 100) {
                                overflow = true;
                                break;
                            }
                        } else if (mantissa < MAX_MANTISSA_BEFORE_DIGIT
                                || (mantissa == MAX_MANTISSA_BEFORE_DIGIT && d <= 1)) {
                            mantissa = mantissa * 10 + d;
                            if (sawDot && ++fracDigits > 100) {
                                overflow = true;
                                break;
                            }
                        } else {
                            overflow = true;
                            break;
                        }
                        i++;
                    } else if (b == '.' && !sawDot) {
                        sawDot = true;
                        i++;
                    } else {
                        break;
                    }
                }
                if (sawDigit && !overflow) {
                    int exp = -fracDigits;
                    boolean ok = true;
                    if (i < e) {
                        byte eb = data[i];
                        if (eb == 'e' || eb == 'E') {
                            i++;
                            boolean eneg = false;
                            if (i < e && (data[i] == '-' || data[i] == '+')) {
                                eneg = data[i] == '-';
                                i++;
                            }
                            if (i >= e) {
                                ok = false;
                            } else {
                                int eabs = 0;
                                while (i < e) {
                                    int d = data[i] - '0';
                                    if (d < 0 || d > 9) {
                                        ok = false;
                                        break;
                                    }
                                    eabs = eabs * 10 + d;
                                    if (eabs > 100) {
                                        ok = false;
                                        break;
                                    }
                                    i++;
                                }
                                if (ok) {
                                    exp += eneg ? -eabs : eabs;
                                }
                            }
                        } else {
                            ok = false;
                        }
                    }
                    if (ok && i == e) {
                        if (mantissa == 0) {
                            return neg ? -0.0 : 0.0;
                        }
                        if (exp == 0) {
                            return neg ? -(double) mantissa : (double) mantissa;
                        }
                        if (exp > 0 && exp <= 22) {
                            double v = (double) mantissa * POW10_D[exp];
                            return neg ? -v : v;
                        }
                        if (exp < 0 && exp >= -22) {
                            double v = (double) mantissa / POW10_D[-exp];
                            return neg ? -v : v;
                        }
                    }
                }
            }
        }
        return Double.parseDouble(new String(data, s, e - s, StandardCharsets.ISO_8859_1));
    }

    private static String strictUnescape(String text) throws IOException {
        String value = unescapeInternal(text);
        if (!escapeInternal(value).equals(text)) {
            throw new IOException("noncanonical internal TSV escape: " + text);
        }
        return value;
    }

    private static String[] parseLevels(String text) throws IOException {
        int colon = text.indexOf(':');
        if (colon < 1) {
            throw new IOException("invalid internal TSV levels");
        }
        try {
            int count = Integer.parseInt(text.substring(0, colon));
            String[] encoded = count == 0 && colon == text.length() - 1 ? new String[0]
                    : text.substring(colon + 1).split(",", -1);
            if (count < 0 || encoded.length != count) {
                throw new IOException("internal TSV level count differs");
            }
            String[] levels = new String[count];
            Set<String> unique = new HashSet<>();
            for (int i = 0; i < count; i++) {
                byte[] bytes = Base64.getDecoder().decode(encoded[i]);
                if (!Base64.getEncoder().encodeToString(bytes).equals(encoded[i])) {
                    throw new IOException("noncanonical internal TSV base64 level");
                }
                levels[i] = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes)).toString();
                if (!unique.add(levels[i])) {
                    throw new IOException("duplicate internal TSV factor level");
                }
            }
            return levels;
        } catch (IllegalArgumentException e) {
            throw new IOException("invalid internal TSV factor metadata", e);
        }
    }
}
