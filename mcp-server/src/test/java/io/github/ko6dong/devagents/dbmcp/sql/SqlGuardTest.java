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
            "SELECT \"lower\"(title), upper(\"title\") FROM book",
            "SELECT \"pg_sleep_note\" FROM book",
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
            "SELECT \"pg_sleep\"(3)",
            "SELECT \"pg_sleep\" (3)",
            "SELECT pg_catalog.\"pg_sleep\"(3)",
            "SELECT \"pg_catalog\".\"set_config\"('a', 'b', false)",
            "SELECT * FROM book WHERE id = \"nextval\"('book_id_seq')",
            "SELECT U&\"pg\\0073leep\"(3)",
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

    /** 새 키워드 검사가 정상 조회를 막지 않는지. */
    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT id, \"offset\", start_date, end_date FROM book ORDER BY start_date DESC NULLS LAST LIMIT 10 OFFSET 20",
            "SELECT start, release, lock, load, abort, begin_at, reset_at, settings FROM t",
            "SELECT * FROM t ORDER BY release LIMIT 5",
            "WITH a AS (SELECT author, count(*) AS c FROM book GROUP BY author), "
                    + "b AS (SELECT * FROM a WHERE c > 1) SELECT * FROM b JOIN book ON book.author = b.author",
            "SELECT author, count(*) FILTER (WHERE published > DATE '2001-01-01') FROM book GROUP BY author",
            "SELECT id, row_number() OVER (PARTITION BY author ORDER BY published) AS rn, "
                    + "sum(id) OVER (ORDER BY id ROWS BETWEEN 1 PRECEDING AND CURRENT ROW) FROM book",
            "SELECT b.* FROM book b LEFT JOIN rental r ON r.book_id = b.id WHERE r.id IS NULL",
            "SELECT setweight(to_tsvector(title), 'A'), char_length(title) FROM book",
            "SELECT * FROM book GROUP BY GROUPING SETS ((author), ())",
            "SELECT 'commit; rollback; set x' AS s, \"set\" FROM t",
            "SELECT E'a\\\\b' AS backslash_in_e_string",
            "SELECT $$ a \\ b $$ AS backslash_in_dollar_quote",
            "SELECT '한글' AS \"이름\", 이름 FROM t",
            "SELECT 1 AS \"\uD83D\uDE00$x$\" FROM t",
            "SELECT * FROM t WHERE id IN (1, 2, 3)",
    })
    void stillAllowsNormalQueries(String sql) {
        SqlGuard.check(sql);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // 비 ASCII 문자 바로 뒤의 $ (드라이버는 식별자, 예전 마스커는 달러 인용으로 해석)
            "SELECT 1 AS \uD83D\uDE00$x$; COMMIT; DELETE FROM side; SELECT 1 AS \uD83D\uDE00$x$ FROM book",
            "SELECT 1 AS \uD83D\uDE00$x$ FROM book",
            "SELECT 1 AS 가$x$ FROM book",
            "SELECT 1 AS é$1",
            // 일반 문자열 안의 백슬래시 (standard_conforming_strings=off 면 이스케이프)
            "SELECT 'x\\'' ; COMMIT; DELETE FROM side; --'",
            "SELECT 'a\\b' FROM t",
            "SELECT U&'\\0041' FROM t",
    })
    void maskerFailsSafeOnAmbiguousInput(String sql) {
        assertThatThrownBy(() -> SqlGuard.check(sql)).isInstanceOf(SqlRejectedException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT 1 FROM t WHERE commit = 1",
            "SELECT rollback FROM t",
            "SELECT 1 FROM t WHERE x = 1 AND savepoint IS NULL",
            "SELECT set FROM t",
            "SELECT reset FROM t",
            "SELECT discard FROM t",
            "SELECT checkpoint FROM t",
            "SELECT do FROM t",
            "SELECT 1 FROM t WHERE begin work",
            "SELECT 1 FROM t WHERE begin transaction",
            "SELECT 1 FROM t WHERE start  transaction",
            "SELECT 1 FROM t WHERE release savepoint",
            "SELECT 1 FROM t WHERE abort work",
            "SELECT 1 FROM t WHERE lock table x",
            "SELECT 1 FROM t WHERE x in access exclusive mode",
            "SELECT 1 FROM t WHERE load '/tmp/x.so'",
    })
    void rejectsTransactionAndSessionControl(String sql) {
        assertThatThrownBy(() -> SqlGuard.check(sql)).isInstanceOf(SqlRejectedException.class);
    }

    @Test
    void rejectionMessageNamesTransactionControl() {
        assertThatThrownBy(() -> SqlGuard.check("SELECT 1 FROM t WHERE start transaction"))
                .hasMessageContaining("START TRANSACTION");
        assertThatThrownBy(() -> SqlGuard.check("SELECT 1 FROM t WHERE commit"))
                .hasMessageContaining("COMMIT");
    }

    @Test
    void rejectionMessageNamesKeyword() {
        assertThatThrownBy(() -> SqlGuard.check("WITH d AS (DELETE FROM book RETURNING *) SELECT * FROM d"))
                .hasMessageContaining("DELETE");
    }
}
