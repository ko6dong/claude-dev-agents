package io.github.ko6dong.devagents.dbmcp.config;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 개발 DB 가드. 아래 조건을 모두 만족하지 않으면 서버 시작을 거부한다.
 * <ol>
 *   <li>DEV_AGENTS_DB_ENV 가 정확히 "dev"</li>
 *   <li>DEV_AGENTS_DB_URL 이 jdbc:postgresql://host[:port][,host...]/db 형식 (호스트 명시 필수)</li>
 *   <li>URL 의 모든 호스트가 DEV_AGENTS_DB_ALLOWED_HOSTS 목록에 있음</li>
 *   <li>URL(디코딩 포함)과 사용자명에 운영 DB 를 뜻하는 단어(prod, prd, real, 운영)가 없음</li>
 * </ol>
 */
public final class DevDbGuard {

    static final List<String> FORBIDDEN_WORDS = List.of("prod", "prd", "real", "운영");

    /**
     * 호스트를 URL 밖에서 바꿀 수 있는 pgjdbc 파라미터와, 여러 문장을 한 번에 보내는 simple 쿼리 모드로
     * 바꿀 수 있는 preferQueryMode 는 허용하지 않는다.
     */
    static final List<String> FORBIDDEN_URL_PARAMS = List.of("pghost", "pgport", "socketfactory", "socketfactoryarg",
            "preferquerymode");

    private static final String PG_PREFIX = "jdbc:postgresql://";

    private DevDbGuard() {
    }

    public static void check(DbSettings s) {
        if (!"dev".equals(s.env())) {
            throw new GuardException(DbSettings.ENV + "=dev 가 설정되지 않았습니다 (현재: "
                    + (s.env() == null ? "미설정" : s.env()) + "). 개발 DB 에서만 실행할 수 있습니다.");
        }
        String url = s.url();
        if (url == null) {
            throw new GuardException(DbSettings.URL + " 가 설정되지 않았습니다.");
        }
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        String decodedUrl = decode(lowerUrl);
        for (String word : FORBIDDEN_WORDS) {
            if (lowerUrl.contains(word) || decodedUrl.contains(word)) {
                throw new GuardException("DB URL 에 운영 DB 를 뜻하는 단어 '" + word + "' 가 들어 있어 시작을 거부합니다.");
            }
            if (s.user() != null && s.user().toLowerCase(Locale.ROOT).contains(word)) {
                throw new GuardException("DB 사용자명에 운영 DB 를 뜻하는 단어 '" + word + "' 가 들어 있어 시작을 거부합니다.");
            }
        }
        if (!lowerUrl.startsWith(PG_PREFIX)) {
            throw new GuardException("지원하지 않는 JDBC URL 입니다. jdbc:postgresql://호스트:포트/DB 형식만 지원합니다.");
        }
        checkParams(decodedUrl);

        List<String> hosts = extractHosts(url);
        if (hosts.isEmpty()) {
            throw new GuardException("DB URL 에서 호스트를 찾을 수 없습니다. 호스트를 명시하세요.");
        }
        for (String host : hosts) {
            if (!s.allowedHosts().contains(host)) {
                throw new GuardException("DB 호스트 '" + host + "' 가 허용 목록(" + DbSettings.ALLOWED_HOSTS + "="
                        + String.join(",", s.allowedHosts()) + ")에 없습니다.");
            }
        }
    }

    /** jdbc:postgresql://h1:5432,h2/db?x=y 에서 [h1, h2] 를 소문자로 뽑는다. IPv6 는 [::1] 형식. */
    static List<String> extractHosts(String url) {
        String rest = url.substring(PG_PREFIX.length());
        int end = rest.length();
        for (char c : new char[] {'/', '?', '#'}) {
            int idx = rest.indexOf(c);
            if (idx >= 0 && idx < end) {
                end = idx;
            }
        }
        String authority = rest.substring(0, end);
        if (authority.contains("@")) {
            throw new GuardException("DB URL 에 사용자 정보(@)를 넣지 마세요. 사용자/비밀번호는 환경변수로 넘깁니다.");
        }
        List<String> hosts = new ArrayList<>();
        for (String part : authority.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            String host;
            if (p.startsWith("[")) {
                int close = p.indexOf(']');
                if (close < 0) {
                    throw new GuardException("DB URL 의 IPv6 호스트 형식이 잘못되었습니다: " + p);
                }
                host = p.substring(1, close);
            } else {
                int colon = p.indexOf(':');
                host = colon >= 0 ? p.substring(0, colon) : p;
            }
            host = decode(host).trim().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) {
                throw new GuardException("DB URL 에 빈 호스트가 있습니다.");
            }
            hosts.add(host);
        }
        return hosts;
    }

    private static void checkParams(String decodedLowerUrl) {
        int q = decodedLowerUrl.indexOf('?');
        if (q < 0) {
            return;
        }
        for (String kv : decodedLowerUrl.substring(q + 1).split("&")) {
            String key = kv.split("=", 2)[0].trim();
            if (FORBIDDEN_URL_PARAMS.contains(key)) {
                throw new GuardException("DB URL 파라미터 '" + key + "' 는 허용하지 않습니다.");
            }
        }
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    public static final class GuardException extends RuntimeException {
        public GuardException(String message) {
            super(message);
        }
    }
}
