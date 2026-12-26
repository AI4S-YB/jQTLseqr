package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Structural faults must never be excused by the countSNPs classifier. */
class CheckUbDiffTest {
    @TempDir
    Path tmp;

    private static final String HEADER = "\"CHROM\",\"nSNPs\",\"value\"\n";
    private static final String REF = HEADER + "\"Chr1\",2,0.1\n\"Chr1\",2,0.2\n\"Chr1\",2,0.3\n";

    private void check(String reference, String java) throws Exception {
        Path r = tmp.resolve("r.csv"), j = tmp.resolve("j.csv");
        Files.writeString(r, reference);
        Files.writeString(j, java);
        CheckUbDiff.requireSignature(r, j);
    }

    @Test
    void aContiguousChromosomeSuffixIsTheNamedSignature() {
        assertDoesNotThrow(() -> check(REF, HEADER + "\"Chr1\",2,0.1\n\"Chr1\",3,0.2\n\"Chr1\",3,0.3\n"));
    }

    @Test
    void everyChromosomeMayHaveItsOwnSuffixIncludingInterleavedGroups() {
        String r = HEADER + "\"a\",2,0\n\"b\",2,0\n\"a\",2,1\n\"b\",2,1\n";
        String j = HEADER + "\"a\",2,0\n\"b\",3,0\n\"a\",3,1\n\"b\",3,1\n";
        assertDoesNotThrow(() -> check(r, j));
    }

    @Test
    void scatteredChangesDoNotBecomeASuffixJustBecauseTheTailChanged() {
        assertThrows(Exception.class,
                () -> check(REF, HEADER + "\"Chr1\",3,0.1\n\"Chr1\",2,0.2\n\"Chr1\",3,0.3\n"));
        assertThrows(Exception.class,
                () -> check(REF, HEADER + "\"Chr1\",3,0.1\n\"Chr1\",3,0.2\n\"Chr1\",2,0.3\n"));
    }

    @Test
    void extraFieldsMissingFieldsAndHeadersCannotBeIgnored() {
        for (String value : new String[] {
                HEADER + "\"Chr1\",2,0.1\n\"Chr1\",2,0.2\n\"Chr1\",3,0.3,extra\n",
                HEADER + "\"Chr1\",2,0.1\n\"Chr1\",2,0.2\n\"Chr1\",3\n",
                REF.replace("\"value\"", "\"renamed\""),
                REF.replace("\"value\"", "\"value\",\"new\"")}) {
            assertThrows(Exception.class, () -> check(REF, value), value);
        }
    }

    @Test
    void emptyDeletedAddedAndTruncatedRecordsFail() {
        for (String value : new String[] {"", HEADER, REF.substring(0, REF.length() - 1),
                REF + "\"Chr1\",3,0.4\n", REF.replace("\"Chr1\",2,0.2\n", "")}) {
            assertThrows(Exception.class, () -> check(REF, value));
        }
        assertThrows(Exception.class, () -> check("", ""));
    }

    @Test
    void invalidCountsAndNonCountChangesFail() {
        for (String count : new String[] {"NaN", "Inf", "Infinity", "NA", "-1", "2.5", "4", "2"}) {
            String j = HEADER + "\"Chr1\",2,0.1\n\"Chr1\",2,0.2\n\"Chr1\"," + count + ",0.3\n";
            assertThrows(Exception.class, () -> check(REF, j));
        }
        assertThrows(Exception.class, () -> check(REF, REF.replace("2,0.3", "3,NaN")));
    }

    @Test
    void quotedCommasEscapedQuotesAndNewlinesAreActualCsvFields() {
        String r = HEADER + "\"a,b\",2,\"line1\nline2\"\n\"a,b\",2,\"a\"\"b\"\n";
        String j = HEADER + "\"a,b\",2,\"line1\nline2\"\n\"a,b\",3,\"a\"\"b\"\n";
        assertDoesNotThrow(() -> check(r, j));
        assertThrows(Exception.class, () -> check(r, j.replace("line2", "line3")));
        assertThrows(Exception.class, () -> check(r, j.replace("\"a,b\",3", "\"a,b,3")));
    }

    @Test
    void identicalCellsAndDifferentLineEndingsAreNotAUbClassification() {
        assertThrows(Exception.class, () -> check(REF, REF));
        String j = REF.replace("2,0.3", "3,0.3").replace("\n", "\r\n");
        assertThrows(Exception.class, () -> check(REF, j));
    }

    @Test
    void equalTotalCarriageReturnsCannotHidePermutedRecordTerminators() {
        String header = "\"CHROM\",\"nSNPs\",\"value\"";
        String r = header + "\r\n\"Chr1\",2,0.1\n\"Chr1\",2,0.2\n\"Chr1\",2,0.3\n";
        String j = header + "\n\"Chr1\",2,0.1\r\n\"Chr1\",3,0.2\n\"Chr1\",3,0.3\n";
        assertThrows(Exception.class, () -> check(r, j), "same CR total is not the same record-ending sequence");
        String loneR = header + "\r\"Chr1\",2,0.1\n\"Chr1\",2,0.2\n\"Chr1\",2,0.3\n";
        String loneJ = header + "\n\"Chr1\",2,0.1\r\"Chr1\",3,0.2\n\"Chr1\",3,0.3\n";
        assertThrows(Exception.class, () -> check(loneR, loneJ));
        assertThrows(Exception.class, () -> check(r, j.replaceFirst("\\r\\n", "\r")));
    }

    @Test
    void quotedCarriageReturnsAndLineFeedsAreFieldsNotRecordTerminators() {
        String header = "\"CHROM\",\"nSNPs\",\"value\r\nheader\"\n";
        String r = header + "\"a\rb\",2,\"line\r\nsecond\"\n\"a\rb\",2,\"tail\r\"\n";
        String j = header + "\"a\rb\",2,\"line\r\nsecond\"\n\"a\rb\",3,\"tail\r\"\n";
        assertDoesNotThrow(() -> check(r, j));
        assertThrows(Exception.class, () -> check(r, j.replace("tail\r", "tail\n")),
                "embedded CR is still a byte-significant field value");
    }

    @Test
    void matchingCrLfTerminatorsCanBeExplainedButChangedOnesCannot() {
        String r = REF.replace("\n", "\r\n");
        String j = REF.replace("2,0.3", "3,0.3").replace("\n", "\r\n");
        assertDoesNotThrow(() -> check(r, j), "classifier compares exact terminators, not a blanket CR ban");
        assertThrows(Exception.class, () -> check(r, j.substring(0, j.length() - 2) + "\r"));
    }

    @Test
    void actualRQuotedHeaderFixtureKeepsEmbeddedCrAndLfInsideLexicalFields() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/csv-writer/quoted-headers.csv")) {
            assertNotNull(in, "actual R 4.1.2 write.csv fixture must exist");
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<List<String>> rows = CheckUbDiff.records(text);
            assertEquals(4, rows.size(), "header plus three actual R records");
            for (List<String> row : rows) { assertEquals(3, row.size()); }
            assertTrue(rows.get(0).get(1).contains("\r"));
            assertEquals("\"line\nend\"", rows.get(2).get(2));
        }
    }

    @Test
    void malformedQuotesAndTrailingPartialRecordsCannotBeCountSignatures() {
        String j = REF.replace("2,0.3", "3,0.3");
        for (String bad : new String[] {
                j.replace("\"Chr1\",3", "\"Chr1\"x,3"),
                j.replace("\"Chr1\",3", "Chr\"1,3"),
                j.substring(0, j.length() - 1),
                j + "\"unfinished\n"
        }) {
            assertThrows(Exception.class, () -> check(REF, bad));
        }
    }
}
