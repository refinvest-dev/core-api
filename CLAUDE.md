# Claude Code 진입점

@AGENTS.md

## Claude Code 전용 보충

위 `AGENTS.md`가 Codex와 공유하는 단일 정본이다. 규칙·읽기 순서는 `AGENTS.md`·`docs/`·`engineering/`에만 쓰고
이 파일이나 `.claude/`에 복제하지 않는다. 이 파일은 Claude Code의 도구 차이만 다룬다. 프로젝트 사실·결정은
Codex가 읽지 못하는 auto memory가 아니라 저장소 문서에 기록한다.

### 문서 탐색

- `docs/AI_AGENT.md`는 자동으로 불러오지 않는다(Codex와 같은 동작). 1절 순서대로 필요한 절만 읽는다.
- `docs/README.md`에 나열된 `docs/` 문서와 `openapi/`는 context snapshot이다. 수정하지 않고 `../../context`에서 바꾼다.
  snapshot 안의 일부 상대 링크(특히 `docs/AI_AGENT.md`)는 context 경로 기준이라 Core에서 끊겨 있다.
- Trading Review 중계 기록은 `engineering/README.md`에서 고른다. 여러 기록을 대조하는 넓은 탐색은 Explore subagent에 맡긴다.
- sibling checkout(`../../context`, `../../integration`, `../../trading-review-api/trading-review-api`)은 읽기만 한다.
  작업 트리의 `/context/`는 로컬 편의 checkout이며 정본 경로로 쓰지 않는다.

### 공용 절차(skill)

`.agents/skills/<name>/SKILL.md`가 Codex와 공유하는 절차 정본이고 `.claude/skills/<name>/`은 같은 이름의 얇은 진입점이다.

- `/verify-change`: CI와 같은 Gradle 모듈 경계·테스트·bootJar와 문서 링크 검사를 실행하고 통과/실패/미실행을 구분해 보고한다.
- `/project-status`: 최근 merge와 엔지니어링 기록으로 Core 진행 상황과 잔여 gate를 요약한다.

### Windows 셸

- Gradle은 `.\gradlew.bat`(PowerShell) 또는 `./gradlew`(Bash)로 실행한다. 전체 테스트는 오래 걸리므로 background로 실행한다.
- 문서는 BOM 없는 UTF-8이다. Windows PowerShell 5.1의 `Get-Content`/`Set-Content` 기본값은 한국어를 깨뜨린다.
  읽기·검색은 Read/Grep 도구나 Bash를 쓰고, PowerShell로 쓰면 `-Encoding utf8`을 명시한다.
- 작업 트리는 CRLF, index는 LF다(`core.autocrlf=true`). 줄끝만 바뀐 diff를 만들지 않는다.
