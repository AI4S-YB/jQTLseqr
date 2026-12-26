package qtlseq.analysis;

/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Port of QTLseqr 0.7.5.2 by Ben Nathan Mansfeld
 * (https://github.com/bmansfeld/QTLseqr, GPL-3.0-only): translated from R to Java.
 * The R original's behaviour is the specification; the port was adapted to the byte-identical rewrite (verify/).
 *
 * Port of QTLseqr's internal importFromVCF (takagi_vcf.R), the VCF path
 * behind importFromGATK (vcfR-style genotype field parsing reproduced from
 * observed behaviour).
 */

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import qtlseq.io.DataFrame;
import qtlseq.util.NaturalOrder;
import qtlseq.util.RMessage;

/**
 * Port of QTLseqr's internal importFromVCF (takagi_vcf.R), which wraps
 * vcfR::read.vcfR + extract_gt_tidy and a dplyr pipeline. The upstream
 * 0.7.5.2 function has two version-skew bugs (it references LowBulk/
 * HighBulk globals and expects the vcfR key column to be named "Key"
 * where vcfR 1.16 names it "VariantKey"); this port implements the
 * repaired semantics that verify/r/driver_vcf.R establishes as the
 * byte-comparison baseline.
 */
public final class ImportVcf {

    /** Resolve only requested samples, before any PASS or chromosome filtering. */
    private static int sampleIndex(String[] header, String name) {
        if (name == null || name.isBlank()) {
            throw new ImportFilter.QtlseqCli("VCF sample name must not be empty.");
        }
        int index = -1;
        for (int i = 9; i < header.length; i++) {
            if (header[i].equals(name)) {
                if (index >= 0) {
                    throw new ImportFilter.QtlseqCli("Ambiguous VCF sample '" + name + "': duplicate columns in #CHROM header.");
                }
                index = i;
            }
        }
        if (index < 0) {
            throw new ImportFilter.QtlseqCli("VCF sample '" + name + "' not found in #CHROM header.");
        }
        return index;
    }

    /** Field slot of a sample's FORMAT value, or -1 if absent. */
    private static int fieldIndex(String[] format, String name) {
        for (int i = 0; i < format.length; i++) {
            if (format[i].equals(name)) {
                return i;
            }
        }
        return -1;
    }

    /** Raw FORMAT field string for one sample, or null if missing/".". */
    private static String sampleField(String sampleCol, String[] format, String name) {
        int idx = fieldIndex(format, name);
        if (idx < 0) {
            return null;
        }
        String[] parts = sampleCol.split(":", -1);
        if (idx >= parts.length) {
            return null;
        }
        String v = parts[idx];
        if (v.equals(".") || v.isEmpty()) {
            return null;
        }
        return v;
    }

    /** vcfR extract.gt(as.numeric = TRUE) + as.integer: "." / junk -> NA. */
    private static Integer toInt(String v) {
        if (v == null) {
            return null;
        }
        try {
            double value = Double.parseDouble(v.trim());
            if (!Double.isFinite(value)) {
                return null;
            }
            // R truncates first: INT_MAX + 0.9 still coerces to INT_MAX.
            // INT_MIN is reserved for NA, never an ordinary integer value.
            double integer = value < 0 ? Math.ceil(value) : Math.floor(value);
            return integer <= Integer.MIN_VALUE || integer > Integer.MAX_VALUE
                    ? null : Integer.valueOf((int) integer);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** tidyr::separate(convert = TRUE) on one piece: numeric or NA. */
    private static Integer convertPiece(String piece) {
        if (piece == null || piece.equals(".") || piece.isEmpty()) {
            return null;
        }
        try {
            return (int) Double.parseDouble(piece.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** extra = "merge": split into at most 2 comma pieces. */
    private static String[] splitMerge(String v) {
        if (v == null) {
            return new String[] { null, null };
        }
        int comma = v.indexOf(',');
        if (comma < 0) {
            return new String[] { v, null };
        }
        return new String[] { v.substring(0, comma), v.substring(comma + 1) };
    }

    public static DataFrame importFromVcf(Path file, String high, String low,
            List<String> chromList) throws Exception {
        // vcfR reads .vcf.gz transparently (R's gzfile connection): detect
        // the gzip magic bytes and decompress before line-splitting
        List<String> lines;
        try (java.io.InputStream rawIn = new java.io.BufferedInputStream(
                Files.newInputStream(file))) {
            java.io.InputStream in = rawIn;
            rawIn.mark(2);
            int b0 = rawIn.read();
            int b1 = b0 >= 0 ? rawIn.read() : -1;
            rawIn.reset(); // GZIPInputStream needs the stream from byte 0
            if (b0 == 0x1F && b1 == 0x8B) {
                in = new java.util.zip.GZIPInputStream(rawIn);
            }
            // A character decoder must span byte-buffer boundaries: decoding
            // each byte block separately can split a multibyte UTF-8 character.
            lines = new ArrayList<>();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    lines.add(line);
                }
            }
        }
        List<String> rows = new ArrayList<>();
        String[] header = null;
        for (String line : lines) {
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (line.startsWith("##")) {
                continue;
            }
            if (line.startsWith("#CHROM\t")) {
                if (header != null) {
                    throw new ImportFilter.QtlseqCli("Ambiguous VCF: multiple #CHROM headers in " + file);
                }
                header = line.substring(1).split("\t", -1);
                continue;
            }
            if (!line.isEmpty() && header != null) {
                rows.add(line);
            }
        }
        if (header == null) {
            throw new IllegalStateException("no #CHROM header line in " + file);
        }
        // header: CHROM POS ID REF ALT QUAL FILTER INFO FORMAT <samples...>
        int highIndex = sampleIndex(header, high);
        int lowIndex = sampleIndex(header, low);

        RMessage.emitParts("Keeping SNPs that pass all filters");

        // vcf[vcf@fix[, "FILTER"] == "PASS"], then Key = 1..n on the survivors
        List<String[]> pass = new ArrayList<>();
        for (String line : rows) {
            String[] f = line.split("\t", -1);
            if (f.length > 6 && f[6].equals("PASS")) {
                pass.add(f);
            }
        }
        int n = pass.size();

        // fix tibble: CHROM POS REF ALT (character) + Key
        String[] chrom = new String[n];
        String[] pos = new String[n];
        String[] ref = new String[n];
        String[] alt = new String[n];

        // per-variant LOW/HIGH sample fields (extract_gt_tidy long form,
        // joined by Key - same rows in the same order)
        String[] adLow = new String[n];
        Integer[] dpLowArr = new Integer[n];
        Integer[] gqLowArr = new Integer[n];
        String[] adHigh = new String[n];
        Integer[] dpHighArr = new Integer[n];
        Integer[] gqHighArr = new Integer[n];

        for (int i = 0; i < n; i++) {
            String[] f = pass.get(i);
            chrom[i] = f[0];
            pos[i] = f[1];
            ref[i] = f[3];
            alt[i] = f[4];
            if (f.length <= Math.max(highIndex, lowIndex)) {
                String missing = f.length <= highIndex ? high : low;
                throw new ImportFilter.QtlseqCli("Missing VCF sample column '" + missing + "' at " + f[0] + ":" + f[1]);
            }
            String[] format = f[8].split(":");
            // R selects each role independently; the same sample may fill both.
            adLow[i] = sampleField(f[lowIndex], format, "AD");
            dpLowArr[i] = toInt(sampleField(f[lowIndex], format, "DP"));
            gqLowArr[i] = toInt(sampleField(f[lowIndex], format, "GQ"));
            adHigh[i] = sampleField(f[highIndex], format, "AD");
            dpHighArr[i] = toInt(sampleField(f[highIndex], format, "DP"));
            gqHighArr[i] = toInt(sampleField(f[highIndex], format, "GQ"));
        }

        // separate(AD.LOW -> AD_REF/AD_ALT, convert = TRUE); the separated
        // AD_ALT.* are then overwritten by mutate, so only AD_REF.* survives
        Integer[] adRefLow = new Integer[n];
        Integer[] adRefHigh = new Integer[n];
        for (int i = 0; i < n; i++) {
            String[] p = splitMerge(adLow[i]);
            adRefLow[i] = convertPiece(p[0]);
            p = splitMerge(adHigh[i]);
            adRefHigh[i] = convertPiece(p[0]);
        }

        // mutate: AD_ALT.* = DP.* - AD_REF.* (int - int, NA propagates)
        Integer[] adAltLow = new Integer[n];
        Integer[] adAltHigh = new Integer[n];
        double[] siHigh = new double[n];
        double[] siLow = new double[n];
        double[] refFrq = new double[n];
        double[] deltaSnp = new double[n];
        boolean[] siHighNa = new boolean[n];
        boolean[] siLowNa = new boolean[n];
        boolean[] refFrqNa = new boolean[n];
        boolean[] deltaNa = new boolean[n];
        for (int i = 0; i < n; i++) {
            adAltLow[i] = integerArithmetic(dpLowArr[i], adRefLow[i], true);
            adAltHigh[i] = integerArithmetic(dpHighArr[i], adRefHigh[i], true);
            if (adAltHigh[i] == null || dpHighArr[i] == null) {
                siHighNa[i] = true;
            } else {
                siHigh[i] = (double) adAltHigh[i] / dpHighArr[i];
            }
            if (adAltLow[i] == null || dpLowArr[i] == null) {
                siLowNa[i] = true;
            } else {
                siLow[i] = (double) adAltLow[i] / dpLowArr[i];
            }
            if (adRefHigh[i] == null || adRefLow[i] == null
                    || dpHighArr[i] == null || dpLowArr[i] == null) {
                refFrqNa[i] = true;
            } else {
                Integer numerator = integerArithmetic(adRefHigh[i], adRefLow[i], false);
                Integer denominator = integerArithmetic(dpHighArr[i], dpLowArr[i], false);
                if (numerator == null || denominator == null) {
                    refFrqNa[i] = true;
                } else {
                    refFrq[i] = (double) numerator / denominator;
                }
            }
            if (siHighNa[i] || siLowNa[i]) {
                deltaNa[i] = true;
            } else {
                deltaSnp[i] = siHigh[i] - siLow[i];
            }
        }

        // chromList filter first (%in% keeps order)
        int[] keep = new int[n];
        int m;
        if (chromList != null) {
            List<String> uniqSeen = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if (!uniqSeen.contains(chrom[i])) {
                    uniqSeen.add(chrom[i]);
                }
            }
            List<String> removed = new ArrayList<>();
            for (String c : uniqSeen) {
                if (!chromList.contains(c)) {
                    removed.add(c);
                }
            }
            if (!removed.isEmpty()) {
                RMessage.emitParts("Removing the following chromosomes: ",
                        String.join(", ", removed));
            }
            m = 0;
            for (int i = 0; i < n; i++) {
                if (chromList.contains(chrom[i])) {
                    keep[m++] = i;
                }
            }
        } else {
            m = 0;
            for (int i = 0; i < n; i++) {
                keep[m++] = i;
            }
        }

        // full_join(x = fix, by = "Key") then select(-Key): every variant
        // has both bulk columns here, so the row order is fix order
        int ncol = 16;
        String[] names = { "CHROM", "POS", "REF", "ALT", "AD_REF.LOW",
                "AD_ALT.LOW", "DP.LOW", "GQ.LOW", "AD_REF.HIGH", "AD_ALT.HIGH",
                "DP.HIGH", "GQ.HIGH", "SNPindex.HIGH", "SNPindex.LOW",
                "REF_FRQ", "deltaSNP" };
        DataFrame df = new DataFrame(m);
        for (int c = 0; c < ncol; c++) {
            df.put(names[c], new DataFrame.Column(DataFrame.Type.STRING, m));
        }

        DataFrame.Column cChrom = df.col("CHROM");
        DataFrame.Column cPos = df.col("POS");
        DataFrame.Column cRef = df.col("REF");
        DataFrame.Column cAlt = df.col("ALT");
        for (int r = 0; r < m; r++) {
            cChrom.strings[r] = chrom[keep[r]];
            cPos.strings[r] = pos[keep[r]];
            cRef.strings[r] = ref[keep[r]];
            cAlt.strings[r] = alt[keep[r]];
        }
        // Carry the same chromosome order as GATK/table through the internal TSV.
        // This changes neither row order nor the quoted VCF import CSV.
        df.put("CHROM", cChrom.withLevels(NaturalOrder.sorted(DataFrame.distinctInOrder(cChrom)).toArray(new String[0])));
        fillInt(df, "AD_REF.LOW", adRefLow, keep, m);
        fillInt(df, "AD_ALT.LOW", adAltLow, keep, m);
        fillInt(df, "DP.LOW", dpLowArr, keep, m);
        fillInt(df, "GQ.LOW", gqLowArr, keep, m);
        fillInt(df, "AD_REF.HIGH", adRefHigh, keep, m);
        fillInt(df, "AD_ALT.HIGH", adAltHigh, keep, m);
        fillInt(df, "DP.HIGH", dpHighArr, keep, m);
        fillInt(df, "GQ.HIGH", gqHighArr, keep, m);
        fillDouble(df, "SNPindex.HIGH", siHigh, siHighNa, keep, m);
        fillDouble(df, "SNPindex.LOW", siLow, siLowNa, keep, m);
        fillDouble(df, "REF_FRQ", refFrq, refFrqNa, keep, m);
        fillDouble(df, "deltaSNP", deltaSnp, deltaNa, keep, m);
        return df;
    }

    /** R integer arithmetic propagates missing values and overflow, rather
     * than wrapping through a Java int (INT_MIN itself is the NA sentinel). */
    private static Integer integerArithmetic(Integer a, Integer b, boolean subtract) {
        if (a == null || b == null) {
            return null;
        }
        long value = subtract ? (long) a - b : (long) a + b;
        return value <= Integer.MIN_VALUE || value > Integer.MAX_VALUE ? null : Integer.valueOf((int) value);
    }

    private static void fillInt(DataFrame df, String name, Integer[] src,
            int[] keep, int m) {
        DataFrame.Column col = new DataFrame.Column(DataFrame.Type.INT, m);
        for (int r = 0; r < m; r++) {
            Integer v = src[keep[r]];
            if (v == null) {
                col.na[r] = true;
            } else {
                col.ints[r] = v;
            }
        }
        df.put(name, col);
    }

    private static void fillDouble(DataFrame df, String name, double[] src,
            boolean[] na, int[] keep, int m) {
        DataFrame.Column col = new DataFrame.Column(DataFrame.Type.DOUBLE, m);
        for (int r = 0; r < m; r++) {
            if (na[keep[r]]) {
                col.na[r] = true;
            } else {
                col.doubles[r] = src[keep[r]];
            }
        }
        df.put(name, col);
    }

    private ImportVcf() {
    }
}
