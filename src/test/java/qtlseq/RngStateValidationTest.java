package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import qtlseq.rmath.RRng;

/** Strict saved-state loading, checked against actual R 4.1.2 state/stream fixtures. */
class RngStateValidationTest {
    private static List<String> lines(String name) throws Exception {
        try (InputStream in = RngStateValidationTest.class.getResourceAsStream("/numeric-boundaries/" + name)) {
            assertNotNull(in, "missing independent R RNG fixture " + name);
            return Arrays.asList(new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing().split("\n"));
        }
    }

    private static Map<String, String[]> states() throws Exception {
        List<String> rows = lines("rng-states.tsv");
        assertEquals("case\tseed\tdiscarded\tcursor\twords", rows.get(0));
        Map<String, String[]> result = new LinkedHashMap<>();
        for (String line : rows.subList(1, rows.size())) {
            String[] row = line.split("\t", -1);
            assertEquals(5, row.length);
            assertEquals(null, result.put(row[0], row), "duplicate saved-state case");
        }
        assertEquals(12, result.size(), "valid R state coverage must not silently shrink");
        return result;
    }

    private static int[] words(String[] row) {
        int[] state = Arrays.stream(row[4].split(",", -1)).mapToInt(Integer::parseInt).toArray();
        assertEquals(626, state.length);
        assertEquals(10403, state[0]);
        assertEquals(Integer.parseInt(row[3]), state[1]);
        return state;
    }

    private static double draw(RRng rng, String operation) {
        switch (operation) {
            case "unif": return rng.unifRand();
            case "sample1000": return rng.sampleReplace(1000, 1)[0];
            case "binom30_03": return rng.rbinom(30, .3);
            case "binom80_06": return rng.rbinom(80, .6);
            default: throw new AssertionError("unknown independent R operation " + operation);
        }
    }

    private static void exact(double expected, double actual, String context) {
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual),
                () -> context + ": expected " + Double.toHexString(expected) + " got " + Double.toHexString(actual));
    }

    private static int checkStream(String id, RRng rng) throws Exception {
        List<String> rows = lines("rng-draws.tsv");
        assertEquals("case\tordinal\toperation\texpected_hex", rows.get(0));
        int checked = 0;
        for (String line : rows.subList(1, rows.size())) {
            String[] row = line.split("\t", -1);
            assertEquals(4, row.length);
            if (row[0].equals(id)) {
                assertEquals(++checked, Integer.parseInt(row[1]));
                exact(Double.parseDouble(row[3]), draw(rng, row[2]), id + " draw " + row[1]);
            }
        }
        assertEquals(64, checked, "must compare every expected mixed operation for " + id);
        return checked;
    }

    private static void rejectWithoutChangingStream(int[] bad, String diagnostic) {
        RRng actual = new RRng(), control = new RRng();
        actual.setSeed(42); control.setSeed(42);
        // Populate a parameter cache and advance both streams before a rejected load.
        exact(control.rbinom(80, .6), actual.rbinom(80, .6), "initial cache");
        long count = actual.drawCount;
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> actual.loadState(bad));
        assertTrue(failure.getMessage().contains(diagnostic), failure.getMessage());
        assertEquals(count, actual.drawCount, "rejected loading must not consume RNG");
        for (int i = 0; i < 8; i++) {
            exact(control.rbinom(80, .6), actual.rbinom(80, .6), "rejected state cached binomial " + i);
            exact(control.unifRand(), actual.unifRand(), "rejected state uniform " + i);
        }
    }

    @Test
    void everyValidRSeedAndMidTwistStateRestoresAllMixedDraws() throws Exception {
        int checked = 0;
        for (Map.Entry<String, String[]> item : states().entrySet()) {
            RRng rng = new RRng();
            int[] state = words(item.getValue()), before = state.clone();
            rng.loadState(state);
            assertEquals(0, rng.drawCount);
            checked += checkStream(item.getKey(), rng);
            assertArrayEquals(before, state, "loading/drawing must not mutate caller state");
        }
        assertEquals(768, checked);
    }

    @Test
    void seedInitializationAndRestorationAgreeWithRIncludingZeroAndSignedSeeds() throws Exception {
        int checked = 0;
        for (Map.Entry<String, String[]> item : states().entrySet()) {
            String[] row = item.getValue();
            if (row[1].equals("-")) { continue; }
            RRng rng = new RRng();
            rng.setSeed(Integer.parseInt(row[1]));
            for (int i = 0; i < Integer.parseInt(row[2]); i++) { rng.unifRand(); }
            checkStream(item.getKey(), rng);
            checked++;
        }
        assertEquals(10, checked, "seed 0/7/42/-1/INT_MAX, twist boundaries and the old seed-7 fixture");
    }

    @Test
    void zeroCursorUsesRsFixupWhile625IsNotAValidInitializedSnapshot() throws Exception {
        List<String> rows = lines("rng-cursor-probes.tsv");
        assertEquals("input_cursor\tafter_cursor\tdraws_hex\tjava_disposition", rows.get(0));
        assertEquals(6, rows.size());
        int[] base = words(states().get("seed7_d0"));
        for (String line : rows.subList(1, rows.size())) {
            String[] row = line.split("\t", -1);
            int[] state = base.clone(); state[1] = Integer.parseInt(row[0]);
            RRng rng = new RRng();
            if (state[1] == 625) {
                assertEquals("reject-uninitialized-sentinel", row[3]);
                assertEquals(4, Integer.parseInt(row[1]), "R reinitializes from its internal sentinel");
                assertThrows(IllegalArgumentException.class, () -> rng.loadState(state));
            } else {
                rng.loadState(state);
                String[] expected = row[2].split(",", -1);
                assertEquals(4, expected.length);
                for (String value : expected) { exact(Double.parseDouble(value), rng.unifRand(), "cursor " + row[0]); }
            }
        }
        RRng zero = new RRng(), normal = new RRng();
        int[] s = base.clone(); s[1] = 0;
        zero.loadState(s); normal.loadState(base);
        for (int i = 0; i < 630; i++) { exact(normal.unifRand(), zero.unifRand(), "0 normalizes to 624"); }
    }

    @Test
    void nullAndWrongLengthAreRejectedBeforeChangingAnExistingStream() throws Exception {
        rejectWithoutChangingStream(null, ".Random.seed");
        for (int size : new int[] {0, 1, 625, 627}) {
            rejectWithoutChangingStream(new int[size], "length");
        }
    }

    @Test
    void everyUnsupportedKindEncodingIsRejectedBeforeChangingTheStream() throws Exception {
        int[] base = words(states().get("seed7_d0"));
        for (int kinds : new int[] {3, 403, 10400, 10402, 10407, 10303, 10503, 20403, -1,
                Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            int[] bad = base.clone(); bad[0] = kinds;
            rejectWithoutChangingStream(bad, "kinds");
        }
    }

    @Test
    void outOfRangeAndUninitializedCursorsAreRejectedWithoutArrayErrorsOrMutation() throws Exception {
        int[] base = words(states().get("seed7_d0"));
        for (int cursor : new int[] {-1, Integer.MIN_VALUE, 625, 626, Integer.MAX_VALUE}) {
            int[] bad = base.clone(); bad[1] = cursor;
            rejectWithoutChangingStream(bad, "mti");
        }
    }

    @Test
    void allZeroWordsCannotSilentlyBecomeAClockSeedOrADegenerateStream() throws Exception {
        for (int cursor : new int[] {0, 1, 624}) {
            int[] state = new int[626]; state[0] = 10403; state[1] = cursor;
            rejectWithoutChangingStream(state, "all zero");
        }
    }

    @Test
    void payloadIsRawSignedBitsAndLoadingOwnsAnIndependentCopy() throws Exception {
        int[] state = words(states().get("payload_int_min"));
        assertEquals(Integer.MIN_VALUE, state[9], "the R NA bit pattern is a legitimate MT payload word");
        RRng rng = new RRng(); rng.loadState(state);
        Arrays.fill(state, 0);
        checkStream("payload_int_min", rng);
    }

    @Test
    void restoringAValidStateDoesNotLoseRbinomCacheOrResetDiagnosticDrawCount() throws Exception {
        RRng rng = new RRng(); rng.setSeed(42);
        rng.rbinom(80, .6);
        long previous = rng.drawCount;
        int[] state = words(states().get("seed7_d0"));
        rng.loadState(state);
        assertEquals(previous, rng.drawCount);
        checkStream("seed7_d0", rng);
        rng.loadState(state);
        checkStream("seed7_d0", rng);
    }

    @Test
    void legacyCommittedSeed7PayloadRestoresTheSameIndependentReferenceStream() throws Exception {
        List<String> old = Files.readAllLines(Path.of("verify/corpus/rstate7.txt"), StandardCharsets.UTF_8);
        List<Integer> payload = old.stream().flatMap(line -> Arrays.stream(line.trim().split("\\s+")))
                .filter(token -> !token.isEmpty()).map(Integer::valueOf).collect(Collectors.toList());
        assertEquals(625, payload.size(), "historical fixture omits only the merged-kinds header");
        int[] state = new int[626]; state[0] = 10403;
        for (int i = 0; i < payload.size(); i++) { state[i + 1] = payload.get(i); }
        assertArrayEquals(words(states().get("legacy_rstate7")), state);
        RRng rng = new RRng(); rng.loadState(state);
        checkStream("legacy_rstate7", rng);
    }
}
