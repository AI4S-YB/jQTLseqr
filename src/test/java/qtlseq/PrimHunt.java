package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import qtlseq.analysis.GFunctions;
import qtlseq.rstats.RStats;

/**
 * Java side of the primitive hunt: recompute every block of a
 * gen_prim_hunt.py corpus and bit-compare against the R %a-hex dump from
 * prim_hunt.R. Usage: PrimHunt VECTORS R_EXPECTED
 */
public class PrimHunt {

    static int fails = 0;
    static int checked = 0;

    public static void main(String[] args) throws Exception {
        List<String> vec = Files.readAllLines(Paths.get(args[0]));
        List<String> exp = Files.readAllLines(Paths.get(args[1]));
        int ei = 0;
        int i = 0;
        while (i < vec.size()) {
            String line = vec.get(i);
            if (line.isBlank()) {
                i++;
                continue;
            }
            String[] parts = line.split("\t", -1);
            switch (parts[0]) {
                case "HSM": {
                    int n = Integer.parseInt(parts[1]);
                    double[] x = new double[n];
                    for (int k = 0; k < n; k++) {
                        x[k] = Double.parseDouble(vec.get(i + 1 + k));
                    }
                    i += n + 1;
                    ei = check(exp, ei, "hsm", GFunctions.hsm(x, 0.5));
                    break;
                }
                case "STATS": {
                    int n = Integer.parseInt(parts[1]);
                    String variant = parts[2];
                    double[] x = new double[n];
                    boolean[] na = new boolean[n];
                    for (int k = 0; k < n; k++) {
                        String t = vec.get(i + 1 + k);
                        if (t.equals("NA")) {
                            na[k] = true;
                            x[k] = Double.NaN;
                        } else {
                            x[k] = Double.parseDouble(t);
                        }
                    }
                    String[] probs = parts.length > 3 && !parts[3].isEmpty()
                            ? parts[3].split(",")
                            : new String[0];
                    i += n + 1;
                    double med = variant.equals("plain")
                            ? RStats.median(x, false)
                            : RStats.median(x, na, true);
                    ei = check(exp, ei, "median", med);
                    if (!variant.equals("narmall")) {
                        boolean[] mask = variant.equals("plain") ? null : na;
                        ei = check(exp, ei, "mad1", RStats.mad(x, mask, 1.0));
                        ei = check(exp, ei, "madq", RStats.mad(x, mask, 1.4826));
                    }
                    if (probs.length > 0) {
                        double[] q = new double[probs.length];
                        for (int k = 0; k < probs.length; k++) {
                            q[k] = Double.parseDouble(probs[k]);
                        }
                        double[] got = RStats.quantileType7(x, q);
                        for (int k = 0; k < probs.length; k++) {
                            ei = check(exp, ei, "q", got[k]);
                        }
                    }
                    break;
                }
                case "BH": {
                    int n = Integer.parseInt(parts[1]);
                    double[] p = new double[n];
                    for (int k = 0; k < n; k++) {
                        String t = vec.get(i + 1 + k);
                        p[k] = t.equals("NA") ? Double.NaN : Double.parseDouble(t);
                    }
                    i += n + 1;
                    double[] adj = RStats.pAdjustBH(p);
                    for (int k = 0; k < n; k++) {
                        ei = check(exp, ei, "bh", adj[k]);
                    }
                    break;
                }
                default:
                    throw new IllegalStateException("bad block: " + line);
            }
        }
        if (ei != exp.size()) {
            System.out.println("EXPECTED-LINE COUNT MISMATCH: consumed " + ei
                    + " of " + exp.size());
            fails++;
        }
        System.out.println((fails == 0 ? "PRIM_HUNT_PASS " : "PRIM_HUNT_FAIL ")
                + checked + " checks, " + fails + " mismatches");
        if (fails > 0) {
            System.exit(1);
        }
    }

    static int check(List<String> exp, int ei, String kind, double got) {
        String[] parts = exp.get(ei).split("\t", -1);
        if (!parts[1].equals(kind)) {
            System.out.println("ORDER MISMATCH at line " + ei + ": expected "
                    + exp.get(ei) + " computed kind " + kind);
            fails++;
            return ei + 1;
        }
        double want;
        switch (parts[2]) {
            case "NA":
                want = Double.NaN;
                break;
            case "Inf":
                want = Double.POSITIVE_INFINITY;
                break;
            case "-Inf":
                want = Double.NEGATIVE_INFINITY;
                break;
            default:
                want = Double.parseDouble(parts[2]);
        }
        if (Double.doubleToRawLongBits(got) != Double.doubleToRawLongBits(want)) {
            if (fails < 20) {
                System.out.printf("FAIL %s[#%d]: got=%s want=%s%n", kind, checked,
                        Double.toHexString(got), Double.toHexString(want));
            }
            fails++;
        }
        checked++;
        return ei + 1;
    }

    private PrimHunt() {
    }
}
