package qtlseq.util;
// SPDX-License-Identifier: GPL-3.0-only

import java.util.ArrayList;
import java.util.List;

/**
 * Dev tool: print the table's elements and ranks of code points.
 * Usage: CollationDump HEX...
 */
public final class CollationDump {
    public static void main(String[] args) {
        BaselineCollation c = BaselineCollation.getInstance();
        for (String a : args) {
            int cp = Integer.parseUnsignedInt(a, 16);
            List<String> parts = new ArrayList<>();
            for (BaselineCollation.Elem e : c.elements(cp)) {
                StringBuilder sb = new StringBuilder("(").append(e.p);
                for (int s : e.s) {
                    sb.append(" s").append(s);
                }
                if (e.t >= 0) {
                    sb.append(" t").append(e.t);
                }
                parts.add(sb.append(')').toString());
            }
            System.out.printf("U+%04X rank=%d elements=%s%n", cp, c.rank(cp), parts);
        }
    }

    private CollationDump() {
    }
}
