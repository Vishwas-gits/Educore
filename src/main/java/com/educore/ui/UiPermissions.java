package com.educore.ui;

import com.educore.model.UserRole;
import com.educore.service.UserSession;

final class UiPermissions {
    private UiPermissions() {
    }

    static boolean canManage(UserSession session) {
        return session.getCurrentUser()
            .map(user -> canManage(user.role()))
            .orElse(false);
    }

    static boolean canManage(UserRole role) {
        return role == UserRole.ADMIN;
    }
}
