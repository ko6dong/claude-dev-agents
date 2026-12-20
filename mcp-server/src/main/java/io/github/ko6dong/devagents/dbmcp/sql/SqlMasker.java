package io.github.ko6dong.devagents.dbmcp.sql;

/**
 * SQL 에서 주석, 문자열 리터럴, 따옴표 식별자, 달러 인용 문자열의 "내용"을 공백으로 바꾼다.
 * 결과 문자열의 길이와 위치는 원문과 같으므로, 마스킹된 문자열에서 찾은 위치를 원문에 그대로 쓸 수 있다.
 * (PostgreSQL 어휘 규칙 기준: -- 주석, 중첩 블록 주석, '' 이스케이프, E'' 백슬래시 이스케이프, "" 식별자, $tag$ 인용)
 * <p>
 * 이 마스커가 드라이버(pgjdbc)나 서버와 다르게 해석하면 키워드 검사를 우회할 수 있다. 그래서 해석이 갈릴 수 있는
 * 입력은 추측하지 않고 거부한다 (fail-safe).
 * <ul>
 *   <li>식별자 문자는 서버 규칙대로 ASCII 영문자·숫자·_·$ 와 모든 비 ASCII 문자(서로게이트 포함)로 본다.</li>
 *   <li>비 ASCII 문자 바로 뒤의 $ 는 거부한다 (달러 인용 시작인지 식별자의 일부인지 갈릴 수 있음).</li>
 *   <li>E'' 가 아닌 일반 문자열 안의 백슬래시는 거부한다 (standard_conforming_strings=off 면 이스케이프가 됨).</li>
 * </ul>
 * 최종 보장은 이 클래스가 아니라 {@link SingleStatement} (드라이버 파서 기준 단일 문장 확인)다.
 */
final class SqlMasker {

    private SqlMasker() {
    }

    static String mask(String sql) {
        int n = sql.length();
        char[] out = sql.toCharArray();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                while (i < n && sql.charAt(i) != '\n') {
                    out[i++] = ' ';
                }
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int depth = 0;
                while (i < n) {
                    if (sql.startsWith("/*", i)) {
                        depth++;
                        out[i] = ' ';
                        out[i + 1] = ' ';
                        i += 2;
                    } else if (sql.startsWith("*/", i)) {
                        depth--;
                        out[i] = ' ';
                        out[i + 1] = ' ';
                        i += 2;
                        if (depth == 0) {
                            break;
                        }
                    } else {
                        out[i++] = ' ';
                    }
                }
                if (depth != 0) {
                    throw new SqlRejectedException("닫히지 않은 블록 주석(/* */)이 있습니다.");
                }
                continue;
            }
            if (c == '\'') {
                boolean backslashEscapes = i > 0 && (sql.charAt(i - 1) == 'E' || sql.charAt(i - 1) == 'e')
                        && (i < 2 || !isIdentChar(sql.charAt(i - 2)));
                i = maskQuoted(sql, out, i, '\'', backslashEscapes, "닫히지 않은 문자열 리터럴(')이 있습니다.");
                continue;
            }
            if (c == '"') {
                i = maskQuoted(sql, out, i, '"', false, "닫히지 않은 따옴표 식별자(\")가 있습니다.");
                continue;
            }
            if (c == '$') {
                if (i > 0 && !isAscii(sql.charAt(i - 1))) {
                    throw new SqlRejectedException("ASCII 가 아닌 문자 바로 뒤의 $ 는 허용하지 않습니다 "
                            + "(달러 인용 문자열과 식별자로 해석이 갈릴 수 있음). 식별자는 큰따옴표로 감싸세요.");
                }
                if (i == 0 || !isIdentChar(sql.charAt(i - 1))) {
                    int k = i + 1;
                    if (k < n && (sql.charAt(k) == '$' || isTagStart(sql.charAt(k)))) {
                        while (k < n && sql.charAt(k) != '$' && isTagChar(sql.charAt(k))) {
                            k++;
                        }
                        if (k < n && sql.charAt(k) == '$') {
                            String tag = sql.substring(i, k + 1);
                            int end = sql.indexOf(tag, k + 1);
                            if (end < 0) {
                                throw new SqlRejectedException("닫히지 않은 달러 인용 문자열(" + tag + ")이 있습니다.");
                            }
                            for (int j = k + 1; j < end; j++) {
                                out[j] = ' ';
                            }
                            i = end + tag.length();
                            continue;
                        }
                    }
                }
            }
            i++;
        }
        return new String(out);
    }

    /** start 위치의 여는 따옴표부터 닫는 따옴표 다음 위치를 돌려준다. 따옴표는 남기고 내용만 지운다. */
    private static int maskQuoted(String sql, char[] out, int start, char quote, boolean backslashEscapes, String err) {
        int n = sql.length();
        int j = start + 1;
        while (true) {
            if (j >= n) {
                throw new SqlRejectedException(err);
            }
            char d = sql.charAt(j);
            if (d == '\\' && quote == '\'') {
                if (!backslashEscapes) {
                    // standard_conforming_strings=off 인 DB 에서는 '...\'...' 의 \' 가 이스케이프가 되어
                    // 문자열 끝을 다르게 해석하게 된다. 설정과 상관없이 같은 결과가 나오도록 거부한다.
                    throw new SqlRejectedException("일반 문자열('...') 안의 백슬래시(\\)는 허용하지 않습니다 "
                            + "(standard_conforming_strings 설정에 따라 해석이 달라짐). E'...' 문자열을 쓰세요.");
                }
                out[j] = ' ';
                if (j + 1 < n) {
                    out[j + 1] = ' ';
                }
                j += 2;
                continue;
            }
            if (d == quote) {
                if (j + 1 < n && sql.charAt(j + 1) == quote) {
                    out[j] = ' ';
                    out[j + 1] = ' ';
                    j += 2;
                    continue;
                }
                return j + 1;
            }
            out[j++] = ' ';
        }
    }

    private static boolean isAscii(char c) {
        return c < 0x80;
    }

    /** PostgreSQL 식별자 문자: [A-Za-z0-9_$] 와 모든 비 ASCII 문자. */
    static boolean isIdentChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '$'
                || !isAscii(c);
    }

    /** 달러 인용 태그 첫 글자: [A-Za-z_] 와 모든 비 ASCII 문자. */
    private static boolean isTagStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || !isAscii(c);
    }

    private static boolean isTagChar(char c) {
        return isTagStart(c) || (c >= '0' && c <= '9');
    }
}
