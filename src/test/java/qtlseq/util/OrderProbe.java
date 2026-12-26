package qtlseq.util;
// SPDX-License-Identifier: GPL-3.0-only

import java.util.Arrays;

/** Dev tool: NaturalOrder.order of code points given as hex (dots join code points of one string; "-" is empty). */
public final class OrderProbe {
    public static void main(String[] args) {
        String[] s = new String[args.length];
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-")) {
                s[i] = "";
                continue;
            }
            StringBuilder sb = new StringBuilder();
            for (String h : args[i].split("\\.")) {
                sb.appendCodePoint(Integer.parseUnsignedInt(h, 16));
            }
            s[i] = sb.toString();
        }
        int[] o = NaturalOrder.order(Arrays.asList(s));
        StringBuilder out = new StringBuilder();
        for (int i : o) {
            out.append(args[i]).append(" ");
        }
        System.out.println(out);
    }

    private OrderProbe() {
    }
}
