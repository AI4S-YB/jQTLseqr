package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.io.DataFrame;
import qtlseq.io.TableReader;

/**
 * IMP-CSV-001 from the audit: quoted multiline fields are ONE record (R's
 * readr keeps a newline inside a quoted cell; the reader split physical
 * lines and manufactured an extra row), and duplicate header names get
 * readr/vroom's uniqueness repair - EVERY occurrence of a duplicated name
 * becomes {@code name...<column position>} (EXTRA,EXTRA ->
 * EXTRA...3,EXTRA...4, verified against the WSL R 4.1.2 baseline).
 */
class TableReaderRecordsTest {

    @TempDir
    Path tmp;

    private TableReader.Parsed read(String content, char delim) throws IOException {
        Path f = tmp.resolve("in");
        Files.write(f, content.getBytes(StandardCharsets.ISO_8859_1));
        return TableReader.read(f, delim, java.util.Map.of(), 10000);
    }

    @Test
    void quotedMultilineFieldIsOneRecord() throws IOException {
        TableReader.Parsed p = read(
                "CHROM,POS,REF,ALT,NOTE\n"
                        + "\"chr1\",100,\"A\",\"G\",\"alpha\nbeta\"\n",
                ',');
        DataFrame df = p.df;
        assertAll(
                () -> assertEquals(1, df.nrow(),
                        () -> "one record, not one per physical line"),
                () -> assertEquals(5, df.ncol()),
                () -> assertEquals("alpha\nbeta", df.col("NOTE").strings[0],
                        () -> "embedded newline stays inside the cell"),
                () -> assertEquals("chr1", df.col("CHROM").strings[0]));
    }

    @Test
    void quotedMultilineTsvIsOneRecord() throws IOException {
        TableReader.Parsed p = read(
                "CHROM\tPOS\tNOTE\nchr1\t100\t\"alpha\nbeta\"\n", '\t');
        DataFrame df = p.df;
        assertEquals(1, df.nrow());
        assertEquals("alpha\nbeta", df.col("NOTE").strings[0]);
    }

    @Test
    void duplicateHeaderNamesRepairedLikeReadr() throws IOException {
        TableReader.Parsed p = read("CHROM,POS,EXTRA,EXTRA\nchr1,100,a,b\n", ',');
        DataFrame df = p.df;
        assertAll(
                () -> assertEquals(List.of("CHROM", "POS", "EXTRA...3", "EXTRA...4"),
                        df.names(),
                        () -> "readr repairs EVERY occurrence with ...<position>"),
                () -> assertEquals("a", df.col("EXTRA...3").strings[0]),
                () -> assertEquals("b", df.col("EXTRA...4").strings[0]));
    }

    @Test
    void uniqueHeaderUnchangedAndBasicRowsUnaffected() throws IOException {
        // regression guard: the record scanner must not disturb the plain
        // unquoted fast path, trailing-newline handling, or blank-line skips
        TableReader.Parsed p = read("A,B\nx,1\n\ny,2\n", ',');
        DataFrame df = p.df;
        assertEquals(List.of("A", "B"), df.names());
        assertEquals(2, df.nrow());
        assertEquals("x", df.col("A").strings[0]);
        assertEquals("y", df.col("A").strings[1]);
    }

    @Test
    void quotedEscapedQuoteAndDelimitersStillParse() throws IOException {
        TableReader.Parsed p = read(
                "A,B\n\"he said \"\"hi\"\"\",\"x,y\"\n", ',');
        DataFrame df = p.df;
        assertEquals("he said \"hi\"", df.col("A").strings[0]);
        assertEquals("x,y", df.col("B").strings[0]);
    }
}
