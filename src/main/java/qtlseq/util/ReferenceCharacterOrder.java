package qtlseq.util;

// SPDX-License-Identifier: GPL-3.0-only

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.text.Collator;
import com.ibm.icu.text.RuleBasedCollator;
import com.ibm.icu.util.ULocale;
import com.ibm.icu.util.VersionInfo;

/**
 * Raw character comparison of the frozen R 4.1.2 / ICU 70.1 root reference.
 * This is not the folded text-token order used by {@link NaturalOrder}.
 * Distinct spellings can collate equally; callers must preserve their identity
 * and apply the appropriate R sort/grouping semantics, not add a lexical tie-break.
 */
public final class ReferenceCharacterOrder {
    private static final VersionInfo ICU = VersionInfo.getInstance(70, 1, 0, 0);
    private static final VersionInfo UNICODE = VersionInfo.getInstance(14, 0, 0, 0);
    private static final VersionInfo COLLATION = VersionInfo.getInstance(153, 112, 0, 0);
    private static final Comparator<String> COMPARATOR = ReferenceCharacterOrder::compare;

    private static final class Holder {
        static final RuleBasedCollator COLLATOR = configuredCollator();
    }

    /** Raw R character comparison, with NA (null) last and no spelling tie-break. */
    public static int compare(String a, String b) {
        if (a == b) { return 0; }
        if (a == null) { return 1; }
        if (b == null) { return -1; }
        return Holder.COLLATOR.compare(a, b);
    }

    /** Comparator for stable order()/multi-key grouping, with NA last. */
    public static Comparator<String> comparator() {
        return COMPARATOR;
    }

    /**
     * ggplot2 3.3.5 character levels: sort(unique(x), na.last=TRUE).
     * R's character value sort is not stable for collation-equivalent spellings.
     */
    public static List<String> sortedUnique(List<String> values) {
        List<String> unique = new ArrayList<>(new LinkedHashSet<>(values));
        return RCharacterSort.sorted(unique, COMPARATOR, false, true);
    }

    /** Immutable configuration fingerprint for independent verification. */
    public static String configuration() {
        RuleBasedCollator c = Holder.COLLATOR;
        return "ICU=" + VersionInfo.ICU_VERSION + " Unicode=" + UCharacter.getUnicodeVersion()
                + " UCA=" + c.getUCAVersion() + " collation=" + c.getVersion()
                + " actual=root valid=root strength=tertiary normalization=off"
                + " caseFirst=off caseLevel=off french=off numeric=off alternate=non-ignorable"
                + " maxVariable=punctuation variableTop=0BFFFFFF reorder=[] frozen=" + c.isFrozen();
    }

    // Package-private construction/guards allow negative tests without exposing
    // or mutating the shared frozen instance.
    static RuleBasedCollator configuredCollator() {
        RuleBasedCollator c = (RuleBasedCollator) Collator.getInstance(ULocale.ROOT);
        requireReferenceData(VersionInfo.ICU_VERSION, UCharacter.getUnicodeVersion(),
                c.getUCAVersion(), c.getVersion(), c.getLocale(ULocale.ACTUAL_LOCALE),
                c.getLocale(ULocale.VALID_LOCALE));
        c.setStrength(Collator.TERTIARY);
        c.setDecomposition(Collator.NO_DECOMPOSITION);
        c.setFrenchCollation(false);
        c.setAlternateHandlingShifted(false);
        c.setCaseLevel(false);
        c.setUpperCaseFirst(false);
        c.setLowerCaseFirst(false); // OFF is observably different from LOWER_FIRST.
        c.setNumericCollation(false);
        c.setMaxVariable(Collator.ReorderCodes.PUNCTUATION);
        c.setReorderCodes();
        if (c.getStrength() != Collator.TERTIARY || c.getDecomposition() != Collator.NO_DECOMPOSITION
                || c.isFrenchCollation() || c.isAlternateHandlingShifted() || c.isCaseLevel()
                || c.isUpperCaseFirst() || c.isLowerCaseFirst() || c.getNumericCollation()
                || c.isHiraganaQuaternary() || c.getMaxVariable() != Collator.ReorderCodes.PUNCTUATION
                || c.getVariableTop() != 0x0BFFFFFF || c.getReorderCodes().length != 0) {
            throw new IllegalStateException("ICU root attributes differ from the frozen R reference");
        }
        c.freeze();
        if (!c.isFrozen()) { throw new IllegalStateException("Reference collator is not frozen"); }
        return c;
    }

    static void requireReferenceData(VersionInfo icu, VersionInfo unicode, VersionInfo uca,
            VersionInfo collation, ULocale actual, ULocale valid) {
        if (!ICU.equals(icu) || !UNICODE.equals(unicode) || !UNICODE.equals(uca)
                || !COLLATION.equals(collation) || !ULocale.ROOT.equals(actual) || !ULocale.ROOT.equals(valid)) {
            throw new IllegalStateException("Expected ICU 70.1 / Unicode-UCA 14 / collation 153.112 / root; got "
                    + icu + " / " + unicode + " / " + uca + " / " + collation + " / " + actual + " / " + valid);
        }
    }

    private ReferenceCharacterOrder() { }
}
