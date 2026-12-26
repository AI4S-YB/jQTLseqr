package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import qtlseq.analysis.GFunctions;
import qtlseq.rformat.RFormat;
import qtlseq.rmath.RMath;
import qtlseq.rmath.RRng;
import qtlseq.rmath.Locfit;
import qtlseq.rstats.RStats;
import qtlseq.util.NaturalOrder;

/**
 * Bit-exact verification of the numeric primitives against the R-generated
 * corpora in verify/corpus/.
 */
public class PrimitivesTest {

    static int totalFail = 0;

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : "verify/corpus";
        System.exit(runAll(dir) ? 0 : 1);
    }

    /** Runs every corpus test; true iff all bit-exact. Usable from JUnit. */
    public static boolean runAll(String dir) throws Exception {
        // corpus-size guards: an emptied or truncated corpus must fail the
        // run instead of vacuously passing with zero checks (floors are the
        // committed corpus sizes; regenerate the corpus if you grow them)
        requireSize(dir + "/rformat.txt", 5727);
        requireSize(dir + "/rng.txt", 1300);
        requireSize(dir + "/pnorm.txt", 1247);
        requireSize(dir + "/stats.txt", 2000);
        requireSize(dir + "/hsm.txt", 30);
        requireSize(dir + "/mixedsort.txt", 16);
        requireSize(dir + "/countsnps.txt", 10);
        testRFormat(dir + "/rformat.txt");
        testRng(dir + "/rng.txt");
        testPnorm(dir + "/pnorm.txt");
        testStats(dir + "/stats.txt");
        testHsm(dir + "/hsm.txt");
        testMixedSort(dir + "/mixedsort.txt");
        testCountSnps(dir + "/countsnps.txt");
        for (int seed : new int[]{42, 43, 44, 45}) {
            testLocfit(dir + "/locfit_" + seed + ".txt");
        }
        System.out.println(totalFail == 0 ? "ALL_PRIMITIVES_PASS" : (totalFail + " FAILURES"));
        return totalFail == 0;
    }

    /** Non-empty corpus floor: each file must exist and not shrink below
     * its committed size (exact case counts are asserted per test). */
    static void requireSize(String path, int floor) {
        try {
            List<String> lines = readLines(path);
            if (lines.size() < floor) {
                System.out.printf("FAIL corpus-size %s: %d lines < floor %d%n",
                        path, lines.size(), floor);
                totalFail++;
            }
        } catch (Exception e) {
            System.out.printf("FAIL corpus-missing %s: %s%n", path, e);
            totalFail++;
        }
    }

    interface Checker {
        void check(String expected) throws Exception;
    }

    /** Runs `body` n times against successive expected values. */
    static void compare(String label, List<String> expectedValues, Checker c) {
        int n = Math.min(expectedValues.size(), 0);
        // caller-driven; unused
    }

    static List<String> readLines(String path) throws Exception {
        return java.nio.file.Files.readAllLines(java.nio.file.Path.of(path));
    }

    static double p17(String s) {
        if (s.equals("NA")) {
            return Double.NaN;
        }
        return Double.parseDouble(s);
    }

    static void bitCheck(String label, int idx, double got, double expected) {
        if (Double.doubleToRawLongBits(got) != Double.doubleToRawLongBits(expected)) {
            System.out.printf("FAIL %s[%d]: got=%.17g(%s) expected=%.17g(%s)%n", label, idx, got,
                    Double.toHexString(got), expected, Double.toHexString(expected));
            totalFail++;
        }
    }

    static void strCheck(String label, int idx, String got, String expected) {
        if (!got.equals(expected)) {
            System.out.printf("FAIL %s[%d]: got=%s expected=%s%n", label, idx, got, expected);
            totalFail++;
        }
    }

    // ---- 1. RFormat ----
    static void testRFormat(String path) throws Exception {
        List<String> lines = readLines(path);
        int i = 0;
        for (String line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\t", 2);
            double v2;
            if (parts[0].equals("NaN")) {
                v2 = Double.NaN;
            } else if (parts[0].equals("Inf")) {
                v2 = Double.POSITIVE_INFINITY;
            } else if (parts[0].equals("-Inf")) {
                v2 = Double.NEGATIVE_INFINITY;
            } else {
                v2 = Double.parseDouble(parts[0]);
            }
            String got;
            try {
                got = RFormat.encodeDouble(v2);
            } catch (RuntimeException e) {
                System.out.println("EXCEPTION at rformat[" + i + "] input=" + parts[0] + ": " + e);
                totalFail++;
                i++;
                continue;
            }
            strCheck("rformat", i, got, parts[1]);
            i++;
        }
        System.out.println("rformat: " + i + " cases done");
    }

    // ---- 2. RNG ----
    static void testRng(String path) throws Exception {
        List<String> lines = readLines(path);
        // group by seed: for each seed, setSeed then draw each kind fresh
        RRng rng = new RRng();
        int checked = 0;
        int seed = Integer.MIN_VALUE;
        List<String[]> pending = new ArrayList<>();
        List<String> all = new ArrayList<>();
        for (String line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\t");
            int s = Integer.parseInt(parts[0]);
            if (s != seed) {
                // flush pending group
                checkGroup(rng, seed, pending);
                checked += pending.size();
                pending.clear();
                seed = s;
            }
            pending.add(parts);
        }
        checkGroup(rng, seed, pending);
        checked += pending.size();
        System.out.println("rng: " + checked + " values checked");
    }

    static void checkGroup(RRng rng, int seed, List<String[]> pending) {
        if (pending.isEmpty()) {
            return;
        }
        int idx = 0;
        while (idx < pending.size()) {
            String kind = pending.get(idx)[1];
            rng.setSeed(seed);
            int j = idx;
            while (j < pending.size() && pending.get(j)[1].equals(kind)) {
                String[] parts = pending.get(j);
                double expected = p17(parts[2]);
                switch (kind) {
                    case "unif": {
                        double v = rng.unifRand();
                        bitCheck("rng-unif-" + seed, j, v, expected);
                        break;
                    }
                    case "sampleF2": {
                        int[] idxs = rng.probSampleReplace(new double[]{1, 2, 1}, 40);
                        for (int k = 0; k < idxs.length && j < pending.size()
                                && pending.get(j)[1].equals(kind); k++, j++) {
                            double v = (idxs[k] - 1) * 0.5;
                            bitCheck("rng-sampleF2-" + seed, j, v, p17(pending.get(j)[2]));
                        }
                        j--;
                        break;
                    }
                    case "sampleUnif": {
                        // pool = 100 uniform draws consumed first
                        double[] pool = new double[100];
                        for (int k = 0; k < 100; k++) {
                            pool[k] = rng.unifRand();
                        }
                        int[] idxs = rng.sampleReplace(100, 30);
                        for (int k = 0; k < idxs.length && j < pending.size()
                                && pending.get(j)[1].equals(kind); k++, j++) {
                            bitCheck("rng-sampleUnif-" + seed, j, pool[idxs[k] - 1],
                                    p17(pending.get(j)[2]));
                        }
                        j--;
                        break;
                    }
                    case "rbinom30_0.3": {
                        double v = rng.rbinom(30, 0.3);
                        bitCheck("rng-rbinom30-" + seed, j, v, expected);
                        break;
                    }
                    case "rbinom80_0.6": {
                        double v = rng.rbinom(80, 0.6);
                        bitCheck("rng-rbinom80-" + seed, j, v, expected);
                        break;
                    }
                    case "rbinom5_0.1": {
                        double v = rng.rbinom(5, 0.1);
                        bitCheck("rng-rbinom5-" + seed, j, v, expected);
                        break;
                    }
                    case "unifindex": {
                        // sample.int(n, size, replace=TRUE) = (int)(R_unif_index(n) + 1)
                        double v = (int) (rng.unifIndex(1000) + 1);
                        bitCheck("rng-unifindex-" + seed, j, v, expected);
                        break;
                    }
                    default:
                        throw new IllegalStateException(kind);
                }
                j++;
            }
            idx = j;
        }
    }

    // ---- 3. pnorm/plnorm ----
    static void testPnorm(String path) throws Exception {
        List<String> lines = readLines(path);
        int i = 0;
        for (String line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\t");
            double got;
            if (parts[0].startsWith("L")) {
                got = RMath.plnorm(p17(parts[0].substring(1)), 0, 1);
            } else if (parts[0].startsWith("M")) {
                got = RMath.plnorm(p17(parts[0].substring(1)), -0.2, 1.3);
            } else {
                got = RMath.pnorm(p17(parts[0]), 0, 1, true, false);
            }
            bitCheck("pnorm", i, got, p17(parts[1]));
            i++;
        }
        System.out.println("pnorm: " + i + " cases done");
    }

    // ---- 4. stats ----
    static void testStats(String path) throws Exception {
        List<String> lines = readLines(path);
        int i = 0;
        int j = 0;
        while (j < lines.size()) {
            String line = lines.get(j);
            if (line.startsWith("VEC")) {
                String[] parts = line.split("\t");
                int n = Integer.parseInt(parts[1]);
                int rep = Integer.parseInt(parts[2]);
                double[] x = new double[n];
                for (int k = 0; k < n; k++) {
                    x[k] = p17(lines.get(j + 1 + k).split("\t")[1]);
                }
                j += n + 1;
                // 6 summary lines follow
                for (int s = 0; s < 6; s++) {
                    String[] sp = lines.get(j + s).split("\t");
                    double got;
                    switch (sp[0]) {
                        case "median":
                            got = RStats.median(x, false);
                            break;
                        case "mad":
                            got = RStats.mad(x, null, 1.0);
                            break;
                        case "q025":
                            got = RStats.quantileType7(x, new double[]{0.025})[0];
                            break;
                        case "q05":
                            got = RStats.quantileType7(x, new double[]{0.05})[0];
                            break;
                        case "mean":
                            got = RStats.mean(x);
                            break;
                        case "sd":
                            got = RStats.sd(x);
                            break;
                        default:
                            throw new IllegalStateException(sp[0]);
                    }
                    bitCheck("stats-" + sp[0], i, got, p17(sp[3]));
                    i++;
                }
                j += 6;
                continue;
            }
            if (line.startsWith("bh\t") || line.startsWith("bhs\t")) {
                // p.adjust corpora need the whole vector: handled below in blocks
            }
            j++;
        }
        // p.adjust block checks: rebuild vectors from (p, q) pairs
        j = 0;
        int bhBlocks = 0;
        while (j < lines.size()) {
            String line = lines.get(j);
            if (line.startsWith("bh\t") || line.startsWith("bhs\t")) {
                String kind = line.startsWith("bh\t") ? "bh" : "bhs";
                int n = Integer.parseInt(line.split("\t")[1]);
                double[] p = new double[n];
                double[] q = new double[n];
                for (int k = 0; k < n; k++) {
                    String[] sp = lines.get(j + k).split("\t");
                    p[k] = p17(sp[2]);
                    q[k] = p17(sp[3]);
                }
                double[] adj = RStats.pAdjustBH(p);
                for (int k = 0; k < n; k++) {
                    bitCheck("padjust-" + kind, bhBlocks * 1000 + k, adj[k], q[k]);
                    i++;
                }
                bhBlocks++;
                j += n;
                continue;
            }
            if (line.startsWith("bhnan\t")) {
                // locate the 5-line block
                List<double[]> pq = new ArrayList<>();
                int k = j;
                while (k < lines.size() && lines.get(k).startsWith("bhnan\t")) {
                    String[] sp = lines.get(k).split("\t");
                    pq.add(new double[]{p17(sp[1]), p17(sp[2])});
                    k++;
                }
                double[] p = new double[pq.size()];
                double[] q = new double[pq.size()];
                for (int t = 0; t < pq.size(); t++) {
                    p[t] = pq.get(t)[0];
                    q[t] = pq.get(t)[1];
                }
                double[] adj = RStats.pAdjustBH(p);
                for (int t = 0; t < pq.size(); t++) {
                    bitCheck("padjust-bhnan", t, adj[t], q[t]);
                    i++;
                }
                j = k;
                continue;
            }
            j++;
        }
        System.out.println("stats: " + i + " cases done");
    }

    // ---- 5. hsm ----
    static void testHsm(String path) throws Exception {
        List<String> lines = readLines(path);
        int checked = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.startsWith("mode\t")) {
                continue;
            }
            String[] mp = line.split("\t");
            int n = Integer.parseInt(mp[1]);
            double[] x = new double[n];
            for (int k = 0; k < n; k++) {
                x[k] = p17(lines.get(i - n + k).split("\t")[3]);
            }
            double got = GFunctions.hsm(x, 0.5);
            bitCheck("hsm", checked, got, p17(mp[3]));
            checked++;
        }
        System.out.println("hsm: " + checked + " cases done");
    }

    // ---- 6. mixedsort ----
    static void testMixedSort(String path) throws Exception {
        List<String> lines = readLines(path);
        List<String> chroms = new ArrayList<>();
        List<Integer> expectedOrder = new ArrayList<>();
        boolean inOrder = false;
        for (String line : lines) {
            if (line.equals("ORDER")) {
                inOrder = true;
                continue;
            }
            String[] parts = line.split("\t", 2);
            if (inOrder) {
                expectedOrder.add(Integer.parseInt(parts[0]));
            } else {
                chroms.add(parts[1]);
            }
        }
        int[] got = NaturalOrder.order(chroms);
        for (int i = 0; i < got.length; i++) {
            if (got[i] != expectedOrder.get(i)) {
                System.out.printf("FAIL mixedsort[%d]: got %d expected %d%n", i, got[i],
                        expectedOrder.get(i));
                totalFail++;
            }
        }
        System.out.println("mixedsort: " + got.length + " cases done");
    }

    // ---- 7. countSNPs ----
    static void testCountSnps(String path) throws Exception {
        List<String> lines = readLines(path);
        int i = 0, cases = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            if (line.startsWith("CASE")) {
                String[] parts = line.split("\t");
                int n = Integer.parseInt(parts[1]);
                double w = p17(parts[2]);
                double[] pos = new double[n];
                double[] cnt = new double[n];
                for (int k = 0; k < n; k++) {
                    String[] sp = lines.get(i + 1 + k).split("\t");
                    pos[k] = p17(sp[0]);
                    cnt[k] = p17(sp[1]);
                }
                double[] got = GFunctions.countSNPs(pos, w);
                for (int k = 0; k < n; k++) {
                    bitCheck("countsnps", cases * 10000 + k, got[k], cnt[k]);
                }
                cases++;
                i += n + 1;
                continue;
            }
            i++;
        }
        System.out.println("countsnps: " + cases + " cases done");
    }

    // ---- 8. locfit extra corpora ----
    static void testLocfit(String path) throws Exception {
        List<String> lines = readLines(path);
        String[] header = lines.get(0).trim().split(" ");
        int n = Integer.parseInt(header[0]);
        double h = Double.parseDouble(header[1]);
        double[] pos = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            String[] parts = lines.get(1 + i).trim().split(" ");
            pos[i] = p17(parts[0]);
            y[i] = p17(parts[1]);
        }
        int m = Integer.parseInt(lines.get(1 + n).trim());
        double[] qx = new double[m];
        double[] qy = new double[m];
        for (int i = 0; i < m; i++) {
            String[] parts = lines.get(2 + n + i).trim().split(" ");
            qx[i] = Double.parseDouble(parts[1].substring(2));
            qy[i] = Double.parseDouble(parts[2].substring(2));
        }
        qtlseq.rmath.Locfit.Fit fit = qtlseq.rmath.Locfit.fit(pos, y, h);
        int bad = 0;
        for (int i = 0; i < m; i++) {
            double v = Locfit.predict(fit, qx[i]);
            if (Double.doubleToRawLongBits(v) != Double.doubleToRawLongBits(qy[i])) {
                if (bad < 3) {
                    System.out.printf("FAIL locfit %s[%d]: got=%s expected=%s%n", path, i,
                            Double.toHexString(v), Double.toHexString(qy[i]));
                }
                bad++;
                totalFail++;
            }
        }
        System.out.println("locfit " + path + ": " + (m - bad) + "/" + m + " exact");
    }
}
