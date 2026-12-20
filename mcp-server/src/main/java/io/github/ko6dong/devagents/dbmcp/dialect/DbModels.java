package io.github.ko6dong.devagents.dbmcp.dialect;

import java.util.List;

/** 도구 응답 모델. MCP 응답에서 JSON 으로 직렬화된다. */
public final class DbModels {

    private DbModels() {
    }

    /** rowEstimate 는 통계 기반 추정치이며, 통계가 없으면 null. */
    public record TableSummary(String name, String type, Long rowEstimate, String comment) {
    }

    public record Column(String name, String type, boolean nullable, String defaultValue, String comment) {
    }

    public record Constraint(String name, String definition) {
    }

    public record Index(String name, boolean unique, boolean primary, String definition) {
    }

    public record TableDescription(
            String schema,
            String table,
            String type,
            String comment,
            List<Column> columns,
            Constraint primaryKey,
            List<Constraint> foreignKeys,
            List<Constraint> uniqueConstraints,
            List<Index> indexes) {
    }

    public record ExplainResult(String plan, String method, int paramCount, String note) {
    }
}
