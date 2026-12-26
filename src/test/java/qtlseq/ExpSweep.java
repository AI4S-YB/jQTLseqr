package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.rmath.GlibcLogExp;

/** Sweep GlibcLogExp.exp against R's exp dump in a region. */
public final class ExpSweep {

    public static void main(String[] args) {
        // args: <inFile with one hex-float input per line> <outFile for hex results>
        String in = args[0], out = args[1];
        java.util.List<String> lines;
        try {
            lines = java.nio.file.Files.readAllLines(java.nio.file.Paths.get(in));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) {
                continue;
            }
            double x = Double.parseDouble(t);
            sb.append(Double.toHexString(GlibcLogExp.exp(x))).append('\n');
        }
        try {
            java.nio.file.Files.write(java.nio.file.Paths.get(out),
                    sb.toString().getBytes("UTF-8"));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ExpSweep() {
    }
}
