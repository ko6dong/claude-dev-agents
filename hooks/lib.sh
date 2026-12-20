# 공통 함수. jq 없이 GNU sed와 BSD(macOS) sed 모두에서 동작하도록 sed -E 만 쓴다.

# 훅 입력(JSON)에서 Bash 명령 문자열을 꺼낸다. JSON의 \n, \t 는 명령 구분자로 본다.
extract_command() {
  printf '%s' "$1" | tr -d '\r\n' \
    | sed -E -n 's/.*"command"[[:space:]]*:[[:space:]]*"(([^"\\]|\\.)*)".*/\1/p' \
    | sed -E 's/\\[nt]/ ; /g; s/\\"/"/g; s/\\\\/\\/g'
}

project_dir() {
  if [ -n "$CLAUDE_PROJECT_DIR" ]; then printf '%s' "$CLAUDE_PROJECT_DIR"; else pwd; fi
}

# 경로 비교용: 역슬래시 → 슬래시, 끝 슬래시 제거, 소문자.
normalize_path() {
  printf '%s' "$1" | tr '\\' '/' | sed -E 's#/+$##' | tr '[:upper:]' '[:lower:]'
}

# JSON 문자열 안에 넣을 수 있게 이스케이프한다.
json_escape() {
  printf '%s' "$1" | sed -E 's/\\/\\\\/g; s/"/\\"/g' | tr '\t\n' '  '
}

# 사용자에게 확인을 받게 한다 (PreToolUse permissionDecision=ask).
ask() {
  printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"ask","permissionDecisionReason":"[dev-agents] %s"}}\n' "$(json_escape "$1")"
  exit 0
}

# 막는다. exit 2의 stderr는 Claude에게 이유로 전달된다.
deny() {
  printf '[dev-agents] 차단: %s\n' "$1" >&2
  exit 2
}
