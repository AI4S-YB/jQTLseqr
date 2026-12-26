package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.FileReader;

import qtlseq.rmath.Locfit;

/** Traces the predict descent for a single query point. */
public class PredictTrace {

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : "third_party/locfit-oracle";
        double target = Double.parseDouble(args[1]);
        BufferedReader in = new BufferedReader(new FileReader(dir + "/input.txt"));
        String[] header = in.readLine().trim().split(" ");
        int n = Integer.parseInt(header[0]);
        double h = Double.parseDouble(header[1]);
        double[] pos = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            String[] parts = in.readLine().trim().split(" ");
            pos[i] = Double.parseDouble(parts[0]);
            y[i] = Double.parseDouble(parts[1]);
        }
        in.close();

        Locfit.Fit fit = Locfit.fit(pos, y, h);
        var vs = fit.vertices;
        int[] ce = {0, 1};
        double[] vv = {vs.get(0).value, vs.get(1).value};
        int ns = 0;
        while (ns != -1) {
            double ll = vs.get(ce[0]).x;
            double ur = vs.get(ce[1]).x;
            // replicate atreeSplitPair
            double hmin = 0.0;
            double[] hs = {vs.get(ce[0]).h, vs.get(ce[1]).h};
            for (double hh : hs) {
                if ((hh > 0) && (hmin == 0 || hh < hmin)) {
                    hmin = hh;
                }
            }
            double len = ur - ll;
            double score = len / hmin;
            ns = (0.8 < score) ? 0 : -1;
            System.out.printf("split? ns=%d cell=[%.17g,%.17g] score=%.17g%n", ns, ll, ur, score);
            if (ns != -1) {
                int tk = 1;
                double ch = ur - ll;
                int lo = (2 * (target - ll) < ch) ? 1 : 0;
                int i = 0;
                int nv = findpt(vs, ce[i], ce[i + tk]);
                System.out.printf("  findpt(%d,%d)=%d x=%.17g val=%.17g pseudo=%b lo=%d%n",
                        ce[i], ce[i + tk], nv, vs.get(nv).x, vs.get(nv).value,
                        vs.get(nv).pseudo, lo);
                if (lo != 0) {
                    ce[i + tk] = nv;
                    vv[i + tk] = vs.get(nv).value;
                } else {
                    ce[i] = nv;
                    vv[i] = vs.get(nv).value;
                }
            }
        }
        double ll = vs.get(ce[0]).x;
        double ur = vs.get(ce[1]).x;
        double hh = target - ll;
        double d = ur - ll;
        double f = ((d - hh) * vv[0] + hh * vv[1]) / d;
        System.out.printf("cell=[%.17g,%.17g] vv0=%.17g vv1=%.17g f=%.17g pc=%.17g result=%.17g%n",
                ll, ur, vv[0], vv[1], f, fit.pcCoef, f + fit.pcCoef);
    }

    static int findpt(java.util.List<Locfit.Vertex> vs, int i0, int i1) {
        if (i0 > i1) {
            int t = i0;
            i0 = i1;
            i1 = t;
        }
        for (int i = i1 + 1; i < vs.size(); i++) {
            if (vs.get(i).lo == i0 && vs.get(i).hi == i1) {
                return i;
            }
        }
        return -1;
    }
}
