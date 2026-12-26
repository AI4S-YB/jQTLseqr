package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.ImportVcf;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

/**
 * Audit 6.1 VCF gaps against the WSL R 4.1.2 repaired baseline
 * (verify/r/driver_vcf.R semantics): (1) vcfR reads .vcf.gz transparently -
 * the port choked on the compressed bytes (MalformedInputException);
 * (2) highBulk == lowBulk selects the SAME sample column twice via two
 * independent filter(Indiv == ...) passes, so both bulk column sets carry
 * identical data and deltaSNP is all-zero - the port's exclusive
 * if(isLow)/else assignment never filled HIGH (all NA).
 */
class VcfGzipSameSampleTest {

    @TempDir
    Path tmp;

    private Path extract(String resource, String name) throws IOException {
        Path out;
        try (InputStream in = VcfGzipSameSampleTest.class
                .getResourceAsStream(resource)) {
            out = tmp.resolve(name);
            Files.write(out, in.readAllBytes());
        }
        return out;
    }

    private String csvOf(DataFrame df) throws IOException {
        Path out = tmp.resolve("out.csv");
        CsvWriter.writeCsv(df, out);
        return Files.readString(out).replace("\r\n", "\n");
    }

    private String expected(String resource) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
    }

    @Test
    void readsGzippedVcfLikeVcfR() throws IOException {
        Path gz = extract("/vcf-tiny.vcf.gz", "tiny.vcf.gz");
        DataFrame df = assertDoesNotThrow(
                () -> ImportVcf.importFromVcf(gz, "S1", "S2", null),
                "vcfR reads .vcf.gz transparently; the port must too");
        assertEquals(expected("/vcf-r-gz.csv"), csvOf(df));
    }

    @Test
    void sameBulkNameYieldsIdenticalColumnsAndZeroDelta() throws IOException {
        Path vcf = extract("/vcf-tiny.vcf", "tiny.vcf");
        // highBulk == lowBulk == S1: R's two filter(Indiv == ...) passes both
        // take the S1 column, so HIGH mirrors LOW and deltaSNP is 0
        DataFrame df = assertDoesNotThrow(
                () -> ImportVcf.importFromVcf(vcf, "S1", "S1", null));
        assertEquals(expected("/vcf-r-same.csv"), csvOf(df));
    }
}
