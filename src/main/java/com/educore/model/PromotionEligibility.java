package com.educore.model;

public enum PromotionEligibility {
    ELIGIBLE("ELIGIBLE", true),
    BLOCKED_PENDING_ARREARS("BLOCKED - PENDING ARREARS", false),
    BLOCKED_INACTIVE("BLOCKED - INACTIVE", false),
    BLOCKED_GRADUATED("GRADUATED", false),
    BLOCKED_NO_ACTIVE_ENROLLMENT("BLOCKED - NO ENROLLMENT", false),
    BLOCKED_FINAL_SEMESTER("FINAL SEMESTER (GRADUATE)", false),
    BLOCKED_MISSING_TARGET("BLOCKED - NO TARGET TERM", false);

    private final String label;
    private final boolean selectable;

    PromotionEligibility(String label, boolean selectable) {
        this.label = label;
        this.selectable = selectable;
    }

    public String label() {
        return label;
    }

    public boolean isSelectable() {
        return selectable;
    }
}
