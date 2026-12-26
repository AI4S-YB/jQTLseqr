package qtlseq.util;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import qtlseq.rmath.RStrtod;

/**
 * NaturalOrder against the reference (R 4.1.2 / gtools 3.9.2 / C.UTF-8).
 *
 * The fixtures under /naturalorder are corpora produced by NaturalOrderFuzz
 * "gen" and permutations written by verify/r/mixedorder_oracle.R, which calls
 * gtools::mixedorder on them. Every behaviour asserted below was observed on
 * the reference first; none of it was taken from the gtools source.
 */
class NaturalOrderOracleTest {

    private static NaturalOrderFuzz.Result check(String name) throws Exception {
        Path dir = Paths.get("src", "test", "resources", "naturalorder");
        return NaturalOrderFuzz.check(dir.resolve(name + ".txt"), dir.resolve(name + ".expected"), 3);
    }

    private static List<String> sorted(String... xs) {
        return NaturalOrder.sorted(Arrays.asList(xs));
    }

    private static List<Object> tokens(String s) {
        List<Object> out = new ArrayList<>();
        for (NaturalOrder.Key k : NaturalOrder.tokenize(s)) {
            out.add(k.isNumber() ? (Object) Double.valueOf(k.value) : k.text);
        }
        return out;
    }

    @Test
    void asciiCorpusMatchesOracle() throws Exception {
        NaturalOrderFuzz.Result r = check("oracle-ascii");
        NaturalOrderFuzz.report(r, 0);
        assertAll(() -> assertEquals(0, r.mismatches, String.join("\n", r.examples)),
                () -> assertTrue(r.strings >= 50000, "corpus floor: " + r.strings));
    }

    @Test
    void unicodeCorpusMatchesOracle() throws Exception {
        NaturalOrderFuzz.Result r = check("oracle-unicode");
        NaturalOrderFuzz.report(r, 0);
        assertEquals(0, r.mismatches, String.join("\n", r.examples));
    }

    @Test
    void tokenizerMatchesObservedTokens() {
        assertAll(
                () -> assertEquals(Arrays.asList(50.0), tokens("5.e1")),
                () -> assertEquals(Arrays.asList(100.0, "e", 3.0), tokens("1e2e3")),
                () -> assertEquals(Arrays.asList(1.0, 0.2), tokens("1..2")),
                () -> assertEquals(Arrays.asList("a", -1.0), tokens("a-1")),
                () -> assertEquals(Arrays.asList("+", -1.0), tokens("+-1")),
                () -> assertEquals(Arrays.asList("+- ", 1.0), tokens("+- 1")),
                () -> assertEquals(Arrays.asList(1.0, "e+"), tokens("1e+")),
                () -> assertEquals(Arrays.asList(50.0, "x"), tokens("5.e1x")),
                () -> assertEquals(Arrays.asList(0.5), tokens("+.5")),
                () -> assertEquals(Arrays.asList(100000.0, 0.25), tokens("1e5.25")),
                () -> assertEquals(Arrays.asList(), tokens("")),
                () -> assertEquals(Arrays.asList("..."), tokens("...")));
    }

    @Test
    void numberConversionIsTheReferenceConversion() {
        // R_strtod5 rounds in an 80-bit long double at every step; for these
        // inputs that lands one ulp away from the correctly rounded double
        assertAll(
                () -> assertEquals(0x5A47A2ECC414A040L,
                        Double.doubleToRawLongBits(RStrtod.parse("8E126"))),
                () -> assertEquals(0x5A47A2ECC414A03FL,
                        Double.doubleToRawLongBits(Double.parseDouble("8E126"))),
                () -> assertEquals(0x1.7a03f8022c33ep411, RStrtod.parse(
                        "78090438935164071.83558486063858E+107")),
                () -> assertEquals(0.0, RStrtod.parse("0e9999"), "big exponent on zero stays zero"),
                () -> assertEquals(0x8000000000000000L,
                        Double.doubleToRawLongBits(RStrtod.parse("-0"))),
                () -> assertEquals(Double.POSITIVE_INFINITY, RStrtod.parse("1e9999")),
                () -> assertEquals(0.0, RStrtod.parse("1e-9999")),
                () -> assertEquals(50.0, RStrtod.parse("5.e1")),
                () -> assertEquals(0x1.09e5b4ba43aa2p69, RStrtod.parse("613117404857913053966")),
                () -> assertTrue(Double.isNaN(RStrtod.parse("x"))));
    }

    @Test
    void orderingRulesMatchTheProbes() {
        assertAll(
                // blanks first, then numbers by value, a number before a missing token
                // (1a1 before 1a), a missing token before text
                () -> assertEquals(Arrays.asList("", "", "1", "1", "1a1", "1a", "1b", "a"),
                        sorted("1b", "1a1", "", "1", "a", "1a", "", "1")),
                // spellings of one value tie and keep input order
                () -> assertEquals(Arrays.asList("1a", "01a", "1.0a", "1e0a", "1.00a"),
                        sorted("1a", "01a", "1.0a", "1e0a", "1.00a")),
                () -> assertEquals(Arrays.asList("05", "5.0", "5e0", "5", "05"),
                        sorted("05", "5.0", "5e0", "5", "05")),
                // signs bind to the following number
                () -> assertEquals(Arrays.asList("1-10", "1-3", "1-2", "1+2", "1 - 2"),
                        sorted("1-2", "1-3", "1-10", "1+2", "1 - 2")),
                () -> assertEquals(Arrays.asList("-1", "--1", "-+1", "+-1", "+- 1"),
                        sorted("--1", "-1", "+-1", "-+1", "+- 1")),
                // a number sorts before a missing token, a missing token before text
                () -> assertEquals(Arrays.asList("1.2.3", "1.2", "1.2a", "1.2x3"),
                        sorted("1.2.3", "1.2x3", "1.2a", "1.2")),
                () -> assertEquals(Arrays.asList("v1.10", "v1.2", "v1.9.1", "v1.9", "v1.9b", "v2.0"),
                        sorted("v1.9", "v1.10", "v1.2", "v2.0", "v1.9.1", "v1.9b")),
                () -> assertEquals(Arrays.asList("a1", "a1a1", "a1a1a", "a1a", "a1b", "a", "aa"),
                        sorted("a", "a1", "a1a", "a1a1", "a1b", "a1a1a", "aa")),
                // text compares in the reference locale's collation after
                // case folding: low line before hyphen, hyphen before asterisk
                () -> assertEquals(Arrays.asList("Chr1", "Chr1_alt", "Chr1_ALT", "Chr1-alt", "Chr1alt"),
                        sorted("Chr1_alt", "Chr1", "Chr1_ALT", "Chr1alt", "Chr1-alt")),
                () -> assertEquals(Arrays.asList("1", "1-", "1*", "1+"), sorted("1+", "1", "1-", "1*")),
                () -> assertEquals(Arrays.asList("a-1", "a.1", "a1", "a 1", "a_1"),
                        sorted("a_1", "a-1", "a.1", "a 1", "a1")),
                () -> assertEquals(Arrays.asList("a1", "a\t1", "a 1"), sorted("a\t1", "a 1", "a1")),
                () -> assertEquals(Arrays.asList("a1", "a1a", "a2", "a", "ab"),
                        sorted("a", "a1", "ab", "a1a", "a2")),
                // case-insensitive: equal after folding, so input order decides
                () -> assertEquals(Arrays.asList("Chr2", "chr2"), sorted("Chr2", "chr2")),
                () -> assertEquals(Arrays.asList("chr2", "Chr2"), sorted("chr2", "Chr2")),
                () -> assertEquals(Arrays.asList("a", "A", "ab", "AB", "aB", "Ab", "B"),
                        sorted("a", "A", "ab", "AB", "aB", "Ab", "B")),
                // the reference's 16-case corpus
                () -> assertEquals(Arrays.asList("1", "2", "10", "Chr1", "Chr1_alt", "Chr2", "chr2",
                        "Chr3", "Chr10", "ChrM", "chrX", "contig.100", "contig.9", "scaffold_1",
                        "scaffold_3", "scaffold_20"),
                        sorted("Chr1", "Chr2", "Chr10", "Chr3", "scaffold_1", "scaffold_20", "scaffold_3",
                                "chrX", "chr2", "ChrM", "1", "2", "10", "Chr1_alt", "contig.100",
                                "contig.9")));
    }

    @Test
    void collationMatchesTheLocaleProbes() {
        BaselineCollation col = BaselineCollation.getInstance();
        String[] chain = {" ", "_", "-", ",", ";", ":", "!", "?", ".", "'", "\"", "(", ")", "[", "]",
                "{", "}", "@", "*", "/", "\\", "&", "#", "%", "`", "^", "+", "<", "=", ">", "|", "~",
                "$", "0", "1", "9", "A", "B", "Z"};
        List<String> problems = new ArrayList<>();
        for (int i = 1; i < chain.length; i++) {
            if (col.compare(chain[i - 1], chain[i]) >= 0) {
                problems.add("'" + chain[i - 1] + "' !< '" + chain[i] + "'");
            }
        }
        assertAll(() -> assertTrue(problems.isEmpty(), String.join("; ", problems)),
                () -> assertEquals(0, col.compare("é", "e\u0301"), "precomposed equals decomposed"),
                () -> assertEquals(0, col.compare("a", "A"), "case folds"),
                () -> assertTrue(col.compare("ss", "ß") < 0 && col.compare("ß", "st") < 0,
                        "sharp s sits between ss and st"),
                () -> assertTrue(col.compare("ae", "Æ") < 0 && col.compare("Æ", "af") < 0,
                        "AE sits between ae and af"),
                () -> assertTrue(col.compare("th", "ti") < 0 && col.compare("ti", "u") < 0
                        && col.compare("u", "Þ") < 0, "thorn is its own element after u"),
                () -> assertTrue(col.compare("aá", "ab") < 0 && col.compare("áb", "ab") > 0,
                        "level 1 first (aá < ab), then accents (ab < áb)"),
                () -> assertEquals(0, col.compare("a\u0001b", "ab"), "controls are invisible"),
                () -> assertEquals(0, col.compare("aa", "a\u200ba"), "zero width is invisible"));
    }
}
