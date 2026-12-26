package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import qtlseq.rmath.GlibcLogExp;

/** Sweep GlibcLogExp.log against an R dump (near-1 range). */
public final class LogNearSweep {
    public static void main(String[] args) throws Exception {
        List<String> in = Files.readAllLines(Paths.get(args[0]));
        List<String> ref = Files.readAllLines(Paths.get(args[1]));
        int bad = 0, first = -1;
        String fx = "", fg = "", fr = "";
        for (int i = 0; i < in.size(); i++) {
            double x = Double.parseDouble(in.get(i).trim());
            double got = GlibcLogExp.log(x);
            double want = Double.parseDouble(ref.get(i).trim());
            if (Double.doubleToRawLongBits(got) != Double.doubleToRawLongBits(want)) {
                bad++;
                if (first < 0) {
                    first = i;
                    fx = in.get(i).trim();
                    fg = Double.toHexString(got);
                    fr = ref.get(i).trim();
                }
            }
        }
        System.out.printf("bad=%d/%d first=#%d x=%s got=%s ref=%s%n",
                bad, in.size(), first, fx, fg, fr);
    }
}
