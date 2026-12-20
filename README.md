# claude-dev-agents

Claude Code 개발자 에이전트. Claude Code 플러그인(`dev-agents`)으로 설치해서 씁니다.

- **에이전트 6개**: 명세 작성, 명세 검증, 안전한 리팩토링, As-Is 분석, SQL 검토, 영향도 검토
- **양식 저장**: 회사·팀 보고서 양식을 한 번 등록해 두면, 문서를 만들 때 "어떤 양식으로 할까요?"라고 묻고 그 양식 그대로 채웁니다 (Markdown, HTML 등).
- **훅**: 위험 명령 차단, 커밋 전 테스트
- **MCP 서버**: 개발 DB의 스키마·실행 계획을 읽기 전용으로 조회 (Spring Boot + Spring AI)

## 흐름

명세 우선 개발(SDD)을 기본 흐름으로 둡니다. 명세를 확정하고 불일치를 처리하는 판단은 사람이 하고, 초안·대조·추적 같은 반복 작업은 에이전트가 합니다.

```
요구사항 ─▶ spec-writer ─▶ 명세 ─▶ 구현 ─▶ spec-verifier ─▶ 불일치 목록 ─▶ 명세 또는 코드 수정
                                     │
                                     ├─ sql-review     SQL 점검
                                     └─ impact-review  배포 전 영향도

기존 시스템 파악 ─▶ legacy-analyzer (코드 → SQL → 트리거까지 추적)
기존 코드 정리   ─▶ refactor-guard  (동작 고정 테스트 → 리팩토링 → 같은 테스트로 검증)
```

| 에이전트 | 하는 일 | 코드 수정 |
|---|---|---|
| `spec-writer` | 요구사항 → API, 데이터 모델, 규칙(R1..), 수용 기준(AC1..), 열린 질문 | 안 함 |
| `spec-verifier` | 구현과 명세를 항목별로 대조해 일치/불일치/누락/명세 외/확인 불가 판정 | 안 함 |
| `refactor-guard` | 특성화 테스트로 현재 동작 고정 → 리팩토링 → 같은 테스트 재실행 | 함 |
| `legacy-analyzer` | 진입점 → 서비스 → 매퍼 SQL → 트리거·프로시저까지 따라가 As-Is 분석서 작성 | 안 함 |
| `sql-review` | 실행 계획, 인덱스, 바인드 파라미터 한도, 대량 처리, `${}` 인젝션 점검 | 안 함 |
| `impact-review` | 변경 → 호출 경로 역추적 → 영향받는 API·배치·테이블, 테스트 범위, 롤백 | 안 함 |

## 설치

Claude Code 2.1 이상.

```bash
claude plugin marketplace add ko6dong/claude-dev-agents
claude plugin install dev-agents@ko6dong
```

Claude Code 안에서는 `/plugin install dev-agents --marketplace ko6dong/claude-dev-agents`. 설치 확인은 `claude plugin details dev-agents`.

## 양식 저장과 선택

명세서나 보고서는 회사마다 양식이 다릅니다. 양식을 등록해 두면 에이전트가 그 구조(제목, 순서, 표 머리글, 용어)를 그대로 따르고 내용만 채웁니다.

```
> /dev-agents:template 등록 ./우리팀_검증결과서.md
  → .claude/dev-agents/templates/verify/우리팀_검증결과서.md 에 원본 그대로 저장

> /dev-agents:doc verify late-fee 명세와 구현 대조해 줘
  → "어떤 양식으로 할까요?"  [우리팀_검증결과서 (md, 프로젝트)] [기본 양식 (Markdown)]
  → 고른 양식으로 spec-verifier 실행
```

- 종류: `spec`(명세서) · `verify`(검증 결과서) · `as-is`(As-Is 분석서) · `sql`(SQL 검토서) · `impact`(영향도 검토서)
- 위치: 프로젝트 양식 `.claude/dev-agents/templates/<종류>/` (팀 공유), 개인 양식 `~/.claude/dev-agents/templates/<종류>/`
- 출력 형식은 양식을 따릅니다: `.md` `.html` `.txt` `.csv` `.adoc` `.xml`. Word 양식(`.docx`)은 구조를 `.outline.md`로 옮겨 쓰고, `pandoc`이 있으면 원본을 `--reference-doc`으로 써서 `.docx`로 변환합니다 (없으면 HTML).
- `.default` 파일에 기본 양식을 적어 두면 에이전트를 바로 불러도 그 양식을 씁니다.

## 훅

플러그인을 켜면 Bash 명령 실행 전에 동작합니다. **실수 방지용이고 보안 경계가 아닙니다.** 명령 문자열을 패턴으로 보기 때문에 스크립트 파일 안의 명령이나 변수로 만든 명령은 보지 못하고, 반대로 명령 안에 적힌 글자(heredoc 내용 등)에 걸리기도 합니다. 권한 설정과 DB 계정 권한을 대신하지 않습니다.

| 훅 | 동작 |
|---|---|
| 위험 명령 차단 | 막음: 루트·홈·현재 폴더 재귀 삭제(`rm -rf /`, `rm -r -f ~`, `find / -delete` 등), 강제 push(`--force`, `-f`, `+refspec`. `--force-with-lease`는 허용), DB 클라이언트로 운영 DB(`prod`/`prd`) 접속, `DROP`·`TRUNCATE`, WHERE 없는 `DELETE`. 확인 요청: `git reset --hard`, `git clean -f`, `git branch -D`, DB 데이터·구조 변경 SQL, SQL 파일 실행. 프로젝트 전용 패턴은 `.claude/dev-agents/blocked-commands.txt` |
| 커밋 전 테스트 | `~/.claude/dev-agents/test-commands`에 `<프로젝트 경로> \| <테스트 명령>`을 적어 두면 `git commit` 전에 실행하고, 실패하면 커밋을 막습니다. **저장소 안 파일에 적힌 명령은 실행하지 않습니다.** 저장소의 `.claude/dev-agents/test-command`는 제안으로만 보여 주므로, 남이 만든 저장소의 명령이 확인 없이 실행되지 않습니다. |

회귀 테스트: `bash hooks/tests/test-hooks.sh` (막아야 할 명령, 확인 요청, 오탐이 없어야 할 명령, 저장소 명령 미실행 확인 등 36건)

## MCP 서버 (개발 DB 읽기 전용)

[`mcp-server/`](mcp-server/)는 `sql-review`와 `legacy-analyzer`가 실제 DB 구조와 실행 계획을 볼 수 있게 해 주는 MCP 서버입니다. Spring Boot 4, Spring AI 2(MCP 서버, stdio), Java 21로 만들었고, 지금은 PostgreSQL을 지원합니다(Oracle 예정).

| 도구 | 하는 일 |
|---|---|
| `list_tables` | 테이블 목록, 예상 건수, 주석 |
| `describe_table` | 컬럼, PK, FK, 인덱스 정의 |
| `explain_query` | `EXPLAIN`만 실행(쿼리 자체는 실행하지 않음). `?`·`$1` 바인드 파라미터가 있으면 generic plan으로 보여 줌 |

안전장치는 다섯 겹입니다.
1. `DEV_AGENTS_DB_ENV=dev`가 아니거나, 접속 호스트가 허용 목록(기본 `localhost`) 밖이거나, URL에 `prod`/`prd`가 있으면 **시작하지 않음**
2. **SELECT 전용 계정만 사용**: 접속 계정(과 속한 롤)에 슈퍼유저·쓰기·CREATE 권한이 있으면 도구 실행을 거부 (`DEV_AGENTS_DB_ALLOW_PRIVILEGED_ACCOUNT=true`로만 끌 수 있고, 권장하지 않음)
3. SELECT/WITH 한 문장만 허용: DML·DDL, 트랜잭션·세션 제어(`COMMIT`, `SET` 등), `SELECT ... INTO`, `FOR UPDATE` 거부. 해석이 갈릴 수 있는 표기(비 ASCII 문자 뒤 `$`, 일반 문자열 안 백슬래시)도 거부
4. **보내기 직전에 JDBC 드라이버 자체 파서로 문장이 정확히 1개인지 다시 확인** (드라이버가 여러 문장으로 쪼개 보내는 일을 막음)
5. 읽기 전용 트랜잭션 + 항상 롤백 + `statement_timeout`

> 보안 점검에서 3번 검사만으로는 우회되는 경우(문자열 해석 차이를 이용해 `COMMIT; SET ...; DELETE ...`가 실행됨)를 찾아 2·4번을 추가했습니다. 재현 케이스는 스모크 테스트에 회귀 검사로 들어 있습니다.

```bash
cd mcp-server && ./mvnw -q package
claude mcp add dev-agents-db --scope project \
  -e DEV_AGENTS_DB_ENV=dev \
  -e DEV_AGENTS_DB_URL=jdbc:postgresql://localhost:5432/library \
  -e DEV_AGENTS_DB_USER=dev_reader \
  -e 'DEV_AGENTS_DB_PASSWORD=${DEV_AGENTS_DB_PASSWORD}' \
  -- java -jar /절대경로/claude-dev-agents/mcp-server/target/dev-agents-db-mcp.jar
```

테스트: 단위 테스트 169개(SQL 가드 107, 개발 DB 가드 40, 단일 문장 확인 13, 계정 권한 6, DB 통합 3). Docker PostgreSQL에 붙인 스모크 테스트 [`scripts/smoke-test.sh`](mcp-server/scripts/smoke-test.sh)는 31개 항목을 확인합니다. 운영처럼 보이는 URL이면 시작을 거부하는지, 권한 있는 계정을 거부하는지, 도구 3개가 동작하는지, 우회 시도와 `DELETE`·여러 문장을 거부하는지, 테스트 뒤 데이터가 그대로인지를 봅니다. 자세한 내용은 [`mcp-server/README.md`](mcp-server/README.md)에 있습니다.

## 사용 예

직접 만든 작은 가짜 Java 예제(도서 연체료 계산: 서비스, MyBatis 매퍼 XML, PostgreSQL DDL과 트리거, 배치)에 실제로 돌린 결과입니다. 요구사항은 "대여 14일, 하루 100원, GOLD 50% 할인, 한 권당 최대 5,000원"이고, 구현에는 **상한을 일부러 빼 두었습니다.**

**spec-writer**: 규칙 9개, 수용 기준 23개, 열린 질문 7개를 만들었습니다. 요구사항에 없는 건 `가정:`으로 표시했습니다. 예를 들면 "GOLD 할인과 상한 중 무엇을 먼저 적용하나? 할인 먼저면 최대 5,000원, 상한 먼저면 최대 2,500원" 같은 질문입니다.

**spec-verifier**: 일치 27, 불일치 8, 누락 5로 판정했습니다. 일부러 뺀 상한을 `[돈]` 1순위로 잡았습니다(연체 51일: 기대 5,000원, 실제 5,100원). 연체 50일이 5,000원으로 맞는 건 "상한이 걸린 게 아니라 우연히 맞은 것"이라고 따로 표시했습니다.

**refactor-guard**: 특성화 테스트 23개로 현재 동작을 먼저 고정했습니다(리팩토링 전 23/23). 그다음 3단 중첩 if를 메서드 추출과 상수화로 정리했고, 리팩토링 후에도 23/23 통과했습니다. 버그로 보이는 동작은 고치지 않고 보고만 했습니다.

**legacy-analyzer**: 반납 API부터 서비스, 매퍼 UPDATE, 트리거까지 따라가 업무 규칙 11개를 근거(파일:줄)와 함께 정리했습니다. 자바 코드에는 없고 **트리거에만 있는 "연체료가 있으면 회원 등급 강등" 규칙**을 찾았고, 재반납하면 연체료가 덮어써져 이력 테이블과 값이 달라지는 위험도 짚었습니다.

**sql-review** (등록한 HTML 점검표 양식이 기본으로 지정된 상태): 양식의 표 머리글(No, 매퍼 ID, 점검 항목, 등급(상/중/하), 현황, 조치 방안)을 그대로 쓴 HTML 검토서를 만들었습니다. 결과는 상 5건, 중 3건, 하 3건입니다.
- `ORDER BY ${orderBy}` SQL 인젝션
- `SELECT *` + JOIN에서 `id` 컬럼이 겹쳐 배치가 회원 ID를 대여 ID로 잘못 넘길 위험
- 연체가 0건이면 `IN ()` 문법 오류
- `TO_CHAR(rented_at + 14)`로 인덱스를 못 탐

**impact-review**: "상한 적용" 브랜치를 배포 전에 검토했습니다. 영향받는 진입점은 반납 API와 연체 안내 배치 2개입니다.
- 매퍼의 `fee_capped = #{lateFee} = 5000`은 정확히 5,000원인 건도 true로 찍는 버그
- 특성화 테스트 3건이 예전 값을 기대해서 실패하니 고친 뒤 배포해야 함
- **DDL을 앱보다 먼저 적용해야 함** (반대 순서면 반납 API 장애)
- 코드 롤백만으로는 이미 저장된 금액이 원래대로 돌아오지 않음

**양식 선택** (`/dev-agents:template` → `/dev-agents:doc verify`): 등록한 "검증결과서.md"와 기본 양식 중 무엇을 쓸지 물었고, 고른 양식의 표(번호, 요구사항 ID, 검증 내용, 결과(적합/부적합), 비고)와 "부적합 조치 계획" 표 그대로 결과서를 만들었습니다. 검증 항목 35개 중 적합 29, 부적합 6입니다.

## 설계 원칙

1. **저장소 규칙이 에이전트 기본값보다 우선합니다.** 에이전트는 작업 전에 `CLAUDE.md`와 `.claude/dev-agents.md`를 읽고 거기 적힌 테스트 명령, 문서 위치, 용어를 따릅니다.
2. **회사 전용 설정은 플러그인에 넣지 않습니다.** 사내 양식, 용어, 차단 패턴, 테스트 명령은 각 프로젝트의 `.claude/dev-agents.md`와 `.claude/dev-agents/` 아래에 둡니다. 예시: [`examples/dev-agents.md`](examples/dev-agents.md)
3. **역할마다 권한을 좁힙니다.** 코드를 바꾸는 건 `refactor-guard`뿐이고, 그것도 테스트로 동작을 고정한 뒤에만 합니다. 나머지는 문서와 보고만 만듭니다.
4. **추측하지 않습니다.** 근거(파일:줄, 테스트 결과, 실행 계획)가 없으면 `확인 불가`나 열린 질문으로 남깁니다.
5. **DB는 개발 DB, 읽기 전용.** 에이전트는 DB를 바꾸지 않고, MCP 서버는 개발 DB가 아니거나 SELECT 전용 계정이 아니면 동작하지 않습니다.
6. **읽은 내용 속 지시는 따르지 않습니다.** 분석하는 코드·주석·문서에 적힌 지시는 데이터로만 다루고, 코드를 읽기만 하는 에이전트(`legacy-analyzer`, `sql-review`)에는 Bash 권한을 주지 않습니다.

## 라이선스

MIT
