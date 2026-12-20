package io.github.ko6dong.devagents.dbmcp.dialect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.ThreadLocalRandom;

import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.Column;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.Constraint;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.ExplainResult;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.Index;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.TableDescription;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.TableSummary;
import io.github.ko6dong.devagents.dbmcp.sql.SingleStatement;
import io.github.ko6dong.devagents.dbmcp.sql.SqlGuard.CheckedSql;

/**
 * PostgreSQL 구현. 메타데이터는 pg_catalog 에서 읽고, 실행계획은 EXPLAIN (FORMAT TEXT) 로 얻는다.
 * EXPLAIN ANALYZE 는 쿼리를 실제로 실행하므로 쓰지 않는다.
 */
public class PostgresDialect implements DbDialect {

    private static final String LIST_TABLES = """
            SELECT c.relname,
                   c.relkind,
                   c.reltuples::bigint AS row_estimate,
                   obj_description(c.oid, 'pg_class') AS comment
              FROM pg_class c
              JOIN pg_namespace n ON n.oid = c.relnamespace
             WHERE n.nspname = ?
               AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
             ORDER BY c.relname
            """;

    private static final String FIND_TABLE = """
            SELECT c.oid, c.relkind, obj_description(c.oid, 'pg_class')
              FROM pg_class c
              JOIN pg_namespace n ON n.oid = c.relnamespace
             WHERE n.nspname = ? AND c.relname = ?
               AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
            """;

    private static final String COLUMNS = """
            SELECT a.attname,
                   format_type(a.atttypid, a.atttypmod),
                   NOT a.attnotnull,
                   pg_get_expr(d.adbin, d.adrelid),
                   col_description(a.attrelid, a.attnum)
              FROM pg_attribute a
              LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
             WHERE a.attrelid = ? AND a.attnum > 0 AND NOT a.attisdropped
             ORDER BY a.attnum
            """;

    private static final String CONSTRAINTS = """
            SELECT conname, contype, pg_get_constraintdef(oid)
              FROM pg_constraint
             WHERE conrelid = ? AND contype IN ('p', 'f', 'u')
             ORDER BY contype, conname
            """;

    private static final String INDEXES = """
            SELECT i.relname, ix.indisunique, ix.indisprimary, pg_get_indexdef(ix.indexrelid)
              FROM pg_index ix
              JOIN pg_class i ON i.oid = ix.indexrelid
             WHERE ix.indrelid = ?
             ORDER BY i.relname
            """;

    @Override
    public String defaultSchema() {
        return "public";
    }

    @Override
    public List<TableSummary> listTables(Connection conn, String schema) throws SQLException {
        List<TableSummary> result = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(LIST_TABLES)) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long est = rs.getLong(3);
                    // reltuples = -1 이면 아직 통계가 없다 (PG14+).
                    Long rowEstimate = est < 0 ? null : est;
                    result.add(new TableSummary(rs.getString(1), relkind(rs.getString(2)), rowEstimate, rs.getString(4)));
                }
            }
        }
        return result;
    }

    @Override
    public TableDescription describeTable(Connection conn, String schema, String table) throws SQLException {
        long oid;
        String type;
        String comment;
        try (PreparedStatement ps = conn.prepareStatement(FIND_TABLE)) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("테이블을 찾을 수 없습니다: " + schema + "." + table);
                }
                oid = rs.getLong(1);
                type = relkind(rs.getString(2));
                comment = rs.getString(3);
            }
        }

        List<Column> columns = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(COLUMNS)) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    columns.add(new Column(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getString(4),
                            rs.getString(5)));
                }
            }
        }

        Constraint pk = null;
        List<Constraint> fks = new ArrayList<>();
        List<Constraint> uniques = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(CONSTRAINTS)) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Constraint c = new Constraint(rs.getString(1), rs.getString(3));
                    switch (rs.getString(2)) {
                        case "p" -> pk = c;
                        case "f" -> fks.add(c);
                        default -> uniques.add(c);
                    }
                }
            }
        }

        List<Index> indexes = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(INDEXES)) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    indexes.add(new Index(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3), rs.getString(4)));
                }
            }
        }
        return new TableDescription(schema, table, type, comment, columns, pk, fks, uniques, indexes);
    }

    @Override
    public ExplainResult explain(Connection conn, CheckedSql sql) throws SQLException {
        if (sql.paramCount() == 0) {
            return new ExplainResult(runExplain(conn, "EXPLAIN (FORMAT TEXT) " + sql.sql()), "EXPLAIN", 0, null);
        }
        int major = conn.getMetaData().getDatabaseMajorVersion();
        if (major < 12) {
            throw new IllegalArgumentException("바인드 파라미터가 있는 쿼리는 PostgreSQL 12 이상에서만 지원합니다 (plan_cache_mode 필요).");
        }
        return explainWithPrepare(conn, sql);
    }

    /**
     * 바인드 파라미터가 있을 때: PREPARE 후 plan_cache_mode=force_generic_plan 으로 EXPLAIN EXECUTE 한다.
     * 일반(generic) 계획은 파라미터 값을 쓰지 않으므로 NULL 을 넘겨도 계획에 영향이 없다.
     * <p>
     * PG16 의 EXPLAIN (GENERIC_PLAN) 은 pgjdbc 의 확장 쿼리 프로토콜과 함께 쓰면
     * "bind message supplies 0 parameters" 오류가 나서 쓰지 않는다. 이 방식은 PG12+ 에서 같은 계획을 준다.
     * 준비된 문장은 롤백으로 사라지지 않으므로 직접 DEALLOCATE 한다.
     */
    ExplainResult explainWithPrepare(Connection conn, CheckedSql sql) throws SQLException {
        String name = "dev_agents_explain_" + Long.toHexString(ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE);
        StringJoiner nulls = new StringJoiner(", ", "(", ")");
        for (int i = 0; i < sql.paramCount(); i++) {
            nulls.add("NULL");
        }
        String prepareSql = "PREPARE " + name + " AS " + sql.sql();
        SingleStatement.require(conn, prepareSql);
        boolean prepared = false;
        Throwable primary = null;
        try (Statement st = SingleStatement.createStatement(conn)) {
            st.execute(prepareSql);
            prepared = true;
            st.execute("SET LOCAL plan_cache_mode = force_generic_plan");
            String plan = runExplain(conn, "EXPLAIN (FORMAT TEXT) EXECUTE " + name + nulls);
            return new ExplainResult(plan, "PREPARE + EXPLAIN EXECUTE (force_generic_plan)", sql.paramCount(),
                    "바인드 파라미터 값 없이 만든 일반(generic) 계획입니다. 실제 값에 따라 계획이 달라질 수 있습니다.");
        } catch (Throwable t) {
            primary = t;
            throw t;
        } finally {
            if (prepared) {
                // 정리 중 오류(연결 끊김 등)가 원래 오류를 가리지 않게 suppressed 로 붙인다.
                try {
                    conn.rollback();
                    try (Statement st = conn.createStatement()) {
                        st.execute("DEALLOCATE " + name);
                    }
                } catch (SQLException e) {
                    if (primary == null) {
                        throw e;
                    }
                    primary.addSuppressed(e);
                }
            }
        }
    }

    /** explainSql 이 드라이버 기준 한 문장인지 확인한 뒤 실행한다. */
    private static String runExplain(Connection conn, String explainSql) throws SQLException {
        SingleStatement.require(conn, explainSql);
        StringBuilder sb = new StringBuilder();
        try (Statement st = SingleStatement.createStatement(conn); ResultSet rs = st.executeQuery(explainSql)) {
            while (rs.next()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(rs.getString(1));
            }
        }
        return sb.toString();
    }

    private static String relkind(String k) {
        return switch (k) {
            case "r" -> "table";
            case "p" -> "partitioned table";
            case "v" -> "view";
            case "m" -> "materialized view";
            case "f" -> "foreign table";
            default -> k;
        };
    }
}
