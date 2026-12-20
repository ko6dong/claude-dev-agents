package io.github.ko6dong.devagents.dbmcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import io.github.ko6dong.devagents.dbmcp.AccountPrivilegeGuard.Privileges;
import org.junit.jupiter.api.Test;

class AccountPrivilegeGuardTest {

    private static Privileges readOnly() {
        return new Privileges("dev_reader", List.of(), List.of(), false, List.of());
    }

    @Test
    void allowsSelectOnlyAccount() {
        assertThat(readOnly().problems()).isEmpty();
        assertThat(AccountPrivilegeGuard.decide(readOnly(), false)).isEmpty();
    }

    @Test
    void refusesSuperuser() {
        Privileges p = new Privileges("postgres", List.of("SUPERUSER", "CREATEROLE", "CREATEDB", "BYPASSRLS"),
                List.of(), false, List.of());
        String msg = AccountPrivilegeGuard.decide(p, false);
        assertThat(msg).contains("postgres", "SUPERUSER", "SELECT 권한만", "DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT");
    }

    @Test
    void refusesEachKindOfWritePrivilege() {
        assertThat(AccountPrivilegeGuard.decide(
                new Privileges("u", List.of("CREATEDB"), List.of(), false, List.of()), false)).contains("CREATEDB");
        assertThat(AccountPrivilegeGuard.decide(
                new Privileges("u", List.of("BYPASSRLS (멤버인 롤 admin)"), List.of(), false, List.of()), false))
                .contains("BYPASSRLS");
        assertThat(AccountPrivilegeGuard.decide(
                new Privileges("u", List.of(), List.of("public.book"), false, List.of()), false))
                .contains("테이블 쓰기 권한", "public.book");
        assertThat(AccountPrivilegeGuard.decide(
                new Privileges("u", List.of(), List.of(), true, List.of()), false)).contains("데이터베이스 CREATE");
        assertThat(AccountPrivilegeGuard.decide(
                new Privileges("u", List.of(), List.of(), false, List.of("public")), false))
                .contains("스키마 CREATE", "public");
    }

    @Test
    void overrideAllowsPrivilegedAccount() {
        Privileges p = new Privileges("postgres", List.of("SUPERUSER"), List.of("public.book"), true, List.of("public"));
        assertThat(AccountPrivilegeGuard.decide(p, true)).isEmpty();
    }

    @Test
    void rollbackFailureDoesNotHideOriginalError() throws Exception {
        Connection conn = mock(Connection.class);
        doThrow(new SQLException("Connection is closed")).when(conn).rollback();
        RuntimeException original = new IllegalStateException("진짜 원인");
        ReadOnlyExecutor.rollback(conn, original);
        assertThat(original.getSuppressed()).hasSize(1);
        assertThat(original.getSuppressed()[0]).hasMessage("Connection is closed");
    }

    @Test
    void rollbackFailureWithoutOriginalErrorIsThrown() throws Exception {
        Connection conn = mock(Connection.class);
        doThrow(new SQLException("Connection is closed")).when(conn).rollback();
        assertThatThrownBy(() -> ReadOnlyExecutor.rollback(conn, null)).isInstanceOf(SQLException.class);
    }
}
