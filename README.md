# claude-dev-agents

실무에서 매일 쓰는 Claude Code 에이전트 모음입니다. Claude Code **플러그인**(`dev-agents`)으로 설치해서 씁니다.

## 왜 만들었나

AI에게 "이 기능 만들어 줘"라고 바로 시키면 빨리 만들긴 하지만, 무엇을 만들기로 했는지가 어디에도 남지 않습니다. 리뷰할 기준도 없고, 리팩토링하다 동작이 바뀌어도 알아차리기 어렵습니다.

그래서 **명세 우선 개발(SDD, Spec-Driven Development)** 흐름을 에이전트로 나눴습니다. 사람이 판단할 지점(명세 확정, 불일치 처리)은 사람이 하고, 반복 작업(명세 초안, 대조, 고정 테스트)은 에이전트가 합니다.

## 흐름

```
요구사항 ──▶ spec-writer ──▶ 명세(docs/specs/*.md) ──▶ 구현(사람 + Claude) ──▶ spec-verifier ──▶ 불일치 목록
                                  ▲                                                   │
                                  └──────────────── 명세 또는 코드 수정 ◀───────────────┘

기존 코드 정리 ──▶ refactor-guard: 현재 동작 고정 테스트 → 리팩토링 → 같은 테스트로 검증
```

| 에이전트 | 하는 일 | 코드 수정 |
|---|---|---|
| `spec-writer` | 요구사항 → API, 데이터 모델, 비즈니스 규칙(R1..), 수용 기준(AC1..), 열린 질문 | 안 함 (명세 파일만 작성) |
| `spec-verifier` | 구현과 명세를 항목별로 대조해 일치/불일치/누락/명세 외/확인 불가로 판정 | 안 함 (보고만) |
| `refactor-guard` | 특성화 테스트로 현재 동작 고정 → 리팩토링 → 같은 테스트 재실행 | 함 (테스트 추가 + 리팩토링) |

## 설치

Claude Code 2.1 이상이 필요합니다.

```bash
# GitHub에서 바로
claude plugin marketplace add ko6dong/claude-dev-agents
claude plugin install dev-agents@ko6dong

# 또는 클론한 폴더에서
git clone https://github.com/ko6dong/claude-dev-agents.git
claude plugin marketplace add ./claude-dev-agents
claude plugin install dev-agents@ko6dong
```

Claude Code 안에서는 `/plugin install dev-agents --marketplace ko6dong/claude-dev-agents` 로도 설치할 수 있습니다. 설치 확인은 `claude plugin details dev-agents` 로 합니다.

설치 후 에이전트 이름은 `dev-agents:spec-writer`, `dev-agents:spec-verifier`, `dev-agents:refactor-guard` 입니다.

## 사용 예

아래 결과는 직접 만든 아주 작은 Java 예제(도서 연체료 계산, 빌드 도구 없이 `javac` + 자체 테스트 러너)에 세 에이전트를 실제로 돌려 본 것입니다.

요구사항(5줄)은 이렇습니다: 대여 14일, 연체 하루 100원, GOLD 회원 50% 할인, 한 권당 최대 5,000원, 재반납은 오류. 구현에는 **5,000원 상한을 일부러 빼 두었습니다.**

### 1. spec-writer: 요구사항 → 명세

```
> dev-agents:spec-writer 에이전트로 requirements.md 명세를 써 줘
```

- `docs/specs/late-fee.md` 생성: 규칙 9개(R1~R9), 수용 기준 23개(AC1~AC23, Given/When/Then)
- 요구사항에 없는 것은 `가정:`으로 표시하고 열린 질문 7개로 올림
  - 예: "GOLD 할인과 5,000원 상한 중 무엇을 먼저 적용하나? (할인 먼저면 GOLD도 최대 5,000원, 상한 먼저면 최대 2,500원)"
  - 예: "반납일이 대여일보다 앞서면 오류인가? 현재 코드는 0원으로 반납 처리함"
- 기존 코드(`LateFeeService.returnBook`)의 시그니처와 예외 메시지를 그대로 명세의 API로 삼음

### 2. spec-verifier: 구현 ↔ 명세 대조

```
> dev-agents:spec-verifier 로 docs/specs/late-fee.md 와 구현을 대조해 줘
```

```
요약: 일치 27 / 불일치 8 / 누락 5 / 명세 외 1 / 확인 불가 0

| R5   | 한 건당 상한 5,000원 | 누락   | -                 | min(할인 후 금액, 5000) | 상한 코드 없음               |
| AC11 | BASIC 연체 51일      | 불일치 | LateFeeService:21 | 5,000                  | 5,100                        |
| AC20 | 반납일 < 대여일      | 불일치 | LateFeeService:14 | 예외, returnedAt 유지   | 0원 반환, 잘못된 반납일 기록 |

권장 조치: 1. [돈] 상한 미구현  2. [데이터 정합성] 반납일 검증 없음  3. [오류 처리] null 입력 시 NPE
```

- 일부러 뺀 상한을 심각도 1순위로 잡음. AC10(연체 50일 = 5,000원)은 "상한이 걸린 게 아니라 우연히 맞은 것"이라고 따로 표시함
- 수용 기준마다 테스트가 있는지도 확인해 "AC1~AC23 테스트 없음"을 보고함
- 덤으로 발견: 처음 샌드박스의 테스트 스크립트가 `rm -rf out`을 실행해서, 검증 에이전트가 "삭제 명령은 실행하지 않는다" 규칙에 따라 테스트 실행 대신 코드 판독으로만 판정함 (스크립트에서 삭제를 뺀 뒤 해결)

### 3. refactor-guard: 고정 → 리팩토링 → 검증

```
> dev-agents:refactor-guard 로 LateFeeService.returnBook 의 중첩 if 를 정리해 줘
```

- 1단계: 특성화 테스트 23개 작성 (경계 13/14/15일, GOLD/BASIC/null/알 수 없는 등급, 재반납, null 입력). 리팩토링 전 **23/23 통과**
- 2단계: 3단 중첩 if → `calculateFee` / `overdueDays` / `isGold` 추출, 매직 넘버 상수화, 중복 분기 제거. 공개 시그니처와 검사 순서는 유지
- 3단계: 같은 테스트로 **23/23 통과**
- 버그 의심 동작(상한 없음, 반납일 역전, null 입력 시 NPE)은 **고치지 않고** `// 현재 동작 고정: 버그 의심` 주석과 함께 보고. 버그 수정은 명세의 열린 질문이 정해진 뒤 별도 작업으로 하라고 권함

## 설계 원칙

1. **저장소 규칙이 에이전트 기본값보다 우선합니다.** 모든 에이전트는 작업 전에 저장소의 `CLAUDE.md`와 `.claude/dev-agents.md`를 읽고, 거기 적힌 테스트 명령·명세 위치·네이밍 규칙을 따릅니다. 에이전트 안의 내용은 그 파일이 없을 때 쓰는 기본값일 뿐입니다.
2. **회사 전용 설정은 플러그인에 넣지 않습니다.** 사내 용어, 명세 템플릿, 경로, 금지 사항은 각 프로젝트 폴더의 `.claude/dev-agents.md`에 둡니다. 플러그인은 어느 회사에서나 그대로 쓸 수 있게 일반적인 내용만 담습니다. 예시: [`examples/dev-agents.md`](examples/dev-agents.md)
3. **역할마다 권한을 좁힙니다.** 명세를 쓰고 검증하는 에이전트는 구현 코드를 고치지 않습니다. 코드를 바꾸는 건 `refactor-guard`뿐이고, 그것도 테스트로 동작을 고정한 뒤에만 합니다.
4. **추측하지 않습니다.** 요구사항에 없는 건 `가정:`과 "열린 질문"으로 드러내고, 근거가 없으면 `확인 불가`로 남깁니다.

## 로드맵

아직 구현하지 않았고, 실무에서 필요했던 순서대로 추가할 예정입니다.

- [ ] `legacy-analyzer`: 기존 코드·SQL·트리거 흐름을 추적해 As-Is 분석 문서 작성
- [ ] `sql-review`: 실행 계획, 인덱스 사용, 바인드 파라미터 개수 한도, 대량 처리(배치·페이징) 점검
- [ ] `impact-review`: 배포 전 영향도 검토서 (변경 파일 → 호출 경로 → 영향받는 화면·배치·테이블)
- [ ] 훅: 커밋 전 테스트 실행, 위험 명령(운영 DB 접속, `DROP`/`TRUNCATE`, 강제 push 등) 차단
- [ ] Spring Boot(+ Spring AI) 기반 MCP 서버: DB 스키마·실행 계획을 **읽기 전용**으로 조회, **개발 DB에만** 연결

## 라이선스

MIT
