package com.educore.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class MutationSafetyTest {
    @Test
    void repeatedMutationSubmissionExecutesOnlyOnce() {
        MutationGate gate = new MutationGate();
        assertTrue(gate.tryBegin());
        assertFalse(gate.tryBegin());
        gate.end();
        assertTrue(gate.tryBegin());
    }

    @Test
    void mutationGateRecoversAfterFailure() {
        MutationGate gate = new MutationGate();
        assertTrue(gate.tryBegin());
        gate.end();
        assertFalse(gate.isInProgress());
        assertTrue(gate.tryBegin());
    }

    @Test
    void requestConstructionRunsOnEdt() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        SwingUtilities.invokeAndWait(() ->
            EdtRequestCapture.capture(() -> calls.incrementAndGet()));
        assertEquals(1, calls.get());
        assertThrows(IllegalStateException.class,
            () -> EdtRequestCapture.capture(() -> "background"));
    }

}
