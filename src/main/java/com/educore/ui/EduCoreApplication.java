package com.educore.ui;

import com.educore.exception.AuthenticationException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.User;
import com.educore.service.AuthService;
import com.educore.service.StudentService;
import com.educore.service.UserSession;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

public final class EduCoreApplication {
    private static final String LOGIN = "login";
    private static final String DIRECTORY = "directory";

    private EduCoreApplication() {
    }

    public static void open() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(EduCoreApplication::open);
            return;
        }

        UserSession session = new UserSession();
        AuthService authService = new AuthService(session);
        StudentService studentService = new StudentService(session);

        CardLayout cards = new CardLayout();
        JPanel root = new JPanel(cards);
        EduCoreLoginScreen loginScreen = new EduCoreLoginScreen();
        EduCoreFrontend directory = new EduCoreFrontend();
        JTabbedPane workspace = new JTabbedPane();
        workspace.addTab("Student directory", directory);
        new ManagementStyle(false).styleTabs(workspace);
        directory.addPropertyChangeListener("darkTheme", event -> {
            boolean dark = directory.isDarkTheme();
            new ManagementStyle(dark).styleTabs(workspace);
            for (int i = 0; i < workspace.getTabCount(); i++) {
                if (workspace.getComponentAt(i) instanceof EduCoreManagementPanel panel) panel.applyTheme(dark);
            }
        });
        WorkspaceController controller = new WorkspaceController(
            cards, root, workspace, loginScreen, directory, authService::logout,
            () -> {
                EduCoreManagementPanel panel = new EduCoreManagementPanel(session);
                if (directory.isDarkTheme()) panel.applyTheme(true);
                return new WorkspaceController.ManagementHandle(panel, panel::invalidatePendingResults);
            });

        JFrame frame = new JFrame("EduCore");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setMinimumSize(new Dimension(980, 650));
        frame.setContentPane(root);
        root.add(loginScreen, LOGIN);
        root.add(workspace, DIRECTORY);

        loginScreen.setLoginAction(() -> {
            if (controller.isLoginInProgress()) {
                return;
            }
            if (loginScreen.username().isBlank()) {
                loginScreen.showValidation("Username is required.");
                return;
            }
            String username = loginScreen.username().strip();
            char[] password = loginScreen.password();
            if (password.length == 0) {
                loginScreen.showValidation("Password is required.");
                return;
            }
            controller.beginLogin();
            loginScreen.setLoading(true);
            new SwingWorker<User, Void>() {
                @Override protected User doInBackground() {
                    return authService.login(username, password);
                }

                @Override protected void done() {
                    try {
                        User user = get();
                        controller.onLoginSuccess(user, () ->
                            directory.setStudentSource(keyword -> mapStudents(studentService.search(keyword))),
                            frame);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        controller.onLoginFailure("Unable to sign in. Please try again.");
                    } catch (ExecutionException ex) {
                        controller.onLoginFailure(authMessage(ex.getCause()));
                    } finally {
                        Arrays.fill(password, '\0');
                        loginScreen.clearPassword();
                    }
                }
            }.execute();
        });

        frame.pack();
        Rectangle area = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setSize(Math.min(area.width, 1180), Math.min(area.height, 768));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        cards.show(root, LOGIN);
    }

    private static List<EduCoreFrontend.Student> mapStudents(List<Student> students) {
        return students.stream()
            .map(student -> new EduCoreFrontend.Student(
                student.registerNumber(),
                student.studentName(),
                student.departmentCode(),
                student.currentSemesterLabel(),
                null,
                null,
                student.status(),
                student.sectionLabel(),
                student.batchLabel(),
                student.yearOfStudyLabel(),
                student.currentAcademicYear(),
                student.currentTerm(),
                Integer.toString(student.pendingArrearCount()),
                student.promotionEligibilityLabel()))
            .toList();
    }

    private static String authMessage(Throwable cause) {
        if (cause instanceof AuthenticationException
                || cause instanceof ValidationException) {
            return "Invalid username or password.";
        }
        return "Unable to sign in. Please try again.";
    }
}
