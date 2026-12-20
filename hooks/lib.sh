# 공통 함수: 훅 입력(JSON)에서 Bash 명령 문자열을 꺼낸다. jq 없이 동작하도록 sed를 쓴다.
extract_command() {
  printf '%s' "$1" | tr -d '\r\n' \
    | sed -n 's/.*"command"[[:space:]]*:[[:space:]]*"\(\([^"\\]\|\\.\)*\)".*/\1/p' \
    | sed 's/\\"/"/g; s/\\\\/\\/g'
}

project_dir() {
  if [ -n "$CLAUDE_PROJECT_DIR" ]; then printf '%s' "$CLAUDE_PROJECT_DIR"; else pwd; fi
}

# 사용자에게 확인을 받게 한다 (PreToolUse permissionDecision=ask).
ask() {
  printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"ask","permissionDecisionReason":"%s"}}\n' "$1"
  exit 0
}

# 막는다. exit 2의 stderr는 Claude에게 이유로 전달된다.
deny() {
  printf '[dev-agents] 차단: %s\n' "$1" >&2
  exit 2
}
