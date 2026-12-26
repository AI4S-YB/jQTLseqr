package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.PrintWriter;
import java.util.List;
import qtlseq.rmath.RRng;
import qtlseq.rformat.RFormat;

public class AfProbe {
    public static void main(String[] args) throws Exception {
        RRng rng = new RRng();
        rng.setSeed(7);
        int n = 30; int repl = 1000;
        double[] tf = new double[repl * 10];
        double[] tf2 = new double[repl * 10];
        for (int i = 0; i < repl * 10; i++) {
            int[] idx = rng.probSampleReplace(new double[]{1, 2, 1}, n);
            qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
            for (int j = 0; j < n; j++) s = s.add((idx[j] - 1) * 0.5);
            tf[i] = s.divide((double) n).toDouble();
        }
        for (int i = 0; i < repl * 10; i++) {
            int[] idx = rng.probSampleReplace(new double[]{1, 2, 1}, n);
            qtlseq.rformat.X87 s = qtlseq.rformat.X87.zero();
            for (int j = 0; j < n; j++) s = s.add((idx[j] - 1) * 0.5);
            tf2[i] = s.divide((double) n).toDouble();
        }
        // sample
        double[] af1 = new double[repl], af2 = new double[repl];
        int[] i1 = rng.sampleReplace(tf.length, repl);
        for (int i = 0; i < repl; i++) af1[i] = tf[i1[i] - 1];
        int[] i2 = rng.sampleReplace(tf2.length, repl);
        for (int i = 0; i < repl; i++) af2[i] = tf2[i2[i] - 1];
        // rbinom
        double[] siH = new double[repl], siL = new double[repl];
        for (int i = 0; i < repl; i++) { siH[i] = rng.rbinom(10, af1[i]) / 10.0; }
        for (int i = 0; i < repl; i++) { siL[i] = rng.rbinom(10, af2[i]) / 10.0; }
        PrintWriter pw = new PrintWriter(Files.newBufferedWriter(Path.of("verify/out/j_af_dump.txt")));
        pw.println("AF1 " + joinD(af1));
        pw.println("AF2 " + joinD(af2));
        pw.println("SIH " + joinD(siH));
        pw.println("SIL " + joinD(siL));
        pw.close();
        // compare
        List<String> rl = Files.readAllLines(Path.of("verify/out/r_af_dump.txt"));
        List<String> jl = Files.readAllLines(Path.of("verify/out/j_af_dump.txt"));
        for (int i = 0; i < Math.min(rl.size(), jl.size()); i++) {
            String[] rp = rl.get(i).trim().split(" ");
            String[] jp = jl.get(i).trim().split(" ");
            String tag = rp[0];
            int bad = 0, tot = 0;
            for (int k = 1; k < Math.min(rp.length, jp.length); k++) {
                double rv = Double.parseDouble(rp[k]);
                double jv = Double.parseDouble(jp[k]);
                tot++;
                if (Double.doubleToRawLongBits(rv) != Double.doubleToRawLongBits(jv)) {
                    bad++;
                    if (bad <= 2) System.out.println("DIFF " + tag + "[" + (k-1) + "] R=" + rp[k] + " J=" + jp[k]);
                }
            }
            System.out.println(tag + ": " + (tot - bad) + "/" + tot + " match");
        }
    }

    static String joinD(double[] arr) {
        StringBuilder sb = new StringBuilder();
        for (double v : arr) { sb.append(v).append(' '); }
        return sb.toString().trim();
    }
}
