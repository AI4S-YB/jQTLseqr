package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

import qtlseq.rmath.RRng;

/** Replays the seed-7 prefix and dumps raw unif/unifindex for comparison. */
public class Rng7Trace {

    public static void main(String[] args) throws Exception {
        RRng rng = new RRng();
        rng.setSeed(7);
        for (int i = 0; i < 50; i++) {
            rng.unifRand();
        }
        rng.probSampleReplace(new double[]{1, 2, 1}, 40);
        double[] pool = new double[100];
        for (int i = 0; i < 100; i++) {
            pool[i] = rng.unifRand();
        }
        rng.sampleReplace(100, 30);
        for (int i = 0; i < 40; i++) {
            rng.rbinom(30, 0.3);
        }
        for (int i = 0; i < 40; i++) {
            rng.rbinom(80, 0.6);
        }
        for (int i = 0; i < 30; i++) {
            rng.rbinom(5, 0.1);
        }
        // dump 40 raw unif
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append(String.format("U\t%.17g%n", rng.unifRand()));
        }
        for (int i = 0; i < 30; i++) {
            sb.append(String.format("I\t%d%n", (int) rng.unifIndex(1000)));
        }
        System.out.print(sb);

        // also compare with R dump
        BufferedReader r = new BufferedReader(new FileReader("verify/corpus/rng7raw.txt"));
        String line;
        int lineNo = 0;
        int mismatches = 0;
        List<String> javaLines = new ArrayList<>();
        for (String s : sb.toString().split("\n")) {
            javaLines.add(s.trim());
        }
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("During") || line.startsWith("Warning")) {
                continue;
            }
            if (lineNo < javaLines.size()) {
                if (!javaLines.get(lineNo).equals(line)) {
                    System.out.println("MISMATCH line " + lineNo + ": java=[" + javaLines.get(lineNo)
                            + "] R=[" + line + "]");
                    mismatches++;
                    if (mismatches > 4) {
                        break;
                    }
                }
            }
            lineNo++;
        }
        if (mismatches == 0) {
            System.out.println("SEED7_STREAM_IDENTICAL (" + lineNo + " lines)");
        }
    }
}
