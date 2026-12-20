package io.github.ko6dong.devagents.dbmcp.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ko6dong.devagents.dbmcp.sql.SqlGuard.CheckedSql;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SqlGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * FROM book",
            "select id, title from book where id = 1;",
            "  \n SELECT 1 ;  ;  ",
            "WITH r AS (SELECT * FROM rental) SELECT * FROM r",
            "(SELECT 1) UNION (SELECT 2)",
            "SELECT 'delete from book; drop table x' AS s FROM book",
            "SELECT \"update\", \"into\" FROM t",
            "SELECT 1 -- delete from book; \n FROM book",
            "SELECT /* drop /* nested */ table */ 1",
            "SELECT $q$ insert ; $q$ AS body",
            "SELECT E'it\\'s; delete' AS s",
            "SELECT 'it''s; delete' AS s",
            "SELECT b.title FROM book b JOIN rental r ON r.book_id = b.id WHERE r.returned_at IS NULL",
            "SELECT updated_at, created_by, deleted FROM book",
    })
    void allowsSingleSelect(String sql) {
        CheckedSql checked = SqlGuard.check(sql);
        assertThat(checked.sql()).doesNotEndWith(";");
        assertThat(checked.paramCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DELETE FROM book",
            "delete from book where id = 1",
            "UPDATE book SET title = 'x'",
            "INSERT INTO book VALUES (1)",
            "DROP TABLE book",
            "TRUNCATE book",
            "CREATE TABLE x (id int)",
            "ALTER TABLE book ADD c int",
            "GRANT SELECT ON book TO public",
            "EXPLAIN ANALYZE SELECT 1",
            "VALUES (1)",
            "SET search_path = x",
            "COPY book TO '/tmp/x'",
            "SELECT 1; DELETE FROM book",
            "SELECT 1; SELECT 2",
            "SELECT * INTO new_book FROM book",
            "SELECT * FROM book FOR UPDATE",
            "SELECT * FROM book FOR NO KEY UPDATE",
            "SELECT * FROM book FOR SHARE",
            "SELECT * FROM book FOR KEY SHARE",
            "WITH d AS (DELETE FROM book RETURNING *) SELECT * FROM d",
            "WITH u AS (UPDATE book SET title = 'x' RETURNING *) SELECT 1",
            "WITH i AS (INSERT INTO book VALUES (1) RETURNING *) SELECT 1",
            "SELECT pg_sleep(10)",
            "SELECT pg_catalog.pg_sleep (10)",
            "SELECT set_config('x', 'y', false)",
            "SELECT nextval('book_id_seq')",
            "SELECT pg_terminate_backend(123)",
            "SELECT dblink_exec('dbname=x', 'delete from t')",
            "SELECT lo_import('/etc/passwd')",
            "",
            "   ",
            ";",
            "SELECT 'unterminated",
            "SELECT \"unterminated",
            "SELECT /* unterminated",
            "SELECT $a$ unterminated",
            "/* SELECT */ DELETE FROM book",
            "-- SELECT\nDELETE FROM book",
    })
    void rejects(String sql) {
        assertThatThrownBy(() -> SqlGuard.check(sql)).isInstanceOf(SqlRejectedException.class);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> SqlGuard.check(null)).isInstanceOf(SqlRejectedException.class);
    }

    @Test
    void rejectsTooLong() {
        String sql = "SELECT 1" + " ".repeat(SqlGuard.MAX_LENGTH);
        assertThatThrownBy(() -> SqlGuard.check(sql)).isInstanceOf(SqlRejectedException.class);
    }

    @Test
    void keepsDollarParams() {
        CheckedSql c = SqlGuard.check("SELECT * FROM book WHERE id = $1 AND author = $2;");
        assertThat(c.sql()).isEqualTo("SELECT * FROM book WHERE id = $1 AND author = $2");
        assertThat(c.paramCount()).isEqualTo(2);
    }

    @Test
    void convertsQuestionMarksToDollarParams() {
        CheckedSql c = SqlGuard.check("SELECT * FROM book WHERE id = ? AND title = '?' AND author = ?");
        assertThat(c.sql()).isEqualTo("SELECT * FROM book WHERE id = $1 AND title = '?' AND author = $2");
        assertThat(c.paramCount()).isEqualTo(2);
    }

    @Test
    void leavesJsonbOperatorsAlone() {
        CheckedSql c = SqlGuard.check("SELECT * FROM t WHERE tags ?| array['a'] AND id = ?");
        assertThat(c.sql()).isEqualTo("SELECT * FROM t WHERE tags ?| array['a'] AND id = $1");
        assertThat(c.paramCount()).isEqualTo(1);
    }

    @Test
    void doesNotTreatDollarQuoteAsParam() {
        CheckedSql c = SqlGuard.check("SELECT $tag$ $1 $tag$ AS s");
        assertThat(c.paramCount()).isZero();
    }

    @Test
    void rejectionMessageNamesKeyword() {
        assertThatThrownBy(() -> SqlGuard.check("WITH d AS (DELETE FROM book RETURNING *) SELECT * FROM d"))
                .hasMessageContaining("DELETE");
    }
}
