package io.github.ko6dong.devagents.dbmcp.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.core.BaseConnection;
import org.postgresql.jdbc.PreferQueryMode;

/** pgjdbc 파서 기준 단일 문장 확인. 실제로 서버에 보내는 EXPLAIN/PREPARE 문자열로 시험한다. */
class SingleStatementTest {

    /** SqlMasker 가 예전에 통과시켰던 우회 문장 (비 ASCII 문자 뒤의 $x$). */
    static final String EMOJI_PAYLOAD = "SELECT 1 AS \uD83D\uDE00$x$; COMMIT; SET default_transaction_read_only = off; "
            + "DELETE FROM side; SELECT 1 AS \uD83D\uDE00$x$ FROM book";

    /** standard_conforming_strings=off 에서 \' 가 이스케이프가 되는 우회 문장. */
    static final String BACKSLASH_PAYLOAD = "SELECT 'x\\'' ; COMMIT; SET default_transaction_read_only = off; "
            + "DELETE FROM side; --'";

    private static final String EXPLAIN = "EXPLAIN (FORMAT TEXT) ";

    @Test
    void emojiDollarPayloadIsSeveralStatementsForDriver() throws Exception {
        assertThat(SingleStatement.countStatements(EXPLAIN + EMOJI_PAYLOAD, true)).isGreaterThan(1);
        assertThat(SingleStatement.countStatements(EXPLAIN + EMOJI_PAYLOAD, false)).isGreaterThan(1);
        assertThat(SingleStatement.countStatements("PREPARE p AS " + EMOJI_PAYLOAD + " WHERE id = $1", true))
                .isGreaterThan(1);
    }

    @Test
    void backslashPayloadDependsOnStandardConformingStrings() throws Exception {
        // scs=on: 'x\' 다음 ' 가 새 문자열을 열어 끝까지 하나의 문장
        assertThat(SingleStatement.countStatements(EXPLAIN + BACKSLASH_PAYLOAD, true)).isEqualTo(1);
        // scs=off: \' 가 이스케이프라 문자열이 일찍 닫히고 ; 로 나뉜다
        assertThat(SingleStatement.countStatements(EXPLAIN + BACKSLASH_PAYLOAD, false)).isGreaterThan(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "EXPLAIN (FORMAT TEXT) SELECT * FROM book",
            "EXPLAIN (FORMAT TEXT) SELECT 'a;b', \"c;d\", $q$ e;f $q$ -- g;h\n FROM book /* ; */",
            "EXPLAIN (FORMAT TEXT) SELECT E'it\\'s; x' FROM book",
            "PREPARE dev_agents_explain_1 AS SELECT * FROM book WHERE id = $1",
            "EXPLAIN (FORMAT TEXT) EXECUTE dev_agents_explain_1(NULL, NULL)",
            "EXPLAIN (FORMAT TEXT) SELECT 1;",
    })
    void singleStatements(String sql) throws Exception {
        assertThat(SingleStatement.countStatements(sql, true)).isEqualTo(1);
        assertThat(SingleStatement.countStatements(sql, false)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "EXPLAIN (FORMAT TEXT) SELECT 1; SELECT 2",
            "EXPLAIN (FORMAT TEXT) SELECT 1; DELETE FROM side",
    })
    void multipleStatements(String sql) throws Exception {
        assertThat(SingleStatement.countStatements(sql, true)).isEqualTo(2);
        assertThat(SingleStatement.countStatements(sql, false)).isEqualTo(2);
    }

    private static Connection conn(boolean scs, PreferQueryMode mode) throws Exception {
        BaseConnection pg = mock(BaseConnection.class);
        when(pg.getStandardConformingStrings()).thenReturn(scs);
        when(pg.getPreferQueryMode()).thenReturn(mode);
        Connection c = mock(Connection.class);
        when(c.unwrap(BaseConnection.class)).thenReturn(pg);
        return c;
    }

    @Test
    void requireUsesConnectionsStandardConformingStrings() throws Exception {
        String sql = EXPLAIN + BACKSLASH_PAYLOAD;
        assertThatCode(() -> SingleStatement.require(conn(true, PreferQueryMode.EXTENDED), sql))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> SingleStatement.require(conn(false, PreferQueryMode.EXTENDED), sql))
                .isInstanceOf(SqlRejectedException.class).hasMessageContaining("문장으로 해석");
    }

    @Test
    void requireRejectsSimpleQueryMode() throws Exception {
        assertThatThrownBy(() -> SingleStatement.require(conn(true, PreferQueryMode.SIMPLE), EXPLAIN + "SELECT 1"))
                .isInstanceOf(SqlRejectedException.class).hasMessageContaining("preferQueryMode");
        assertThatThrownBy(() -> SingleStatement.require(conn(true, PreferQueryMode.EXTENDED_FOR_PREPARED),
                EXPLAIN + "SELECT 1")).isInstanceOf(SqlRejectedException.class);
        assertThatCode(() -> SingleStatement.require(conn(true, PreferQueryMode.EXTENDED_CACHE_EVERYTHING),
                EXPLAIN + "SELECT 1")).doesNotThrowAnyException();
    }

    @Test
    void guardItselfAlsoRejectsBothPayloads() {
        assertThatThrownBy(() -> SqlGuard.check(EMOJI_PAYLOAD)).isInstanceOf(SqlRejectedException.class)
                .hasMessageContaining("ASCII");
        assertThatThrownBy(() -> SqlGuard.check(BACKSLASH_PAYLOAD)).isInstanceOf(SqlRejectedException.class)
                .hasMessageContaining("백슬래시");
    }
}
