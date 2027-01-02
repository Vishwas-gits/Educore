package com.educore.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.model.User;
import com.educore.model.UserRole;
import java.awt.CardLayout;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class WorkspaceControllerTest {
    @Test
    void firstLoginCreatesManagementTabAndLogoutRemovesIt() throws Exception {
        Fixture fixture = fixture(() -> new WorkspaceController.ManagementHandle(new JPanel(), () -> { }));
        fixture.runOnEdt(() -> {
            fixture.controller.onLoginSuccess(admin(), () -> { }, fixture.frame);
            assertEquals(2, fixture.workspace.getTabCount());
            assertEquals("Management", fixture.workspace.getTitleAt(1));
            fixture.controller.logout(fixture.frame);
            assertEquals(1, fixture.workspace.getTabCount());
            assertFalse(fixture.workspace.getTitleAt(0).equals("Management"));
        });
    }

    @Test
    void repeatedLoginLogoutDoesNotDuplicateTabs() throws Exception {
        Fixture fixture = fixture(() -> new WorkspaceController.ManagementHandle(new JPanel(), () -> { }));
        fixture.runOnEdt(() -> {
            for (int i = 0; i < 3; i++) {
                fixture.controller.onLoginSuccess(admin(), () -> { }, fixture.frame);
                assertEquals(2, fixture.workspace.getTabCount());
                fixture.controller.logout(fixture.frame);
                assertEquals(1, fixture.workspace.getTabCount());
            }
        });
    }

    @Test
    void failedLoginDoesNotExposeWorkspace() throws Exception {
        Fixture fixture = fixture(() -> new WorkspaceController.ManagementHandle(new JPanel(), () -> { }));
        fixture.runOnEdt(() -> {
            fixture.controller.beginLogin();
            fixture.controller.onLoginFailure("Invalid username or password.");
            assertTrue(fixture.login.isVisible());
            assertEquals(1, fixture.workspace.getTabCount());
            assertFalse(fixture.controller.isLoginInProgress());
        });
    }

    @Test
    void managementInitializationFailureClearsSession() throws Exception {
        AtomicInteger closes = new AtomicInteger();
        Fixture fixture = fixture(() -> {
            throw new IllegalStateException("initialization failed");
        }, closes);
        fixture.runOnEdt(() -> {
            fixture.controller.onLoginSuccess(admin(), () -> { }, fixture.frame);
            assertEquals(1, fixture.workspace.getTabCount());
            assertTrue(fixture.login.isVisible());
            assertEquals(1, closes.get());
        });
    }

    @Test
    void pendingResultsAreInvalidatedOnLogout() throws Exception {
        AtomicInteger invalidations = new AtomicInteger();
        Fixture fixture = fixture(() ->
            new WorkspaceController.ManagementHandle(new JPanel(), invalidations::incrementAndGet));
        fixture.runOnEdt(() -> {
            fixture.controller.onLoginSuccess(admin(), () -> { }, fixture.frame);
            fixture.controller.logout(fixture.frame);
            assertEquals(1, invalidations.get());
        });
    }

    @Test
    void adminAndNonAdminControlAvailabilityIsRoleBased() {
        assertTrue(UiPermissions.canManage(UserRole.ADMIN));
        assertFalse(UiPermissions.canManage(UserRole.STAFF));
    }

    private static Fixture fixture(WorkspaceController.ManagementPanelFactory factory) {
        return fixture(factory, new AtomicInteger());
    }

    private static Fixture fixture(WorkspaceController.ManagementPanelFactory factory, AtomicInteger closes) {
        CardLayout cards = new CardLayout();
        JPanel root = new JPanel(cards);
        JTabbedPane workspace = new JTabbedPane();
        EduCoreFrontend directory = new EduCoreFrontend();
        EduCoreLoginScreen login = new EduCoreLoginScreen();
        workspace.addTab("Student directory", directory);
        root.add(login, "login");
        root.add(workspace, "directory");
        cards.show(root, "login");
        WorkspaceController controller = new WorkspaceController(cards, root, workspace, login, directory,
            closes::incrementAndGet, factory);
        return new Fixture(cards, root, workspace, login, controller, new JFrame());
    }

    private static User admin() {
        return new User(1L, "admin", UserRole.ADMIN);
    }

    private record Fixture(CardLayout cards, JPanel root, JTabbedPane workspace, EduCoreLoginScreen login,
                           WorkspaceController controller, JFrame frame) {
        void runOnEdt(Runnable action) throws Exception {
            try {
                SwingUtilities.invokeAndWait(action);
            } catch (InvocationTargetException ex) {
                throw (Exception) ex.getCause();
            } finally {
                SwingUtilities.invokeLater(frame::dispose);
            }
        }
    }

}
