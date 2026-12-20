#!/usr/bin/env bash
# PreToolUse(Bash): 되돌리기 어려운 위험 명령을 막거나 확인을 받는다.
# 프로젝트 전용 차단 패턴은 .claude/dev-agents/blocked-commands.txt 에 한 줄에 하나씩 (확장 정규식) 적는다.
. "$(dirname "$0")/lib.sh"

input=$(cat)
cmd=$(extract_command "$input")
[ -z "$cmd" ] && exit 0

m() { printf '%s' "$cmd" | grep -qiE "$1"; }

# 1. 파일 시스템
m '(^|[;&|[:space:]])rm[[:space:]]+(-[a-zA-Z]*[rR][a-zA-Z]*[[:space:]]+)+(/|~|\$HOME|\*|\.)([[:space:];&|]|$)' \
  && deny "루트·홈·현재 폴더 전체를 지우는 rm 명령입니다: $cmd"

# 2. git
m 'git[[:space:]]+push([^;&|]*)[[:space:]](--force|-f)([[:space:];&|]|$)' \
  && deny "강제 push입니다. 꼭 필요하면 --force-with-lease 를 쓰거나 직접 실행하세요."
m 'git[[:space:]]+(reset[[:space:]]+--hard|clean[[:space:]]+-[a-zA-Z]*f|checkout[[:space:]]+--[[:space:]]+\.|restore[[:space:]]+\.)' \
  && ask "커밋하지 않은 변경이 사라질 수 있는 git 명령입니다."

# 3. DB 클라이언트로 실행하는 SQL
if m '(psql|sqlplus|sqlcl|mysql|mariadb|sqlcmd|sqlite3|isql|tbsql|db2)([[:space:]]|$|\.exe)'; then
  m '(prod|prd|운영)' \
    && deny "운영 DB로 보이는 접속입니다. 이 플러그인은 개발 DB에서만 작업합니다."
  m '(drop[[:space:]]+(table|database|schema|user|index|view)|truncate[[:space:]])' \
    && deny "DROP/TRUNCATE 문입니다."
  m 'delete[[:space:]]+from[[:space:]]+[^[:space:];]+[[:space:]]*(;|"|'"'"'|$)' \
    && deny "WHERE 없는 DELETE 문입니다."
  m '(insert[[:space:]]+into|update[[:space:]]+[^[:space:]]+[[:space:]]+set|delete[[:space:]]+from|alter[[:space:]]+table|grant[[:space:]]|revoke[[:space:]])' \
    && ask "DB 데이터나 구조를 바꾸는 SQL입니다. 개발 DB가 맞는지 확인하세요."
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
