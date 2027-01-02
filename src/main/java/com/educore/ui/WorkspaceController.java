package com.educore.ui;

import com.educore.model.User;
import java.awt.CardLayout;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

final class WorkspaceController {
    private static final String LOGIN = "login";
    private static final String DIRECTORY = "directory";

    private final CardLayout cards;
    private final JPanel root;
    private final JTabbedPane workspace;
    private final EduCoreLoginScreen loginScreen;
    private final EduCoreFrontend directory;
    private final AuthCloser authCloser;
    private final ManagementPanelFactory managementFactory;
    private ManagementHandle management;
    private boolean loginInProgress;

    @FunctionalInterface
    interface ManagementPanelFactory {
        ManagementHandle create();
    }

    record ManagementHandle(JPanel component, Runnable invalidatePendingResults) {
    }

    @FunctionalInterface
    interface AuthCloser {
        void close();
    }

    WorkspaceController(CardLayout cards, JPanel root, JTabbedPane workspace,
                        EduCoreLoginScreen loginScreen, EduCoreFrontend directory,
                        AuthCloser authCloser, ManagementPanelFactory managementFactory) {
        this.cards = cards;
        this.root = root;
        this.workspace = workspace;
        this.loginScreen = loginScreen;
        this.directory = directory;
        this.authCloser = authCloser;
        this.managementFactory = managementFactory;
    }

    boolean isLoginInProgress() {
        return loginInProgress;
    }

    void beginLogin() {
        loginInProgress = true;
    }

    void onLoginSuccess(User user, Runnable exposeDirectory, JFrame frame) {
        ensureOnEdt();
        try {
            ManagementHandle created = managementFactory.create();
            removeManagementTab();
            management = created;
            workspace.addTab("Management", management.component());
            exposeDirectory.run();
            directory.setLogoutAction(() -> logout(frame));
            loginScreen.setLoading(false);
            loginScreen.clearPassword();
            loginScreen.showError(" ");
            cards.show(root, DIRECTORY);
            frame.setTitle("EduCore | " + user.username());
        } catch (RuntimeException ex) {
            revokeAuthentication();
            loginScreen.setLoading(false);
            loginScreen.clearPassword();
            loginScreen.showError("Unable to open the management workspace.");
            cards.show(root, LOGIN);
            frame.setTitle("EduCore");
        } finally {
            loginInProgress = false;
        }
    }

    void onLoginFailure(String message) {
        ensureOnEdt();
        loginInProgress = false;
        loginScreen.setLoading(false);
        loginScreen.clearPassword();
        loginScreen.showError(message);
        cards.show(root, LOGIN);
    }

    void logout(JFrame frame) {
        ensureOnEdt();
        if (management != null) {
            management.invalidatePendingResults().run();
        }
        removeManagementTab();
        management = null;
        directory.setStudentSource(null);
        directory.setLogoutAction(null);
        authCloser.close();
        loginScreen.clearPassword();
        loginScreen.setLoading(false);
        loginScreen.showError(" ");
        frame.setTitle("EduCore");
        cards.show(root, LOGIN);
    }

    private void revokeAuthentication() {
        removeManagementTab();
        management = null;
        directory.setStudentSource(null);
        directory.setLogoutAction(null);
        authCloser.close();
    }

    private void removeManagementTab() {
        for (int i = workspace.getTabCount() - 1; i >= 0; i--) {
            if (workspace.getTitleAt(i).equals("Management")) {
                workspace.removeTabAt(i);
            }
        }
        if (workspace.getTabCount() > 0) {
            workspace.setSelectedIndex(0);
        }
    }

    private static void ensureOnEdt() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Workspace UI updates must run on the Swing EDT.");
        }
    }
}
