package io.github.ko6dong.devagents.dbmcp;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

import io.github.ko6dong.devagents.dbmcp.config.DbSettings;

import org.springframework.stereotype.Component;

/**
 * 모든 DB 작업을 읽기 전용 트랜잭션 안에서 실행하고, 결과와 상관없이 항상 롤백한다.
 * <ul>
 *   <li>Connection.setReadOnly(true), autoCommit=false</li>
 *   <li>SET TRANSACTION READ ONLY</li>
 *   <li>SET LOCAL statement_timeout / lock_timeout</li>
 * </ul>
 */
@Component
public class ReadOnlyExecutor {

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection conn) throws SQLException;
    }

    private final DataSource dataSource;
    private final int statementTimeoutMs;
    private final AccountPrivilegeGuard accountGuard;

    public ReadOnlyExecutor(DataSource dataSource, DbSettings settings, AccountPrivilegeGuard accountGuard) {
        this.dataSource = dataSource;
        this.statementTimeoutMs = settings.statementTimeoutMs();
        this.accountGuard = accountGuard;
    }

    /**
     * 작업을 실행한다. SQLException 은 메시지만 담은 {@link DbAccessException} 으로 바꿔 던진다
     * (MCP 도구 오류 응답으로 그대로 전달된다). 처음 호출될 때 접속 계정이 SELECT 전용인지 확인한다
     * ({@link AccountPrivilegeGuard}).
     */
    public <T> T execute(Work<T> work) {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            // 풀 초기화 SQL 등으로 이미 열린 트랜잭션이 있을 수 있으니 먼저 끝낸다.
            // (트랜잭션 중에는 pgjdbc 가 setReadOnly 변경을 거부한다)
            conn.rollback();
            if (!conn.isReadOnly()) {
                conn.setReadOnly(true);
            }
            Throwable primary = null;
            try {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET TRANSACTION READ ONLY");
                    st.execute("SET LOCAL statement_timeout = " + statementTimeoutMs);
                    st.execute("SET LOCAL lock_timeout = " + statementTimeoutMs);
                }
                accountGuard.verify(conn);
                return work.run(conn);
            } catch (Throwable t) {
                primary = t;
                throw t;
            } finally {
                rollback(conn, primary);
            }
        } catch (SQLException e) {
            String state = e.getSQLState() == null ? "" : " [SQLSTATE " + e.getSQLState() + "]";
            throw new DbAccessException("DB 오류" + state + ": " + e.getMessage(), e);
        }
    }

    /**
     * 롤백한다. 이미 원래 오류(primary)가 있으면 롤백 실패는 그 오류에 suppressed 로 붙이고 원래 오류를 살린다
     * (연결이 끊겨 "Connection is closed" 같은 롤백 오류가 진짜 원인을 가리지 않게).
     */
    static void rollback(Connection conn, Throwable primary) throws SQLException {
        try {
            conn.rollback();
        } catch (SQLException e) {
            if (primary == null) {
                throw e;
            }
            primary.addSuppressed(e);
        }
    }

    public static class DbAccessException extends RuntimeException {
        public DbAccessException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
