package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import qtlseq.analysis.QtlTable;
import qtlseq.io.DataFrame;

/** TAB-GROUP-001, C04, NUM-MEAN-001: independent complete-table oracles. */
class SummarySemanticOracleTest {
    @TempDir Path tmp;

    @Test
    void explicitFactorOrderAndUnusedLevelsSurviveInterleavedSummary() throws Exception {
        DataFrame input = SemanticOracleSupport.typed("summary-factor.tsv");
        DataFrame actual = QtlTable.qtlTable(input, "QTLseq", .05, 99);
        assertArrayEquals(input.col("CHROM").levels, actual.col("CHROM").levels);
        SemanticOracleSupport.csvEquals(actual, "summary-factor-r.csv", tmp);
    }

    @Test
    void characterGroupsAreNotChangedIntoNaturalOrderFactors() throws Exception {
        DataFrame actual = QtlTable.qtlTable(SemanticOracleSupport.typed("summary-character.tsv"), "QTLseq", .05, 99);
        assertEquals(null, actual.col("CHROM").levels, "a character grouping column remains character");
        SemanticOracleSupport.csvEquals(actual, "summary-character-r.csv", tmp);
    }

    @Test
    void qtlseqSummaryPropagatesMissingPosIntoBoundsLengthAndPeakPosition() throws Exception {
        SemanticOracleSupport.csvEquals(QtlTable.qtlTable(SemanticOracleSupport.typed("summary-na.tsv"),
                "QTLseq", .05, 99), "summary-na-qtlseq-r.csv", tmp);
    }

    @Test
    void gprimeSummaryPropagatesNumericMasksIntoPeaksMeansAndAuc() throws Exception {
        SemanticOracleSupport.csvEquals(QtlTable.qtlTable(SemanticOracleSupport.typed("summary-na.tsv"),
                "Gprime", .05, 99), "summary-na-gprime-r.csv", tmp);
    }

    @Test
    void completeOriginalCase600025QtlCsvMatchesTheNewIndependentRRun() throws Exception {
        DataFrame input = SemanticOracleSupport.typed("case600025-gprime.tsv.gz");
        assertEquals(2478, input.nrow(), "complete original saved input, not a fabricated 64-row surrogate");
        String provenance = new String(SemanticOracleSupport.resource("provenance.tsv"), StandardCharsets.UTF_8);
        java.util.regex.Matcher recorded = java.util.regex.Pattern.compile(
                "\"historical_input_sha256\"\\t\"([0-9a-f]{64})\"").matcher(provenance);
        org.junit.jupiter.api.Assertions.assertTrue(recorded.find(), "original input hash must be retained");
        byte[] original;
        try (java.io.InputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(
                SemanticOracleSupport.resource("case600025-gprime.tsv.gz")))) {
            original = in.readAllBytes();
        }
        StringBuilder hash = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(original)) {
            hash.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        }
        assertEquals(recorded.group(1), hash.toString(), "the complete saved input must retain its original bytes");
        SemanticOracleSupport.csvEquals(QtlTable.qtlTable(input, "Gprime", .05, 99),
                "case600025-qtltable-r.csv", tmp);
    }
}
