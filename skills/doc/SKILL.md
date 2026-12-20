---
description: 저장해 둔 양식 중 하나를 골라 문서를 만든다. "어떤 양식으로 할까요?"라고 먼저 묻고, 고른 양식으로 해당 에이전트(spec-writer, spec-verifier, legacy-analyzer, sql-review, impact-review)를 실행한다. "명세서 써 줘", "검증 보고서 만들어 줘", "영향도 검토서 작성해 줘"처럼 문서를 요청받았을 때 사용한다.
argument-hint: "<spec|verify|as-is|sql|impact> <대상이나 요구사항>"
---

# 양식을 골라 문서 만들기

요청: $ARGUMENTS

## 1. 문서 종류 정하기
요청에서 종류를 정한다. `spec`, `verify`, `as-is`, `sql`, `impact` 중 하나다. 애매하면 묻는다.

| 종류 | 에이전트 |
|---|---|
| spec | `dev-agents:spec-writer` |
| verify | `dev-agents:spec-verifier` |
| as-is | `dev-agents:legacy-analyzer` |
| sql | `dev-agents:sql-review` |
| impact | `dev-agents:impact-review` |

## 2. 양식 고르기 ("어떤 양식으로 할까요?")
1. 다음 두 곳에서 그 종류의 양식을 찾는다.
   - `<저장소 루트>/.claude/dev-agents/templates/<종류>/`
   - `~/.claude/dev-agents/templates/<종류>/`
   - `.outline.md` 파일과 `.default` 파일은 양식 목록에 따로 세지 않는다.
2. 사용자가 요청에서 양식을 이미 정했으면 그것을 쓴다.
3. 아니면 AskUserQuestion으로 **"어떤 양식으로 할까요?"** 라고 묻는다.
   - 선택지: 저장된 양식들(이름 + 형식 + 위치), 그리고 "기본 양식 (Markdown)".
   - `.default`로 지정된 양식이 있으면 맨 앞에 두고 "(기본)"을 붙인다.
   - 저장된 양식이 하나도 없으면 묻지 않고 기본 양식으로 진행하고, `/dev-agents:template`으로 양식을 등록할 수 있다고 한 줄 알려 준다.
4. 출력 형식은 양식 형식을 따른다.
   - 텍스트 양식(.md .html .txt .csv .adoc .xml): 같은 확장자로 만든다.
   - Office 양식(.docx 등): 에이전트는 `<이름>.outline.md` 구조대로 Markdown을 만든다. 그다음 `pandoc`이 설치돼 있으면 `pandoc <결과>.md -o <결과>.docx --reference-doc=<원본 양식>`으로 변환한다. 없으면 HTML로 만들어 Word에서 열 수 있게 하고, 그렇게 했다고 알려 준다.

## 3. 에이전트 실행
해당 에이전트에 다음을 넘긴다.
- 원래 요청 내용
- `양식: <양식 파일 절대 경로>` (Office 양식이면 outline 경로)
- `출력 형식: <확장자>`
- 저장 위치를 사용자가 정했으면 그 경로

## 4. 마무리
- Office 변환이 필요하면 2-4대로 변환한다.
- 만든 파일 경로와 에이전트 보고 요약을 전한다.
