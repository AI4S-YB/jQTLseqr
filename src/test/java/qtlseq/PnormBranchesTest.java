package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import qtlseq.rmath.RMath;

/**
 * NUM-PNORM-001 from the audit: the public pnorm/plnorm branches
 * (lower/upper x log/non-log, degenerate sd, +/-Inf, NaN mean) are checked
 * raw-bit against the actual WSL R 4.1.2 baseline
 * (src/test/resources/pnorm-branches.txt). Known-broken before the fix:
 * pnorm(1,0,1,true,true) returned +Inf (log complement computed as
 * log(-p)), upper-tail degenerate/Inf branches ignored lowerTail, and
 * plnorm(0, NaN, 1) returned 0 instead of NaN.
 */
class PnormBranchesTest {

    @Test
    void allBranchesMatchR412BitForBit() throws IOException {
        List<String> lines = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream("/pnorm-branches.txt");
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.ISO_8859_1))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
        }
        int checked = 0;
        List<String> mismatches = new ArrayList<>();
        for (String line : lines) {
            String[] t = line.split("\t");
            double got;
            if (t[0].equals("PL")) {
                got = RMath.plnorm(parse(t[1]), parse(t[2]), parse(t[3]));
            } else {
                got = RMath.pnorm(parse(t[0]), parse(t[1]), parse(t[2]),
                        t[3].equals("1") || t[3].equals("TRUE"),
                        t[4].equals("1") || t[4].equals("TRUE"));
            }
            double want = parse(t[t.length - 1]);
            if (Double.doubleToRawLongBits(got) != Double.doubleToRawLongBits(want)) {
                mismatches.add(line + " -> got " + Double.toHexString(got));
            }
            checked++;
        }
        assertEquals(31, checked, "fixture row count drifted");
        assertEquals(List.of(), mismatches,
                () -> String.join("\n", mismatches));
    }

    private static double parse(String s) {
        switch (s) {
            case "NaN":
                return Double.NaN;
            case "Inf":
                return Double.POSITIVE_INFINITY;
            case "-Inf":
                return Double.NEGATIVE_INFINITY;
            default:
                return Double.parseDouble(s);
        }
    }
}
