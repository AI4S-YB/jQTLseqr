package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.zip.GZIPInputStream;

/**
 * RFormat rewrite harness: for each corpus line "input\tR-expected",
 * assert (1) the new RFormat matches R's as.character and (2) the new
 * RFormat matches the pre-rewrite reference implementation (RFormatRef).
 * Mode "write" (arg[1] = "write") instead checks encodeForWrite against a
 * write.csv-oracle corpus.
 */
public final class RFormatSweep {

    public static void main(String[] args) throws Exception {
        boolean writeMode = args.length > 1 && args[1].equals("write");
        int[] r = run(args[0], writeMode);
        System.out.println((writeMode ? "write" : "aschar") + " sweep: " + r[0]
                + " cases, mismatch=" + r[1] + (writeMode ? "" : ", ref-mismatch=" + r[2]));
        if (r[1] != 0 || (!writeMode && r[2] != 0)) {
            System.exit(1);
        }
    }

    /**
     * Sweeps one corpus; returns {n, mismatch, refMismatch} (refMismatch 0
     * in write mode) so callers (JUnit, gates) can assert exact counts.
     */
    static int[] run(String path, boolean writeMode) throws Exception {
        int n = 0, badR = 0, badRef = 0;
        try (InputStream file = Files.newInputStream(Paths.get(path));
                InputStream input = path.endsWith(".gz") ? new GZIPInputStream(file) : file;
                BufferedReader br = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII))) {
            String line;
            while ((line = br.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab < 1 || tab == line.length() - 1 || line.indexOf('\t', tab + 1) >= 0) {
                    throw new IOException("malformed formatter corpus record " + (n + 1));
                }
                String in = line.substring(0, tab)
                        .replace("Inf", "Infinity").replace("inf", "infinity");
                double v = Double.parseDouble(in);
                String expected = line.substring(tab + 1);
                String got;
                String ref;
                try {
                    got = writeMode
                            ? (Double.isNaN(v) ? "NA"
                                : qtlseq.rformat.RFormat.encodeForWrite(v, new StringBuilder()).toString())
                            : qtlseq.rformat.RFormat.encodeDouble(v);
                } catch (Exception e) {
                    System.out.println("EXCEPTION new at [" + n + "] input=" + line.substring(0, tab) + ": " + e);
                    badR++;
                    badRef++;
                    n++;
                    continue;
                }
                if (writeMode) {
                    if (!got.equals(expected)) {
                        if (badR < 20) {
                            System.out.println("R-DIFF input=" + line.substring(0, tab)
                                    + " expected=" + expected + " got=" + got);
                        }
                        badR++;
                    }
                    n++;
                    continue;
                }
                try {
                    ref = RFormatRef.encodeDouble(v);
                } catch (Exception e) {
                    System.out.println("EXCEPTION ref at [" + n + "] input=" + line.substring(0, tab) + ": " + e);
                    badRef++;
                    n++;
                    continue;
                }
                if (!got.equals(expected)) {
                    if (badR < 20) {
                        System.out.println("R-DIFF input=" + line.substring(0, tab)
                                + " expected=" + expected + " got=" + got);
                    }
                    badR++;
                }
                if (!got.equals(ref)) {
                    if (badRef < 20) {
                        System.out.println("REF-DIFF input=" + line.substring(0, tab)
                                + " ref=" + ref + " got=" + got);
                    }
                    badRef++;
                }
                n++;
            }
        }
        if (n == 0) {
            throw new IOException("empty formatter corpus: " + path);
        }
        return new int[]{n, badR, badRef};
    }

    private RFormatSweep() {
    }
}
