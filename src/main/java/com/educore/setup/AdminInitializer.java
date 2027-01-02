package com.educore.setup;

import com.educore.dao.UserDao;
import com.educore.exception.DataAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.User;
import com.educore.security.PasswordHasher;
import com.educore.service.AuthService;
import com.educore.service.UserSession;
import java.io.Console;
import java.io.PrintStream;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;

public final class AdminInitializer {

    private final UserDao userDao;
    private final PasswordHasher passwordHasher;
    private final AuthService authValidator;

    public AdminInitializer() {
        this(new UserDao(), new PasswordHasher());
    }

    public AdminInitializer(UserDao userDao, PasswordHasher passwordHasher) {
        this.userDao = Objects.requireNonNull(userDao, "UserDao is required.");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "PasswordHasher is required.");
        this.authValidator = new AuthService(userDao, passwordHasher, new UserSession());
    }

    public User createInitialAdmin(String username, char[] password, char[] confirmPassword) {
        String normalizedUsername = authValidator.normalizeUsername(username);
        authValidator.validateNewPassword(password);

        if (confirmPassword == null || !Arrays.equals(password, confirmPassword)) {
            throw new ValidationException("Password confirmation does not match.");
        }

        char[] passwordCopy = Arrays.copyOf(password, password.length);
        try {
            String passwordHash = passwordHasher.hash(passwordCopy);
            return userDao.createInitialAdmin(normalizedUsername, passwordHash);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        } finally {
            PasswordHasher.clear(passwordCopy);
        }
    }

    public static void main(String[] args) {
        Console console = System.console();
        if (console == null) {
            System.err.println(
                "Interactive console unavailable. Run AdminInitializer directly in PowerShell or "
                    + "Command Prompt (or via direct java -cp) so password input stays hidden."
            );
            System.exit(1);
            return;
        }

        AdminInitializer initializer = new AdminInitializer();
        int exitCode = runSetup(
            () -> console.readLine("Initial EduCore admin username: "),
            () -> console.readPassword("Initial EduCore admin password (min 8 chars): "),
            () -> console.readPassword("Confirm password: "),
            initializer,
            System.out,
            System.err
        );

        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    static int runSetup(
            Supplier<String> usernamePrompt,
            Supplier<char[]> passwordPrompt,
            Supplier<char[]> confirmPrompt,
            AdminInitializer initializer,
            PrintStream out,
            PrintStream err) {
        char[] password = null;
        char[] confirmPassword = null;
        int exitCode = 0;

        try {
            String username = usernamePrompt.get();
            password = passwordPrompt.get();
            confirmPassword = confirmPrompt.get();

            User created = initializer.createInitialAdmin(username, password, confirmPassword);
            out.println(
                "Created administrator account: username=" + created.username()
                    + ", role=" + created.role()
                    + ", userId=" + created.userId()
            );
        } catch (ValidationException | IllegalStateException | DataAccessException ex) {
            err.println("Admin setup failed: " + ex.getMessage());
            exitCode = 1;
        } finally {
            // Always clear password buffers before returning or terminating the JVM.
            PasswordHasher.clear(password);
            PasswordHasher.clear(confirmPassword);
        }

        return exitCode;
    }

    private static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1 -> "Username already exists in the USERS table.";
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Failed to create initial administrator account due to a database error.";
        };
        return new DataAccessException(message, errorCode, ex);
    }
}
