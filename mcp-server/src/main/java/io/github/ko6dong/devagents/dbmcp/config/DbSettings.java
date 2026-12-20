package io.github.ko6dong.devagents.dbmcp.config;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 환경변수에서 읽은 DB 접속 설정. 설정은 환경변수로만 받는다.
 */
public record DbSettings(
        String env,
        String url,
        String user,
        String password,
        List<String> allowedHosts,
        int statementTimeoutMs,
        boolean allowPrivilegedAccount) {

    public static final String ENV = "DEV_AGENTS_DB_ENV";
    public static final String URL = "DEV_AGENTS_DB_URL";
    public static final String USER = "DEV_AGENTS_DB_USER";
    public static final String PASSWORD = "DEV_AGENTS_DB_PASSWORD";
    public static final String ALLOWED_HOSTS = "DEV_AGENTS_DB_ALLOWED_HOSTS";
    public static final String STATEMENT_TIMEOUT_MS = "DEV_AGENTS_DB_STATEMENT_TIMEOUT_MS";
    /** "true" 면 쓰기·관리 권한이 있는 계정도 허용한다 (권장하지 않음). */
    public static final String ALLOW_PRIVILEGED_ACCOUNT = "DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT";

    public static final String DEFAULT_ALLOWED_HOSTS = "localhost,127.0.0.1";
    public static final int DEFAULT_STATEMENT_TIMEOUT_MS = 5000;
    public static final int MAX_STATEMENT_TIMEOUT_MS = 60000;

    public static DbSettings fromEnv(Map<String, String> env) {
        String hosts = blankToDefault(env.get(ALLOWED_HOSTS), DEFAULT_ALLOWED_HOSTS);
        List<String> allowed = Arrays.stream(hosts.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .toList();
        return new DbSettings(
                trimToNull(env.get(ENV)),
                trimToNull(env.get(URL)),
                trimToNull(env.get(USER)),
                env.get(PASSWORD),
                allowed,
                parseTimeout(env.get(STATEMENT_TIMEOUT_MS)),
                "true".equalsIgnoreCase(trimToNull(env.get(ALLOW_PRIVILEGED_ACCOUNT))));
    }

    private static int parseTimeout(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_STATEMENT_TIMEOUT_MS;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            if (v <= 0) {
                return DEFAULT_STATEMENT_TIMEOUT_MS;
            }
            return Math.min(v, MAX_STATEMENT_TIMEOUT_MS);
        } catch (NumberFormatException e) {
            return DEFAULT_STATEMENT_TIMEOUT_MS;
        }
    }

    private static String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String blankToDefault(String s, String def) {
        return (s == null || s.isBlank()) ? def : s;
    }

    @Override
    public String toString() {
        // 비밀번호는 절대 출력하지 않는다.
        return "DbSettings[env=" + env + ", url=" + url + ", user=" + user
                + ", allowedHosts=" + allowedHosts + ", statementTimeoutMs=" + statementTimeoutMs
                + ", allowPrivilegedAccount=" + allowPrivilegedAccount + "]";
    }
}
