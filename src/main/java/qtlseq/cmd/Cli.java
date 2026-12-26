package qtlseq.cmd;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Command-line option table shared by parsing, validation and --help.
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import qtlseq.Qtlseq;

/**
 * Declarative command-line options. A command declares its options in one
 * table; the same table drives parsing, validation, the defaults and the
 * {@code --help} text, so they cannot drift apart.
 *
 * Rules: every non-flag option takes exactly one value of its declared kind;
 * an unknown option, a missing value, a value of the wrong kind, an option
 * given twice and a missing required option is a user error (one message on
 * stderr, exit 1). The whole line is validated - and the declared defaults
 * applied - before the command's body starts, so a malformed value never
 * comes after a side effect. A number option also accepts {@code none},
 * which is R's NULL ({@link Values#nullableNumber}).
 */
public final class Cli {

    /** What an option's value must be. */
    public enum Kind {
        TEXT, NUMBER, INTEGER, INT_LIST, NUMBER_LIST
    }

    /** One option of a command. */
    public static final class Opt {
        final String name;
        final String value;
        final String description;
        final String def;
        final boolean required;
        final Kind kind;
        final String aliasOf;      // canonical option name, when this is an alias

        private Opt(String name, String value, String description, String def, boolean required, Kind kind) {
            this(name, value, description, def, required, kind, null);
        }

        private Opt(String name, String value, String description, String def, boolean required, Kind kind,
                String aliasOf) {
            this.name = name;
            this.value = value;
            this.description = description;
            this.def = def;
            this.required = required;
            this.kind = kind;
            this.aliasOf = aliasOf;
            if (kind != Kind.TEXT && def != null) {
                try {
                    convert(kind, def);
                } catch (RuntimeException e) {
                    throw new IllegalStateException("default of " + name + " is not a " + kind + ": " + def);
                }
            }
        }

        /** A text option that must be given. */
        public static Opt required(String name, String value, String description) {
            return new Opt(name, value, description, null, true, Kind.TEXT);
        }

        /** An option that must be given, with a value of the given kind. */
        public static Opt required(String name, String value, String description, Kind kind) {
            return new Opt(name, value, description, null, true, kind);
        }

        /** A text option; def null = no default (absent unless given). */
        public static Opt option(String name, String value, String description, String def) {
            return new Opt(name, value, description, def, false, Kind.TEXT);
        }

        /** An option of the given kind; def null = no default (absent unless given). */
        public static Opt option(String name, String value, String description, String def, Kind kind) {
            return new Opt(name, value, description, def, false, kind);
        }

        /** A switch that is either given or not. */
        public static Opt flag(String name, String description) {
            return new Opt(name, null, description, null, false, Kind.TEXT);
        }

        /**
         * A second name for an option: its value counts as the canonical
         * option's (which may be required); giving both is a user error.
         */
        public static Opt alias(String name, String canonical, String value, String description) {
            return new Opt(name, value, description, null, false, Kind.TEXT, canonical);
        }

        public String name() {
            return name;
        }

        /** The placeholder shown for the option's value in the help text. */
        public String valueName() {
            return value;
        }

        public Kind kind() {
            return kind;
        }

        /** The default as declared (help text and applied value), null when none. */
        public String defaultValue() {
            return def;
        }


        public boolean isFlag() {
            return value == null;
        }

        public boolean isRequired() {
            return required;
        }

        /** The canonical option this option is an alias of, or null. */
        public String aliasOf() {
            return aliasOf;
        }
    }

    /** The values of one validated command line, defaults applied. */
    public static final class Values {
        private final String command;
        private final Map<String, String> values;

        Values(String command, Map<String, String> values) {
            this.command = command;
            this.values = values;
        }

        /** The command's name. */
        public String command() {
            return command;
        }

        /** True when the option has a value: given on the line or defaulted. */
        public boolean has(String name) {
            return values.containsKey(name);
        }

        /** The option's text (its default when not given), or null when absent without default. */
        public String get(String name) {
            return values.get(name);
        }

        /** Number value (validated); NaN when the option is absent without default. */
        public double number(String name) {
            Double d = nullableNumber(name);
            return d == null ? Double.NaN : d;
        }

        /** Number value; null when absent or given as "none" (R's NULL). */
        public Double nullableNumber(String name) {
            String s = values.get(name);
            if (s == null) {
                return null;
            }
            return isNull(s) ? null : Double.valueOf(Double.parseDouble(s.trim()));
        }

        /** Integer value, or null when the option is absent. */
        public Integer integer(String name) {
            String s = values.get(name);
            return s == null ? null : Integer.valueOf(Integer.parseInt(s.trim()));
        }

        /** Comma-separated integers ("40,20"), or null when absent. */
        public int[] intList(String name) {
            String s = values.get(name);
            return s == null ? null : (int[]) convert(Kind.INT_LIST, s);
        }

        /** Comma-separated numbers ("95,99"), or null when absent. */
        public double[] numberList(String name) {
            String s = values.get(name);
            return s == null ? null : (double[]) convert(Kind.NUMBER_LIST, s);
        }

        /** Comma-separated strings ("chr1,chr2"), or null when absent. */
        public List<String> list(String name) {
            String s = values.get(name);
            return s == null ? null : Arrays.asList(s.split(",", -1));
        }
    }

    private static boolean isNull(String s) {
        String t = s.trim();
        return t.equalsIgnoreCase("none") || t.equalsIgnoreCase("NULL");
    }

    /** Converts one value of the kind (throws on a malformed value). */
    private static Object convert(Kind kind, String text) {
        String t = text.trim();
        switch (kind) {
            case TEXT:
                return t;
            case NUMBER:
                return isNull(t) ? null : finiteNumber(t);
            case INTEGER:
                return Integer.valueOf(Integer.parseInt(t));
            case INT_LIST: {
                String[] parts = t.split(",", -1);
                int[] out = new int[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    out[i] = Integer.parseInt(parts[i].trim());
                }
                return out;
            }
            case NUMBER_LIST: {
                String[] parts = t.split(",", -1);
                double[] out = new double[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    out[i] = finiteNumber(parts[i].trim());
                }
                return out;
            }
            default:
                throw new IllegalStateException(kind.name());
        }
    }

    private static double finiteNumber(String value) {
        double x = Double.parseDouble(value);
        if (!Double.isFinite(x)) throw new NumberFormatException("nonfinite value");
        return x;
    }

    private static String kindError(Kind kind) {
        switch (kind) {
            case NUMBER:
                return "is not a number";
            case INTEGER:
                return "is not an integer";
            case INT_LIST:
                return "is not a comma-separated list of integers";
            case NUMBER_LIST:
                return "is not a comma-separated list of numbers";
            default:
                return "has an invalid value";
        }
    }

    /** Validates one command line against the command's option table. */
    public static Values parse(String command, Opt[] opts, String[] args) {
        Map<String, Opt> byName = new LinkedHashMap<>();
        for (Opt o : opts) {
            if (byName.put(o.name, o) != null) {
                throw new IllegalStateException("option declared twice: " + o.name);
            }
        }
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            Opt o = byName.get(args[i]);
            if (o == null) {
                throw new Qtlseq.CliError("unknown option: " + args[i] + " (see: qtlseq " + command + " --help)");
            }
            if (values.containsKey(o.name)) {
                throw new Qtlseq.CliError("option " + o.name + " is given twice");
            }
            if (o.value == null) {
                values.put(o.name, "");
                continue;
            }
            if (i + 1 >= args.length) {
                throw new Qtlseq.CliError("option " + o.name + " needs a value (" + o.value + ")");
            }
            String text = args[++i];
            if (o.kind != Kind.TEXT) {
                try {
                    convert(o.kind, text);
                } catch (RuntimeException e) {
                    throw new Qtlseq.CliError("option " + o.name + " " + kindError(o.kind) + ": '" + text + "'");
                }
            }
            values.put(o.name, text);
        }
        // an alias hands its value to the canonical option; both given is an error
        for (Opt o : opts) {
            if (o.aliasOf != null && values.containsKey(o.name)) {
                if (values.containsKey(o.aliasOf)) {
                    throw new Qtlseq.CliError("options " + o.aliasOf + " and " + o.name
                            + " name the same input; give one of them");
                }
                values.put(o.aliasOf, values.remove(o.name));
            }
        }
        for (Opt o : opts) {
            if (o.required && !values.containsKey(o.name)) {
                throw new Qtlseq.CliError("option " + o.name + " is required (" + o.description + ")");
            }
        }
        // a declared default is the option's value from here on: one source
        // of truth for the help text and for the command
        for (Opt o : opts) {
            if (!o.required && o.def != null && !values.containsKey(o.name)) {
                values.put(o.name, o.def);
            }
        }
        return new Values(command, Collections.unmodifiableMap(values));
    }

    /** The --help text of one command. */
    public static String help(String command, String summary, Opt[] opts) {
        StringBuilder sb = new StringBuilder();
        sb.append("Usage: qtlseq ").append(command).append(" [options]\n\n");
        sb.append(summary).append('\n');
        sb.append("\nOptions:\n");
        int width = 0;
        for (Opt o : opts) {
            width = Math.max(width, o.name.length() + (o.value == null ? 0 : 1 + o.value.length()));
        }
        for (Opt o : opts) {
            String left = o.name + (o.value == null ? "" : " " + o.value);
            sb.append("  ").append(left);
            for (int i = left.length(); i < width + 2; i++) {
                sb.append(' ');
            }
            sb.append(o.description);
            if (o.required) {
                sb.append(" (required)");
            } else if (o.def != null) {
                sb.append(" [").append(o.def).append(']');
            }
            if (o.aliasOf != null) {
                sb.append(" (second name of ").append(o.aliasOf).append(')');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** Every option name of a command, in declaration order (for the API mapping check). */
    public static List<String> names(Opt[] opts) {
        List<String> out = new ArrayList<>();
        for (Opt o : opts) {
            out.add(o.name);
        }
        return out;
    }

    private Cli() {
    }
}
