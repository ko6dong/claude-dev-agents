package io.github.ko6dong.devagents.dbmcp.sql;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * explain_query 에 넘길 SQL 허용 목록 검사.
 * <ul>
 *   <li>SELECT 또는 WITH 로 시작하는 단일 문장만 허용 (끝의 ; 는 허용, 중간의 ; 는 거부)</li>
 *   <li>쓰기/DDL 키워드(INSERT, UPDATE, DELETE, MERGE, INTO, DROP ...)와 FOR UPDATE/SHARE 거부</li>
 *   <li>트랜잭션·세션 제어(COMMIT, ROLLBACK, SAVEPOINT, SET, RESET, DISCARD, DO, CHECKPOINT,
 *       BEGIN/ABORT [WORK|TRANSACTION], START TRANSACTION, RELEASE SAVEPOINT, LOCK TABLE, IN ... MODE, LOAD '...') 거부</li>
 *   <li>부작용이 알려진 함수(pg_sleep, set_config, nextval, dblink ...) 호출 거부</li>
 * </ul>
 * 검사는 주석·문자열·따옴표 식별자를 지운 문자열에서 한다. 그래서 'delete' 같은 문자열 값이나
 * "update" 같은 따옴표 식별자는 문제가 되지 않지만, 따옴표 없는 컬럼명 update 는 거부된다.
 * <p>
 * 바인드 파라미터: $1, $2 ... 는 그대로 둔다. $n 이 하나도 없으면 JDBC 식 ? 를 순서대로 $1, $2 ... 로 바꾼다
 * (jsonb 연산자 ?|, ?& 는 그대로 둔다).
 */
public final class SqlGuard {

    public static final int MAX_LENGTH = 20_000;

    private static final Pattern LEADING = Pattern.compile("^\\s*\\(*\\s*(select|with)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern FORBIDDEN_KEYWORDS = Pattern.compile(
            "\\b(insert|update|delete|merge|into|truncate|drop|alter|create|grant|revoke|copy|call|"
                    + "execute|prepare|deallocate|vacuum|reindex|refresh|listen|notify|unlisten|"
                    // 트랜잭션·세션 제어 (SELECT 안에서 쓸 일이 없는 단어는 그대로 거부)
                    + "commit|rollback|savepoint|set|reset|discard|checkpoint|do)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * 컬럼명으로 쓰일 수 있는 단어(begin, start, release, abort, lock, load)는 단어 하나만으로 거부하지 않고
     * 제어 구문 모양일 때만 거부한다. 예) start_date, release, lock 컬럼은 허용, START TRANSACTION 은 거부.
     */
    private static final Pattern TX_CONTROL = Pattern.compile(
            "\\b(begin\\s*(;|\\b(work|transaction|isolation|read|deferrable|not)\\b)"
                    + "|start\\s+transaction\\b"
                    + "|release\\s+savepoint\\b"
                    + "|abort\\s*(;|\\b(work|transaction)\\b)"
                    + "|lock\\s+(table|only)\\b"
                    + "|in\\s+(access\\s+share|row\\s+share|row\\s+exclusive|share\\s+update\\s+exclusive"
                    + "|share\\s+row\\s+exclusive|share|exclusive|access\\s+exclusive)\\s+mode\\b"
                    + "|load\\s+')",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern LOCKING = Pattern.compile(
            "\\bfor\\s+(update|share|no\\s+key\\s+update|key\\s+share)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern FORBIDDEN_FUNCTIONS = Pattern.compile(
            "\\b(pg_sleep|pg_sleep_for|pg_sleep_until|set_config|nextval|setval|"
                    + "pg_terminate_backend|pg_cancel_backend|pg_reload_conf|pg_rotate_logfile|"
                    + "pg_advisory_lock|pg_advisory_xact_lock|pg_advisory_lock_shared|pg_try_advisory_lock|"
                    + "pg_read_file|pg_read_binary_file|pg_ls_dir|pg_stat_file|"
                    + "lo_import|lo_export|lo_create|lo_unlink|lo_from_bytea|lo_put|"
                    + "dblink|dblink_exec|dblink_connect|query_to_xml|query_to_json|"
                    + "pg_switch_wal|pg_create_restore_point|txid_current|pg_current_xact_id|"
                    + "pg_notify|pg_logical_emit_message)\\s*\\(",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DOLLAR_PARAM = Pattern.compile("(?<![\\p{L}\\p{N}_$])\\$(\\d+)");

    private SqlGuard() {
    }

    /** 검사를 통과한 SQL. sql 은 끝의 ; 를 떼고 ? 를 $n 으로 바꾼 결과, paramCount 는 가장 큰 $n. */
    public record CheckedSql(String sql, int paramCount) {
    }

    public static CheckedSql check(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new SqlRejectedException("SQL 이 비어 있습니다.");
        }
        if (sql.length() > MAX_LENGTH) {
            throw new SqlRejectedException("SQL 이 너무 깁니다 (최대 " + MAX_LENGTH + "자).");
        }
        String masked = SqlMasker.mask(sql);

        // 끝의 공백과 ; 는 떼어 낸다. 남은 본문에 ; 가 있으면 여러 문장이다.
        int end = masked.length();
        while (end > 0 && (Character.isWhitespace(masked.charAt(end - 1)) || masked.charAt(end - 1) == ';')) {
            end--;
        }
        String body = sql.substring(0, end);
        String maskedBody = masked.substring(0, end);
        if (maskedBody.isBlank()) {
            throw new SqlRejectedException("SQL 이 비어 있습니다.");
        }
        if (maskedBody.indexOf(';') >= 0) {
            throw new SqlRejectedException("여러 문장은 허용하지 않습니다. SELECT/WITH 문장 하나만 넘기세요.");
        }
        if (!LEADING.matcher(maskedBody).find()) {
            throw new SqlRejectedException("SELECT 또는 WITH 로 시작하는 조회 문장만 허용합니다.");
        }
        Matcher m = FORBIDDEN_KEYWORDS.matcher(maskedBody);
        if (m.find()) {
            throw new SqlRejectedException("허용하지 않는 키워드가 있습니다: " + m.group(1).toUpperCase(Locale.ROOT)
                    + " (조회 전용 SELECT/WITH 만 허용)");
        }
        m = TX_CONTROL.matcher(maskedBody);
        if (m.find()) {
            throw new SqlRejectedException("트랜잭션·세션 제어 구문은 허용하지 않습니다: "
                    + m.group().trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT));
        }
        m = LOCKING.matcher(maskedBody);
        if (m.find()) {
            throw new SqlRejectedException("행 잠금 절(" + m.group().toUpperCase(Locale.ROOT) + ")은 허용하지 않습니다.");
        }
        m = FORBIDDEN_FUNCTIONS.matcher(maskedBody);
        if (m.find()) {
            throw new SqlRejectedException("부작용이 있는 함수 호출은 허용하지 않습니다: " + m.group(1));
        }
        checkQuotedFunctionCalls(body, maskedBody);
        return rewriteParams(body, maskedBody);
    }

    /** 마스킹된 문자열에서 따옴표 식별자 바로 뒤에 ( 가 오는 곳 = 따옴표로 감싼 함수 이름 호출. */
    private static final Pattern QUOTED_CALL = Pattern.compile("\"[^\"]*\"\\s*\\(");

    /** U&"..." 유니코드 이스케이프 식별자. 실제 이름을 알아보기 어려워 거부한다. */
    private static final Pattern UNICODE_IDENT = Pattern.compile("(?<![\\p{L}\\p{N}_$])u&\"", Pattern.CASE_INSENSITIVE);

    /**
     * 따옴표로 감싼 함수 이름("pg_sleep"(10), pg_catalog."pg_sleep"(10))은 마스킹 때문에 금지 함수 목록 검사를
     * 비켜 간다. 원문에서 따옴표 안 이름을 꺼내 같은 목록으로 다시 검사한다.
     */
    private static void checkQuotedFunctionCalls(String body, String maskedBody) {
        if (UNICODE_IDENT.matcher(maskedBody).find()) {
            throw new SqlRejectedException("U&\"...\" 유니코드 이스케이프 식별자는 허용하지 않습니다. 이름을 그대로 쓰세요.");
        }
        Matcher qm = QUOTED_CALL.matcher(maskedBody);
        while (qm.find()) {
            int open = qm.start();
            int close = maskedBody.indexOf('"', open + 1);
            String name = body.substring(open + 1, close).replace("\"\"", "\"");
            Matcher fm = FORBIDDEN_FUNCTIONS.matcher(name + "(");
            if (fm.lookingAt()) {
                throw new SqlRejectedException("부작용이 있는 함수 호출은 허용하지 않습니다: " + fm.group(1)
                        + " (따옴표로 감싼 이름 포함)");
            }
        }
    }

    private static CheckedSql rewriteParams(String body, String maskedBody) {
        int max = 0;
        Matcher dm = DOLLAR_PARAM.matcher(maskedBody);
        while (dm.find()) {
            max = Math.max(max, Integer.parseInt(dm.group(1)));
        }
        if (max > 0) {
            return new CheckedSql(body, max);
        }
        StringBuilder sb = new StringBuilder(body.length() + 16);
        int count = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = maskedBody.charAt(i);
            if (c == '?' && !isJsonbOperator(maskedBody, i)) {
                sb.append('$').append(++count);
            } else {
                sb.append(body.charAt(i));
            }
        }
        return new CheckedSql(sb.toString(), count);
    }

    private static boolean isJsonbOperator(String s, int i) {
        char next = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
        return next == '|' || next == '&';
    }
}
