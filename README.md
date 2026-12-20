# claude-dev-agents

백엔드 개발을 하면서 자주 하는 일을 Claude Code에 맡기려고 만든 플러그인입니다.
명세 쓰기, 구현이 명세대로 됐는지 확인하기, 기존 코드 분석, SQL 검토, 배포 전 영향도 확인, 리팩토링을 에이전트로 나눠 두었습니다.

판단은 사람이 하고, 초안 쓰기나 코드와 문서를 하나하나 대조하는 반복 작업을 에이전트가 하게 하는 게 목표입니다.

## 들어 있는 것

| 에이전트 | 하는 일 | 코드 수정 |
|---|---|---|
| `spec-writer` | 요구사항 메모를 API, 데이터 모델, 규칙, 수용 기준, 열린 질문이 있는 명세로 정리 | 안 함 |
| `spec-verifier` | 구현과 명세를 항목별로 대조해 일치, 불일치, 누락을 판정 | 안 함 |
| `refactor-guard` | 지금 동작을 테스트로 먼저 고정하고, 리팩토링한 뒤 같은 테스트로 확인 | 함 |
| `legacy-analyzer` | 화면이나 API에서 시작해 서비스, SQL, DB 트리거까지 따라가며 현행 분석서 작성 | 안 함 |
| `sql-review` | 실행 계획, 인덱스, 바인드 파라미터 개수 한도, 대량 처리, `${}` 인젝션 점검 | 안 함 |
| `impact-review` | 변경된 코드의 호출 경로를 거꾸로 따라가 영향받는 API, 배치, 테이블과 테스트 범위, 롤백 방법 정리 | 안 함 |

그 밖에:

- 문서 양식 저장: 팀에서 쓰는 보고서 양식을 등록해 두면, 문서를 만들 때 "어떤 양식으로 할까요?"라고 묻고 그 양식대로 씁니다.
- 훅: 위험한 명령을 막고, 커밋 전에 테스트를 돌립니다.
- MCP 서버: 개발 DB의 테이블 구조와 실행 계획을 읽기 전용으로 보여 줍니다.

평소 흐름은 이렇습니다.

```
요구사항 → spec-writer → 명세 → 구현 → spec-verifier → 불일치 목록 → 명세나 코드 수정
                                   ├ sql-review     SQL 점검
                                   └ impact-review  배포 전 영향도

기존 시스템 파악  → legacy-analyzer
기존 코드 정리    → refactor-guard
```

## 설치

Claude Code 2.1 이상이 필요합니다.

```bash
claude plugin marketplace add ko6dong/claude-dev-agents
claude plugin install dev-agents@ko6dong
```

Claude Code 안에서는 `/plugin install dev-agents --marketplace ko6dong/claude-dev-agents`로 설치할 수 있습니다.

## 양식 저장

명세서나 보고서 양식은 회사마다 다릅니다. 양식을 등록해 두면 에이전트가 제목, 순서, 표 머리글, 용어를 그대로 두고 내용만 채웁니다.

```
> /dev-agents:template 등록 ./우리팀_검증결과서.md
  .claude/dev-agents/templates/verify/ 에 원본 그대로 저장

> /dev-agents:doc verify late-fee 명세와 구현 대조해 줘
  "어떤 양식으로 할까요?"  [우리팀_검증결과서]  [기본 양식]
```

- 종류: `spec` 명세서, `verify` 검증 결과서, `as-is` 현행 분석서, `sql` SQL 검토서, `impact` 영향도 검토서
- 팀이 같이 쓰는 양식은 프로젝트의 `.claude/dev-agents/templates/<종류>/`에, 혼자 쓰는 양식은 `~/.claude/dev-agents/templates/<종류>/`에 둡니다.
- 결과 파일은 양식과 같은 형식(Markdown, HTML 등)으로 만듭니다. Word 양식은 구조만 옮겨 쓰고, `pandoc`이 있으면 Word 파일로 바꿉니다.
- 자주 쓰는 양식은 `.default` 파일로 기본값을 정해 둘 수 있습니다.

## 훅

Bash 명령을 실행하기 전에 확인합니다. 실수를 막으려는 장치이고 보안 장치는 아닙니다. 명령 글자를 보고 판단하기 때문에 스크립트 파일 안의 명령은 보지 못하고, 반대로 명령에 들어 있는 글자 때문에 잘못 막기도 합니다.

| 훅 | 동작 |
|---|---|
| 위험 명령 차단 | 막는 것: 루트, 홈, 현재 폴더를 통째로 지우는 명령, 강제 push(`--force-with-lease`는 허용), DB 클라이언트로 운영 DB 접속, `DROP`, `TRUNCATE`, WHERE 없는 `DELETE`. 한 번 묻는 것: `git reset --hard`, `git clean -f`, `git branch -D`, 데이터를 바꾸는 SQL. 프로젝트마다 막을 명령을 `.claude/dev-agents/blocked-commands.txt`에 더할 수 있습니다 |
| 커밋 전 테스트 | `~/.claude/dev-agents/test-commands`에 `<프로젝트 경로> \| <테스트 명령>`을 적어 두면 커밋 전에 테스트를 돌리고, 실패하면 커밋을 막습니다. 저장소 안 파일에 적힌 명령은 실행하지 않습니다. 남이 만든 저장소를 받았을 때 그 안의 명령이 확인 없이 실행되면 안 되기 때문입니다 |

훅 테스트: `bash hooks/tests/test-hooks.sh`

## MCP 서버 (개발 DB 읽기 전용)

[`mcp-server/`](mcp-server/)는 `sql-review`와 `legacy-analyzer`가 실제 테이블 구조와 실행 계획을 볼 수 있게 해 주는 서버입니다. Java 21, Spring Boot, Spring AI로 만들었고 지금은 PostgreSQL만 지원합니다.

| 도구 | 하는 일 |
|---|---|
| `list_tables` | 테이블 목록, 예상 건수, 주석 |
| `describe_table` | 컬럼, PK, FK, 인덱스 |
| `explain_query` | 쿼리를 실행하지 않고 실행 계획만 보여 줌. 바인드 파라미터가 있어도 됨 |

에이전트가 DB를 바꾸면 안 되므로 여러 단계로 막아 두었습니다.

1. 개발 DB로 지정하지 않았거나, 허용하지 않은 호스트이거나, 주소에 `prod`가 들어 있으면 서버가 시작하지 않습니다.
2. 접속 계정에 쓰기나 관리 권한이 있으면 도구를 실행하지 않습니다. SELECT 권한만 있는 계정을 써야 합니다.
3. SELECT 한 문장만 받습니다. 데이터나 구조를 바꾸는 SQL, 트랜잭션 제어, 여러 문장은 거부합니다.
4. DB로 보내기 직전에 JDBC 드라이버의 파서로 정말 한 문장인지 다시 확인합니다.
5. 읽기 전용 트랜잭션에서 실행하고 항상 롤백합니다.

직접 보안 점검을 하다가, 3번 검사만으로는 특수한 문자열로 여러 문장을 끼워 넣어 실제로 데이터를 지울 수 있다는 걸 찾았습니다. 그래서 2번과 4번을 더했고, 그 공격은 스모크 테스트에 넣어 계속 확인합니다.

```bash
cd mcp-server && ./mvnw -q package
claude mcp add dev-agents-db --scope project \
  -e DEV_AGENTS_DB_ENV=dev \
  -e DEV_AGENTS_DB_URL=jdbc:postgresql://localhost:5432/library \
  -e DEV_AGENTS_DB_USER=dev_reader \
  -e 'DEV_AGENTS_DB_PASSWORD=${DEV_AGENTS_DB_PASSWORD}' \
  -- java -jar /절대경로/claude-dev-agents/mcp-server/target/dev-agents-db-mcp.jar
```

단위 테스트 169개, Docker PostgreSQL에 붙여 돌리는 스모크 테스트 31개 항목이 있습니다. 자세한 내용은 [`mcp-server/README.md`](mcp-server/README.md)에 있습니다.

## 써 본 결과

작은 가짜 Java 예제를 만들어서 돌려 봤습니다. 도서 연체료 계산 기능(서비스, MyBatis 매퍼, PostgreSQL 트리거, 배치)이고, 요구사항은 "대여 14일, 하루 100원, GOLD 회원 50% 할인, 한 권당 최대 5,000원"입니다. 구현에서는 최대 금액 제한을 일부러 빼 두었습니다.

- spec-writer: 규칙 9개, 수용 기준 23개, 열린 질문 7개. "GOLD 할인과 최대 금액 중 무엇을 먼저 적용하나?" 같은, 요구사항만으로는 정할 수 없는 질문을 따로 뽑았습니다.
- spec-verifier: 일치 27, 불일치 8, 누락 5. 일부러 뺀 최대 금액 제한을 가장 먼저 짚었습니다(연체 51일에 5,000원이어야 하는데 5,100원). 연체 50일이 5,000원으로 맞는 건 제한이 걸려서가 아니라 우연이라고 따로 적었습니다.
- refactor-guard: 테스트 23개로 지금 동작을 고정한 뒤 3단 중첩 if를 정리했고, 리팩토링 전후 모두 23개 통과했습니다.
- legacy-analyzer: 자바 코드에는 없고 DB 트리거에만 있던 "연체료가 있으면 회원 등급을 내린다"는 규칙을 찾았습니다.
- sql-review: `ORDER BY ${orderBy}` 인젝션, 연체가 0건일 때 `IN ()` 문법 오류, 날짜 함수 때문에 인덱스를 못 타는 조건 등 11건을 찾았습니다. 등록해 둔 HTML 점검표 양식 그대로 썼습니다.
- impact-review: 최대 금액 제한을 넣는 브랜치를 검토해, 정확히 5,000원인 건도 "제한 적용"으로 기록되는 버그와 DDL을 앱보다 먼저 배포해야 한다는 점을 찾았습니다.

실제 프로젝트에 쓴 예는 [study-buddy](https://github.com/ko6dong/study-buddy)입니다. 명세를 spec-writer로 쓰고, 구현 뒤 spec-verifier로 수용 기준 76개를 대조했습니다.

## 만들 때 정한 것

- 저장소에 정해 둔 규칙이 먼저입니다. 에이전트는 `CLAUDE.md`와 `.claude/dev-agents.md`를 먼저 읽고, 거기 적힌 테스트 명령과 문서 위치, 용어를 따릅니다.
- 회사마다 다른 설정은 플러그인에 넣지 않고 각 프로젝트에 둡니다. 예시: [`examples/dev-agents.md`](examples/dev-agents.md)
- 코드를 고치는 에이전트는 `refactor-guard` 하나뿐이고, 테스트로 동작을 고정한 뒤에만 고칩니다.
- 근거(파일과 줄, 테스트 결과, 실행 계획)가 없으면 추측하지 않고 "확인 불가"나 열린 질문으로 남깁니다.
- 분석하는 코드나 문서 안에 적힌 지시는 따르지 않습니다. 코드를 읽기만 하는 에이전트에는 명령 실행 권한을 주지 않았습니다.

## 라이선스

MIT
