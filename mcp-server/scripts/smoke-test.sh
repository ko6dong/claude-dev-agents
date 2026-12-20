#!/usr/bin/env bash
# 개발용 PostgreSQL 컨테이너를 띄우고, MCP 서버 jar 에 stdio 로 JSON-RPC 를 보내 도구를 확인한다.
# 끝나면 컨테이너를 지운다 (KEEP_CONTAINER=1 이면 남겨 둔다).
#
#   ./scripts/smoke-test.sh
#
# 필요: JDK 21, Docker. 외부로 나가는 것은 postgres 이미지(Docker Hub)와 Maven 의존성(Maven Central)뿐이다.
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

echo "== 1. PostgreSQL 컨테이너 시작 ($IMAGE, localhost:$PORT)"
docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
docker run --name "$CONTAINER" -e POSTGRES_PASSWORD=devpass -e POSTGRES_DB=library \
    -p "$PORT:5432" -d "$IMAGE" >/dev/null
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

echo "== 5. MCP stdio 세션"
export DEV_AGENTS_DB_ENV=dev
coproc SERVER { java -jar "$JAR" 2>"$OUT_DIR/server-stderr.txt"; }
SERVER_PID=$SERVER_PID
TRANSCRIPT="$OUT_DIR/transcript.jsonl"
: >"$TRANSCRIPT"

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
        echo "<< $line" >>"$TRANSCRIPT"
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

send '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke-test","version":"0"}}}'
expect "initialize" '"serverInfo"' 'dev-agents-db'
send '{"jsonrpc":"2.0","method":"notifications/initialized"}'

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

exec {SERVER[1]}>&-
kill "$SERVER_PID" 2>/dev/null || true
wait "$SERVER_PID" 2>/dev/null || true
SERVER_PID=""

echo "== 6. 데이터 변경 없음 확인"
counts=$(docker exec "$CONTAINER" psql -tA -U postgres -d library -c "select (select count(*) from book) || '/' || (select count(*) from rental)")
if [[ "$counts" == "2000/5000" ]]; then ok "book/rental 건수 그대로 ($counts)"; else ng "건수 변경됨: $counts"; fi

echo
echo "결과: PASS $pass, FAIL $fail  (대화 기록: $TRANSCRIPT, 서버 로그: $DEV_AGENTS_LOG_FILE)"
[[ $fail -eq 0 ]]
