package qtlseq.util;

// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ibm.icu.text.Collator;
import com.ibm.icu.text.RuleBasedCollator;
import com.ibm.icu.util.ULocale;
import com.ibm.icu.util.VersionInfo;

class ReferenceCharacterOrderTest {
    @TempDir Path temporary;

    @Test
    void completeIndependentRawSequencesAndActualApis() throws Exception {
        ReferenceCharacterOracle.check(Path.of("src/test/resources/raw-character"), temporary);
    }

    @Test
    void frozenConfigurationRejectsMutationAndWrongReferenceData() {
        RuleBasedCollator c = ReferenceCharacterOrder.configuredCollator();
        assertTrue(c.isFrozen());
        assertThrows(UnsupportedOperationException.class, () -> c.setStrength(Collator.PRIMARY));
        assertThrows(UnsupportedOperationException.class, () -> c.setDecomposition(Collator.CANONICAL_DECOMPOSITION));
        VersionInfo icu = VersionInfo.getInstance(70, 1), unicode = VersionInfo.getInstance(14), data = VersionInfo.getInstance(153, 112);
        ReferenceCharacterOrder.requireReferenceData(icu, unicode, unicode, data, ULocale.ROOT, ULocale.ROOT);
        assertThrows(IllegalStateException.class, () -> ReferenceCharacterOrder.requireReferenceData(
                VersionInfo.getInstance(71), unicode, unicode, data, ULocale.ROOT, ULocale.ROOT));
        assertThrows(IllegalStateException.class, () -> ReferenceCharacterOrder.requireReferenceData(
                icu, VersionInfo.getInstance(13), unicode, data, ULocale.ROOT, ULocale.ROOT));
        assertThrows(IllegalStateException.class, () -> ReferenceCharacterOrder.requireReferenceData(
                icu, unicode, VersionInfo.getInstance(13), data, ULocale.ROOT, ULocale.ROOT));
        assertThrows(IllegalStateException.class, () -> ReferenceCharacterOrder.requireReferenceData(
                icu, unicode, unicode, VersionInfo.getInstance(153, 113), ULocale.ROOT, ULocale.ROOT));
        assertThrows(IllegalStateException.class, () -> ReferenceCharacterOrder.requireReferenceData(
                icu, unicode, unicode, data, ULocale.ENGLISH, ULocale.ROOT));
        assertThrows(IllegalStateException.class, () -> ReferenceCharacterOrder.requireReferenceData(
                icu, unicode, unicode, data, ULocale.ROOT, ULocale.ENGLISH));
    }

    @Test
    void hostSettingsAndCloneMutationCannotChangeSharedOrdering() {
        Locale old = Locale.getDefault();
        ULocale oldIcu = ULocale.getDefault();
        TimeZone oldZone = TimeZone.getDefault();
        String original = ReferenceCharacterOrder.configuration();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            ULocale.setDefault(new ULocale("tr_TR"));
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Apia"));
            RuleBasedCollator changed = ReferenceCharacterOrder.configuredCollator().cloneAsThawed();
            changed.setStrength(Collator.PRIMARY);
            assertEquals(0, changed.compare("a", "A"));
            assertTrue(ReferenceCharacterOrder.compare("a", "A") < 0);
            assertTrue(ReferenceCharacterOrder.compare("\u0430", "\u0410") < 0);
            assertEquals(original, ReferenceCharacterOrder.configuration());
        } finally {
            Locale.setDefault(old); ULocale.setDefault(oldIcu); TimeZone.setDefault(oldZone);
        }
    }

    @Test
    void incorrectSettingsAreObservableRatherThanAcceptedHeuristics() {
        RuleBasedCollator exact = ReferenceCharacterOrder.configuredCollator();
        RuleBasedCollator normalized = exact.cloneAsThawed(); normalized.setDecomposition(Collator.CANONICAL_DECOMPOSITION);
        assertNotEquals(Integer.signum(exact.compare("a\u0315\u0300", "a\u0300\u0315")),
                Integer.signum(normalized.compare("a\u0315\u0300", "a\u0300\u0315")));
        RuleBasedCollator numeric = exact.cloneAsThawed(); numeric.setNumericCollation(true);
        assertNotEquals(Integer.signum(exact.compare("2", "10")), Integer.signum(numeric.compare("2", "10")));
        assertNotEquals(Integer.signum(exact.compare("\u0430", "\u0410")),
                Integer.signum(java.text.Collator.getInstance(Locale.ROOT).compare("\u0430", "\u0410")));
        assertTrue(ReferenceCharacterOrder.compare("fi", "\uFF46\uFF49") < 0);
        assertTrue(ReferenceCharacterOrder.compare("\uFF46\uFF49", "\uFB01") < 0);
        assertEquals(0, ReferenceCharacterOrder.compare("\u00E9", "e\u0301"));
        assertEquals(Arrays.asList("a", "A", null), ReferenceCharacterOrder.sortedUnique(Arrays.asList("A", null, "a", "A")));
    }
}
