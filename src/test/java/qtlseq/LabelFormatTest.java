package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import qtlseq.analysis.GgScales;
import qtlseq.rformat.RFormat;

/**
 * Axis labels and format_genomic against the reference (R 4.1.2,
 * scales / labeling 0.4.2, QTLseqr 0.7.5.2), the values the GgScalesHammer
 * gate compares. format(x, trim = TRUE) decides fixed against scientific
 * notation and the decimal count once for the whole vector; round(x, 1) is
 * fround.c's double-arithmetic rounding, not exact half-even.
 */
class LabelFormatTest {

    @Test
    void formatSwitchesTheWholeVectorToScientificWhenFixedNeedsMoreSpace() {
        // R: format(c(0, 2e5, 4e5, 6e5, 8e5), trim = TRUE)
        assertArrayEquals(new String[] {"0e+00", "2e+05", "4e+05", "6e+05", "8e+05"},
                RFormat.formatVector(new double[] {0, 2e5, 4e5, 6e5, 8e5}, 7));
        // R: format(c(0, 2.5e7, 5e7, 7.5e7, 1e8), trim = TRUE) - one decimal for all
        assertArrayEquals(new String[] {"0.0e+00", "2.5e+07", "5.0e+07", "7.5e+07", "1.0e+08"},
                RFormat.formatVector(new double[] {0, 2.5e7, 5e7, 7.5e7, 1e8}, 7));
        assertArrayEquals(new String[] {"0e+00", "2e+08", "4e+08", "6e+08"},
                RFormat.formatVector(new double[] {0, 2e8, 4e8, 6e8}, 7));
    }

    @Test
    void formatKeepsTrailingZerosToOneCommonDecimalCount() {
        assertArrayEquals(new String[] {"0.50", "0.25"}, RFormat.formatVector(new double[] {0.5, 0.25}, 7));
        assertArrayEquals(new String[] {"0.0", "750.0", "1500.5"},
                RFormat.formatVector(new double[] {0, 750, 1500.5}, 7));
        assertArrayEquals(new String[] {"-0.55", "0.00", "0.55"},
                RFormat.formatVector(new double[] {-0.55, 0, 0.55}, 7));
        assertArrayEquals(new String[] {"123456", "123457", "123458"},
                RFormat.formatVector(new double[] {123456, 123457, 123458}, 7));
    }

    @Test
    void formatHandlesNonFiniteValuesAndFifteenDigits() {
        assertArrayEquals(new String[] {"NA", "Inf", "-Inf", "1"},
                RFormat.formatVector(new double[] {Double.NaN, Double.POSITIVE_INFINITY,
                        Double.NEGATIVE_INFINITY, 1.0}, 7));
        assertArrayEquals(new String[] {"2e+08", "1e-01"}, RFormat.formatVector(new double[] {2e8, 0.1}, 15));
    }

    @Test
    void axisLabelsUseTheVectorFormatAndLeaveNaBreaksNull() {
        // the vector decides: 0 is drawn as "0e+00" next to a 2e+05 break
        assertArrayEquals(new String[] {"0e+00", "2e+05", null, "4e+05"},
                GgScales.rFormat(new double[] {0, 2e5, Double.NaN, 4e5}));
        assertArrayEquals(new String[] {"-0.55", "0.00", "0.55"},
                GgScales.rFormat(new double[] {-0.55, 0, 0.55}));
        String[] lab = GgScales.rFormat(new double[] {Double.NaN});
        assertNull(lab[0]);
    }

    @Test
    void formatGenomicRoundsLikeR412() {
        // QTLseqr:::format_genomic()(c(1.25, 1.75, 2.25, 2.75, -1.25, -1.75, -2.25, -2.75,
        //                               0.15, 0.25, 0.35, 0.45))
        assertArrayEquals(new String[] {"1.2", "1.8", "2.2", "2.8", "-1.2", "-1.8", "-2.2", "-2.8",
                "0.1", "0.2", "0.3", "0.4"},
                GgScales.formatGenomic(new double[] {1.25, 1.75, 2.25, 2.75, -1.25, -1.75, -2.25, -2.75,
                        0.15, 0.25, 0.35, 0.45}));
        assertArrayEquals(new String[] {"1.2", "1.2", "0.0", "0.1", "0.2", "0.3", "0.0", "-0.1"},
                GgScales.formatGenomic(new double[] {1234.5, 1235.5, 0.05, 0.15, 0.25, 0.35, -0.05, -0.15}));
        // the prefixes and the common decimal count over mixed magnitudes
        assertArrayEquals(new String[] {"500.0", "1.0", "1.5", "2.0"},
                GgScales.formatGenomic(new double[] {500, 1000, 1500, 2000}));
        assertArrayEquals(new String[] {"10", "25", "500", "1000"},
                GgScales.formatGenomic(new double[] {1e7, 2.5e7, 5e8, 1e9}));
        assertArrayEquals(new String[] {"0.0", "12.3", "1000.0", "1.0", "123.5"},
                GgScales.formatGenomic(new double[] {0, 12345, 999999, 1000000, 123456789}));
        // mixed magnitudes in one vector: scientific = FALSE, one decimal count
        assertArrayEquals(new String[] {"0.0", "0.1", "1.2", "1.2", "1.2", "1000.0"},
                GgScales.formatGenomic(new double[] {0, 0.1, 1.25, 1234.5, 1234567, 1e9}));
    }
}
