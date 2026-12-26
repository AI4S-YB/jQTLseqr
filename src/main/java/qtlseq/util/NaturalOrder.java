package qtlseq.util;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Behavioural re-implementation written against a specification derived by
 * black-box observation of the reference; see the class comment for the
 * clean-room caveat.
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import qtlseq.rmath.RStrtod;

/**
 * Ordering of character keys with embedded numbers - the order the reference
 * pipeline gives chromosome names when it builds factor levels (in R:
 * gtools::mixedsort with its default arguments, "Chr2" before "Chr10").
 *
 * This is a behavioural re-implementation written against a specification
 * that was derived by black-box observation of the reference (the probe and
 * oracle scripts under verify/). It is not a translation of the reference
 * function: strings are compared pairwise and the permutation comes from a
 * stable sort, instead of ranking chunk columns. The author had read the
 * gtools source while writing the earlier port that this class replaces, so
 * this is not a certified clean-room development; the differential tests are
 * what carry the guarantee.
 *
 * Specification, as observed (reference: R 4.1.2, gtools 3.9.2, C.UTF-8):
 * <ul>
 * <li>A string is a sequence of number tokens and the text between them.
 *     A number token is an optional sign, digits with an optional fraction
 *     (a lone leading dot is allowed), and an optional exponent; it needs at
 *     least one digit, and "5." followed by an exponent is one token.</li>
 * <li>Two strings are compared token by token. At the first position where
 *     they differ: a number sorts before a missing token, a missing token
 *     before text; two numbers by value (spellings of one value tie:
 *     "1", "01", "1.0", "1e0"); two texts by their level.</li>
 * <li>Text tokens are ranked per chunk position like factor levels: the
 *     distinct case-folded texts seen at a position are ordered by the
 *     reference locale's collation, and texts that compare equal without
 *     being the same string keep the order of the rows in which they first
 *     appear at that position. A level decides before any later token does.
 *     Text made of weightless characters only (controls, zero-width
 *     characters) is transparent and does not occupy a position.</li>
 * <li>Strings that compare equal keep their input order (stable).</li>
 * <li>The empty string sorts before everything else.</li>
 * </ul>
 * Number values use the reference's own conversion (RStrtod), and text uses
 * the reference locale's collation (BaselineCollation), because both differ
 * from the obvious Java equivalents in ways that reorder real inputs.
 *
 * Outside the verified domain: strings containing U+FFFE or U+FFFF (the
 * reference's case folding rejects them with an error); strings beginning
 * with "$@" directly followed by a number (the reference's own tokenizer
 * misparses them: "$@7" ranks between "@" and "%7" instead of next to
 * "$7" - a defect of the reference, deliberately not reproduced; the test
 * generators keep the sequence out of their corpora); and number tokens
 * whose value lands on the x87 division's documented one-ulp error (about
 * 0.004% of long, large-exponent tokens; see README "Chromosome ordering").
 */
public final class NaturalOrder {

    private NaturalOrder() {
    }

    /** Indices that sort x ascending: x[order[0]], x[order[1]], ... Stable. */
    public static int[] order(List<String> x) {
        int n = x.size();
        List<List<Key>> keys = new ArrayList<>(n);
        for (String s : x) {
            keys.add(tokenize(s));
        }
        dropInvisible(keys);
        rankTexts(keys);
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
        }
        Arrays.sort(idx, (c, d) -> compare(keys.get(c), x.get(c).isEmpty(), keys.get(d), x.get(d).isEmpty()));
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = idx[i];
        }
        return out;
    }

    /** The values of x in ascending order (a new list; x itself is left alone). */
    public static List<String> sorted(Collection<String> x) {
        List<String> src = new ArrayList<>(x);
        int[] ord = order(src);
        List<String> out = new ArrayList<>(src.size());
        for (int i : ord) {
            out.add(src.get(i));
        }
        return out;
    }

    /** One token: a number (with its value) or a run of text (with its level). */
    static final class Key {
        final double value;
        final String text;
        int rank = Integer.MIN_VALUE;   // level of the folded text at its position among this call's texts

        Key(double value) {
            this.value = value;
            this.text = null;
        }

        Key(String text) {
            this.value = Double.NaN;
            this.text = text;
        }

        boolean isNumber() {
            return text == null;
        }
    }

    /**
     * Removes text tokens that carry no weight at all (controls, zero-width
     * characters): the reference treats them as transparent, so "2" and
     * "0" + "2" compare equal, and a string made of such tokens only
     * compares like a string with no token there. Only the literal empty
     * string is a blank.
     */
    private static void dropInvisible(List<List<Key>> keys) {
        BaselineCollation col = BaselineCollation.getInstance();
        Map<String, Boolean> invisible = new HashMap<>();
        for (List<Key> seq : keys) {
            seq.removeIf(k -> !k.isNumber() && invisible.computeIfAbsent(k.text,
                    t -> col.compareFolded(col.fold(t), "") == 0));
        }
    }

    /**
     * Gives every text token its level, as the reference does when it turns
     * the text pieces of each chunk position into a factor: the distinct
     * folded texts seen at that position are ordered by the locale's
     * collation, and pieces that compare equal without being the same
     * string keep the order of the rows in which they first appear there. A
     * level decides before any later token does.
     */
    private static void rankTexts(List<List<Key>> keys) {
        BaselineCollation col = BaselineCollation.getInstance();
        Map<String, String> folded = new HashMap<>();
        int width = 0;
        for (List<Key> seq : keys) {
            width = Math.max(width, seq.size());
        }
        for (int p = 0; p < width; p++) {
            List<String> distinct = new ArrayList<>();
            for (List<Key> seq : keys) {
                if (p < seq.size() && !seq.get(p).isNumber()) {
                    Key k = seq.get(p);
                    String f = folded.computeIfAbsent(k.text, col::fold);
                    if (!distinct.contains(f)) {
                        distinct.add(f);
                    }
                }
            }
            distinct.sort(col::compareFolded);      // stable: equal texts keep row order
            Map<String, Integer> level = new HashMap<>();
            for (int i = 0; i < distinct.size(); i++) {
                level.put(distinct.get(i), i);
            }
            for (List<Key> seq : keys) {
                if (p < seq.size() && !seq.get(p).isNumber()) {
                    Key k = seq.get(p);
                    k.rank = level.get(folded.get(k.text));
                }
            }
        }
    }

    static List<Key> tokenize(String s) {
        List<Key> out = new ArrayList<>();
        int n = s.length();
        int textStart = 0;
        int i = 0;
        while (i < n) {
            int end = numberEnd(s, i);
            if (end > i) {
                if (i > textStart) {
                    out.add(new Key(s.substring(textStart, i)));
                }
                out.add(new Key(RStrtod.parse(s.substring(i, end))));
                i = end;
                textStart = end;
            } else {
                i++;
            }
        }
        if (n > textStart) {
            out.add(new Key(s.substring(textStart, n)));
        }
        return out;
    }

    /**
     * Length of the number token starting at i (its end index), or -1 when
     * no number starts there. Scans [+-]? ( digits [. digits*] | . digits )
     * ([eE] [+-]? digits)?; the exponent needs a digit and "5.e1" is one
     * token, both as observed.
     */
    static int numberEnd(String s, int i) {
        int n = s.length();
        int j = i;
        if (s.charAt(j) == '+' || s.charAt(j) == '-') {
            j++;
        }
        int intDigits = 0;
        while (j < n && isDigit(s.charAt(j))) {
            j++;
            intDigits++;
        }
        int fracDigits = 0;
        if (j < n && s.charAt(j) == '.') {
            int k = j + 1;
            while (k < n && isDigit(s.charAt(k))) {
                k++;
                fracDigits++;
            }
            if (intDigits > 0 || fracDigits > 0) {
                j = k;
            }
        }
        if (intDigits == 0 && fracDigits == 0) {
            return -1;
        }
        if (j < n && (s.charAt(j) == 'e' || s.charAt(j) == 'E')) {
            int k = j + 1;
            if (k < n && (s.charAt(k) == '+' || s.charAt(k) == '-')) {
                k++;
            }
            int expDigits = 0;
            while (k < n && isDigit(s.charAt(k))) {
                k++;
                expDigits++;
            }
            if (expDigits > 0) {
                j = k;
            }
        }
        return j;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    static int compare(List<Key> a, boolean aBlank, List<Key> b, boolean bBlank) {
        if (aBlank || bBlank) {
            // blanks (the empty string) sort before everything, numbers included
            return aBlank == bBlank ? 0 : (aBlank ? -1 : 1);
        }
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            Key x = a.get(i);
            Key y = b.get(i);
            boolean xn = x.isNumber();
            boolean yn = y.isNumber();
            if (xn && yn) {
                // -0.0 and 0.0 are one value here, as in R's comparison
                if (x.value < y.value) {
                    return -1;
                }
                if (x.value > y.value) {
                    return 1;
                }
            } else if (xn != yn) {
                return xn ? -1 : 1;
            } else {
                int c = Integer.compare(x.rank, y.rank);
                if (c != 0) {
                    return c;
                }
            }
        }
        if (a.size() != b.size()) {
            // one string has a further token: a number there sorts first, text last
            boolean aLonger = a.size() > b.size();
            Key extra = aLonger ? a.get(n) : b.get(n);
            if (extra.isNumber()) {
                return aLonger ? -1 : 1;
            }
            return aLonger ? 1 : -1;
        }
        return 0;
    }
}
