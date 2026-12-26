package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Random;

/** Generate a large synthetic GATK VariantsToTable file for perf timing. */
public final class BigTable {

    public static void main(String[] args) throws Exception {
        int n = Integer.parseInt(args[0]); // rows
        int chroms = Integer.parseInt(args[1]); // chromosomes
        String out = args[2];
        Random r = new Random(42);
        try (BufferedWriter w = Files.newBufferedWriter(Paths.get(out))) {
            w.write("CHROM\tPOS\tREF\tALT\tS1.AD\tS1.DP\tS1.GQ\tS2.AD\tS2.DP\tS2.GQ\n");
            for (int i = 0; i < n; i++) {
                int c = 1 + (i * chroms / n);
                long pos = 1000 + (long) ((i % (n / chroms)) * 30L) + r.nextInt(20);
                int adRef = 3 + r.nextInt(40);
                int adAlt = 3 + r.nextInt(40);
                int dp = adRef + adAlt;
                int adRef2 = 3 + r.nextInt(40);
                int adAlt2 = 3 + r.nextInt(40);
                int dp2 = adRef2 + adAlt2;
                w.write("Chr" + c + "\t" + pos + "\tA\tG\t" + adRef + "," + adAlt
                        + "\t" + dp + "\t" + (20 + r.nextInt(60)) + "\t"
                        + adRef2 + "," + adAlt2 + "\t" + dp2 + "\t"
                        + (20 + r.nextInt(60)) + "\n");
            }
        }
        System.out.println("BIG_TABLE_DONE " + n + " rows, " + chroms + " chroms");
    }

    private BigTable() {
    }
}
