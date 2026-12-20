package io.github.ko6dong.devagents.dbmcp;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import io.github.ko6dong.devagents.dbmcp.config.DbSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 접속 계정이 SELECT 전용인지 확인한다. 쓰기·관리 권한이 있는 계정이면 도구 호출을 거부한다.
 * <p>
 * 풀은 첫 요청 때 연결하므로(DB 가 꺼져 있어도 서버는 뜬다) 첫 도구 호출 때 한 번 확인하고 결과를 캐시한다.
 * 확인 쿼리가 실패하면 캐시하지 않고 다음 호출 때 다시 확인한다.
 * <p>
 * 거부 조건 (접속 계정 자신 또는 그 계정이 SET ROLE 할 수 있는(멤버인) 롤 기준):
 * <ul>
 *   <li>SUPERUSER, CREATEROLE, CREATEDB, BYPASSRLS 속성</li>
 *   <li>pg_execute_server_program, pg_write_server_files 멤버</li>
 *   <li>시스템 스키마가 아닌 테이블·뷰에 INSERT/UPDATE/DELETE/TRUNCATE 권한 (pg_write_all_data 포함)</li>
 *   <li>현재 데이터베이스나 시스템 스키마가 아닌 스키마에 CREATE 권한</li>
 * </ul>
 * {@value DbSettings#ALLOW_PRIVILEGED_ACCOUNT}=true 면 경고 로그만 남기고 허용한다 (권장하지 않음).
 */
@Component
public class AccountPrivilegeGuard {

    private static final Logger log = LoggerFactory.getLogger(AccountPrivilegeGuard.class);

    private static final int MAX_NAMES = 5;

    /** 접속 계정과, 접속 계정이 멤버인(SET ROLE 가능한) 롤. */
    private static final String MY_ROLES = """
            SELECT r.oid, r.rolname
              FROM pg_roles r
             WHERE pg_has_role(session_user, r.oid, 'MEMBER')
            """;

    private static final String ROLE_ATTRIBUTES = MY_ROLES.replace("SELECT r.oid, r.rolname", """
            SELECT r.rolname, r.rolsuper, r.rolcreaterole, r.rolcreatedb, r.rolbypassrls,
                   r.rolname IN ('pg_execute_server_program', 'pg_write_server_files')""");

    private static final String SYSTEM_SCHEMA = """
            (n.nspname IN ('pg_catalog', 'information_schema', 'pg_toast')
               OR n.nspname ~ '^pg_(toast_)?temp_')""";

    private static final String WRITABLE_TABLES = """
            SELECT DISTINCT quote_ident(n.nspname) || '.' || quote_ident(c.relname)
              FROM pg_class c
              JOIN pg_namespace n ON n.oid = c.relnamespace
              JOIN (%s) me ON true
             WHERE c.relkind IN ('r', 'p', 'v', 'f')
               AND NOT %s
               AND has_table_privilege(me.oid, c.oid, 'INSERT, UPDATE, DELETE, TRUNCATE')
             ORDER BY 1
             LIMIT %d
            """.formatted(MY_ROLES, SYSTEM_SCHEMA, MAX_NAMES);

    private static final String CREATE_ON_DATABASE = """
            SELECT bool_or(has_database_privilege(me.oid, current_database(), 'CREATE')) FROM (%s) me
            """.formatted(MY_ROLES);

    private static final String CREATABLE_SCHEMAS = """
            SELECT DISTINCT quote_ident(n.nspname)
              FROM pg_namespace n
              JOIN (%s) me ON true
             WHERE NOT %s
               AND has_schema_privilege(me.oid, n.oid, 'CREATE')
             ORDER BY 1
             LIMIT %d
            """.formatted(MY_ROLES, SYSTEM_SCHEMA, MAX_NAMES);

    /** 확인 결과. problems 가 비어 있으면 SELECT 전용 계정이다. */
    public record Privileges(
            String user,
            List<String> privilegedAttributes,
            List<String> writableTables,
            boolean createOnDatabase,
            List<String> creatableSchemas) {

        /** 거부 이유 목록. 비어 있으면 허용. */
        public List<String> problems() {
            List<String> p = new ArrayList<>();
            if (!privilegedAttributes.isEmpty()) {
                p.add("관리 권한 " + String.join(", ", privilegedAttributes));
            }
            if (!writableTables.isEmpty()) {
                p.add("테이블 쓰기 권한(INSERT/UPDATE/DELETE/TRUNCATE) 예: " + String.join(", ", writableTables));
            }
            if (createOnDatabase) {
                p.add("데이터베이스 CREATE 권한");
            }
            if (!creatableSchemas.isEmpty()) {
                p.add("스키마 CREATE 권한: " + String.join(", ", creatableSchemas));
            }
            return p;
        }
    }

    public static class PrivilegedAccountException extends RuntimeException {
        public PrivilegedAccountException(String message) {
            super(message);
        }
    }

    private final boolean allowPrivileged;
    /** null 이면 아직 확인 전. 확인 후에는 거부 메시지(빈 문자열이면 허용). */
    private volatile String cachedRejection;

    public AccountPrivilegeGuard(DbSettings settings) {
        this.allowPrivileged = settings.allowPrivilegedAccount();
    }

    /** 처음 호출될 때 계정 권한을 확인하고, 이후에는 캐시한 결과를 쓴다. 거부 대상이면 예외를 던진다. */
    public void verify(Connection conn) throws SQLException {
        String rejection = cachedRejection;
        if (rejection == null) {
            synchronized (this) {
                rejection = cachedRejection;
                if (rejection == null) {
                    rejection = decide(load(conn), allowPrivileged);
                    cachedRejection = rejection;
                }
            }
        }
        if (!rejection.isEmpty()) {
            throw new PrivilegedAccountException(rejection);
        }
    }

    /**
     * 허용이면 빈 문자열, 거부면 사용자에게 보여 줄 메시지를 돌려준다.
     * allowPrivileged 가 true 면 문제가 있어도 경고 로그만 남기고 허용한다.
     */
    static String decide(Privileges p, boolean allowPrivileged) {
        List<String> problems = p.problems();
        if (problems.isEmpty()) {
            log.info("DB 계정 확인: {} 은 SELECT 전용 계정입니다.", p.user());
            return "";
        }
        String detail = String.join("; ", problems);
        if (allowPrivileged) {
            log.warn("DB 계정 {} 에 쓰기·관리 권한이 있지만 {}=true 라서 허용합니다 (권장하지 않음): {}",
                    p.user(), DbSettings.ALLOW_PRIVILEGED_ACCOUNT, detail);
            return "";
        }
        String msg = "DB 계정 '" + p.user() + "' 에 쓰기·관리 권한이 있어 사용을 거부합니다 (" + detail + "). "
                + "SELECT 권한만 있는 전용 계정을 쓰세요 (README 의 dev_reader 예시 참고). "
                + "위험을 알고도 써야 한다면 " + DbSettings.ALLOW_PRIVILEGED_ACCOUNT + "=true 로 끌 수 있습니다 (권장하지 않음).";
        log.error(msg);
        return msg;
    }

    static Privileges load(Connection conn) throws SQLException {
        String user;
        List<String> attrs = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT session_user");
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            user = rs.getString(1);
        }
        try (PreparedStatement ps = conn.prepareStatement(ROLE_ATTRIBUTES); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String role = rs.getString(1);
                String suffix = role.equals(user) ? "" : " (멤버인 롤 " + role + ")";
                if (rs.getBoolean(2)) {
                    attrs.add("SUPERUSER" + suffix);
                }
                if (rs.getBoolean(3)) {
                    attrs.add("CREATEROLE" + suffix);
                }
                if (rs.getBoolean(4)) {
                    attrs.add("CREATEDB" + suffix);
                }
                if (rs.getBoolean(5)) {
                    attrs.add("BYPASSRLS" + suffix);
                }
                if (rs.getBoolean(6)) {
                    attrs.add(role + " 멤버");
                }
            }
        }
        List<String> tables = strings(conn, WRITABLE_TABLES);
        boolean createDb;
        try (PreparedStatement ps = conn.prepareStatement(CREATE_ON_DATABASE); ResultSet rs = ps.executeQuery()) {
            createDb = rs.next() && rs.getBoolean(1);
        }
        List<String> schemas = strings(conn, CREATABLE_SCHEMAS);
        return new Privileges(user, attrs, tables, createDb, schemas);
    }

    private static List<String> strings(Connection conn, String sql) throws SQLException {
        List<String> result = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                result.add(rs.getString(1));
            }
        }
        return result;
    }
}
