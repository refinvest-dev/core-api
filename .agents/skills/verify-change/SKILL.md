---
name: verify-change
description: core-api 변경을 마무리하거나 커밋·PR 전에 CI와 같은 Gradle 모듈 경계 검사·테스트·bootJar, PostgreSQL 결과 gate, context snapshot·계약 동기화, 문서 링크 검사를 실행하고 통과·실패·미실행을 구분해 보고한다.
---

# 변경 검증

CI 정본은 `.github/workflows/verify.yml`이다. 이 문서와 다르면 workflow를 따른다.

## 1. 범위 확인

```sh
git status --short
git diff --stat origin/main...HEAD
```

## 2. Kotlin/Gradle 변경

```sh
./gradlew verifyAggregateModuleBoundaries cleanTest test :app:bootJar --continue --console=plain
# Windows PowerShell: .\gradlew.bat ...
python -B -m unittest discover -s scripts -p test_verify_test_results.py
python -B scripts/verify-test-results.py --require-postgres
```

- 변경 모듈로 좁힐 때는 `:<feature>:<layer>:test`를 쓰되 마지막에 위 전체 명령 실행 여부를 보고한다.
- PostgreSQL 테스트는 `CORE_SCHEMA`·`BACKTEST`·`AUTH`·`STRATEGY`·`MEMBER_SUBSCRIPTION`·`TRADING_REVIEW`의
  `*_TEST_JDBC_URL`/`*_TEST_DB_USER`/`*_TEST_DB_PASSWORD`가 loopback `refinvest_integration`을 가리킬 때만 실행한다.
  없으면 `--require-postgres` gate가 실패하므로 "미실행(DB 없음)"으로 보고한다. 사용자 데이터 DB를 지정하지 않는다.

## 3. 계약·snapshot

- `docs/` snapshot을 갱신했다면 PowerShell에서 `.\scripts\verify-context-doc-sync.ps1`.
- Core↔Compute 호출·OpenAPI snapshot 영향이 있으면 `..\..\integration\scripts\verify-contract-sync.ps1`.

## 4. 문서 링크

```sh
python -B scripts/check-doc-links.py --changed
python -B scripts/check-doc-links.py --exclude "docs/AI_AGENT.md" --exclude "docs/TRADING_*" --exclude "docs/*/*"   # 전체(동기화 snapshot 제외)
```

snapshot의 끊긴 링크는 Core에서 고치지 않고 context 전파 문제로 보고한다.

## 5. 보고

명령마다 통과·실패(핵심 출력)·미실행(이유)을 구분한다. 실행하지 않은 명령을 통과로 쓰지 않으며 격리 테스트를
실제 서비스·운영 수용으로 표현하지 않는다.
