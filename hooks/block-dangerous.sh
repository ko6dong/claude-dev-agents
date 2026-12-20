#!/usr/bin/env bash
# PreToolUse(Bash): 되돌리기 어려운 위험 명령을 막거나 확인을 받는다.
#
# 이 훅은 "실수 방지용"이다. 보안 경계가 아니다.
# 명령 문자열을 패턴으로 보기 때문에 스크립트 파일 안의 명령, 변수·별칭으로 만든 명령 등은 보지 못한다.
# 권한 설정(permissions)과 DB 계정 권한을 대신하지 않는다.
#
# 프로젝트 전용 차단 패턴은 .claude/dev-agents/blocked-commands.txt 에 한 줄에 하나씩 (확장 정규식) 적는다.
. "$(dirname "$0")/lib.sh"

input=$(cat)
cmd=$(extract_command "$input")
[ -z "$cmd" ] && exit 0

m() { printf '%s' "$cmd" | grep -qiE -- "$1"; }

SEP='(^|[;&|(`[:space:]])'          # 명령이 시작될 수 있는 자리
END='([[:space:];&|)`"'"'"']|$)'     # 인자가 끝나는 자리
Q='["'"'"']?'                        # 따옴표 있어도 되고 없어도 됨

# 1. 파일 시스템: 재귀 삭제 + 루트·홈·현재/상위 폴더·와일드카드 전체
if m "${SEP}rm[[:space:]]" && m "[[:space:]](-[a-zA-Z]*[rR][a-zA-Z]*|--recursive)${END}"; then
  m "[[:space:]]${Q}(/|/\*|/\.|~|~/|~/\*|\\\$HOME|\\\$\{HOME\}|\\\$HOME/\*|\.|\./|\.\.|\.\./|\*)${Q}${END}" \
    && deny "루트·홈·현재 폴더 전체를 지우는 rm 명령입니다: $cmd"
fi
m "${SEP}find[[:space:]]+${Q}(/|~|\\\$HOME|\.)${Q}[[:space:]].*-delete" \
  && deny "find ... -delete 로 넓은 범위를 지우는 명령입니다."

# 2. git
if m "${SEP}git[[:space:]]+([^;&|]*[[:space:]])?push([[:space:]]|$)"; then
  m "[[:space:]](--force|-[a-zA-Z]*f[a-zA-Z]*)${END}" \
    && deny "강제 push입니다. 꼭 필요하면 --force-with-lease 를 쓰거나 직접 실행하세요."
  m "push[^;&|]*[[:space:]]\+[^[:space:]]" \
    && deny "+refspec 강제 push입니다. 직접 실행하세요."
fi
m "${SEP}git[[:space:]]+(reset[[:space:]]+--hard|clean[[:space:]]+-[a-zA-Z]*f|checkout[[:space:]]+(--[[:space:]]+)?\.${END}|restore[[:space:]]+(--[a-zA-Z-]+[[:space:]]+)*\.${END}|branch[[:space:]]+-D|stash[[:space:]]+(drop|clear))" \
  && ask "커밋하지 않은 변경이나 브랜치가 사라질 수 있는 git 명령입니다."

# 3. DB 클라이언트
if m "${SEP}(psql|pg_restore|pg_dump|sqlplus|sqlcl|mysql|mariadb|sqlcmd|sqlite3|isql|tbsql|db2|mongosh|redis-cli)(\.exe)?${END}"; then
  m '(prod|prd|운영)' \
    && deny "운영 DB로 보이는 접속입니다. 이 플러그인은 개발 DB에서만 작업합니다."
  m '(drop[[:space:]]+(table|database|schema|user|role|index|view|function|procedure)|truncate[[:space:]]|flushall|flushdb|dropdatabase)' \
    && deny "DROP/TRUNCATE 같은 삭제 명령입니다."
  m "delete[[:space:]]+from[[:space:]]+[^[:space:];]+[[:space:]]*(;|\"|'|$)" \
    && deny "WHERE 없는 DELETE 문입니다."
  m '(insert[[:space:]]+into|update[[:space:]]+[^[:space:]]+[[:space:]]+set|delete[[:space:]]+from|alter[[:space:]]|grant[[:space:]]|revoke[[:space:]]|create[[:space:]]|merge[[:space:]]+into)' \
    && ask "DB 데이터나 구조를 바꾸는 SQL입니다. 개발 DB가 맞는지 확인하세요."
  m '([[:space:]](-f|--file)([[:space:]=]|$)|[[:space:]]@[^[:space:]]+|<[[:space:]]*[^[:space:]<]+)' \
    && ask "SQL 파일을 DB에 실행합니다. 파일 내용과 접속 대상이 개발 DB인지 확인하세요."
fi

# 4. 프로젝트 전용 패턴
extra="$(project_dir)/.claude/dev-agents/blocked-commands.txt"
if [ -f "$extra" ]; then
  while IFS= read -r pat || [ -n "$pat" ]; do
    pat=${pat%$'\r'}
    case "$pat" in ''|'#'*) continue ;; esac
    m "$pat" && deny "프로젝트 차단 패턴($pat)에 걸렸습니다."
  done < "$extra"
fi

exit 0
