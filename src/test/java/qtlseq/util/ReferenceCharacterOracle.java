package qtlseq.util;

// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

import qtlseq.analysis.PlotSpec;
import qtlseq.analysis.QtlTable;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/** Independent R raw-character sequences and actual API rows, never JDK ROOT expectations. */
public final class ReferenceCharacterOracle {
    private static void require(boolean ok, String message) {
        if (!ok) { throw new AssertionError(message); }
    }

    public static String decode(String h) {
        if (h.equals("~")) { return null; }
        if (h.equals("-")) { return ""; }
        StringBuilder b = new StringBuilder();
        for (String p : h.split("[.]")) { b.appendCodePoint(Integer.parseUnsignedInt(p, 16)); }
        return b.toString();
    }

    public static String encode(String s) {
        if (s == null) { return "~"; }
        if (s.isEmpty()) { return "-"; }
        return s.codePoints().mapToObj(p -> Integer.toHexString(p).toUpperCase(java.util.Locale.ROOT))
                .collect(Collectors.joining("."));
    }

    private static List<String> decodeList(String s) {
        List<String> v = new ArrayList<>();
        if (!s.isEmpty()) { for (String h : s.split(" ")) { v.add(decode(h)); } }
        return v;
    }

    private static String sequence(List<String> v) {
        return v.stream().map(ReferenceCharacterOracle::encode).collect(Collectors.joining(" "));
    }

    private static byte[] bytes(Path path) throws Exception {
        if (Files.exists(path)) { return Files.readAllBytes(path); }
        try (InputStream in = new GZIPInputStream(Files.newInputStream(Path.of(path + ".gz")))) {
            return in.readAllBytes();
        }
    }

    private static List<String> lines(Path path) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(bytes(path)), StandardCharsets.UTF_8))) {
            return r.lines().collect(Collectors.toList());
        }
    }

    private static void equalsLines(Path expected, List<String> actual) throws Exception {
        List<String> want = lines(expected);
        require(want.size() == actual.size(), "row count differs: " + expected);
        for (int i = 0; i < want.size(); i++) {
            require(want.get(i).equals(actual.get(i)), expected.getFileName() + " line " + (i + 1)
                    + "\nR:    " + want.get(i) + "\nJava: " + actual.get(i));
        }
    }

    private static DataFrame input(Path path) throws Exception {
        List<String> rows = lines(path);
        DataFrame d = new DataFrame(rows.size());
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, rows.size());
        int[] pos = new int[rows.size()], n = new int[rows.size()];
        double[] delta = new double[rows.size()], ci = new double[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            String[] p = rows.get(i).split("\t", -1);
            chrom.strings[i] = decode(p[0]); chrom.na[i] = chrom.strings[i] == null;
            pos[i] = Integer.parseInt(p[1]); n[i] = Integer.parseInt(p[2]);
            delta[i] = Double.parseDouble(p[3]); ci[i] = Double.parseDouble(p[4]);
        }
        d.put("CHROM", chrom); d.putInt("POS", pos); d.putInt("nSNPs", n);
        d.putDouble("tricubeDeltaSNP", delta); d.putDouble("CI_99", ci);
        return d;
    }

    public static void check(Path dir, Path temporary) throws Exception {
        long pairCount = 0, ties = 0;
        for (String line : lines(dir.resolve("pairs.tsv"))) {
            String[] p = line.split("\t", -1);
            String a = decode(p[0]), b = decode(p[1]); int want = Integer.parseInt(p[2]);
            require(Integer.signum(ReferenceCharacterOrder.compare(a, b)) == want
                    && Integer.signum(ReferenceCharacterOrder.compare(b, a)) == -want,
                    "raw pair differs from R: " + line);
            pairCount++; if (want == 0) { ties++; }
        }
        require(pairCount >= 57000, "raw pair corpus shrank");
        List<String> vectors = new ArrayList<>();
        long count = 0; int shellDiffers = 0;
        for (String line : lines(dir.resolve("cases.tsv"))) {
            String[] p = line.split("\t", -1); List<String> v = decodeList(p[1]); count += v.size();
            List<Integer> indices = new ArrayList<>();
            for (int i = 0; i < v.size(); i++) { indices.add(i); }
            indices.sort((a, b) -> ReferenceCharacterOrder.compare(v.get(a), v.get(b)));
            vectors.add("ORDER\t" + p[0] + "\t" + indices.stream().map(i -> Integer.toString(i + 1)).collect(Collectors.joining(",")));
            List<String> shell = RCharacterSort.sorted(v, ReferenceCharacterOrder.comparator(), false, true);
            List<String> stable = new ArrayList<>(v); stable.sort(ReferenceCharacterOrder.comparator());
            if (!shell.equals(stable)) { shellDiffers++; }
            vectors.add("SORT\t" + p[0] + "\t" + sequence(shell));
            vectors.add("SORT_DROP\t" + p[0] + "\t" + sequence(RCharacterSort.sorted(v, ReferenceCharacterOrder.comparator(), false, false)));
            vectors.add("SORT_DESC\t" + p[0] + "\t" + sequence(RCharacterSort.sorted(v, ReferenceCharacterOrder.comparator(), true, true)));
        }
        require(count >= 55000 && shellDiffers >= 90, "sequence/tie corpus shrank");
        equalsLines(dir.resolve("r-vectors.tsv"), vectors);
        List<String> actual = new ArrayList<>(); int apiCount = 0, summaries = 0;
        Files.createDirectories(temporary);
        for (String line : lines(dir.resolve("api-cases.tsv"))) {
            String id = line.split("\t", -1)[0];
            DataFrame d = input(dir.resolve("api-input-" + id + ".tsv"));
            PlotSpec spec = PlotSpec.qtlStats(d, null, "nSNPs", true, false, false, false, .05);
            actual.add("FACET\t" + id + "\t" + sequence(spec.panels.stream().map(p -> p.key).collect(Collectors.toList())));
            DataFrame q = QtlTable.qtlTable(d, "QTLseq", .05, 99);
            require(q.col("CHROM").levels == null, "raw character summary became a factor");
            List<String> keys = new ArrayList<>();
            for (int i = 0; i < q.nrow(); i++) {
                keys.add(encode(q.col("CHROM").na[i] ? null : q.col("CHROM").strings[i]) + ":" + q.col("qtl").ints[i]);
            }
            actual.add("QTL\t" + id + "\t" + String.join(" ", keys));
            List<String> panels = new ArrayList<>();
            for (PlotSpec.Row row : spec.layers.get(0).rows) { panels.add(Integer.toString(row.panel)); }
            actual.add("FACET_ROWS\t" + id + "\t" + String.join(",", panels));
            Path csv = temporary.resolve("qtl-" + id + ".csv"); CsvWriter.writeCsv(q, csv);
            // R writes LF; Java's writer deliberately writes LF on all hosts.
            require(Arrays.equals(bytes(dir.resolve("qtl-" + id + ".csv")), Files.readAllBytes(csv)),
                    "complete QTL CSV differs from independent R: " + id);
            summaries++; apiCount++;
        }
        require(apiCount >= 12, "actual API corpus shrank");
        equalsLines(dir.resolve("r-apis.tsv"), actual);
        System.out.printf("RAW_CHARACTER_ORACLE_PASS pairs=%d signs=%d ties=%d lists=%d strings=%d shell_differs=%d actual_apis=%d complete_qtl_csv=%d%n",
                pairCount, 2 * pairCount, ties, vectors.size() / 4, count, shellDiffers, apiCount, summaries);
    }

    /** Existing folded order file: all adjacent signs/ties, with no residual exemptions. */
    public static void folded(Path file) throws Exception {
        long n = 0, ties = 0; String previous = null;
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1); String v = decode(p[1]);
                if (n > 0) {
                    boolean tie = p[2].equals("1"); if (tie) { ties++; }
                    int sign = Integer.signum(ReferenceCharacterOrder.compare(previous, v));
                    require(sign <= 0 && (sign == 0) == tie, "folded order/tie mismatch at " + n + ": " + line);
                }
                previous = v; n++;
            }
        }
        require(n == 1112061, "folded oracle incomplete: " + n);
        System.out.printf("ICU_FOLDED_FULL_PASS chars=%d adjacent=%d ties=%d residual_exclusions=0%n", n, n - 1, ties);
    }

    public static void main(String[] args) throws Exception {
        System.out.println(ReferenceCharacterOrder.configuration());
        if (args[0].equals("folded")) { folded(Path.of(args[1])); }
        else { check(Path.of(args[0]), Path.of(args[1])); }
    }

    private ReferenceCharacterOracle() { }
}
