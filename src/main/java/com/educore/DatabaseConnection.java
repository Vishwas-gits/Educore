package com.educore;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Function;

public final class DatabaseConnection {

    static final String ENV_URL = "EDU_URL";
    static final String ENV_USER = "EDU_USER";
    static final String ENV_PASSWORD = "EDU_PASSWORD";

    static final String ORACLE_CONNECT_TIMEOUT_PROP = "oracle.net.CONNECT_TIMEOUT";
    static final String ORACLE_READ_TIMEOUT_PROP = "oracle.jdbc.ReadTimeout";
    static final String CONNECT_TIMEOUT_MS = "10000";
    static final String READ_TIMEOUT_MS = "15000";

    private DatabaseConnection() {
    }

    public static Connection getConnection() throws SQLException {
        ConnectionConfig config = loadConfig(System::getenv);
        return DriverManager.getConnection(config.url(), config.properties());
    }

    static ConnectionConfig loadConfig(Function<String, String> envLookup) {
        Objects.requireNonNull(envLookup, "Environment lookup is required.");

        String url = required(ENV_URL, envLookup, true);
        String user = required(ENV_USER, envLookup, true);
        String password = required(ENV_PASSWORD, envLookup, false);

        Properties props = new Properties();
        props.setProperty("user", user);
        props.setProperty("password", password);
        props.setProperty(ORACLE_CONNECT_TIMEOUT_PROP, CONNECT_TIMEOUT_MS);
        props.setProperty(ORACLE_READ_TIMEOUT_PROP, READ_TIMEOUT_MS);

        return new ConnectionConfig(url, props);
    }

    private static String required(String key, Function<String, String> envLookup, boolean trim) {
        String value = envLookup.apply(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + key);
        }
        return trim ? value.strip() : value;
    }

    record ConnectionConfig(String url, Properties properties) {
        @Override
        public String toString() {
            return "ConnectionConfig[url=" + url + ", user=" + properties.getProperty("user") + "]";
        }
    }
}
