package com.educore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatabaseConnectionTest {

    @Test
    void loadConfigTrimsUrlAndUserButPreservesPasswordWhitespace() {
        Map<String, String> env = new HashMap<>();
        env.put("EDU_URL", "  jdbc:oracle:thin:@//localhost:1521/FREEPDB1  ");
        env.put("EDU_USER", "  EDUCORE  ");
        env.put("EDU_PASSWORD", "  secret with spaces  ");

        DatabaseConnection.ConnectionConfig config = DatabaseConnection.loadConfig(env::get);

        assertEquals("jdbc:oracle:thin:@//localhost:1521/FREEPDB1", config.url());
        assertEquals("EDUCORE", config.properties().getProperty("user"));
        assertEquals("  secret with spaces  ", config.properties().getProperty("password"));
        assertEquals(
            DatabaseConnection.CONNECT_TIMEOUT_MS,
            config.properties().getProperty(DatabaseConnection.ORACLE_CONNECT_TIMEOUT_PROP)
        );
        assertEquals(
            DatabaseConnection.READ_TIMEOUT_MS,
            config.properties().getProperty(DatabaseConnection.ORACLE_READ_TIMEOUT_PROP)
        );
        assertFalse(config.toString().contains("secret with spaces"));
    }

    @Test
    void loadConfigThrowsWhenUrlMissingOrBlank() {
        Map<String, String> env = Map.of(
            "EDU_USER", "EDUCORE",
            "EDU_PASSWORD", "placeholder"
        );

        IllegalStateException missing = assertThrows(
            IllegalStateException.class,
            () -> DatabaseConnection.loadConfig(env::get)
        );
        assertEquals("Missing EDU_URL", missing.getMessage());

        Map<String, String> blankUrlEnv = Map.of(
            "EDU_URL", "   ",
            "EDU_USER", "EDUCORE",
            "EDU_PASSWORD", "placeholder"
        );
        IllegalStateException blank = assertThrows(
            IllegalStateException.class,
            () -> DatabaseConnection.loadConfig(blankUrlEnv::get)
        );
        assertEquals("Missing EDU_URL", blank.getMessage());
    }

    @Test
    void loadConfigThrowsWhenUserMissing() {
        Map<String, String> env = Map.of(
            "EDU_URL", "jdbc:oracle:thin:@//localhost:1521/FREEPDB1",
            "EDU_PASSWORD", "placeholder"
        );

        IllegalStateException ex = assertThrows(
            IllegalStateException.class,
            () -> DatabaseConnection.loadConfig(env::get)
        );
        assertEquals("Missing EDU_USER", ex.getMessage());
    }

    @Test
    void loadConfigThrowsWhenPasswordMissingOrBlank() {
        Map<String, String> env = Map.of(
            "EDU_URL", "jdbc:oracle:thin:@//localhost:1521/FREEPDB1",
            "EDU_USER", "EDUCORE",
            "EDU_PASSWORD", "   "
        );

        IllegalStateException ex = assertThrows(
            IllegalStateException.class,
            () -> DatabaseConnection.loadConfig(env::get)
        );
        assertEquals("Missing EDU_PASSWORD", ex.getMessage());
        assertTrue(ex.getMessage().startsWith("Missing "));
    }
}
