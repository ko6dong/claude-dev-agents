#!/usr/bin/env bash
# PreToolUse(Bash): git commit 전에 프로젝트 테스트를 돌리고, 실패하면 커밋을 막는다.
# 켜는 방법: 프로젝트의 .claude/dev-agents/test-command 파일에 테스트 명령을 한 줄 적는다.
#   예) ./gradlew test
# 파일이 없으면 아무것도 하지 않는다.
. "$(dirname "$0")/lib.sh"

input=$(cat)
cmd=$(extract_command "$input")
printf '%s' "$cmd" | grep -qE '(^|[;&|][[:space:]]*)git([[:space:]]+-[cC][[:space:]]+[^[:space:]]+)*[[:space:]]+commit([[:space:]]|$)' || exit 0

dir=$(project_dir)
conf="$dir/.claude/dev-agents/test-command"
[ -f "$conf" ] || exit 0
test_cmd=$(grep -vE '^[[:space:]]*(#|$)' "$conf" | head -n 1 | tr -d '\r')
[ -z "$test_cmd" ] && exit 0

log=$(mktemp)
if (cd "$dir" && bash -c "$test_cmd") >"$log" 2>&1; then
  rm -f "$log"
  exit 0
fi
{
  printf '[dev-agents] 커밋 전 테스트 실패로 커밋을 막았습니다. 명령: %s\n' "$test_cmd"
  tail -n 30 "$log"
} >&2
rm -f "$log"
exit 2
