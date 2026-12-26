package qtlseq;
// SPDX-License-Identifier: GPL-3.0-only

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import qtlseq.analysis.TakagiSim;

/** Java-defined resource limits must reject before large allocations/RNG work. */
class TakagiResourceGuardsTest {
    @Test
    void replicationPoolMultiplicationCannotWrapAnInt() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TakagiSim(7).simulateConfInt("F2", new int[] {1}, new int[] {10, 11},
                        214748365, null, new double[] {.05, .025}));
        assertTrue(e.getMessage().contains("replications"), e.getMessage());
    }

    @Test
    void positiveButHugePoolsFailBudgetWithoutAllocating() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {1}, 2, 100000000, 2));
        assertTrue(e.getMessage().contains("allocation budget"), e.getMessage());
    }

    @Test
    void excessiveBulkReplicationWorkIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {1000000}, 2, 20, 2));
        assertTrue(e.getMessage().contains("work budget"), e.getMessage());
    }

    @Test
    void automaticAndCliDepthRangesHaveACheckedLength() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.checkedDepthCount(0, Integer.MAX_VALUE));
        assertTrue(e.getMessage().contains("depth range"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TakagiSim.checkedDepthCount(Double.NaN, 10));
        assertThrows(IllegalArgumentException.class, () -> TakagiSim.checkedDepthCount(20, 10));
    }

    @Test
    void confidenceMatrixSizeAndAccountingOverflowAreRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {1}, 100000, 1, Integer.MAX_VALUE));
        assertTrue(e.getMessage().contains("array length"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {Integer.MAX_VALUE}, 2, Integer.MAX_VALUE, 2));
    }

    @Test
    void invalidShapesAndParametersHaveMeaningfulErrorsBeforeSimulation() {
        assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[0], 2, 20, 2));
        assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {3}, 0, 20, 2));
        assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {-1}, 2, 20, 2));
        assertThrows(IllegalArgumentException.class,
                () -> TakagiSim.validateSimulationResources(new int[] {3}, 2, 0, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new TakagiSim(7).simulateConfInt("F2", new int[] {3}, new int[] {10, 11},
                        20, null, new double[] {Double.NaN}));
    }
}
