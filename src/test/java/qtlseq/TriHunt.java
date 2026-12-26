package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

public class TriHunt {
    public static void main(String[] a) throws Exception {
        String dir = a[0];
        List<String> inputs = Files.newDirectoryStream(Paths.get(dir), "tri_*_r.txt")
                .iterator().hasNext() ? null : null;
        java.util.List<java.nio.file.Path> rfiles = new java.util.ArrayList<>();
        Files.walk(Paths.get(dir), 1).filter(p -> p.getFileName().toString().endsWith("_r.txt"))
                .forEach(rfiles::add);
        int totalBad = 0;
        for (java.nio.file.Path rf : rfiles) {
            String base = rf.toString().replace("_r.txt", "");
            List<String> data = Files.readAllLines(Paths.get(base + ".txt"), StandardCharsets.ISO_8859_1);
            String[] hdr = data.get(0).split(" ");
            int n = Integer.parseInt(hdr[0]);
            double h = Double.parseDouble(hdr[1]);
            double[] pos = new double[n];
            double[] y = new double[n];
            for (int i = 0; i < n; i++) {
                String[] p = data.get(i + 1).split(" ");
                pos[i] = Double.parseDouble(p[0]);
                y[i] = Double.parseDouble(p[1]);
            }
            qtlseq.rmath.Locfit.Fit fit = qtlseq.rmath.Locfit.fit(pos, y, h);
            List<String> r = Files.readAllLines(rf, StandardCharsets.ISO_8859_1);
            int bad = 0;
            StringBuilder report = new StringBuilder();
            for (int i = 0; i < n; i++) {
                double jv = qtlseq.rmath.Locfit.predict(fit, pos[i]);
                double rv = Double.parseDouble(r.get(i));
                if (Double.doubleToRawLongBits(jv) != Double.doubleToRawLongBits(rv)) {
                    bad++;
                    if (bad <= 3) {
                        report.append(String.format("   i=%d pos=%d r=%.17g j=%.17g ulp=%d%n",
                                i, (long) pos[i], rv, jv,
                                Double.doubleToRawLongBits(jv) - Double.doubleToRawLongBits(rv)));
                    }
                }
            }
            if (bad > 0) {
                System.out.println(base + ": " + bad + "/" + n + " DIFF");
                System.out.print(report);
                Files.copy(rf, Paths.get(base + "_r.keep.txt"));
                Files.write(Paths.get(base + "_j.txt"),
                        report.toString().getBytes(StandardCharsets.ISO_8859_1));
                totalBad++;
            }
        }
        System.out.println("HUNT: datasets with diffs = " + totalBad + " / " + rfiles.size());
    }
}
