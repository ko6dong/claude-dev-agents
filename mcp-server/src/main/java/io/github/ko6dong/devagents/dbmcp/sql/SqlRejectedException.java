package io.github.ko6dong.devagents.dbmcp.sql;

/** explain_query 입력이 허용 규칙에 맞지 않을 때 던진다. */
public class SqlRejectedException extends RuntimeException {
    public SqlRejectedException(String message) {
        super(message);
    }
}
