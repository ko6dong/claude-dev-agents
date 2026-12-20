package io.github.ko6dong.devagents.dbmcp.dialect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import io.github.ko6dong.devagents.dbmcp.AccountPrivilegeGuard;
import io.github.ko6dong.devagents.dbmcp.ReadOnlyExecutor;
import io.github.ko6dong.devagents.dbmcp.config.DbSettings;
import io.github.ko6dong.devagents.dbmcp.dialect.DbModels.ExplainResult;
import io.github.ko6dong.devagents.dbmcp.sql.SqlGuard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 실제 PostgreSQL 이 있을 때만 돈다 (scripts/sample-schema.sql 을 넣은 DB).
 * 예) KEEP_CONTAINER=1 ./scripts/smoke-test.sh 후
 *     DEV_AGENTS_IT_DB_URL=jdbc:postgresql://localhost:55432/library ./mvnw test
 */
@EnabledIfEnvironmentVariable(named = "DEV_AGENTS_IT_DB_URL", matches = ".+")
class PostgresDialectIntegrationTest {

    private static ReadOnlyExecutor executor;
    private static final PostgresDialect dialect = new PostgresDialect();

    @BeforeAll
    static void setUp() {
        String url = System.getenv("DEV_AGENTS_IT_DB_URL");
        DriverManagerDataSource ds = new DriverManagerDataSource(url, "dev_reader", "devpass");
        DbSettings settings = DbSettings.fromEnv(Map.of(DbSettings.URL, url));
        executor = new ReadOnlyExecutor(ds, settings, new AccountPrivilegeGuard(settings));
    }

    @Test
    void explainWithQuestionMarkParam() {
        ExplainResult r = executor.execute(conn -> dialect.explain(conn, SqlGuard.check("SELECT * FROM book WHERE id = ?")));
        assertThat(r.paramCount()).isEqualTo(1);
        assertThat(r.plan()).contains("book");
    }

    @Test
    void prepareFallbackProducesGenericPlanAndDeallocates() {
        ExplainResult r = executor.execute(conn -> {
            ExplainResult res = dialect.explainWithPrepare(conn, SqlGuard.check("SELECT * FROM book WHERE id = $1"));
            try (var st = conn.createStatement();
                    var rs = st.executeQuery("SELECT count(*) FROM pg_prepared_statements WHERE name LIKE 'dev_agents_explain_%'")) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
            return res;
        });
        assertThat(r.plan()).contains("$1");
    }

    @Test
    void transactionIsReadOnly() {
        assertThatThrownBy(() -> executor.execute(conn -> {
            try (var st = conn.createStatement()) {
                st.execute("CREATE TEMP TABLE should_fail (id int)");
            }
            return null;
        })).isInstanceOf(ReadOnlyExecutor.DbAccessException.class).hasMessageContaining("25006");
    }
}
