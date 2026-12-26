package qtlseq.util;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Differential harness for NaturalOrder against the reference oracle.
 *
 * <pre>
 *   NaturalOrderFuzz gen SEED N_STRINGS ascii|unicode CORPUS   (lists of hex-encoded strings)
 *   NaturalOrderFuzz check CORPUS ORACLE [SHOW]                (ORACLE = verify/r/mixedorder_oracle.R output)
 * </pre>
 * Corpus line: "L\t" + encoders separated by spaces; an encoder is "-" for
 * the empty string or code points in hex joined by dots.
 */
public final class NaturalOrderFuzz {

    private static final String[] CHROM_PREFIX = {"Chr", "chr", "CHR", "cHr", "chromosome",
        "Chromosome", "scaffold_", "scaffold", "Scaffold_", "scf", "ctg", "contig_", "Contig",
        "ChrUn", "chrUn", "Un", "chrRandom", "chrM", "ChrM", "chrMT", "M", "MT", "X", "Y", "Xy",
        "0", "", "C", "c", "chr.", "chr-", "CHR_", "S", "z", "Un_", "chrUn_"};
    private static final String[] CHROM_SUFFIX = {"", "", "", "", "_alt", "-alt", "_ALT", "alt",
        "_var1", "v2", "_hap1", "hap1", "_1", ".1", "_random", "Random", "_qtl", "A", "B", "C",
        "a", "b", " (un)", "_v1.0", "e5", "E5", "_", "-", ".", " ", "_0", "_00", "-01", ".10",
        "v1.9", "v1.10", "_1.2", "_1.10", " (random)", "_alt1", "Alt"};
    private static final String PUNCT = "-+._,:;/|()[]{}*^=@$%&~!?<>'\"`\\#";
    private static final String[] NUMSPELL = {"%s", "0%s", "%s.0", "%s.00", "+%s", "%s.",
        "%se0", "%s.e0", "%s.e+0", "00%s", "%s0e-1", "%s0.e-1", "0%s.000", "%sE0"};
    private static final String[] SPECIAL = {"1e308", "2e308", "1e309", "1e400", "1e-400",
        "1e-4950", "4.9e-324", "2.5e-324", "2.4703282292062327e-324", "1e20", "1e21", "1e22",
        "18446744073709551616", "18446744073709551615", "9007199254740993", "9007199254740992",
        "9007199254740991", "0.1", "0.1000000000000000055511151231257827",
        "100000000000000000000000", "1e-307", "1e-308", "1e307", "1.7976931348623157e308",
        "1.7976931348623159e308", "5e-324", "1e-323", "0e9999", "0e-9999", "1e9999", "-1e9999",
        "1e-9999", "8E126", "2e+126", "2.e+126", "8000e+123", "31.434519e239",
        "99999999999999999999", "chr1000000000000000000000", "chr99999999999999999999"};

    public static void main(String[] args) throws IOException {
        if (args[0].equals("gen")) {
            gen(Long.parseLong(args[1]), Integer.parseInt(args[2]), args[3].equals("unicode"),
                    Paths.get(args[4]));
        } else if (args[0].equals("check")) {
            int show = args.length > 3 ? Integer.parseInt(args[3]) : 10;
            Result res = check(Paths.get(args[1]), Paths.get(args[2]), show);
            report(res, 0);
            System.exit(res.mismatches == 0 ? 0 : 1);
        } else {
            throw new IllegalArgumentException("gen|check");
        }
    }

    static String encode(String s) {
        if (s.isEmpty()) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(cp -> {
            if (sb.length() > 0) {
                sb.append('.');
            }
            sb.append(String.format("%X", cp));
        });
        return sb.toString();
    }

    static String decode(String enc) {
        if (enc.equals("-")) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String h : enc.split("\\.")) {
            sb.appendCodePoint(Integer.parseUnsignedInt(h, 16));
        }
        return sb.toString();
    }

    /** Reads a corpus into its lists (decoded). */
    static List<List<String>> readCorpus(Path path) throws IOException {
        List<List<String>> lists = new ArrayList<>();
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            if (line.startsWith("L\t")) {
                List<String> l = new ArrayList<>();
                for (String tok : line.substring(2).split(" ")) {
                    l.add(decode(tok));
                }
                lists.add(l);
            }
        }
        return lists;
    }

    /** Outcome of one corpus comparison. */
    static final class Result {
        final int lists;
        long strings;
        int mismatches;
        final List<String> examples = new ArrayList<>();

        Result(int lists, long strings) {
            this.lists = lists;
            this.strings = strings;
        }
    }

    static Result check(Path corpus, Path oracle, int show) throws IOException {
        List<List<String>> lists = readCorpus(corpus);
        List<String> expected = Files.readAllLines(oracle, StandardCharsets.UTF_8);
        if (expected.size() != lists.size()) {
            throw new IllegalStateException("oracle has " + expected.size() + " lists, corpus "
                    + lists.size());
        }
        Result res = new Result(lists.size(), 0);
        for (int i = 0; i < lists.size(); i++) {
            List<String> x = lists.get(i);
            res.strings += x.size();
            int[] got = NaturalOrder.order(x);
            String[] e = expected.get(i).split(",");
            boolean bad = e.length != got.length;
            for (int k = 0; !bad && k < got.length; k++) {
                bad = Integer.parseInt(e[k]) - 1 != got[k];
            }
            if (bad) {
                res.mismatches++;
                if (res.examples.size() < show) {
                    List<String> exp = new ArrayList<>();
                    for (String t : e) {
                        exp.add(quote(x.get(Integer.parseInt(t) - 1)));
                    }
                    List<String> act = new ArrayList<>();
                    for (int k = 0; k < got.length; k++) {
                        act.add(quote(x.get(got[k])));
                    }
                    res.examples.add("list " + i + " (" + x.size() + " strings)\n  expected: "
                            + String.join(" < ", exp) + "\n  actual:   " + String.join(" < ", act));
                }
            }
        }
        return res;
    }

    static void report(Result res, int exitCode) {
        for (String ex : res.examples) {
            System.out.println("MISMATCH " + ex);
        }
        System.out.printf("NATURAL_ORDER lists=%d strings=%d mismatches=%d%n", res.lists, res.strings,
                res.mismatches);
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        s.codePoints().forEach(cp -> {
            if (cp >= 0x20 && cp < 0x7f) {
                sb.appendCodePoint(cp);
            } else if (cp == 9) {
                sb.append("\\t");
            } else {
                sb.append(String.format("\\x{%X}", cp));
            }
        });
        return sb.append('"').toString();
    }

    // ---------------------------------------------------------------- generator

    static void gen(long seed, int target, boolean unicode, Path out) throws IOException {
        Random r = new Random(seed);
        StringBuilder sb = new StringBuilder();
        int total = 0;
        int lists = 0;
        while (total < target) {
            int size = 2 + r.nextInt(r.nextInt(10) == 0 ? 300 : 80);
            List<String> l = new ArrayList<>(size);
            int theme = unicode ? r.nextInt(10) : r.nextInt(8);
            for (int i = 0; i < size; i++) {
                String s;
                if (theme < 3) {
                    s = chromLike(r);
                } else if (theme < 5) {
                    s = randomAscii(r);
                } else if (theme < 8) {
                    s = adversarial(r, l);
                } else {
                    s = unicodeLike(r, l);
                }
                l.add(withoutDollarAt(s));
            }
            total += l.size();
            lists++;
            sb.append('L').append('\t');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(encode(l.get(i)));
            }
            sb.append('\n');
        }
        Files.createDirectories(out.getParent());
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out, StandardCharsets.UTF_8))) {
            w.print(sb);
        }
        System.out.printf("generated lists=%d strings=%d -> %s%n", lists, total, out);
    }

    private static String pick(Random r, String[] a) {
        return a[r.nextInt(a.length)];
    }

    /**
     * Takes "$@" out of a generated string when a number follows it. For a
     * string that begins with that sequence the reference's tokenizer
     * misparses the text piece ("$@7" ranks between "@" and "%7" instead of
     * next to "$7"), which NaturalOrder does not reproduce - see its class
     * comment. The dollar goes; whatever that uncovers ("$$@7" becoming
     * "$@7") is checked again.
     */
    static String withoutDollarAt(String s) {
        int i = 0;
        while ((i = s.indexOf("$@", i)) >= 0) {
            int j = i + 2;
            if (j < s.length() && "0123456789.+-".indexOf(s.charAt(j)) >= 0) {
                s = s.substring(0, i) + s.substring(i + 1);
            } else {
                i = j;
            }
        }
        return s;
    }

    private static int pick(Random r, int[] a) {
        return a[r.nextInt(a.length)];
    }

    static String chromLike(Random r) {
        String s = pick(r, CHROM_PREFIX);
        int kind = r.nextInt(12);
        if (kind == 0) {
            return s;
        }
        int num = 1 + r.nextInt(r.nextInt(4) == 0 ? 3000 : 40);
        String n;
        switch (r.nextInt(10)) {
            case 0:
                n = String.format("%03d", num);
                break;
            case 1:
                n = "0" + num;
                break;
            case 2:
                n = num + "." + r.nextInt(10);
                break;
            case 3:
                n = (r.nextBoolean() ? "-" : "+") + num;
                break;
            case 4:
                n = num + "e" + r.nextInt(3);
                break;
            case 5:
                n = num + ".";
                break;
            case 6:
                n = String.format("%s.e%d", num, r.nextInt(3));
                break;
            case 7:
                n = "." + num;
                break;
            default:
                n = Integer.toString(num);
        }
        s += n;
        int suff = r.nextInt(6) == 0 ? 2 : r.nextInt(3);
        for (int i = 0; i < suff; i++) {
            s += pick(r, CHROM_SUFFIX);
            if (r.nextInt(4) == 0) {
                s += r.nextInt(300);
            }
        }
        return s;
    }

    static String randomAscii(Random r) {
        int len = r.nextInt(13);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            int k = r.nextInt(100);
            if (k < 30) {
                sb.append((char) ('0' + r.nextInt(10)));
            } else if (k < 45) {
                sb.append((char) ('a' + r.nextInt(26)));
            } else if (k < 60) {
                sb.append((char) ('A' + r.nextInt(26)));
            } else if (k < 65) {
                sb.append(r.nextBoolean() ? 'e' : 'E');
            } else if (k < 75) {
                sb.append(r.nextInt(4) == 0 ? '\t' : ' ');
            } else {
                sb.append(PUNCT.charAt(r.nextInt(PUNCT.length())));
            }
        }
        return sb.toString();
    }

    static String adversarial(Random r, List<String> siblings) {
        int kind = r.nextInt(10);
        switch (kind) {
            case 0: { // spellings of one value against near values
                int v = 1 + r.nextInt(1000);
                String t = String.format(pick(r, NUMSPELL), v);
                return r.nextInt(3) == 0 ? "chr" + t : t;
            }
            case 1: { // chains of growing strings
                StringBuilder sb = new StringBuilder();
                int steps = 1 + r.nextInt(6);
                for (int i = 0; i < steps; i++) {
                    sb.append(r.nextBoolean() ? Integer.toString(r.nextInt(12))
                            : String.valueOf((char) ('a' + r.nextInt(4))));
                    if (r.nextInt(3) == 0) {
                        sb.append(pick(r, new String[]{"_", "-", ".", " ", "+", "*", "e"}));
                    }
                }
                return sb.toString();
            }
            case 2: { // punctuation and whitespace after a shared prefix
                String p = r.nextInt(2) == 0 ? "p" : "chr1";
                int k = r.nextInt(8);
                if (k == 0) {
                    return p;
                }
                if (k == 1) {
                    return p + r.nextInt(30);
                }
                if (k < 4) {
                    return p + (k == 2 ? "\t" : "  ") + r.nextInt(3);
                }
                return p + PUNCT.charAt(r.nextInt(PUNCT.length())) + (r.nextInt(2) == 0 ? "" : "1");
            }
            case 3: { // signs, exponents, adjacent numbers
                return pick(r, new String[]{"1-2", "1-3", "1-10", "1+2", "1 - 2", "1e2", "100",
                    "1E2", "1.0e2", "10e1", ".1e3", "1e+2", "1e-2", "0.01", "1e", "1e+", "5.e1",
                    "50", "5.e", "5e1", "1e2e3", "1e2e", "100e3", "1e5.25", "1e5.5", "1..2",
                    "1.2..3", "007", "7", "07", "--1", "-1", "+-1", "-+1", "+- 1", "1,000",
                    "1000", "1,001", "1e-10", "1-3x", "1.2.3", "1.2x3", "1.2a", "1.2", "a-1",
                    "a.1", "a 1", "a1", "a_1", "a\t1", "a\tb"});
            }
            case 4: { // big / tiny numbers
                String s = pick(r, SPECIAL);
                return r.nextInt(2) == 0 ? s : "chr" + s;
            }
            case 5: { // blanks and whitespace
                return pick(r, new String[]{"", " ", "  ", "\t", "\n", "a", "a ", " a", "a  ",
                    " a ", "1", "1 ", " 1", "a\t", "\ta"});
            }
            case 6: { // case variants
                StringBuilder sb = new StringBuilder();
                int len = 1 + r.nextInt(5);
                for (int i = 0; i < len; i++) {
                    char c = (char) ('a' + r.nextInt(6));
                    sb.append(r.nextBoolean() ? Character.toUpperCase(c) : c);
                }
                if (r.nextBoolean()) {
                    sb.append(r.nextInt(15));
                }
                return sb.toString();
            }
            case 7: { // a near-copy of an earlier sibling (deep comparisons)
                if (siblings.isEmpty()) {
                    return chromLike(r);
                }
                String s = siblings.get(r.nextInt(siblings.size()));
                if (s.isEmpty()) {
                    return "x";
                }
                int pos = r.nextInt(s.length());
                char c = s.charAt(pos);
                String rep;
                switch (r.nextInt(6)) {
                    case 0:
                        rep = "";
                        break;
                    case 1:
                        rep = c == 'a' ? "A" : "a";
                        break;
                    case 2:
                        rep = "1";
                        break;
                    case 3:
                        rep = "_";
                        break;
                    case 4:
                        rep = "-";
                        break;
                    default:
                        rep = "" + (char) ('a' + r.nextInt(26));
                }
                return s.substring(0, pos) + rep + s.substring(pos + 1);
            }
            default: { // duplicates and ties
                if (siblings.isEmpty()) {
                    return "Chr1";
                }
                String s = siblings.get(r.nextInt(siblings.size()));
                return r.nextBoolean() ? s : s + "0";
            }
        }
    }

    private static final int[] UNICODE_LETTERS = {0xE1, 0xC1, 0xE0, 0xE4, 0xE2, 0xE5, 0xC5, 0xF8,
        0xD8, 0xF0, 0xD0, 0x141, 0x142, 0x1E9E, 0xDF, 0xC6, 0xE6, 0x152, 0x153, 0xDE, 0xFE, 0x132,
        0x133, 0x1F0, 0x1FC, 0x1FD, 0xFB01, 0xFB02, 0x212A, 0x2126, 0xB5, 0x39C, 0x3BC, 0x3A9,
        0x3C9, 0x3B1, 0x391, 0x430, 0x410, 0x4E2D, 0x6587, 0x3042, 0x30A2, 0xAC00, 0xD7A3,
        0x627, 0x660, 0x661, 0x6F1, 0x2160, 0x216B, 0x2172, 0xFF21, 0xFF11, 0xB2, 0xB3, 0xBD,
        0x2460, 0x2103, 0x2026, 0x2049, 0x2033, 0x2000, 0x2009, 0x2007, 0x00A0, 0x202F, 0x3000,
        0xFE4D, 0xFF3F, 0x2011, 0xFF0D, 0x1F600, 0x1F601, 0x2600, 0x2764, 0xE000, 0xE010,
        0x3788, 0x20000, 0x20010, 0x3400, 0x4DB5, 0x13000, 0x1E030, 0x10FFFD, 0xFFFD, 0x1680,
        0xFE10, 0x2A74, 0x222C, 0x3134A, 0xE0001, 0xE0100, 0x3234B, 0x1F900};
    private static final int[] UNICODE_MARKS = {0x301, 0x300, 0x302, 0x308, 0x30A, 0x303, 0x327,
        0x328, 0x338, 0x30C, 0x304, 0x345, 0x313, 0x20DD, 0x1AB0};
    private static final int[] UNICODE_INVISIBLE = {0x1, 0x9, 0x20B, 0x20C, 0x20D, 0xFEFF, 0xAD,
        0x34F, 0x488, 0x61C, 0x180B, 0x2000};

    static String unicodeLike(Random r, List<String> siblings) {
        int kind = r.nextInt(12);
        switch (kind) {
            case 0: { // base letter with precomposed vs decomposed accents
                int base = pick(r, new int[]{0x41, 0x45, 0x4F, 0x61, 0x6F, 0x391, 0x3B1, 0x410, 0x430,
                    0x49, 0x55, 0x4E, 0x53, 0x5A});
                int mark = UNICODE_MARKS[r.nextInt(UNICODE_MARKS.length)];
                String pre = new String(Character.toChars(base)) + new String(Character.toChars(mark));
                String post = r.nextInt(3) == 0 ? "" : Integer.toString(r.nextInt(12));
                String s;
                switch (r.nextInt(5)) {
                    case 0:
                        s = new String(Character.toChars(base));
                        break;
                    case 1:
                        s = new String(java.text.Normalizer.normalize(pre, java.text.Normalizer.Form.NFC));
                        break;
                    case 2:
                        s = pre;
                        break;
                    case 3:
                        s = new String(Character.toChars(base)) + new String(Character.toChars(mark))
                                + new String(Character.toChars(UNICODE_MARKS[r.nextInt(
                                        UNICODE_MARKS.length)]));
                        break;
                    default:
                        s = new String(Character.toChars(UNICODE_LETTERS[r.nextInt(
                                UNICODE_LETTERS.length)]));
                }
                return s + post;
            }
            case 1: { // expansions against their targets
                String a = pick(r, new String[]{"\u00C6", "\u00DF", "\u1E9E", "\u0132", "\uFB01",
                    "\u216B", "\uFF21", "\u00B2", "\u00BD", "\u2126", "\u00B5", "\u212B", "\u2103",
                    "\u2026", "\u2033", "\u2000", "\u00A0", "\uFE4D", "\u2460", "\u0660"});
                String b = pick(r, new String[]{"AE", "SS", "IJ", "FI", "XII", "A", "2", "1\u20442",
                    "\u03A9", "\u039C", "A\u030A", "\u00B0C", "...", "\u2032\u2032", " ", " ",
                    "_", "1", "0"});
                return r.nextBoolean() ? a : b;
            }
            case 2: { // invisible characters
                int inv = UNICODE_INVISIBLE[r.nextInt(UNICODE_INVISIBLE.length)];
                String base = r.nextBoolean() ? "a" : "chr1";
                int k = r.nextInt(4);
                if (k == 0) {
                    return new String(Character.toChars(inv));
                }
                if (k == 1) {
                    return base + new String(Character.toChars(inv));
                }
                if (k == 2) {
                    return base + new String(Character.toChars(inv)) + "b";
                }
                return base + new String(Character.toChars(inv)) + (char) ('a' + r.nextInt(3));
            }
            case 3: { // accent against a later letter difference
                String[] t = {"ab", "\u00E1a", "a\u00E1", "\u00E1b", "ab\u0301", "\u00C1a", "aB",
                    "Ab", "a\u0301b", "\u00E0b", "\u00E2a"};
                return pick(r, t) + (r.nextInt(3) == 0 ? "" : Integer.toString(r.nextInt(20)));
            }
            case 4: { // script mix
                int cp = UNICODE_LETTERS[r.nextInt(UNICODE_LETTERS.length)];
                return new String(Character.toChars(cp)) + (r.nextBoolean() ? "" : r.nextInt(100));
            }
            case 5: { // unassigned / private use / implicit ranges
                int cp = pick(r, new int[]{0x3234B, 0x3788, 0x20000 + r.nextInt(50), 0xE000 + r.nextInt(20),
                    0x10FF00 + r.nextInt(255), 0xFFF0 + r.nextInt(13), 0x1F900 + r.nextInt(80),
                    0x2FA1E, 0x3134A, 0x4DB5, 0x9FFF, 0xD7A3, 0xAC00 + r.nextInt(11172)});
                return new String(Character.toChars(cp));
            }
            case 6: { // secondary variants of symbols and punctuation
                int cp = pick(r, new int[]{0x2000, 0x2001, 0x2002, 0x2003, 0x2007, 0x2009, 0x200A,
                    0x205F, 0x3000, 0x1680, 0x202F, 0xA0, 0x20, 0xFE4D, 0xFE4B, 0xFE33, 0xFF3F,
                    0x5F, 0x2011, 0xFF0D, 0xFE63, 0x2D, 0xFE10, 0xFF0C, 0xFE50, 0x2C, 0xFE49,
                    0x33, 0x2033, 0x2032, 0x2057});
                return "p" + new String(Character.toChars(cp)) + (r.nextBoolean() ? "" : "1");
            }
            case 7: { // fullwidth and compatibility forms against ASCII
                int cp = pick(r, new int[]{0xFF11, 0xFF21, 0xFF41, 0x31, 0x41, 0x61, 0xFF10, 0x30,
                    0x2172, 0x2161, 0x49, 0x69, 0x2460, 0x31, 0xB2, 0x32});
                return new String(Character.toChars(cp)) + pick(r, new String[]{"", "x", "1", "A"});
            }
            case 8: { // case folding of special letters
                return pick(r, new String[]{"i", "I", "\u0131", "\u0130", "ss", "SS", "\u00DF",
                    "\u1E9E", "\uFB01", "FI", "Fi", "k", "K", "\u212A", "\u03BC", "\u00B5", "\u039C",
                    "\u03C9", "\u2126", "\u03A9"}) + (r.nextInt(2) == 0 ? "" : "" + r.nextInt(10));
            }
            default: { // random mixtures of everything above
                StringBuilder sb = new StringBuilder();
                int len = 1 + r.nextInt(6);
                for (int i = 0; i < len; i++) {
                    int k = r.nextInt(6);
                    if (k < 3) {
                        sb.appendCodePoint(UNICODE_LETTERS[r.nextInt(UNICODE_LETTERS.length)]);
                    } else if (k == 3) {
                        sb.appendCodePoint(UNICODE_MARKS[r.nextInt(UNICODE_MARKS.length)]);
                    } else if (k == 4) {
                        sb.append((char) ('0' + r.nextInt(10)));
                    } else {
                        sb.append(PUNCT.charAt(r.nextInt(PUNCT.length())));
                    }
                }
                return sb.toString();
            }
        }
    }

    private NaturalOrderFuzz() {
    }
}
