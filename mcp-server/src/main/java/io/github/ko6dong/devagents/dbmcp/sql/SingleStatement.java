package io.github.ko6dong.devagents.dbmcp.sql;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import org.postgresql.core.BaseConnection;
import org.postgresql.core.NativeQuery;
import org.postgresql.core.Parser;
import org.postgresql.jdbc.PreferQueryMode;

/**
 * 서버로 보내는 SQL 이 정확히 한 문장인지 <b>드라이버(pgjdbc)의 파서로</b> 확인한다.
 * <p>
 * pgjdbc 는 Statement.execute 에 넘긴 문자열을 자체 파서로 ; 기준으로 나눠 여러 문장으로 보낸다.
 * {@link SqlMasker} 가 이 파서와 다르게 해석하면(예: 비 ASCII 문자 뒤의 $x$, standard_conforming_strings=off 의 \')
 * 검사를 통과한 문자열이 실제로는 여러 문장으로 실행될 수 있었다. 그래서 실제로 보낼 최종 문자열
 * (EXPLAIN ... / PREPARE ... AS ...)을 연결의 실제 standard_conforming_strings 값으로 같은 파서에 넣어 보고,
 * 한 문장이 아니면 거부한다.
 * <p>
 * 드라이버가 한 문장으로 보낸 것은 확장 쿼리 프로토콜의 Parse 메시지 하나가 되고, 서버는 Parse 메시지 안의
 * 여러 명령을 거부한다 ("cannot insert multiple commands into a prepared statement"). 그래서 마스커와 서버의
 * 해석이 달라도 두 번째 문장은 실행되지 않는다. 이 전제를 지키려고 simple 쿼리 모드 연결은 거부한다.
 * <p>
 * 이 클래스로 확인한 문자열은 {@link #createStatement(Connection)} 로 만든 Statement(JDBC 이스케이프 처리 끔)로 실행해야
 * 검사한 문자열과 보내는 문자열이 같다.
 */
public final class SingleStatement {

    private SingleStatement() {
    }

    /**
     * pgjdbc 가 Statement.execute(sql) 를 처리할 때와 같은 설정으로 문장 수를 센다
     * (파라미터 없음, 문장 분리 켬, JDBC 이스케이프 처리 끔). 빈 문장은 세지 않는다.
     */
    public static int countStatements(String sql, boolean standardConformingStrings) throws SQLException {
        List<NativeQuery> queries = Parser.parseJdbcSql(sql, standardConformingStrings,
                /* withParameters */ false, /* splitStatements */ true,
                /* isBatchedReWriteConfigured */ false, /* quoteReturningIdentifiers */ false);
        return queries.size();
    }

    /** 연결 설정 기준으로 sql 이 정확히 한 문장이 아니면 {@link SqlRejectedException} 을 던진다. */
    public static void require(Connection conn, String sql) throws SQLException {
        BaseConnection pg = conn.unwrap(BaseConnection.class);
        PreferQueryMode mode = pg.getPreferQueryMode();
        if (mode == PreferQueryMode.SIMPLE || mode == PreferQueryMode.EXTENDED_FOR_PREPARED) {
            throw new SqlRejectedException("preferQueryMode=" + mode.value()
                    + " 연결에서는 실행하지 않습니다 (여러 문장이 한 번에 실행될 수 있음). extended 모드를 쓰세요.");
        }
        int count = countStatements(sql, pg.getStandardConformingStrings());
        if (count != 1) {
            throw new SqlRejectedException("드라이버가 이 SQL 을 " + count
                    + "개 문장으로 해석해 거부합니다. SELECT/WITH 문장 하나만 넘기세요.");
        }
    }

    /** JDBC 이스케이프({fn ...} 등) 치환을 끈 Statement. 검사한 문자열이 그대로 전송된다. */
    public static Statement createStatement(Connection conn) throws SQLException {
        Statement st = conn.createStatement();
        st.setEscapeProcessing(false);
        return st;
    }
}
