# dev-agents 프로젝트 설정 (예시)

이 파일을 프로젝트의 `.claude/dev-agents.md`로 복사해서 팀 규칙에 맞게 고친다.
에이전트는 이 파일과 `CLAUDE.md`를 먼저 읽고, 여기 적힌 내용을 기본값보다 우선한다.
회사 전용 내용(사내 용어, 템플릿, 경로)은 플러그인이 아니라 이 파일에만 둔다.

## 명세
- 저장 위치: `docs/specs/<기능-이름>.md`
- 오류 응답 형식: `{ "code": "...", "message": "..." }`
- API 경로 규칙: `/api/v1/<복수형-리소스>`

## 테스트
- 실행 명령: `./gradlew test --tests '<클래스>'`
- 프레임워크: JUnit 5 + AssertJ
- 위치: `src/test/java/` 아래, 대상 클래스와 같은 패키지

## 금지
- 운영 DB 접속 정보를 코드·문서에 쓰지 않는다.
- 공통 모듈(`common/`)의 공개 시그니처는 바꾸지 않는다.

## 함께 두는 파일 (모두 선택)

```
.claude/
├── dev-agents.md                   # 이 파일
└── dev-agents/
    ├── templates/                  # 문서 양식 (/dev-agents:template 으로 등록)
    │   ├── spec/  verify/  as-is/  sql/  impact/
    │   └── sql/.default            # 기본 양식 파일 이름 한 줄
    ├── test-command                # 커밋 전 테스트 명령 "제안" (자동 실행 안 함. 실행하려면 각자 ~/.claude/dev-agents/test-commands 에 직접 등록)
    └── blocked-commands.txt        # 추가로 막을 명령 패턴 (확장 정규식, 한 줄에 하나)
```
