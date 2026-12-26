package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Finite ULP diagnosis never excuses structure, masks or sign changes. */
class CheckUlpDiffTest {
    @TempDir
    Path tmp;

    private void check(String a, String b) throws Exception {
        Path r = tmp.resolve("r.csv"), j = tmp.resolve("j.csv");
        Files.writeString(r, a);
        Files.writeString(j, b);
        CheckUlpDiff.requireSmallNumericDiff(r, j);
    }

    @Test
    void aSmallSameSignNumericDifferenceCanBeDiagnosed() {
        assertDoesNotThrow(() -> check("\"Gprime\"\n1\n", "\"Gprime\"\n" + Math.nextUp(1.0) + "\n"));
        assertDoesNotThrow(() -> check("\"Gprime\"\n-1\n", "\"Gprime\"\n" + Math.nextDown(-1.0) + "\n"));
    }

    @Test
    void oppositeSignsAndNonfiniteMasksAreAlwaysReal() {
        for (String value : new String[] {"-1", "Infinity", "NaN", "NA", "0.0"}) {
            assertThrows(Exception.class, () -> check("\"Gprime\"\n1\n", "\"Gprime\"\n" + value + "\n"));
        }
    }

    @Test
    void missingExtraAndAlteredRecordsCannotBeUlp() {
        String r = "\"CHROM\",\"Gprime\"\n\"a,b\",1\n";
        for (String j : new String[] {"", "\"CHROM\",\"Gprime\"\n", r + "\"a,b\",2\n",
                r.replace(",1\n", ",1.0000000000000002,extra\n"), r.replace("Gprime", "renamed"),
                r.replace("a,b", "a,c"), r.replace(",1\n", ",1.0000000000000002")}) {
            assertThrows(Exception.class, () -> check(r, j));
        }
    }

    @Test
    void identicalValuesOrRepresentationOnlyChangesAreNotUlpDifferences() {
        assertThrows(Exception.class, () -> check("Gprime\n1\n", "Gprime\n1\n"));
        assertThrows(Exception.class, () -> check("Gprime\n1\n", "Gprime\n1.0\n"));
    }

    @Test
    void permutedCrLfAndLfTerminatorsRemainStructuralEvenWithEqualCrTotals() {
        String r = "\"CHROM\",\"Gprime\"\r\n\"a\",1\n\"a\",2\n";
        String j = "\"CHROM\",\"Gprime\"\n\"a\",1\r\n\"a\",2.0000000000000004\n";
        assertThrows(Exception.class, () -> check(r, j));
        assertThrows(Exception.class, () -> check(r.replace("\r\n", "\r"), j.replace("\r\n", "\r")));
    }

    @Test
    void anyChangedRecordEndingIsRealNotANumericDiagnosis() {
        String r = "\"Gprime\"\n1\n";
        for (String j : new String[] {"\"Gprime\"\r\n1.0000000000000002\n",
                "\"Gprime\"\n1.0000000000000002\r\n", "\"Gprime\"\n1.0000000000000002\r"}) {
            assertThrows(Exception.class, () -> check(r, j));
        }
        assertThrows(Exception.class, () -> check("\"Gprime\"\r1\n", "\"Gprime\"\r\n1.0000000000000002\n"));
    }

    @Test
    void quotedCrLfHeaderAndValueArePreservedAndDoNotMaskRecordBoundaries() {
        String header = "\"note\r\nheader\",\"Gprime\"\n";
        String r = header + "\"line\r\nvalue\",1\n";
        String j = header + "\"line\r\nvalue\",1.0000000000000002\n";
        assertDoesNotThrow(() -> check(r, j));
        assertThrows(Exception.class, () -> check(r, j.replace("line\r\nvalue", "line\nvalue")));
        assertDoesNotThrow(() -> check("\"Gprime\"\r\n1\r\n", "\"Gprime\"\r\n1.0000000000000002\r\n"),
                "matching CRLF is not itself a field or record difference");
    }

    @Test
    void malformedQuotedRecordsAndInvalidUtf8AreAlwaysReal() throws Exception {
        for (String j : new String[] {"\"Gprime\"\n\"1.0000000000000002\"x\n",
                "\"Gprime\"\n1.0000000000000002", "\"Gprime\"\n\"unfinished\n"}) {
            assertThrows(Exception.class, () -> check("\"Gprime\"\n1\n", j));
        }
        Path r = tmp.resolve("valid.csv"), j = tmp.resolve("invalid.csv");
        Files.writeString(r, "\"Gprime\"\n1\n");
        Files.write(j, new byte[] {'"', 'G', 'p', 'r', 'i', 'm', 'e', '"', '\n', (byte) 0xc3, (byte) 0x28, '\n'});
        assertThrows(Exception.class, () -> CheckUlpDiff.requireSmallNumericDiff(r, j));
    }
}
