package com.educore.ui;

import java.util.concurrent.atomic.AtomicBoolean;

final class MutationGate {
    private final AtomicBoolean inProgress = new AtomicBoolean();

    boolean tryBegin() {
        return inProgress.compareAndSet(false, true);
    }

    void end() {
        inProgress.set(false);
    }

    boolean isInProgress() {
        return inProgress.get();
    }
}
