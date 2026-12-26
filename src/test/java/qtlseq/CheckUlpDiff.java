package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Diagnostic only: classify finite, same-sign numeric differences of at most
 * 64 ULP in the listed derived columns. It is never a compatibility pass or
 * tolerance exemption: the former locfit residual was fixed. Structural,
 * missing-mask, sign and nonfinite differences are always REAL.
 */
public final class CheckUlpDiff {
    private static final Set<String> COLUMNS = Set.of("tricubeDeltaSNP", "Gprime", "pvalue", "negLog10Pval", "qvalue");

    public static void main(String[] args) {
        try {
            if (args.length != 2) {
                throw new IllegalArgumentException("needs two CSV files");
            }
            requireSmallNumericDiff(Paths.get(args[0]), Paths.get(args[1]));
            System.out.println("ULP");
        } catch (Exception e) {
            System.out.println("REAL");
            System.exit(1);
        }
    }

    static void requireSmallNumericDiff(Path reference, Path java) throws Exception {
        List<String> referenceEndings = new ArrayList<>(), javaEndings = new ArrayList<>();
        List<List<String>> r = CheckUbDiff.records(Files.readString(reference, StandardCharsets.UTF_8), referenceEndings);
        List<List<String>> j = CheckUbDiff.records(Files.readString(java, StandardCharsets.UTF_8), javaEndings);
        if (!referenceEndings.equals(javaEndings)) {
            throw new IllegalArgumentException("record line endings differ");
        }
        if (r.size() < 2 || r.size() != j.size() || !r.get(0).equals(j.get(0))) {
            throw new IllegalArgumentException("CSV shape differs");
        }
        List<String> header = r.get(0);
        int differences = 0;
        for (int row = 1; row < r.size(); row++) {
            List<String> rr = r.get(row), jj = j.get(row);
            if (rr.size() != header.size() || jj.size() != header.size()) {
                throw new IllegalArgumentException("CSV width differs");
            }
            for (int col = 0; col < header.size(); col++) {
                if (rr.get(col).equals(jj.get(col))) {
                    continue;
                }
                String name = header.get(col);
                if (name.startsWith("\"") && name.endsWith("\"")) {
                    name = name.substring(1, name.length() - 1);
                }
                if (!COLUMNS.contains(name)) {
                    throw new IllegalArgumentException("non-numeric field differs");
                }
                double a = Double.parseDouble(rr.get(col)), b = Double.parseDouble(jj.get(col));
                long ab = Double.doubleToRawLongBits(a), bb = Double.doubleToRawLongBits(b);
                if (!Double.isFinite(a) || !Double.isFinite(b) || ((ab ^ bb) < 0)) {
                    throw new IllegalArgumentException("nonfinite or sign difference");
                }
                // Same-sign finite encodings span less than Long.MAX_VALUE;
                // subtraction cannot wrap after the sign check above.
                long distance = Math.abs(ab - bb);
                if (distance == 0 || distance > 64) {
                    throw new IllegalArgumentException("not a small numeric difference");
                }
                differences++;
            }
        }
        if (differences == 0) {
            throw new IllegalArgumentException("no numeric differences");
        }
    }

    private CheckUlpDiff() {
    }
}
