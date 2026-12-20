#!/usr/bin/env bash
# PreToolUse(Bash): git commit 전에 테스트를 돌리고, 실패하면 커밋을 막는다.
#
# 테스트 명령은 사용자 설정 파일에만 적는다 (저장소 안 파일에 적힌 명령은 실행하지 않는다).
#   ~/.claude/dev-agents/test-commands
#   형식: <프로젝트 절대 경로> | <테스트 명령>     예) C:/work/shop | ./gradlew test
#
# 저장소의 .claude/dev-agents/test-command 는 "제안"일 뿐이다. 남이 만든 저장소의 명령이
# 권한 확인 없이 실행되지 않도록, 사용자 설정에 없으면 실행하지 않고 안내만 한다.
. "$(dirname "$0")/lib.sh"

input=$(cat)
cmd=$(extract_command "$input")
printf '%s' "$cmd" | grep -qE '(^|[;&|][[:space:]]*)git([[:space:]]+-[cC][[:space:]]+[^[:space:]]+)*[[:space:]]+commit([[:space:]]|$)' || exit 0

dir=$(project_dir)
key=$(normalize_path "$dir")
conf="${DEV_AGENTS_TEST_COMMANDS:-$HOME/.claude/dev-agents/test-commands}"

test_cmd=""
if [ -f "$conf" ]; then
  while IFS= read -r line || [ -n "$line" ]; do
    line=${line%$'\r'}
    case "$line" in ''|'#'*) continue ;; esac
    path=${line%%|*}
    [ "$path" = "$line" ] && continue
    path=$(printf '%s' "$path" | sed -E 's/^[[:space:]]+|[[:space:]]+$//g')
    if [ "$(normalize_path "$path")" = "$key" ]; then
      test_cmd=$(printf '%s' "${line#*|}" | sed -E 's/^[[:space:]]+|[[:space:]]+$//g')
      break
    fi
  done < "$conf"
fi

if [ -z "$test_cmd" ]; then
  suggested="$dir/.claude/dev-agents/test-command"
  if [ -f "$suggested" ]; then
    s=$(grep -vE '^[[:space:]]*(#|$)' "$suggested" | head -n 1 | tr -d '\r')
    msg="이 저장소가 커밋 전 테스트 명령을 제안합니다: $s . 내용을 확인한 뒤 쓰려면 직접 $conf 에 '$dir | $s' 한 줄을 추가하세요. (저장소 파일의 명령은 자동으로 실행하지 않습니다)"
    printf '{"systemMessage":"[dev-agents] %s"}\n' "$(json_escape "$msg")"
  fi
  exit 0
fi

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
