package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.io.CsvWriter;
import qtlseq.io.DataFrame;
import qtlseq.io.OutputTransaction;

/** Versioned transport must preserve actual factor/header metadata, not a test-only sidecar. */
class InternalTsvMetadataTest {
    @TempDir
    Path tmp;

    @Test
    void factorOrderUnusedAndControlCharacterLevelsSurviveProductionExchange() throws Exception {
        DataFrame df = new DataFrame(4);
        DataFrame.Column chrom = new DataFrame.Column(DataFrame.Type.STRING, 4);
        chrom.strings = new String[] {"chr2", "chr10", "", null};
        chrom.na[3] = true;
        chrom.levels = new String[] {"chr10", "chr2", "未使用\tlevel\n", "", "NA", "~", "a,b:c"};
        String name = "染色体\tname\n\r\\";
        df.put(name, chrom);
        Path file = tmp.resolve("metadata.tsv");
        try (OutputTransaction tx = OutputTransaction.open()) {
            tx.tsv(df, file);
            tx.commit();
        }
        DataFrame back = CsvWriter.readInternalTsv(file);
        assertEquals(df.names(), back.names());
        assertArrayEquals(chrom.levels, back.col(name).levels);
        assertArrayEquals(chrom.strings, back.col(name).strings);
        assertArrayEquals(chrom.na, back.col(name).na);
        assertTrue(Files.readString(file).startsWith("#qtlseq-internal\t2\t4\t1\n"));
    }

    @Test
    void nullAndEmptyLevelArraysRemainDistinctWithZeroRows() throws Exception {
        for (String[] levels : new String[][] {null, new String[0], new String[] {""}}) {
            DataFrame df = new DataFrame(0);
            DataFrame.Column c = new DataFrame.Column(DataFrame.Type.STRING, 0);
            c.levels = levels;
            df.put("", c);
            Path file = tmp.resolve("empty.tsv");
            CsvWriter.writeInternalTsv(df, file);
            assertArrayEquals(levels, CsvWriter.readInternalTsv(file).col("").levels);
        }
    }

    @Test
    void namesLiteralNaMaskAndSignedZeroRemainDistinct() throws Exception {
        DataFrame df = new DataFrame(4);
        DataFrame.Column s = new DataFrame.Column(DataFrame.Type.STRING, 4);
        s.strings = new String[] {"NA", "", "\\E", null};
        s.na[3] = true;
        df.put("NA", s);
        DataFrame.Column d = new DataFrame.Column(DataFrame.Type.DOUBLE, 4);
        d.doubles = new double[] {-0.0, Double.NaN, Double.POSITIVE_INFINITY, 0};
        d.na[3] = true;
        df.put("~", d);
        Path file = tmp.resolve("values.tsv");
        CsvWriter.writeInternalTsv(df, file);
        DataFrame back = CsvWriter.readInternalTsv(file);
        assertArrayEquals(s.strings, back.col("NA").strings);
        assertArrayEquals(s.na, back.col("NA").na);
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(back.col("~").doubles[0]));
        assertTrue(Double.isNaN(back.col("~").doubles[1]));
        assertTrue(back.col("~").na[3]);
    }

    @Test
    void oldTwoHeaderFilesRemainReadable() throws Exception {
        Path file = tmp.resolve("legacy.tsv");
        Files.writeString(file, "CHROM\tPOS\nc\ti\nchr2\t10\n");
        DataFrame read = CsvWriter.readInternalTsv(file);
        assertEquals("chr2", read.col("CHROM").strings[0]);
        assertNull(read.col("CHROM").levels);
        assertEquals(10, read.col("POS").ints[0]);
    }

    @Test
    void badVersionsDimensionsTypesLevelsEscapesAndRecordsAreRejected() throws Exception {
        String good = "#qtlseq-internal\t2\t1\t1\nCHROM\nc\n1:YQ==\na\n";
        for (String bad : new String[] {
            good.replace("internal\t2", "internal\t3"),
            good.replace("\t1\t1\n", "\t2\t1\n"),
            good.replace("\nc\n", "\nunknown\n"),
            good.replace("1:YQ==", "2:YQ=="),
            good.replace("1:YQ==", "2:YQ==,YQ=="),
            good.replace("1:YQ==", "1:!not-base64!"),
            good.replace("1:YQ==", "~").replace("\na\n", "\n\\q\n"),
            good.replace("\na\n", "\na\textra\n"),
            good.replace("\na\n", "\nb\n"),
            good.substring(0, good.length() - 1)
        }) {
            Path file = tmp.resolve("bad.tsv");
            Files.writeString(file, bad);
            assertThrows(IOException.class, () -> CsvWriter.readInternalTsv(file), bad);
        }
    }
}
