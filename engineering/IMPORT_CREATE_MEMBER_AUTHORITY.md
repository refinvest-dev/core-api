# CreateImportSession Core Auth 위임과 Member 잠금

[Context ADR-091](https://github.com/refinvest-dev/context/blob/dc707952681311a914a1cc5198b8bbd9cc81f01a/docs/TRADING_REVIEW_CREATE_IMPORT_HTTP_POLICY.md)의 생성 전용 권위를 Core Auth에 연결한다. Go의 [동일 Tx 검증과 커밋 후 조회](https://github.com/refinvest-dev/trading-review-api/pull/148)가 이 권위 응답과 SQL 함수를 소비한다.

## 발급과 현재 권위

- 발급기는 인증된 Member에 대해 `aud=refinvest:trading-review:import:v1`, `scope=trading-review:import:create`, `act.sub=core-api`의 RS256 위임을 생성한다. 기존 시간·키·jti 검증을 재사용한다.
- 기존 권위 POST는 Import 생성에서 `import_create_allowed`와 현재 Member·caller·key·jti 상태를 확인한다. 승인 응답에는 원 위임에 결속된 audience/scope와 Member revision을 담는다.
- `setImportCreateAllowed`는 `core-api`에 대한 허용을 Core primary의 caller revision CAS로 갱신한다. 기존 설치에는 [권한 컬럼 설치 SQL](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-create-permission-candidate.sql)을 적용한다. 새 컬럼은 기본 거부이며, 설치 전 Import 권위 요청은 안전한 일시 장애로 처리한다.

## SQL 설치와 Go 실행 권한

- Auth가 소유한 [잠금 SQL](../auth/adapter/persistence/src/main/resources/sql/member-authority-import-create-candidate.sql)은 `lock_trading_import_create_member(bigint,bigint)`를 만든다. 허용 상태와 승인 revision이 일치하면 `TRUE`, 현재 차단이면 `FALSE`, 행 부재 또는 허용 revision 변경이면 `NULL`이다. `FOR SHARE` 잠금은 호출한 Go Tx가 끝날 때 해제된다.
- Auth 설치자는 검토된 `auth_member_access` 관계를 가리키는 신뢰된 schema에서 함수 정의를 적용한다. 함수 생성과 같은 설치 Tx에서 `PUBLIC` 실행 권한을 회수하고 승인한 Go 역할에 schema `USAGE`와 그 함수의 `EXECUTE`를 부여한다. 역할 설치 절차는 [Account 잠금의 역할 경계](ACCOUNT_CREATE_MEMBER_FENCE.md#설치와-역할)를 따른다. Core와 Go는 같은 PostgreSQL primary를 사용한다.

## 검증과 인계 조건

Core authority HTTP 응답의 전용 scope·token hash·Member revision, default deny와 구 schema 업그레이드, Book 권한과의 분리를 검증했다. 격리 PostgreSQL에서 두 커밋 순서와 새 revision을 관찰하고, 테스트 Go 역할의 함수 실행 권한과 Auth 테이블 권한 부재를 확인했다.

레거시 원 키 수용은 [Go 인계 재고 절차](https://github.com/refinvest-dev/trading-review-api/blob/ee709115f31fdc031c804c1c399c9138370235ea/docs/design/import-pin-legacy-inventory.md)를 따른다. 로컬 integration `public`에는 세션과 생성 매핑이 각각 111건 있었으며 집계에서 owner·parent·매핑 오류가 없었다. 원 키 재호출 수용에는 실제 인계 DB에서 행별 producer·원 pin·원 fingerprint와 요청 증거가 필요하다. 운영에 적용할 역할과 schema, 공개 POST 중계와 실제 Core·Go 권위 왕복은 후속이다.
