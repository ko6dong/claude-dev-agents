# dev-agents-db (MCP 서버)

Claude Code 에이전트(`sql-review`, `legacy-analyzer` 등)가 **개발 DB** 의 스키마와 실행계획을 **읽기 전용**으로 조회하게 해 주는 MCP 서버입니다.
Spring Boot 4.2 + Spring AI 2.1 (MCP 서버, stdio) 로 만들었고, 지금은 PostgreSQL 만 지원합니다.

## 도구

| 이름 | 인자 | 하는 일 |
|---|---|---|
| `list_tables` | `schema` (생략 시 `public`) | 테이블·뷰 목록, 행 수 추정치(통계 기준), 주석 |
| `describe_table` | `schema`, `table` | 컬럼(이름, 타입, NULL 허용, 기본값, 주석), 기본키, 외래키, 유니크 제약, 인덱스(정의 포함) |
| `explain_query` | `sql` | `EXPLAIN (FORMAT TEXT)` 실행계획. 쿼리는 실행하지 않음 (`ANALYZE` 안 씀) |

## DB를 바꾸지 못하게 막는 방법

1. **읽기 전용 트랜잭션**
   연결은 `readOnly=true`, 모든 호출은 `SET TRANSACTION READ ONLY` 트랜잭션 안에서 실행하고 결과와 상관없이 **항상 롤백**합니다.
   `statement_timeout`, `lock_timeout` 은 기본 5초입니다. 롤백이 실패해도(연결 끊김 등) 원래 오류를 가리지 않고 원래 오류를 돌려줍니다.
2. **단일 문장 보장** (`explain_query`)
   서버로 보내는 최종 문자열(`EXPLAIN ...`, `PREPARE ... AS ...`)을 **pgjdbc 드라이버 자신의 파서**에 연결의 실제 `standard_conforming_strings` 값으로 넣어 보고, 한 문장이 아니면 실행하지 않습니다.
   드라이버가 한 문장으로 보낸 것은 확장 쿼리 프로토콜의 Parse 메시지 하나가 되고 서버는 그 안의 여러 명령을 거부하므로, 아래 허용 목록 검사가 서버와 다르게 해석하더라도 두 번째 문장은 실행되지 않습니다.
   이를 위해 `preferQueryMode=extended` 로 고정하고, URL 의 `preferQueryMode` 파라미터는 거부합니다.
3. **SQL 허용 목록** (`explain_query`)
   - `SELECT` 또는 `WITH` 로 시작하는 문장 **하나**만 받습니다. 끝의 `;` 는 괜찮지만 중간의 `;` 는 거부합니다.
   - `INSERT`, `UPDATE`, `DELETE`, `MERGE`, `INTO`(SELECT INTO 포함), DDL, `COPY`, `CALL` 등의 키워드와 `FOR UPDATE/SHARE` 를 거부합니다. 데이터 변경 CTE(`WITH d AS (DELETE ...)`)도 여기서 걸립니다.
   - 트랜잭션·세션 제어도 거부합니다: `COMMIT`, `ROLLBACK`, `SAVEPOINT`, `SET`, `RESET`, `DISCARD`, `DO`, `CHECKPOINT` 는 단어만 있어도 거부하고, 컬럼명으로 쓰일 수 있는 단어는 구문 모양일 때만 거부합니다 (`BEGIN/ABORT [WORK|TRANSACTION]`, `START TRANSACTION`, `RELEASE SAVEPOINT`, `LOCK TABLE`, `IN ... MODE`, `LOAD '...'`). 그래서 `start_date`, `release`, `lock` 같은 컬럼은 괜찮습니다.
   - `pg_sleep`, `set_config`, `nextval`, `dblink`, `lo_import`, `pg_terminate_backend` 처럼 부작용이 알려진 함수 호출을 거부합니다. 큰따옴표로 감싼 이름(`"pg_sleep"(...)`)과 `U&"..."` 식별자도 거부합니다.
   - 검사는 주석·문자열·따옴표 식별자를 지운 뒤 합니다. 그래서 `'delete'` 같은 문자열은 괜찮지만, 따옴표 없는 컬럼명 `update`, `set` 같은 것은 거부됩니다 (큰따옴표로 감싸면 됨).
   - 해석이 갈릴 수 있는 입력은 거부합니다: 비 ASCII 문자 바로 뒤의 `$`(예: `컬럼$x$`), `E'...'` 가 아닌 일반 문자열 안의 백슬래시(`standard_conforming_strings=off` 면 이스케이프가 됨).
   - `EXPLAIN` 만 하고 `ANALYZE` 는 하지 않으므로 쿼리 자체는 실행되지 않습니다.
4. **개발 DB 가드 (시작 시)** — 하나라도 어긋나면 stderr 에 이유를 쓰고 종료합니다(종료 코드 2).
   - `DEV_AGENTS_DB_ENV=dev` 여야 합니다.
   - URL 의 호스트가 모두 `DEV_AGENTS_DB_ALLOWED_HOSTS`(기본 `localhost,127.0.0.1`)에 있어야 합니다.
   - URL(디코딩 포함)이나 사용자명에 `prod`, `prd`, `real`, `운영` 이 들어 있으면 거부합니다.
   - `jdbc:postgresql://호스트/DB` 처럼 호스트를 명시해야 하고, URL 안의 사용자 정보(`user@`)와 호스트·쿼리 모드를 바꿀 수 있는 파라미터(`PGHOST`, `socketFactory`, `preferQueryMode`)는 거부합니다.
   - DataSource 는 `spring.datasource.*` 가 아니라 가드를 통과한 환경변수로만 만듭니다 (`SPRING_DATASOURCE_URL` 로 우회 불가).
5. **SELECT 전용 계정 강제 (첫 도구 호출 시)** — 이제 **SELECT 전용 계정이 기본으로 필요합니다.**
   첫 호출 때 계정 권한을 한 번 확인하고(결과 캐시), 아래 중 하나라도 있으면 모든 도구 호출을 거부합니다.
   접속 계정 자신과 그 계정이 멤버인(SET ROLE 할 수 있는) 롤을 모두 봅니다.
   - `SUPERUSER`, `CREATEROLE`, `CREATEDB`, `BYPASSRLS` 속성, `pg_execute_server_program`/`pg_write_server_files` 멤버
   - 시스템 스키마가 아닌 테이블·뷰에 `INSERT/UPDATE/DELETE/TRUNCATE` 권한 (`pg_write_all_data` 포함)
   - 현재 데이터베이스나 시스템 스키마가 아닌 스키마에 `CREATE` 권한

   ```sql
   CREATE ROLE dev_reader LOGIN PASSWORD '...';
   GRANT CONNECT ON DATABASE library TO dev_reader;
   GRANT USAGE ON SCHEMA public TO dev_reader;
   GRANT SELECT ON ALL TABLES IN SCHEMA public TO dev_reader;
   -- PostgreSQL 14 이하는 모든 사용자가 public 스키마에 CREATE 할 수 있으므로 회수합니다.
   REVOKE CREATE ON SCHEMA public FROM PUBLIC;
   ```

   어쩔 수 없이 권한 있는 계정을 써야 하면 `DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT=true` 로 이 확인을 끌 수 있습니다 (로그에 경고만 남김). **권장하지 않습니다.**

### 바인드 파라미터 처리

`explain_query` 는 `$1`, `$2` … 와 JDBC 식 `?` 를 받을 수 있습니다.

- `$n` 이 하나도 없으면 `?` 를 순서대로 `$1`, `$2` … 로 바꿉니다. `$n` 이 있으면 `?` 는 건드리지 않습니다 (섞어 쓰지 마세요). jsonb 연산자 `?|`, `?&` 는 그대로 둡니다. jsonb `?` 연산자는 바인드 파라미터로 취급되니 `jsonb_exists()` 를 쓰세요.
- 파라미터가 있으면 읽기 전용 트랜잭션 안에서
  `PREPARE stmt AS <sql>` → `SET LOCAL plan_cache_mode = force_generic_plan` → `EXPLAIN EXECUTE stmt(NULL, ...)` → 롤백 → `DEALLOCATE stmt`
  순서로 **일반(generic) 계획**을 얻습니다. 일반 계획은 파라미터 값을 보지 않으므로 NULL 을 넘겨도 계획에 영향이 없습니다. 실제 값에 맞춘 계획(custom plan)과는 다를 수 있습니다.
- PostgreSQL 12 이상이 필요합니다. 타입을 추론할 수 없는 파라미터(`SELECT $1` 등)는 `$1::int` 처럼 캐스트하세요.
- PG16 의 `EXPLAIN (GENERIC_PLAN)` 은 pgjdbc 의 확장 쿼리 프로토콜과 함께 쓰면 오류가 나서 쓰지 않습니다.

## 빌드

JDK 21 만 있으면 됩니다. Maven 은 Maven Wrapper 가 처음 실행할 때 Maven Central 에서 받습니다.

```bash
cd mcp-server
./mvnw -q package          # Windows: mvnw.cmd -q package
# 결과: target/dev-agents-db-mcp.jar
```

## 실행 설정 (환경변수만 사용)

| 환경변수 | 필수 | 설명 |
|---|---|---|
| `DEV_AGENTS_DB_ENV` | O | 반드시 `dev` |
| `DEV_AGENTS_DB_URL` | O | 예: `jdbc:postgresql://localhost:5432/library` |
| `DEV_AGENTS_DB_USER` | O | 읽기 전용 계정 |
| `DEV_AGENTS_DB_PASSWORD` | O | 비밀번호 |
| `DEV_AGENTS_DB_ALLOWED_HOSTS` |  | 허용 호스트 목록(쉼표 구분). 기본 `localhost,127.0.0.1`. 지정하면 기본값을 **대체**합니다 |
| `DEV_AGENTS_DB_STATEMENT_TIMEOUT_MS` |  | 기본 5000, 최대 60000 |
| `DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT` |  | `true` 면 쓰기·관리 권한이 있는 계정도 허용. 기본 꺼짐. **권장하지 않음** |
| `DEV_AGENTS_LOG_FILE` |  | 로그 파일 경로. 기본 `~/.dev-agents/logs/dev-agents-db-mcp.log` |

stdout 은 MCP 프로토콜 채널이므로 배너와 콘솔 로그를 껐습니다. 로그는 파일로만 남고, 시작 거부 메시지는 stderr 로 나갑니다.
로그는 다른 사용자가 읽을 수 있는 공유 임시 폴더(`/tmp`)가 아니라 사용자 홈 아래에 남깁니다. INFO 로그에는 도구 이름과 SQL 길이·파라미터 수만 남고, SQL 원문은 DEBUG(`LOGGING_LEVEL_IO_GITHUB_KO6DONG=DEBUG`)에서만 남습니다.

## Claude Code 에 등록

프로젝트 범위(`.mcp.json`)로 등록하면 팀이 같이 씁니다. **비밀번호는 `.mcp.json` 에 직접 쓰지 말고** `${...}` 로 각자 환경변수에서 읽게 하세요.

```bash
claude mcp add dev-agents-db --scope project \
  -e DEV_AGENTS_DB_ENV=dev \
  -e DEV_AGENTS_DB_URL=jdbc:postgresql://localhost:5432/library \
  -e DEV_AGENTS_DB_USER=dev_reader \
  -e 'DEV_AGENTS_DB_PASSWORD=${DEV_AGENTS_DB_PASSWORD}' \
  -- java -jar /절대경로/claude-dev-agents/mcp-server/target/dev-agents-db-mcp.jar
```

같은 내용의 `.mcp.json`:

```json
{
  "mcpServers": {
    "dev-agents-db": {
      "type": "stdio",
      "command": "java",
      "args": ["-jar", "/절대경로/claude-dev-agents/mcp-server/target/dev-agents-db-mcp.jar"],
      "env": {
        "DEV_AGENTS_DB_ENV": "dev",
        "DEV_AGENTS_DB_URL": "jdbc:postgresql://localhost:5432/library",
        "DEV_AGENTS_DB_USER": "dev_reader",
        "DEV_AGENTS_DB_PASSWORD": "${DEV_AGENTS_DB_PASSWORD}"
      }
    }
  }
}
```

Windows 에서는 경로를 `C:/work/claude-dev-agents/mcp-server/target/dev-agents-db-mcp.jar` 처럼 슬래시로 쓰면 됩니다.
등록 후 Claude Code 에서 `/mcp` 로 연결 상태를 확인하세요.

## 테스트

```bash
./mvnw test                    # 단위 테스트 (SQL 가드, 개발 DB 가드)
./scripts/smoke-test.sh        # Docker postgres:17 로 실제 MCP 대화 확인
```

`smoke-test.sh` 는 `dev-agents-pg` 컨테이너(127.0.0.1:55432 에만 열림)를 띄우고 `scripts/sample-schema.sql`(가짜 도서관 스키마 `book`, `rental`)을 넣은 뒤,
jar 에 stdio 로 `initialize` → `tools/list` → 각 도구 호출 → 거부되어야 하는 호출(`DELETE`, 여러 문장, 여러 문장 우회 시도)을 보내고, 시작 거부(`DEV_AGENTS_DB_ENV` 미설정, `prod` URL, 허용 목록 밖 호스트, `preferQueryMode`)와 슈퍼유저 `postgres` 계정 거부·허용 스위치, stdout 에 JSON-RPC 만 나오는지도 확인합니다.
끝나면 컨테이너를 지웁니다 (`KEEP_CONTAINER=1` 이면 남김). 대화 기록은 `target/smoke/transcript.jsonl` 에 남습니다.

컨테이너를 남겨 두었다면 DB 통합 테스트도 돌릴 수 있습니다.

```bash
KEEP_CONTAINER=1 ./scripts/smoke-test.sh
DEV_AGENTS_IT_DB_URL=jdbc:postgresql://localhost:55432/library ./mvnw test
docker rm -f dev-agents-pg
```

## 한계

- PostgreSQL 만 지원합니다. Oracle 은 예정입니다 (`DbDialect` 인터페이스 구현을 추가하는 방식).
- SQL 허용 목록은 정규식 기반의 보수적인 검사입니다. 완전한 SQL 파서가 아니므로, 최종 방어는 드라이버 기준 단일 문장 확인, 읽기 전용 트랜잭션, SELECT 전용 계정입니다.
- 행 수는 `pg_class.reltuples` 기반 추정치입니다. `ANALYZE` 전이면 비어 있습니다.
- 실행계획은 `EXPLAIN` 만 하므로 실제 실행 시간·행 수(`ANALYZE`)는 없습니다.
