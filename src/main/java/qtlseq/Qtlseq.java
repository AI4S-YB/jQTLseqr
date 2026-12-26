package qtlseq;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * Command-line entry point of the rewrite.
 */

import java.io.PrintStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import qtlseq.cmd.Cli;
import qtlseq.cmd.CountCmd;
import qtlseq.cmd.FilterCmd;
import qtlseq.cmd.GprimeCmd;
import qtlseq.cmd.ImportCmd;
import qtlseq.cmd.PlotCmd;
import qtlseq.cmd.QtlseqAnalysisCmd;
import qtlseq.cmd.TableCmd;
import qtlseq.util.RMessage;

/**
 * Main entry point and subcommand dispatch, mirroring the QTLseqr R package's
 * exported functions.
 *
 * Every command declares its options in one table (qtlseq.cmd.Cli); the
 * top-level list, each command's {@code --help} text and the validation of
 * a command line all come from those tables.
 */
public final class Qtlseq {

    /** One CLI command: name, one-line summary, option table and body. */
    public static final class Command {
        /** The body of a command; receives the validated option values. */
        public interface Body {
            void run(Cli.Values a) throws Exception;
        }

        public final String name;
        public final String summary;
        public final Cli.Opt[] options;
        private final Body body;

        public Command(String name, String summary, Cli.Opt[] options, Body body) {
            this.name = name;
            this.summary = summary;
            this.options = options;
            this.body = body;
        }

        /** Runs the command on one command line (without the command name). */
        public void run(String[] args) throws Exception {
            body.run(Cli.parse(name, options, args));
        }

        /** The --help text of this command. */
        public String help() {
            return Cli.help(name, summary, options);
        }
    }

    /** All commands, in the order the usage text lists them. */
    public static final List<Command> COMMANDS = Arrays.asList(
            ImportCmd.GATK, ImportCmd.VCF, ImportCmd.TABLE, FilterCmd.CMD, GprimeCmd.CMD,
            QtlseqAnalysisCmd.CMD, TableCmd.CMD, CountCmd.CMD, PlotCmd.GPRIME_DIST,
            PlotCmd.QTL_STATS, PlotCmd.SIM_THRESHOLDS);

    private static final Map<String, Command> BY_NAME = new LinkedHashMap<>();

    static {
        for (Command c : COMMANDS) {
            BY_NAME.put(c.name, c);
        }
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** Runs one command line and returns the exit code (0 success, 1 error). */
    public static int run(String[] args) {
        return run(args, System.out, System.err);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0) {
                usage(err);
                return 1;
            }
            String name = args[0];
            if (name.equals("--help") || name.equals("-h") || name.equals("help")) {
                usage(out);
                return 0;
            }
            Command c = BY_NAME.get(name);
            if (c == null) {
                throw new CliError("unknown command '" + name + "' (see: qtlseq --help)");
            }
            String[] rest = Arrays.copyOfRange(args, 1, args.length);
            if (List.of(rest).contains("--help") || List.of(rest).contains("-h")) {
                out.print(c.help());
                return 0;
            }
            c.run(rest);
            return 0;
        } catch (CliError e) {
            // mirrors R's stop(): message text on stderr, exit code 1
            if (e.getMessage() != null && !e.getMessage().isEmpty()) {
                RMessage.emit(e.getMessage(), err);
            }
            return 1;
        } catch (Throwable e) {
            // malformed-input guard: R reports a message and exits; the port
            // must not leak a raw stack trace on broken inputs. A debug
            // diagnostic path keeps the stack trace reachable.
            if (Boolean.getBoolean("qtlseq.debug")) {
                e.printStackTrace(err);
            }
            String m = e.getMessage();
            RMessage.emit("Error: " + (m != null && !m.isEmpty() ? m : e.getClass().getSimpleName()), err);
            return 1;
        }
    }

    /** The top-level usage text. */
    public static String usage() {
        StringBuilder sb = new StringBuilder();
        sb.append("Usage: qtlseq <command> [options]\n\n");
        sb.append("Commands (R function of QTLseqr 0.7.5.2 they reproduce):\n");
        int width = 0;
        for (Command c : COMMANDS) {
            width = Math.max(width, c.name.length());
        }
        for (Command c : COMMANDS) {
            sb.append("  ").append(c.name);
            for (int i = c.name.length(); i < width + 2; i++) {
                sb.append(' ');
            }
            sb.append(c.summary).append('\n');
        }
        sb.append("\nRun 'qtlseq <command> --help' for the options of a command.\n");
        return sb.toString();
    }

    private static void usage(PrintStream out) {
        out.print(usage());
    }

    public static class CliError extends RuntimeException {
        public CliError(String message) {
            super(message);
        }
    }

    private Qtlseq() {
    }
}
