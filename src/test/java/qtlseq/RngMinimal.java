package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.rmath.RRng;

public class RngMinimal {
    public static void main(String[] args) {
        RRng rng = new RRng();
        rng.setSeed(7);
        for (int i = 0; i < 8; i++) {
            System.out.printf("U\t%.17g%n", rng.unifRand());
        }
        rng.setSeed(42);
        for (int i = 0; i < 8; i++) {
            System.out.printf("V\t%.17g%n", rng.unifRand());
        }
    }
}
