package com.educore.ui;

import java.util.function.Supplier;
import javax.swing.SwingUtilities;

final class EdtRequestCapture {
    private EdtRequestCapture() {
    }

    static <T> T capture(Supplier<T> supplier) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Request objects must be constructed on the Swing EDT.");
        }
        return supplier.get();
    }
}
