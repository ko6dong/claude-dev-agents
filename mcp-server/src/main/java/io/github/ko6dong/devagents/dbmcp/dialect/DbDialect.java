package io.github.ko6dong.devagents.dbmcp.dialect;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import io.github.ko6dong.devagents.dbmcp.sql.SqlGuard.CheckedSql;

/**
 * DB 별 메타데이터 조회와 실행계획 조회. 지금은 PostgreSQL 만 구현한다 (Oracle 은 예정).
 * 모든 메서드는 ReadOnlyExecutor 가 연 읽기 전용 트랜잭션 안에서 호출되며, 끝나면 항상 롤백된다.
 */
public interface DbDialect {

    String defaultSchema();

    List<DbModels.TableSummary> listTables(Connection conn, String schema) throws SQLException;

    DbModels.TableDescription describeTable(Connection conn, String schema, String table) throws SQLException;

    DbModels.ExplainResult explain(Connection conn, CheckedSql sql) throws SQLException;
}
