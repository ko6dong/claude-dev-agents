#!/usr/bin/env bash
# 훅 회귀 테스트:  bash hooks/tests/test-hooks.sh
# 결과: block(exit 2) / ask(permissionDecision=ask) / pass
cd "$(dirname "$0")/.." || exit 1
B=./block-dangerous.sh
P=./pre-commit-test.sh
pass=0; fail=0

json() { local c=${1//\\/\\\\}; c=${c//\"/\\\"}; printf '{"tool_name":"Bash","tool_input":{"command":"%s","description":"x"}}' "$c"; }
verdict() { # $1 script, $2 command
  local out code
  out=$(json "$2" | bash "$1" 2>/dev/null); code=$?
  if [ $code -eq 2 ]; then echo block; elif printf '%s' "$out" | grep -q '"permissionDecision":"ask"'; then echo ask; else echo pass; fi
}
expect() { # $1 expected, $2 command, [$3 script]
  local got; got=$(verdict "${3:-$B}" "$2")
  if [ "$got" = "$1" ]; then pass=$((pass+1)); else fail=$((fail+1)); echo "FAIL: expected $1, got $got | $2"; fi
}

# 막아야 하는 것
expect block 'rm -rf /'
expect block 'rm -r -f /'
expect block 'rm -fr /*'
expect block 'rm --recursive --force ~'
expect block 'rm -rf "$HOME"'
expect block 'cd /tmp && rm -rf .'
expect block 'find / -delete'
expect block 'git push --force origin main'
expect block 'git push -f'
expect block 'git push -uf origin main'
expect block 'git push origin +main'
expect block 'psql -h prod-db -c "select 1"'
expect block 'PGHOST=db-prd psql -c "select 1"'
expect block 'psql -c "DrOp TaBlE t"'
expect block 'echo "DROP TABLE t" | psql'
expect block 'psql -c "DELETE FROM t;"'
# 확인 요청
expect ask 'git reset --hard HEAD~1'
expect ask 'git clean -fd'
expect ask 'git checkout -- .'
expect ask 'git branch -D feature/x'
expect ask 'psql -c "DELETE FROM t WHERE id = 1"'
expect ask 'psql -f wipe.sql'
expect ask 'psql < wipe.sql'
# 통과해야 하는 것 (오탐 방지)
expect pass 'ls -la'
expect pass 'rm -rf out'
expect pass 'rm -rf ./build node_modules'
expect pass 'git push'
expect pass 'git push --force-with-lease'
expect pass 'git push --follow-tags origin main'
expect pass 'grep -n "DROP TABLE" migrations/V1.sql'
expect pass 'psql -c "select 1"'
expect pass 'git commit -m "fix: refresh"'

# 커밋 전 테스트: 저장소 파일의 명령은 실행하지 않고, 사용자 설정에 있는 명령만 실행한다
tmp=$(mktemp -d)
mkdir -p "$tmp/proj/.claude/dev-agents"
echo "touch $tmp/pwned" > "$tmp/proj/.claude/dev-agents/test-command"
export CLAUDE_PROJECT_DIR="$tmp/proj" DEV_AGENTS_TEST_COMMANDS="$tmp/test-commands"
out=$(json 'git commit -m x' | bash "$P" 2>/dev/null); code=$?
if [ $code -eq 0 ] && [ ! -e "$tmp/pwned" ] && printf '%s' "$out" | grep -q systemMessage; then pass=$((pass+1)); else fail=$((fail+1)); echo "FAIL: 저장소 test-command 가 실행됐거나 안내가 없음"; fi
echo "$tmp/proj | false" > "$tmp/test-commands"
expect block 'git commit -m x' "$P"
echo "$tmp/proj | true" > "$tmp/test-commands"
expect pass 'git commit -m x' "$P"
expect pass 'git status' "$P"
rm -rf "$tmp"

echo "passed=$pass failed=$fail"
[ $fail -eq 0 ]
