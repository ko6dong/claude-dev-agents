package io.github.ko6dong.devagents.dbmcp.tools;

import java.util.List;

import io.github.ko6dong.devagents.dbmcp.ReadOnlyExecutor;
import io.github.ko6dong.devagents.dbmcp.dialect.DbDialect;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.ExplainResult;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.TableDescription;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.TableSummary;
import io.github.ko6dong.devagents.dbmcp.sql.SqlGuard;
import io.github.ko6dong.devagents.dbmcp.sql.SqlGuard.CheckedSql;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/** MCP 도구. 모두 읽기 전용이다. */
@Component
public class DbTools {

    private static final Logger log = LoggerFactory.getLogger(DbTools.class);

    private final ReadOnlyExecutor executor;
    private final DbDialect dialect;

    public DbTools(ReadOnlyExecutor executor, DbDialect dialect) {
        this.executor = executor;
        this.dialect = dialect;
    }

    @McpTool(name = "list_tables",
            description = "개발 DB 의 스키마에 있는 테이블·뷰 목록을 행 수 추정치(통계 기준)와 주석과 함께 돌려준다. 읽기 전용.",
            annotations = @McpTool.McpAnnotations(title = "테이블 목록", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public List<TableSummary> listTables(
            @McpToolParam(description = "스키마 이름. 생략하면 public", required = false) String schema) {
        String s = schemaOrDefault(schema);
        log.info("list_tables schema={}", s);
        return executor.execute(conn -> dialect.listTables(conn, s));
    }

    @McpTool(name = "describe_table",
            description = "테이블의 컬럼(이름, 타입, NULL 허용, 기본값, 주석), 기본키, 외래키, 유니크 제약, 인덱스(정의 포함)를 돌려준다. 읽기 전용.",
            annotations = @McpTool.McpAnnotations(title = "테이블 구조", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public TableDescription describeTable(
            @McpToolParam(description = "스키마 이름. 생략하면 public", required = false) String schema,
            @McpToolParam(description = "테이블 이름 (따옴표 없이, 대소문자 그대로)", required = true) String table) {
        String s = schemaOrDefault(schema);
        if (table == null || table.isBlank()) {
            throw new IllegalArgumentException("table 은 필수입니다.");
        }
        log.info("describe_table schema={} table={}", s, table);
        return executor.execute(conn -> dialect.describeTable(conn, s, table.trim()));
    }

    @McpTool(name = "explain_query",
            description = "SELECT/WITH 조회 문장 하나의 실행계획을 EXPLAIN (FORMAT TEXT) 로 돌려준다. "
                    + "쿼리는 실행하지 않는다 (ANALYZE 안 함). INSERT/UPDATE/DELETE/DDL, 여러 문장, SELECT INTO, FOR UPDATE 는 거부한다. "
                    + "바인드 파라미터 $1 또는 ? 가 있으면 값 없이 일반(generic) 계획을 만든다.",
            annotations = @McpTool.McpAnnotations(title = "실행계획 조회", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public ExplainResult explainQuery(
            @McpToolParam(description = "실행계획을 볼 SELECT 또는 WITH 문장 하나", required = true) String sql) {
        CheckedSql checked;
        try {
            checked = SqlGuard.check(sql);
        } catch (RuntimeException e) {
            log.warn("explain_query rejected: {} (length={})", e.getMessage(), sql == null ? 0 : sql.length());
            log.debug("explain_query rejected sql={}", sql);
            throw e;
        }
        // SQL 원문에는 업무 데이터(리터럴 값)가 들어 있을 수 있어 DEBUG 에서만 남긴다.
        log.info("explain_query length={} params={}", checked.sql().length(), checked.paramCount());
        log.debug("explain_query sql={}", checked.sql());
        return executor.execute(conn -> dialect.explain(conn, checked));
    }

    private String schemaOrDefault(String schema) {
        return (schema == null || schema.isBlank()) ? dialect.defaultSchema() : schema.trim();
    }
}
