package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Self-contained regression for the pure-Java verification layers -
 * everything that needs no WSL R baseline. `mvn test` runs: the primitive
 * corpora (bit-exact log/rng/pnorm/stats/hsm/mixedsort/countSNPs/locfit),
 * the table-reader scanner property test, the committed as.character
 * oracle (5,727 cases) and the committed 561,913-case write.csv oracle.
 * The pipeline byte-comparisons against WSL R stay in verify/sh/run_all.sh
 * (they need the baseline environment).
 */
class RegressionTest {

    private static final String CORPUS = "verify/corpus";

    @Test
    void primitiveCorporaBitExact() throws Exception {
        assertTrue(PrimitivesTest.runAll(CORPUS), "primitive corpus failures - see output");
    }

    @Test
    void scannerFastPathsMatchRegexes() throws Exception {
        assertTrue(ScannerFuzz.run(), "scanner mismatch - see output");
    }

    @Test
    void asCharacterOracleSmall() throws Exception {
        int[] r = RFormatSweep.run(CORPUS + "/rformat.txt", false);
        assertAll(
                () -> assertEquals(5727, r[0], "corpus size drifted"),
                () -> assertEquals(0, r[1], "R mismatches"),
                () -> assertEquals(0, r[2], "reference mismatches"));
    }

    @Test
    void writeCsvOracleBig() throws Exception {
        int[] r = RFormatSweep.run(CORPUS + "/rformat_big_write.txt", true);
        assertAll(
                () -> assertEquals(561913, r[0], "corpus size drifted"),
                () -> assertEquals(0, r[1], "write.csv mismatches"));
    }

    /** The target-R oracle ships with exact hex inputs: no local assets and no mismatch-count allowance. */
    @Test
    void asCharacterOracleBigMatchesTargetBaseline() throws Exception {
        int[] r = RFormatSweep.run(CORPUS + "/rformat_baseline.txt.gz", false);
        assertAll(
                () -> assertEquals(561913, r[0], "corpus size drifted"),
                () -> assertEquals(0, r[1], "R 4.1.2 as.character mismatches"),
                () -> assertEquals(0, r[2], "pre-rewrite cross-check mismatches"));
    }
}
