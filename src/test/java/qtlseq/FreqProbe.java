package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.PrintWriter;
import java.util.List;
import qtlseq.rmath.RRng;
import qtlseq.rformat.RFormat;

public class FreqProbe {
    public static void main(String[] args) throws Exception {
        RRng rng = new RRng();
        rng.setSeed(7);
        PrintWriter pw = new PrintWriter(Files.newBufferedWriter(Path.of("verify/out/j_freq_all.txt")));
        for (int i = 0; i < 20000; i++) {
            int[] idx = rng.probSampleReplace(new double[]{1, 2, 1}, 30);
            qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
            for (int j = 0; j < 30; j++) {
                s = s.add((idx[j] - 1) * 0.5);
            }
            pw.println(s.divide(30.0).toDouble());
        }
        pw.close();
        // compare
        List<String> r = Files.readAllLines(Path.of("verify/out/r_freq_all.txt"));
        List<String> j = Files.readAllLines(Path.of("verify/out/j_freq_all.txt"));
        int bad = 0;
        for (int i = 0; i < Math.min(r.size(), j.size()); i++) {
            double rv = Double.parseDouble(r.get(i).trim());
            double jv = Double.parseDouble(j.get(i).trim());
            if (Double.doubleToRawLongBits(rv) != Double.doubleToRawLongBits(jv)) {
                bad++;
                if (bad <= 3) System.out.printf("DIFF[%d] R=%s J=%s%n", i, r.get(i).trim(), j.get(i).trim());
            }
        }
        System.out.println("FREQ diffs: " + bad + " / " + Math.min(r.size(), j.size()));
    }
}
