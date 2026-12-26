package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import qtlseq.analysis.GFunctions;

/** Single-row G probe mirroring verify/r/probe_g_row.R. */
public final class GRowProbe {

    public static void main(String[] args) {
        double lr = 32, la = 10, hr = 37, ha = 18;
        double total = lr + hr + la + ha;
        double e1 = (lr + hr) * (lr + la) / total;
        double e2 = (lr + hr) * (hr + ha) / total;
        double e3 = (lr + la) * (la + ha) / total;
        double e4 = (la + ha) * (hr + ha) / total;
        System.out.println("e1 " + Double.toHexString(e1));
        System.out.println("e2 " + Double.toHexString(e2));
        System.out.println("e3 " + Double.toHexString(e3));
        System.out.println("e4 " + Double.toHexString(e4));
        double o1 = lr * qtlseq.rmath.GlibcLogExp.log(lr / e1);
        double o2 = hr * qtlseq.rmath.GlibcLogExp.log(hr / e2);
        double o3 = la * qtlseq.rmath.GlibcLogExp.log(la / e3);
        double o4 = ha * qtlseq.rmath.GlibcLogExp.log(ha / e4);
        System.out.println("o1 " + Double.toHexString(o1));
        System.out.println("o2 " + Double.toHexString(o2));
        System.out.println("o3 " + Double.toHexString(o3));
        System.out.println("o4 " + Double.toHexString(o4));
        double[] g = GFunctions.getG(new double[] { lr }, new double[] { hr },
                new double[] { la }, new double[] { ha });
        System.out.println("G " + Double.toHexString(g[0]));
    }

    private GRowProbe() {
    }
}
