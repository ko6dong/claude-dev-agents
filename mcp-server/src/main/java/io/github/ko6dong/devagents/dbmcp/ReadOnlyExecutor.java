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

    public ReadOnlyExecutor(DataSource dataSource, DbSettings settings) {
        this.dataSource = dataSource;
        this.statementTimeoutMs = settings.statementTimeoutMs();
    }

    /**
     * 작업을 실행한다. SQLException 은 메시지만 담은 {@link DbAccessException} 으로 바꿔 던진다
     * (MCP 도구 오류 응답으로 그대로 전달된다).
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
            try {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET TRANSACTION READ ONLY");
                    st.execute("SET LOCAL statement_timeout = " + statementTimeoutMs);
                    st.execute("SET LOCAL lock_timeout = " + statementTimeoutMs);
                }
                return work.run(conn);
            } finally {
                conn.rollback();
            }
        } catch (SQLException e) {
            String state = e.getSQLState() == null ? "" : " [SQLSTATE " + e.getSQLState() + "]";
            throw new DbAccessException("DB 오류" + state + ": " + e.getMessage(), e);
        }
    }

    public static class DbAccessException extends RuntimeException {
        public DbAccessException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
