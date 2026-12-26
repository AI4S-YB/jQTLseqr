package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.ImportFilter;
import qtlseq.analysis.ImportVcf;
import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;

class BulkSelectionTest {
    @TempDir Path tmp;

    private Path input(String text) throws IOException {
        return Files.writeString(tmp.resolve("input"), text);
    }

    private static void assertDirection(DataFrame df) {
        assertEquals(1, df.nrow());
        assertFalse(df.col("deltaSNP").na[0]);
        assertEquals(0.8, df.col("SNPindex.HIGH").doubles[0]);
        assertEquals(0.2, df.col("SNPindex.LOW").doubles[0]);
        assertEquals(0.6, df.col("deltaSNP").doubles[0], 1e-15);
    }

    @Test
    void dottedNameDoesNotMatchAnotherGatkSampleInEitherColumnOrder() throws Exception {
        for (boolean reverse : List.of(false, true)) {
            Path file = input("CHROM\tPOS\t" + (reverse ? "S-1.AD\tS-1.DP\tS.1.AD\tS.1.DP" : "S.1.AD\tS.1.DP\tS-1.AD\tS-1.DP")
                    + "\tB.AD\tB.DP\n1\t42\t" + (reverse ? "10,0\t10\t2,8\t10" : "2,8\t10\t10,0\t10") + "\t8,2\t10\n");
            DataFrame df = ImportFilter.importFromGatk(file, "S.1", "B", null);
            assertDirection(df);
            assertEquals("10,0", df.col("AD.S-1").strings[0]);
        }
    }

    @Test
    void dottedNameDoesNotMatchAnotherTableSampleInEitherColumnOrder() throws Exception {
        for (boolean reverse : List.of(false, true)) {
            Path file = input("CHROM,POS," + (reverse ? "AD_REF.S-1,AD_ALT.S-1,AD_REF.S.1,AD_ALT.S.1" : "AD_REF.S.1,AD_ALT.S.1,AD_REF.S-1,AD_ALT.S-1")
                    + ",AD_REF.B,AD_ALT.B\n1,42," + (reverse ? "10,0,2,8" : "2,8,10,0") + ",8,2\n");
            DataFrame df = ImportFilter.importFromTable(file, "S.1", "B", null, ',');
            assertDirection(df);
            assertEquals(10, df.col("AD_REF.S-1").ints[0]);
        }
    }

    @Test
    void singleLetterNamesDoNotRewriteFieldNamesOrExtras() throws Exception {
        Path file = input("CHROM,POS,AD_REF.H,AD_ALT.H,AD_REF.L,AD_ALT.L,GQ.H,GQ.L,LABEL,AD_REF.H2,AD_ALT.XL\n"
                + "1,42,2,8,8,2,44,55,abc,9,6\n");
        DataFrame df = ImportFilter.importFromTable(file, "H", "L", null, ',');
        assertDirection(df);
        assertEquals(List.of("CHROM", "POS", "LABEL", "AD_REF.H2", "AD_ALT.XL", "AD_REF.LOW", "AD_ALT.LOW",
                "GQ.LOW", "DP.LOW", "SNPindex.LOW", "AD_REF.HIGH", "AD_ALT.HIGH", "GQ.HIGH", "DP.HIGH",
                "SNPindex.HIGH", "REF_FRQ", "deltaSNP"), df.names());
    }

    @Test
    void originalNamesAreMatchedOnceEvenWhenAliasesAreSwapped() throws Exception {
        Path file = input("CHROM\tPOS\tLOW.AD\tLOW.DP\tHIGH.AD\tHIGH.DP\tLOW.GQ\tHIGH.GQ\n"
                + "1\t42\t2,8\t10\t8,2\t10\t44\t55\n");
        DataFrame df = ImportFilter.importFromGatk(file, "LOW", "HIGH", null);
        assertDirection(df);
        assertEquals(44, df.col("GQ.HIGH").ints[0]);
        assertEquals(55, df.col("GQ.LOW").ints[0]);
    }

    @Test
    void dottedPrefixesSuffixesAndRegexCharactersAreLiteral() throws Exception {
        Path gatk = input("CHROM\tPOS\tS.AD[1].AD\tS.AD[1].DP\tS.AD\tS.DP\tS.AD[1].extra.AD\tDPLABEL\n"
                + "1\t42\t2,8\t10\t8,2\t10\t6,4\ttext\n");
        DataFrame df = ImportFilter.importFromGatk(gatk, "S.AD[1]", "S", null);
        assertDirection(df);
        assertEquals("6,4", df.col("AD.S.AD[1].extra").strings[0]);
        assertEquals("text", df.col("DPLABEL").strings[0]);
        Path table = input("CHROM,POS,AD_REF.X.S,AD_ALT.X.S,AD_REF.S,AD_ALT.S,AD_REF.Y.X.S\n1,42,2,8,8,2,9\n");
        df = ImportFilter.importFromTable(table, "X.S", "S", null, ',');
        assertDirection(df);
        assertEquals(9, df.col("AD_REF.Y.X.S").ints[0]);
    }

    @Test
    void sameNameCannotBorrowAnUnselectedLowAliasInGatkOrTable() throws Exception {
        Path table = input("CHROM,POS,AD_REF.A1,AD_ALT.A1,AD_REF.LOW,AD_ALT.LOW\n1,42,2,8,8,2\n");
        assertThrows(ImportFilter.QtlseqCli.class, () -> ImportFilter.importFromTable(table, "A1", "A1", null, ','));
        Path gatk = input("CHROM\tPOS\tA1.AD\tA1.DP\tLOW.AD\tLOW.DP\n1\t42\t2,8\t10\t8,2\t10\n");
        assertThrows(ImportFilter.QtlseqCli.class, () -> ImportFilter.importFromGatk(gatk, "A1", "A1", null));
    }

    @Test
    void allTAlleleColumnsRemainLiteralStrings() throws Exception {
        DataFrame table = ImportFilter.importFromTable(input("CHROM,POS,REF,ALT,AD_REF.A1,AD_ALT.A1,AD_REF.B1,AD_ALT.B1\n"
                + "1,42,T,C,2,8,8,2\n"), "A1", "B1", null, ',');
        DataFrame gatk = ImportFilter.importFromGatk(input("CHROM\tPOS\tREF\tALT\tA1.AD\tA1.DP\tB1.AD\tB1.DP\n"
                + "1\t42\tC\tT\t2,8\t10\t8,2\t10\n"), "A1", "B1", null);
        assertEquals(DataFrame.Type.STRING, table.col("REF").type);
        assertEquals("T", table.col("REF").strings[0]);
        assertEquals(DataFrame.Type.STRING, gatk.col("ALT").type);
        assertEquals("T", gatk.col("ALT").strings[0]);
    }

    @Test
    void conflictingUnselectedColumnsCannotOverwriteChosenSamples() throws Exception {
        Path table = input("CHROM,POS,AD_REF.A1,AD_ALT.A1,AD_REF.B1,AD_ALT.B1,AD_REF.HIGH\n1,42,2,8,8,2,99\n");
        assertThrows(ImportFilter.QtlseqCli.class, () -> ImportFilter.importFromTable(table, "A1", "B1", null, ','));
        Path gatk = input("CHROM\tPOS\tA1.AD\tA1.DP\tB1.AD\tB1.DP\tLOW.DP\n1\t42\t2,8\t10\t8,2\t10\t99\n");
        assertThrows(ImportFilter.QtlseqCli.class, () -> ImportFilter.importFromGatk(gatk, "A1", "B1", null));
    }

    @Test
    void integerDepthOverflowPropagatesToRatios() throws Exception {
        Path file = input("CHROM,POS,AD_REF.A1,AD_ALT.A1,AD_REF.B1,AD_ALT.B1\n1,42,2147483647,1,8,2\n");
        DataFrame df = ImportFilter.importFromTable(file, "A1", "B1", null, ',');
        for (String name : List.of("DP.HIGH", "SNPindex.HIGH", "REF_FRQ", "deltaSNP")) {
            assertTrue(df.col(name).na[0], name);
        }
    }

    private static final String VCF_HEADER = "#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\tFORMAT\t";

    @Test
    void missingAndDuplicateVcfSamplesFailEvenWithNoPassingRows() throws Exception {
        for (String names : List.of("S-1\tB", "S.1\tB\tS.1")) {
            Path file = input(VCF_HEADER + names + "\n");
            RuntimeException ex = assertThrows(RuntimeException.class, () -> ImportVcf.importFromVcf(file, "S.1", "B", null));
            assertTrue(ex.getMessage().contains("S.1"), ex.getMessage());
        }
    }

    @Test
    void sameVcfSampleFillsBothRolesAndRetainsCharacterPosition() throws Exception {
        Path file = input(VCF_HEADER + "S.1\n1\t0042\t.\tT\tC\t.\tPASS\t.\tAD:DP:GQ\t2,8:10:55\n");
        DataFrame df = ImportVcf.importFromVcf(file, "S.1", "S.1", null);
        assertFalse(df.col("deltaSNP").na[0]);
        assertEquals(0.0, df.col("deltaSNP").doubles[0]);
        assertEquals(DataFrame.Type.STRING, df.col("POS").type);
        Path csv = tmp.resolve("out.csv");
        CsvWriter.writeCsv(df, csv);
        assertTrue(Files.readString(csv).contains("\"0042\""));
    }
}
