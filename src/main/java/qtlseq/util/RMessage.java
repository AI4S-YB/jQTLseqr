package qtlseq.util;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * qtlseq-java - Java rewrite of QTLseqr 0.7.5.2 (Ben Nathan Mansfeld,
 * https://github.com/bmansfeld/QTLseqr, GPL-3.0-only), distributed under the same license.
 * This file is original work written for the rewrite; it reproduces the behaviour of
 * the R package and its dependencies as observed on the reference environment.
 *
 * R-style message() / warning() formatting used by the port.
 */

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Mirrors R's message(): arguments are concatenated (like cat), a newline is
 * appended, and the result is written to stderr.
 *
 * R's message() writes the assembled string untransformed (no terminal-width
 * wrapping applied by the function itself).
 */
public final class RMessage {
    // R converts to the native encoding; for our data (ASCII + Latin-1 chrom names)
    // writing raw bytes keeps output byte-faithful.
    private static final PrintStream STDERR = new PrintStream(System.err, true, StandardCharsets.ISO_8859_1);

    public static void emit(String msg) {
        STDERR.print(msg);
        if (!msg.endsWith("\n")) {
            STDERR.print("\n");
        }
        STDERR.flush();
    }

    /** message() written to the given stream instead of stderr (test seam of the entry point). */
    public static void emit(String msg, PrintStream to) {
        PrintStream p = new PrintStream(to, true, StandardCharsets.ISO_8859_1);
        p.print(msg);
        if (!msg.endsWith("\n")) {
            p.print("\n");
        }
        p.flush();
    }

    /** message(...) with R-style concatenation of string parts. */
    public static void emitParts(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            sb.append(p);
        }
        emit(sb.toString());
    }

    private RMessage() {
    }
}
