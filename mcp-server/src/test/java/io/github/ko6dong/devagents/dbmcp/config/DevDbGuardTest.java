package io.github.ko6dong.devagents.dbmcp.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DevDbGuardTest {

    private static Map<String, String> env(String url) {
        Map<String, String> m = new HashMap<>();
        m.put(DbSettings.ENV, "dev");
        m.put(DbSettings.URL, url);
        m.put(DbSettings.USER, "dev_reader");
        m.put(DbSettings.PASSWORD, "devpass");
        return m;
    }

    private static void check(Map<String, String> env) {
        DevDbGuard.check(DbSettings.fromEnv(env));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:55432/library",
            "jdbc:postgresql://localhost/library",
            "jdbc:postgresql://127.0.0.1:5432/library?sslmode=disable",
            "jdbc:postgresql://LOCALHOST:5432/library",
            "jdbc:postgresql://localhost:5432,127.0.0.1:5433/library",
    })
    void allowsLocalDevDb(String url) {
        assertThatCode(() -> check(env(url))).doesNotThrowAnyException();
    }

    @Test
    void refusesWhenEnvIsMissing() {
        Map<String, String> e = env("jdbc:postgresql://localhost:5432/library");
        e.remove(DbSettings.ENV);
        assertThatThrownBy(() -> check(e)).isInstanceOf(DevDbGuard.GuardException.class)
                .hasMessageContaining("DEV_AGENTS_DB_ENV");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "DEV ", "development", "local", ""})
    void refusesWhenEnvIsNotDev(String value) {
        Map<String, String> e = env("jdbc:postgresql://localhost:5432/library");
        e.put(DbSettings.ENV, value); // 앞뒤 공백은 잘라내지만 대소문자는 구분한다 ("DEV" 거부)
        assertThatThrownBy(() -> check(e)).isInstanceOf(DevDbGuard.GuardException.class);
    }

    @Test
    void refusesWhenUrlMissing() {
        Map<String, String> e = env(null);
        e.remove(DbSettings.URL);
        assertThatThrownBy(() -> check(e)).isInstanceOf(DevDbGuard.GuardException.class)
                .hasMessageContaining("DEV_AGENTS_DB_URL");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://db.internal:5432/library",
            "jdbc:postgresql://10.0.0.5:5432/library",
            "jdbc:postgresql://localhost:5432,db.internal:5432/library",
            "jdbc:postgresql://localhost.evil.com:5432/library",
    })
    void refusesHostNotInAllowlist(String url) {
        assertThatThrownBy(() -> check(env(url))).isInstanceOf(DevDbGuard.GuardException.class)
                .hasMessageContaining("허용 목록");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:5432/library_prod",
            "jdbc:postgresql://localhost:5432/PRD_library",
            "jdbc:postgresql://localhost:5432/real_db",
            "jdbc:postgresql://localhost:5432/library?ApplicationName=%EC%9A%B4%EC%98%81",
            "jdbc:postgresql://localhost:5432/운영db",
            "jdbc:postgresql://localhost:5432/library?options=%70rod",
    })
    void refusesProductionLikeWords(String url) {
        assertThatThrownBy(() -> check(env(url))).isInstanceOf(DevDbGuard.GuardException.class)
                .hasMessageContaining("운영");
    }

    @Test
    void refusesProductionLikeHostEvenIfAllowlisted() {
        Map<String, String> e = env("jdbc:postgresql://prod-db:5432/library");
        e.put(DbSettings.ALLOWED_HOSTS, "prod-db");
        assertThatThrownBy(() -> check(e)).isInstanceOf(DevDbGuard.GuardException.class);
    }

    @Test
    void refusesProductionLikeUser() {
        Map<String, String> e = env("jdbc:postgresql://localhost:5432/library");
        e.put(DbSettings.USER, "app_prod");
        assertThatThrownBy(() -> check(e)).isInstanceOf(DevDbGuard.GuardException.class);
    }

    @Test
    void allowsCustomAllowlist() {
        Map<String, String> e = env("jdbc:postgresql://dev-db.internal:5432/library");
        e.put(DbSettings.ALLOWED_HOSTS, "dev-db.internal, localhost");
        assertThatCode(() -> check(e)).doesNotThrowAnyException();
    }

    @Test
    void customAllowlistReplacesDefault() {
        Map<String, String> e = env("jdbc:postgresql://localhost:5432/library");
        e.put(DbSettings.ALLOWED_HOSTS, "dev-db.internal");
        assertThatThrownBy(() -> check(e)).isInstanceOf(DevDbGuard.GuardException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:oracle:thin:@localhost:1521/XE",
            "jdbc:mysql://localhost:3306/library",
            "jdbc:postgresql:library",
            "jdbc:postgresql:///library",
            "jdbc:postgresql://user:pw@localhost:5432/library",
            "jdbc:postgresql://localhost:5432/library?PGHOST=db.internal",
            "jdbc:postgresql://localhost:5432/library?socketFactory=x.Y",
            "jdbc:postgresql://localhost:5432/library?preferQueryMode=simple",
            "jdbc:postgresql://localhost:5432/library?sslmode=disable&PREFERQUERYMODE=extendedForPrepared",
    })
    void refusesUnsupportedOrAmbiguousUrls(String url) {
        assertThatThrownBy(() -> check(env(url))).isInstanceOf(DevDbGuard.GuardException.class);
    }

    @Test
    void extractsIpv6Host() {
        assertThat(DevDbGuard.extractHosts("jdbc:postgresql://[::1]:5432/library")).containsExactly("::1");
    }

    @Test
    void settingsToStringHidesPassword() {
        DbSettings s = DbSettings.fromEnv(env("jdbc:postgresql://localhost:5432/library"));
        assertThat(s.toString()).doesNotContain("devpass");
    }

    @Test
    void privilegedAccountOverrideIsOffByDefault() {
        Map<String, String> e = env("jdbc:postgresql://localhost:5432/library");
        assertThat(DbSettings.fromEnv(e).allowPrivilegedAccount()).isFalse();
        e.put(DbSettings.ALLOW_PRIVILEGED_ACCOUNT, "yes");
        assertThat(DbSettings.fromEnv(e).allowPrivilegedAccount()).isFalse();
        e.put(DbSettings.ALLOW_PRIVILEGED_ACCOUNT, " true ");
        assertThat(DbSettings.fromEnv(e).allowPrivilegedAccount()).isTrue();
    }

    @Test
    void timeoutDefaultsAndCaps() {
        Map<String, String> e = env("jdbc:postgresql://localhost:5432/library");
        assertThat(DbSettings.fromEnv(e).statementTimeoutMs()).isEqualTo(5000);
        e.put(DbSettings.STATEMENT_TIMEOUT_MS, "999999");
        assertThat(DbSettings.fromEnv(e).statementTimeoutMs()).isEqualTo(DbSettings.MAX_STATEMENT_TIMEOUT_MS);
        e.put(DbSettings.STATEMENT_TIMEOUT_MS, "abc");
        assertThat(DbSettings.fromEnv(e).statementTimeoutMs()).isEqualTo(5000);
    }
}
