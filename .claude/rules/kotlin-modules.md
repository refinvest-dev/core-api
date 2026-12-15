---
paths:
  - "**/*.kt"
  - "**/*.kts"
---

# Kotlin·Gradle 코드를 다룰 때

규칙 본문은 AGENTS.md 2~8절과 아래 문서에 있다. 여기에 규칙을 복제하지 않는다.

- 모듈 구성·의존 방향: AGENTS.md 2·3절, `docs/ARCHITECTURE.md`
- 리팩토링 순서·회귀 시나리오: `engineering/REFACTORING_PLAN.md`
- Aggregate·저장·Mapper: AGENTS.md 5·8절, `docs/DOMAIN.md`
- Gradle convention: AGENTS.md 6절, `build-logic/`, `gradle/libs.versions.toml`
- Trading Review 중계 코드: AGENTS.md 9절과 `engineering/README.md`의 해당 기록
- 편집 후 `/verify-change`(`verifyAggregateModuleBoundaries`·대상 모듈 테스트)
