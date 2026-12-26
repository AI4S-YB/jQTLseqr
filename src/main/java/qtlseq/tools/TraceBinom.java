package qtlseq.tools;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Development tracer for the binomial RNG path.
 */

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import qtlseq.rmath.RRng;

/**
 * Debug harness: restore an R .Random.seed captured mid-pipeline and replay
 * unif_rand / rbinom draws from that exact stream position.
 *
 * Usage: TraceBinom <seedfile> <mode: unif|binom> <n> <p> [count]
 *   unif  : print `count` raw unif_rand values (hex float, one per line)
 *   binom : print `count` rbinom(n, p) draws (one per line)
 */
public final class TraceBinom {

    public static void main(String[] args) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(args[0]));
        List<Integer> vals = new ArrayList<>();
        for (String line : lines) {
            for (String tok : line.trim().split("\\s+")) {
                if (!tok.isEmpty()) {
                    vals.add(Integer.parseInt(tok));
                }
            }
        }
        int[] rs = new int[vals.size()];
        for (int i = 0; i < rs.length; i++) {
            rs[i] = vals.get(i);
        }
        String mode = args[1];
        int n = Integer.parseInt(args[2]);
        double p = Double.parseDouble(args[3]);
        int count = args.length > 4 ? Integer.parseInt(args[4]) : 1;

        RRng rng = new RRng();
        rng.loadState(rs);
        StringBuilder sb = new StringBuilder();
        if (mode.equals("unif")) {
            for (int i = 0; i < count; i++) {
                sb.append(Double.toHexString(rng.unifRand())).append('\n');
            }
        } else {
            for (int i = 0; i < count; i++) {
                sb.append(rng.rbinom(n, p)).append('\n');
            }
        }
        System.out.print(sb);
    }

    private TraceBinom() {
    }
}
