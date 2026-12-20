package io.github.ko6dong.devagents.dbmcp.sql;

/**
 * SQL 에서 주석, 문자열 리터럴, 따옴표 식별자, 달러 인용 문자열의 "내용"을 공백으로 바꾼다.
 * 결과 문자열의 길이와 위치는 원문과 같으므로, 마스킹된 문자열에서 찾은 위치를 원문에 그대로 쓸 수 있다.
 * (PostgreSQL 어휘 규칙 기준: -- 주석, 중첩 블록 주석, '' 이스케이프, E'' 백슬래시 이스케이프, "" 식별자, $tag$ 인용)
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
            if (c == '$' && (i == 0 || !isIdentChar(sql.charAt(i - 1)))) {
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
            if (backslashEscapes && d == '\\') {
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

    static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static boolean isTagStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
