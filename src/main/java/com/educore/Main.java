package com.educore;

import com.educore.ui.EduCoreApplication;
import javax.swing.SwingUtilities;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(EduCoreApplication::open);
    }
}
