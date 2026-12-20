#!/usr/bin/env bash
# 개발용 PostgreSQL 컨테이너를 띄우고, MCP 서버 jar 에 stdio 로 JSON-RPC 를 보내 도구를 확인한다.
# 끝나면 컨테이너를 지운다 (KEEP_CONTAINER=1 이면 남겨 둔다).
#
#   ./scripts/smoke-test.sh
#
# 필요: JDK 21, Docker. 외부로 나가는 것은 postgres 이미지(Docker Hub)와 Maven 의존성(Maven Central)뿐이다.
# 컨테이너 포트는 127.0.0.1 에만 연다 (같은 네트워크의 다른 PC 에서 접속 불가).
set -euo pipefail

cd "$(dirname "$0")/.."

CONTAINER=${CONTAINER:-dev-agents-pg}
IMAGE=${IMAGE:-postgres:17}
PORT=${PORT:-55432}
JAR=target/dev-agents-db-mcp.jar
OUT_DIR=${OUT_DIR:-target/smoke}
mkdir -p "$OUT_DIR"

pass=0
fail=0
ok()  { echo "  [PASS] $*"; pass=$((pass + 1)); }
ng()  { echo "  [FAIL] $*"; fail=$((fail + 1)); }

cleanup() {
    if [[ -n "${SERVER_PID:-}" ]]; then kill "$SERVER_PID" 2>/dev/null || true; fi
    if [[ "${KEEP_CONTAINER:-0}" != "1" ]]; then
        docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

echo "== 1. PostgreSQL 컨테이너 시작 ($IMAGE, 127.0.0.1:$PORT)"
docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
docker run --name "$CONTAINER" -e POSTGRES_PASSWORD=devpass -e POSTGRES_DB=library \
    -p "127.0.0.1:$PORT:5432" -d "$IMAGE" >/dev/null
for _ in $(seq 1 60); do
    if docker exec "$CONTAINER" pg_isready -U postgres -d library >/dev/null 2>&1; then break; fi
    sleep 1
done
sleep 2 # 초기화 스크립트 후 재시작 대기
for _ in $(seq 1 30); do
    if docker exec "$CONTAINER" psql -U postgres -d library -c 'select 1' >/dev/null 2>&1; then break; fi
    sleep 1
done

echo "== 2. 샘플 스키마 생성"
docker exec -i "$CONTAINER" psql -q -v ON_ERROR_STOP=1 -U postgres -d library < scripts/sample-schema.sql >/dev/null

echo "== 3. 빌드"
if [[ "${SKIP_BUILD:-0}" != "1" ]]; then ./mvnw -q -B package; fi

export DEV_AGENTS_DB_URL="jdbc:postgresql://localhost:$PORT/library"
export DEV_AGENTS_DB_USER=dev_reader
export DEV_AGENTS_DB_PASSWORD=devpass
export DEV_AGENTS_LOG_FILE="$OUT_DIR/server.log"
unset DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT

echo "== 4. 시작 거부 확인"
set +e
err=$(env -u DEV_AGENTS_DB_ENV java -jar "$JAR" </dev/null 2>&1 >"$OUT_DIR/refused-stdout.txt"); code=$?
set -e
echo "  stderr: $err"
if [[ $code -ne 0 && "$err" == *"DEV_AGENTS_DB_ENV"* && ! -s "$OUT_DIR/refused-stdout.txt" ]]; then
    ok "DEV_AGENTS_DB_ENV 미설정 시 시작 거부 (exit $code, stdout 비어 있음)"
else
    ng "DEV_AGENTS_DB_ENV 미설정인데 거부되지 않음 (exit $code)"
fi
set +e
err=$(DEV_AGENTS_DB_ENV=dev DEV_AGENTS_DB_URL="jdbc:postgresql://localhost:$PORT/library_prod" java -jar "$JAR" </dev/null 2>&1 >/dev/null); code=$?
set -e
echo "  stderr: $err"
if [[ $code -ne 0 && "$err" == *"prod"* ]]; then ok "URL 에 prod 가 있으면 시작 거부"; else ng "prod URL 거부 실패"; fi
set +e
err=$(DEV_AGENTS_DB_ENV=dev DEV_AGENTS_DB_URL="jdbc:postgresql://db.example.com:5432/library" java -jar "$JAR" </dev/null 2>&1 >/dev/null); code=$?
set -e
echo "  stderr: $err"
if [[ $code -ne 0 && "$err" == *"DEV_AGENTS_DB_ALLOWED_HOSTS"* ]]; then ok "허용 목록 밖 호스트면 시작 거부"; else ng "호스트 허용 목록 거부 실패"; fi
set +e
err=$(DEV_AGENTS_DB_ENV=dev DEV_AGENTS_DB_URL="jdbc:postgresql://localhost:$PORT/library?preferQueryMode=simple" java -jar "$JAR" </dev/null 2>&1 >/dev/null); code=$?
set -e
echo "  stderr: $err"
if [[ $code -ne 0 && "$err" == *"preferquerymode"* ]]; then ok "preferQueryMode 파라미터면 시작 거부"; else ng "preferQueryMode 거부 실패"; fi

export DEV_AGENTS_DB_ENV=dev
TRANSCRIPT="$OUT_DIR/transcript.jsonl"
: >"$TRANSCRIPT"
NON_JSON=0

# start_server [env ...] : 서버를 coproc 로 띄우고 initialize 까지 한다.
start_server() {
    echo "# --- 세션 시작: $* (DB 사용자 ${DEV_AGENTS_DB_USER})" >>"$TRANSCRIPT"
    coproc SERVER { env "$@" java -jar "$JAR" 2>>"$OUT_DIR/server-stderr.txt"; }
    SERVER_PID=$SERVER_PID
    send '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke-test","version":"0"}}}'
    expect "initialize" '"serverInfo"' 'dev-agents-db'
    send '{"jsonrpc":"2.0","method":"notifications/initialized"}'
}
stop_server() {
    exec {SERVER[1]}>&-
    # 남은 stdout 도 JSON-RPC 인지 확인
    local line
    while IFS= read -r -t 10 line <&"${SERVER[0]}"; do check_json "$line"; done || true
    kill "$SERVER_PID" 2>/dev/null || true
    wait "$SERVER_PID" 2>/dev/null || true
    SERVER_PID=""
}
check_json() {
    echo "<< $1" >>"$TRANSCRIPT"
    if [[ "$1" != '{"jsonrpc":"2.0"'* ]]; then NON_JSON=$((NON_JSON + 1)); echo "  stdout 에 JSON-RPC 가 아닌 줄: ${1:0:200}"; fi
}

# send <json> : 요청을 보내고, id 가 있으면 같은 id 의 응답 한 줄을 RESPONSE 에 담는다.
send() {
    local json=$1 id
    echo ">> $json" >>"$TRANSCRIPT"
    printf '%s\n' "$json" >&"${SERVER[1]}"
    id=$(sed -n 's/.*"id":\([0-9][0-9]*\).*/\1/p' <<<"$json")
    RESPONSE=""
    [[ -z "$id" ]] && return 0
    local line
    while IFS= read -r -t 60 line <&"${SERVER[0]}"; do
        check_json "$line"
        if [[ "$line" == *"\"id\":$id,"* || "$line" == *"\"id\":$id}"* ]]; then RESPONSE=$line; return 0; fi
    done
    echo "  응답 없음 (id=$id). stderr:" ; cat "$OUT_DIR/server-stderr.txt"
    return 1
}
expect() { # expect <이름> <포함되어야 할 문자열>...
    local name=$1; shift
    for s in "$@"; do
        if [[ "$RESPONSE" != *"$s"* ]]; then ng "$name: '$s' 없음"; echo "     응답: ${RESPONSE:0:400}"; return; fi
    done
    ok "$name"
    echo "     응답: ${RESPONSE:0:300}..."
}
expect_not() { # expect_not <이름> <없어야 할 문자열>...
    local name=$1; shift
    for s in "$@"; do
        if [[ "$RESPONSE" == *"$s"* ]]; then ng "$name: '$s' 가 있음"; echo "     응답: ${RESPONSE:0:400}"; return; fi
    done
    ok "$name"
}
counts() {
    docker exec "$CONTAINER" psql -tA -U postgres -d library -c "select (select count(*) from book) || '/' || (select count(*) from rental)"
}
explain_call() { # explain_call <id> <JSON 문자열로 인코딩된 sql>
    printf '{"jsonrpc":"2.0","id":%s,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":%s}}}' "$1" "$2"
}

echo "== 5. MCP stdio 세션 (SELECT 전용 계정 dev_reader)"
start_server

send '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'
expect "tools/list" '"list_tables"' '"describe_table"' '"explain_query"' '"readOnlyHint":true'

send '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_tables","arguments":{"schema":"public"}}}'
expect "list_tables" 'book' 'rental' '2000' '"isError":false'

send '{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"describe_table","arguments":{"table":"rental"}}}'
expect "describe_table" 'returned_at' 'FOREIGN KEY (book_id) REFERENCES book(id)' 'idx_rental_open' 'WHERE (returned_at IS NULL)' '"isError":false'

send '{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":"SELECT b.title FROM book b JOIN rental r ON r.book_id = b.id WHERE r.returned_at IS NULL"}}}'
expect "explain_query" 'Join' '"isError":false'

send '{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":"SELECT * FROM book WHERE author = ? AND id > $1"}}}'
# $n 이 있으면 ? 는 연산자로 보고 그대로 두므로 이 문장은 DB 에서 오류가 나야 한다 (문서화된 동작).
expect "explain_query (? 와 \$1 혼용은 DB 오류)" '"isError":true'

send '{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":"SELECT * FROM book WHERE author = ? AND published > ?"}}}'
expect "explain_query (바인드 파라미터 ? → generic plan)" 'force_generic_plan' 'idx_book_author' 'author)::text = $1' '"isError":false'

send '{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":"DELETE FROM book"}}}'
expect "explain_query 거부 (DELETE)" '"isError":true' 'SELECT'

send '{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":"SELECT 1; DROP TABLE book"}}}'
expect "explain_query 거부 (여러 문장)" '"isError":true'

send '{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"describe_table","arguments":{"table":"no_such_table"}}}'
expect "describe_table 없는 테이블" '"isError":true'

echo "  -- 회귀: 마스커와 드라이버의 해석 차이를 이용한 여러 문장 우회 (가드가 거부해야 함, DB 권한 오류가 아니라)"
before=$(counts)
# 비 ASCII 문자(이모지) 바로 뒤의 $x$: 예전 마스커는 달러 인용으로, pgjdbc 는 식별자로 해석했다.
send "$(explain_call 11 '"SELECT 1 AS \ud83d\ude00$x$; COMMIT; SET default_transaction_read_only = off; DELETE FROM rental; SELECT 1 AS \ud83d\ude00$x$ FROM book"')"
expect "우회 거부 (이모지 + \$x\$)" '"isError":true' 'ASCII'
expect_not "  └ 가드에서 거부 (DB 오류 아님)" 'SQLSTATE' 'permission denied' 'DB 오류'
send "$(explain_call 12 '"SELECT 1 AS \ud83d\ude00$x$; COMMIT; SET default_transaction_read_only = off; DELETE FROM rental; SELECT 1 AS \ud83d\ude00$x$ FROM book WHERE id = ?"')"
expect "우회 거부 (이모지 + \$x\$, 바인드 파라미터)" '"isError":true' 'ASCII'
expect_not "  └ 가드에서 거부 (DB 오류 아님)" 'SQLSTATE' 'permission denied' 'DB 오류'
# standard_conforming_strings=off 이면 \' 가 이스케이프가 되어 문자열이 일찍 닫힌다.
send "$(explain_call 13 "\"SELECT 'x\\\\'' ; COMMIT; SET default_transaction_read_only = off; DELETE FROM rental; --'\"")"
expect "우회 거부 (일반 문자열 안 백슬래시)" '"isError":true' '백슬래시'
expect_not "  └ 가드에서 거부 (DB 오류 아님)" 'SQLSTATE' 'permission denied' 'DB 오류'
send "$(explain_call 14 '"SELECT 1 FROM book WHERE start transaction"')"
expect "거부 (트랜잭션 제어 구문)" '"isError":true' 'START TRANSACTION'
send "$(explain_call 15 '"SELECT start_date, \"offset\" FROM (SELECT published AS start_date, id AS \"offset\" FROM book) b ORDER BY start_date NULLS LAST LIMIT 5 OFFSET 1"')"
expect "허용 (start_date, offset 컬럼, NULLS LAST, LIMIT/OFFSET)" '"isError":false' 'Limit'
after=$(counts)
if [[ "$before" == "$after" ]]; then ok "우회 시도 후 건수 그대로 ($after)"; else ng "건수 변경됨: $before -> $after"; fi

stop_server

echo "== 6. 쓰기 권한이 있는 계정(슈퍼유저 postgres) 거부"
DEV_AGENTS_DB_USER=postgres start_server DEV_AGENTS_DB_USER=postgres
send '{"jsonrpc":"2.0","id":20,"method":"tools/call","params":{"name":"list_tables","arguments":{}}}'
expect "postgres 계정 거부" '"isError":true' 'SUPERUSER' 'SELECT 권한만' 'DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT'
send '{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"explain_query","arguments":{"sql":"SELECT 1"}}}'
expect "postgres 계정 거부 (캐시, 두 번째 호출)" '"isError":true' 'SUPERUSER'
stop_server

DEV_AGENTS_DB_USER=postgres start_server DEV_AGENTS_DB_USER=postgres DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT=true
send '{"jsonrpc":"2.0","id":22,"method":"tools/call","params":{"name":"list_tables","arguments":{}}}'
expect "DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT=true 면 허용" '"isError":false' 'book'
stop_server

echo "== 7. 데이터 변경 없음, stdout 확인"
c=$(counts)
if [[ "$c" == "2000/5000" ]]; then ok "book/rental 건수 그대로 ($c)"; else ng "건수 변경됨: $c"; fi
if [[ $NON_JSON -eq 0 ]]; then ok "stdout 에는 JSON-RPC 메시지만 있음"; else ng "stdout 에 JSON-RPC 가 아닌 줄 $NON_JSON 개"; fi
if grep -q 'DELETE FROM rental' "$DEV_AGENTS_LOG_FILE" 2>/dev/null; then
    ng "INFO 로그에 SQL 원문이 남음"
else
    ok "INFO 로그에 SQL 원문 없음"
fi

echo
echo "결과: PASS $pass, FAIL $fail  (대화 기록: $TRANSCRIPT, 서버 로그: $DEV_AGENTS_LOG_FILE)"
[[ $fail -eq 0 ]]
