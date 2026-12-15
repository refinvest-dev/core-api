---
paths:
  - "docs/**"
  - "openapi/**"
---

# context snapshot을 다룰 때

`docs/README.md`에 나열된 문서와 `openapi/`는 context에서 동기화되는 snapshot이다(AGENTS.md 1절).
이 저장소에서 직접 수정하지 않고 `../../context`에서 바꾼 뒤 동기화한다. Core 소유 로컬 문서는 `docs/README.md`와
`docs/GIT_WORKFLOW.md`뿐이다. snapshot 갱신 후 `scripts/verify-context-doc-sync.ps1`을 실행한다.
