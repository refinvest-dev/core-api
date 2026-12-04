# Import Artifact 업로드의 Core Member 권위

[Context ADR-095](https://github.com/refinvest-dev/context/blob/7763432eb8d87cd944ed52d6998b9b5948caae85/docs/TRADING_REVIEW_IMPORT_ARTIFACT_UPLOAD_POLICY.md)의
업로드 전용 위임 발급기와 Member Authority를 Core Auth에 추가했다. [Go 등록 Tx](https://github.com/refinvest-dev/trading-review-api/pull/167)의
Member 잠금이 사용할 Auth 소유 SQL을 같은 변경에 둔다.

## 위임과 본문 전 권위

- `IssueImportArtifactUploadDelegationUseCase`는 인증 principal의 Member를 사용한다.
  서명은 기존 RS256 profile을 따르며 `aud=refinvest:trading-review:import:v1`,
  `scope=trading-review:import:upload`, `act.sub=core-api`와 60초 TTL을 사용한다.
- 기존 Member Authority POST는 현재 Member·caller·issuer/kid/jti와 별도의
  `import_artifact_upload_allowed`를 확인한다. 생성·단건·목록은 각자 기존 grant를 사용한다.
  승인 응답은 원 위임의 hash·identity·scope와 Member revision을 돌려준다.
- 새 권위 schema는 기본 거부 컬럼을 갖는다. 기존 설치는
  [컬럼 설치 후보](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-artifact-upload-permission-candidate.sql)를
  검토 후 명시 적용한다. 컬럼이 없으면 업로드 권위를 확인할 수 없는 오류로 처리하며,
  다른 scope는 기존 조회를 사용한다.

## 최종 등록용 Member 잠금

[Auth 소유 함수](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-artifact-upload-candidate.sql)는
`lock_trading_import_upload_member(bigint,bigint)`을 제공한다. 현재 차단이면 `FALSE`,
허용과 승인 revision이 일치하면 `TRUE`, Member 행 부재·revision 불일치·잘못된 인자에는 `NULL`을 반환한다.
Member 행의 `FOR SHARE` 잠금은 호출한 Go의 실제 PostgreSQL Tx가 끝날 때까지 유지된다.
caller·key·jti 상태는 요청 초기에 확인하며 이 SQL의 커밋 보장은 Member 행에 적용한다.

함수는 검토된 Auth schema의 테이블로 정의하고 `PUBLIC`의 EXECUTE를 회수한다.
설치 시 동일 트랜잭션에서 승인된 Go role에 필요한 schema USAGE와 함수 EXECUTE를 부여한다.
Go role에 Auth 테이블의 직접 읽기·변경 권한을 부여할 필요는 없다. Core와 Go는 같은 primary를 사용한다.
컬럼과 함수는 검토 후 명시 적용 대상으로 둔다.

## 수용 범위

[권위 통합 테스트](../app/src/test/kotlin/com/refinvest/PostgresMemberAuthorityTest.kt)는 격리 PostgreSQL과
실제 서명 위임으로 기본 거부, 기존 schema 확장, Import scope 분리, HTTP 승인 응답을 확인한다.
동일 SQL로 Member 변경과 등록이 먼저 잠근 두 순서 및 Go 역할의 실행 권한 경계를 확인한다.
Go multipart 처리, Core 공개 POST의 JWT Cookie·CSRF와 원문 중계, 실제 Core→Go→Core 실행,
운영 schema·role·grant 적용은 다음 연결 단계다.
