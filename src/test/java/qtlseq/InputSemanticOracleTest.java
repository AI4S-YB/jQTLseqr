package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.ImportFilter;
import qtlseq.analysis.ImportVcf;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.io.TableReader;

/** IMP-CSV-001 / IMP-TYPE-001 / IMP-VCF-001, full independent R CSV oracles. */
class InputSemanticOracleTest {
    @TempDir Path tmp;

    @Test
    void unicodeGatkHeaderRecordsAndInternalChainMatchR() throws Exception {
        DataFrame imported = ImportFilter.importFromGatk(
                SemanticOracleSupport.extract(tmp, "unicode.table"), "高池", "低池", null);
        SemanticOracleSupport.csvEquals(imported, "unicode-gatk-r.csv", tmp);
        Path chain = tmp.resolve("unicode-chain.tsv");
        CsvWriter.writeInternalTsv(imported, chain);
        SemanticOracleSupport.csvEquals(CsvWriter.readInternalTsv(chain), "unicode-gatk-r.csv", tmp);
    }

    @Test
    void unicodeDelimitedTableAndQuotedMultilineRecordMatchR() throws Exception {
        DataFrame imported = ImportFilter.importFromTable(
                SemanticOracleSupport.extract(tmp, "unicode-table.csv"), "高池", "低池", null, ',');
        SemanticOracleSupport.csvEquals(imported, "unicode-table-r.csv", tmp);
        Path chain = tmp.resolve("table-chain.tsv");
        CsvWriter.writeInternalTsv(imported, chain);
        SemanticOracleSupport.csvEquals(CsvWriter.readInternalTsv(chain), "unicode-table-r.csv", tmp);
    }

    @Test
    void integerGuessIncludesTheReadrRangeNotJustItsTokenLanguage() throws IOException {
        Path input = SemanticOracleSupport.extract(tmp, "integer-range.csv");
        List<String> values = Files.readAllLines(input, StandardCharsets.UTF_8).subList(1, 7);
        List<String> expected = List.of(new String(SemanticOracleSupport.resource("integer-range-types.txt"),
                StandardCharsets.UTF_8).strip().split("\n"));
        assertEquals(values.size(), expected.size());
        for (int i = 0; i < values.size(); i++) {
            Path one = tmp.resolve("guess-" + i + ".csv");
            Files.writeString(one, "value\n" + values.get(i) + "\n", StandardCharsets.UTF_8);
            DataFrame df = TableReader.read(one, ',', Map.of(), 10000).df;
            DataFrame.Type type = "integer".equals(expected.get(i)) ? DataFrame.Type.INT : DataFrame.Type.DOUBLE;
            assertEquals(type, df.col("value").type, values.get(i));
            assertEquals(false, df.col("value").na[0], values.get(i));
        }
        DataFrame all = TableReader.read(input, ',', Map.of(), 10000).df;
        SemanticOracleSupport.csvEquals(all, "integer-range-r.csv", tmp);
    }

    @Test
    void outOfIntAlleleCountsRemainDoubleThroughImport() throws Exception {
        SemanticOracleSupport.csvEquals(ImportFilter.importFromTable(
                SemanticOracleSupport.extract(tmp, "wide-ad.csv"), "HIGH", "LOW", null, ','),
                "wide-ad-r.csv", tmp);
    }

    @Test
    void vcfDpGqNonfiniteAndIntegerRangeCoercionsMatchTheRepairedRHelper() throws Exception {
        SemanticOracleSupport.csvEquals(ImportVcf.importFromVcf(
                SemanticOracleSupport.extract(tmp, "vcf-range.vcf"), "高池", "低池", null),
                "vcf-range-r.csv", tmp);
    }

    @Test
    void plainUnicodeVcfDecodesAcrossReadBufferBoundaries() throws Exception {
        SemanticOracleSupport.csvEquals(ImportVcf.importFromVcf(
                SemanticOracleSupport.extract(tmp, "unicode.vcf"), "高池", "低池", null),
                "unicode-vcf-r.csv", tmp);
    }

    @Test
    void compressedUnicodeVcfUsesTheSameCharacterDecoding() throws Exception {
        SemanticOracleSupport.csvEquals(ImportVcf.importFromVcf(
                SemanticOracleSupport.extract(tmp, "unicode.vcf.gz"), "高池", "低池", null),
                "unicode-vcf-r.csv", tmp);
    }
}
