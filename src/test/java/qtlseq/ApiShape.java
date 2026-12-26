package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import qtlseq.cmd.Cli;

/**
 * Dev tool: prints the Java-side facts of docs/api-mapping.md so that
 * verify/sh/check_api_mapping.py can verify the document against the code.
 * <pre>
 *   method TAB class TAB name TAB paramTypes (simple names, in order)
 *   cli    TAB command TAB option TAB kind TAB flag | required | nodefault | default
 * </pre>
 */
public final class ApiShape {

    /** The Java methods the mapping documents: class, method name. */
    private static final String[][] METHODS = {
        {"qtlseq.analysis.GFunctions", "getG"},
        {"qtlseq.analysis.GFunctions", "tricubeStat"},
        {"qtlseq.analysis.GFunctions", "getPvals"},
        {"qtlseq.analysis.GFunctions", "getFDRThreshold"},
        {"qtlseq.analysis.GFunctions", "runGprimeAnalysis"},
        {"qtlseq.analysis.GFunctions", "countSnpsByChrom"},
        {"qtlseq.analysis.GFunctions", "countSNPs"},
        {"qtlseq.analysis.ImportFilter", "importFromGatk"},
        {"qtlseq.analysis.ImportFilter", "importFromTable"},
        {"qtlseq.analysis.ImportFilter", "filterSnps"},
        {"qtlseq.analysis.ImportVcf", "importFromVcf"},
        {"qtlseq.analysis.QtlTable", "qtlTable"},
        {"qtlseq.analysis.QtlTable", "sigRegions"},
        {"qtlseq.analysis.TakagiSim", "runQtlseqAnalysis"},
        {"qtlseq.analysis.TakagiSim", "simulateConfInt"},
        {"qtlseq.analysis.TakagiSim", "simulateAlleleFreq"},
        {"qtlseq.analysis.TakagiSim", "simulateSnpindex"},
        {"qtlseq.analysis.Plots", "gprimeDist"},
        {"qtlseq.analysis.Plots", "qtlStats"},
        {"qtlseq.analysis.Plots", "simThresholds"},
        {"qtlseq.analysis.GgScales", "formatGenomic"},
    };

    public static void main(String[] args) throws Exception {
        for (String[] m : METHODS) {
            Class<?> c = Class.forName(m[0]);
            int found = 0;
            for (Method method : c.getDeclaredMethods()) {
                if (!method.getName().equals(m[1])) {
                    continue;
                }
                int mod = method.getModifiers();
                if (Modifier.isPrivate(mod)) {
                    continue;
                }
                found++;
                StringBuilder sb = new StringBuilder("method\t").append(c.getSimpleName()).append('\t')
                        .append(method.getName()).append('\t');
                Class<?>[] ps = method.getParameterTypes();
                for (int i = 0; i < ps.length; i++) {
                    if (i > 0) {
                        sb.append(' ');
                    }
                    sb.append(ps[i].getSimpleName());
                }
                System.out.println(sb);
            }
            if (found == 0) {
                System.out.println("MISSING\t" + c.getName() + "#" + m[1]);
            }
        }
        for (Class<?> holder : new Class<?>[] {Class.forName("qtlseq.analysis.ImportFilter$FilterParams")}) {
            for (Field f : holder.getFields()) {
                System.out.println("field\t" + holder.getSimpleName() + "\t" + f.getName() + "\t"
                        + f.getType().getSimpleName());
            }
        }
        for (Qtlseq.Command cmd : Qtlseq.COMMANDS) {
            for (Cli.Opt o : cmd.options) {
                String state = o.isFlag() ? "flag" : o.isRequired() ? "required"
                        : o.aliasOf() != null ? "alias:" + o.aliasOf()
                        : o.defaultValue() == null ? "nodefault" : o.defaultValue();
                System.out.println("cli\t" + cmd.name + "\t" + o.name() + "\t" + o.kind() + "\t" + state);
            }
        }
        System.out.println("API_SHAPE_DONE");
    }

    private ApiShape() {
    }
}
