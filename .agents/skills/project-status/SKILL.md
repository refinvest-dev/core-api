---
name: project-status
description: core-api의 최근 merge, engineering/ 기록 지도, 리팩토링 계획으로 Core 진행 상황(구현·격리 검증·실제 수용·운영 잔여)을 요약하고 문서 drift를 찾는다. 진행 상황 질문이나 다음 작업 범위를 고르기 전에 사용한다.
---

# 진행 상황 파악

## 1. git 증거

```sh
git fetch -q origin
git log origin/main --merges --date=short --format='%ad %s' -25
git status --short
```

## 2. 기록

- `engineering/README.md`: Trading Review 중계·전환·리팩토링 기록 지도
- `engineering/REFACTORING_PLAN.md`: 아키텍처 리팩토링 단계·완료 기준
- 제품 채택 여부는 `../../context/AGENTS.md`의 정책 색인과 `docs/DECISIONS.md` snapshot으로 확인한다.

## 3. drift 점검

- 최근 merge된 기능의 기록이 `engineering/README.md`에 연결돼 있는지 확인한다.
- `docs/` snapshot이 context 최신과 다르면 `automation/context-snapshots` PR 여부를 확인한다.

## 4. 보고 형식

| 기능 | Core 구현(격리) | Boot/Main 선택 | 실제 수용(E2E) | 남은 gate/운영 | 근거 |
|---|---|---|---|---|---|

설계·격리 구현·실제 수용·운영 인계를 섞지 않는다. 범위 확대는 사용자가 정한다.
