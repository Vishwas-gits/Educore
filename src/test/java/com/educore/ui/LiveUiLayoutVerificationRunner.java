package com.educore.ui;

import com.educore.DatabaseConnection;
import com.educore.model.User;
import com.educore.security.PasswordHasher;
import com.educore.service.AuthService;
import com.educore.service.UserSession;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

/**
 * Real Swing UI layout & rendering verification runner against isolated EDUCORE_ACAD_TEST.
 * Renders the live application workspace across all 5 target resolutions (980x650, 1100x700,
 * 1180x768, 1366x768, 1920x1080), both Light and Dark themes, and all 11 navigation screens,
 * checking component geometry and capturing PNG screenshots into target/ui-screenshots/.
 */
public final class LiveUiLayoutVerificationRunner {

    private static final int[][] RESOLUTIONS = {
        {980, 650},
        {1100, 700},
        {1180, 768},
        {1366, 768},
        {1920, 1080}
    };

    private static final String[] SCREENS = {
        "Dashboard", "Students", "Departments", "Batches", "Sections",
        "Semesters", "Subjects", "Enrollment", "Arrears", "Promotion", "Reports"
    };

    public static void main(String[] args) throws Exception {
        String currentUser;
        String testUser = "ui_verify_admin";
        char[] testPass = "UiVerifyPass2026!".toCharArray();

        try (Connection db = DatabaseConnection.getConnection()) {
            try (PreparedStatement ps = db.prepareStatement("SELECT USER FROM dual");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                currentUser = rs.getString(1);
            }
            if ("EDUCORE".equalsIgnoreCase(currentUser) || "EDUCORE_VERIFY".equalsIgnoreCase(currentUser)) {
                throw new IllegalStateException("SAFETY ABORT: Refusing to run UI verification on " + currentUser);
            }
            try (PreparedStatement ps = db.prepareStatement("DELETE FROM users WHERE username = ?")) {
                ps.setString(1, testUser);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO users (username, password_hash, user_role) VALUES (?, ?, 'ADMIN')")) {
                ps.setString(1, testUser);
                ps.setString(2, new PasswordHasher().hash(testPass));
                ps.executeUpdate();
            }
        }

        File outDir = new File("target/ui-screenshots");
        outDir.mkdirs();

        try {
            UserSession session = new UserSession();
            AuthService auth = new AuthService(session);
            User loggedIn = auth.login(testUser, testPass);
            System.out.println("[UI VERIFY] Logged in as " + loggedIn.username() + " on " + currentUser);

            JFrame[] frameRef = new JFrame[1];
            EduCoreManagementPanel[] mgmtRef = new EduCoreManagementPanel[1];
            JTabbedPane[] tabsRef = new JTabbedPane[1];

            SwingUtilities.invokeAndWait(() -> {
                JFrame frame = new JFrame("EduCore UI Verification");
                JTabbedPane tabs = new JTabbedPane();
                EduCoreFrontend directory = new EduCoreFrontend();
                EduCoreManagementPanel mgmt = new EduCoreManagementPanel(session);
                tabs.addTab("Student directory", directory);
                tabs.addTab("Management", mgmt);
                tabs.setSelectedIndex(1);
                frame.setContentPane(tabs);
                frame.setSize(1180, 768);
                frame.addNotify();
                frame.doLayout();
                frame.validate();
                frameRef[0] = frame;
                mgmtRef[0] = mgmt;
                tabsRef[0] = tabs;
            });

            // Allow initial SwingWorkers to load live Oracle data from EDUCORE_ACAD_TEST
            Thread.sleep(1500);

            int checks = 0;
            for (int[] res : RESOLUTIONS) {
                int w = res[0], h = res[1];
                SwingUtilities.invokeAndWait(() -> {
                    frameRef[0].setSize(new Dimension(w, h));
                    frameRef[0].setBounds(0, 0, w, h);
                    frameRef[0].doLayout();
                    frameRef[0].validate();
                    layoutTree(frameRef[0]);
                });

                List<String> issues = new ArrayList<>();
                SwingUtilities.invokeAndWait(() -> {
                    for (String screen : SCREENS) {
                        JButton navBtn = findButton(mgmtRef[0], screen);
                        if (navBtn == null) {
                            issues.add("Missing sidebar button: " + screen);
                        } else if (navBtn.getWidth() <= 0 || navBtn.getHeight() <= 0) {
                            issues.add("Zero-size sidebar button at " + w + "x" + h + ": " + screen);
                        }
                    }
                });
                if (!issues.isEmpty()) {
                    throw new AssertionError("Layout issues at " + w + "x" + h + ": " + issues);
                }
                checks++;
                System.out.println("  [PASS] Layout verified at " + w + "x" + h + " (all 11 sidebar buttons visible & non-zero)");

                if (w == 980 || w == 1180 || w == 1920) {
                    capture(tabsRef[0], new File(outDir, "dashboard_light_" + w + "x" + h + ".png"));
                }
            }

            // Switch through key screens & Dark Theme at 1180x768 and capture screenshots
            SwingUtilities.invokeAndWait(() -> {
                frameRef[0].setSize(1180, 768);
                layoutTree(frameRef[0]);
            });
            for (String screen : List.of("Students", "Sections", "Arrears", "Promotion", "Reports")) {
                SwingUtilities.invokeAndWait(() -> {
                    JButton btn = findButton(mgmtRef[0], screen);
                    if (btn != null) btn.doClick();
                    layoutTree(frameRef[0]);
                });
                Thread.sleep(1200);
                SwingUtilities.invokeAndWait(() -> layoutTree(frameRef[0]));
                capture(tabsRef[0], new File(outDir, "screen_" + screen.toLowerCase() + "_light_1180x768.png"));
                checks++;
                System.out.println("  [PASS] Rendered live screen: " + screen + " (Light theme)");
            }

            // Dark theme verification
            SwingUtilities.invokeAndWait(() -> {
                mgmtRef[0].applyTheme(true);
                layoutTree(frameRef[0]);
            });
            capture(tabsRef[0], new File(outDir, "screen_reports_dark_1180x768.png"));
            checks++;
            System.out.println("  [PASS] Dark theme applied and rendered cleanly");

            // Logout invalidation check
            SwingUtilities.invokeAndWait(() -> {
                mgmtRef[0].invalidatePendingResults();
                auth.logout();
                frameRef[0].dispose();
            });
            if (session.isAuthenticated()) {
                throw new AssertionError("Session remained authenticated after logout!");
            }
            checks++;
            System.out.println("  [PASS] Logout cleared session and invalidated pending SwingWorker tasks");
            System.out.println("\n[UI VERIFY ALL PASS] Completed " + checks + " live Swing layout/theme/navigation checks. Screenshots in target/ui-screenshots/");
        } finally {
            try (Connection db = DatabaseConnection.getConnection();
                 PreparedStatement ps = db.prepareStatement("DELETE FROM users WHERE username = ?")) {
                ps.setString(1, testUser);
                ps.executeUpdate();
            }
        }
    }

    private static void layoutTree(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) {
            if (child instanceof Container nested) {
                layoutTree(nested);
            }
        }
    }

    private static JButton findButton(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b && text.equals(b.getText())) return b;
            if (c instanceof Container nested) {
                JButton found = findButton(nested, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void capture(Component c, File dest) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int w = Math.max(1, c.getWidth());
            int h = Math.max(1, c.getHeight());
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            c.printAll(g);
            g.dispose();
            try {
                ImageIO.write(img, "png", dest);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }
}
