# Claude Code 개발 환경

Codex와 같은 작업 방식을 Claude Code에서 쓰기 위한 설정이다. 두 도구는 `AGENTS.md`를 공통 규칙으로 공유한다.

| 위치 | 역할 |
| --- | --- |
| [CLAUDE.md](../CLAUDE.md) | Claude Code가 시작할 때 읽는 지침. `@AGENTS.md`를 가져오고 명령어, 코드 규약, 위임 규칙을 더함 |
| `.claude/agents/` | 서브에이전트 5개: `backend`, `frontend`, `photo-pipeline`, `qa`, `reviewer`. `qa`와 `reviewer`는 편집 도구가 없음 |
| `.claude/skills/` | `visitlog-feature`(기능 구현 절차), `visitlog-verify`(검증 절차). 스킬 이름으로 호출 |
| `.claude/settings.json` | 빌드·테스트·읽기 Git 명령 허용, `.env` 읽기와 강제 푸시·`reset --hard`·볼륨 삭제 차단 |
| `.claude/check_claude.py` | 위 설정의 구조 검사 |
| [진행 현황](status.md) | 에이전트가 가장 먼저 확인할 현재 상태와 다음 단계 |

## 사용 방법

저장소 루트에서 `claude`를 실행한다. 설정을 바꾼 뒤에는 새 세션을 연다. 서브에이전트 목록은 `/agents`에서 확인한다.

개인 설정은 `CLAUDE.local.md`와 `.claude/settings.local.json`에 둔다. 둘 다 Git에서 제외된다.

## Codex와의 관계

- 규칙은 `AGENTS.md`에만 쓴다. `CLAUDE.md`에 복사하지 않는다.
- 역할 정의는 `.codex/agents/*.toml`과 `.claude/agents/*.md`에 있다. 역할을 바꾸면 양쪽을 함께 고친다.
- 검사: `python3 .codex/check_harness.py && python3 .claude/check_claude.py`

## 요청 예시

> `docs/status.md`와 `docs/features.md`를 읽고 홈에 이날의 추억(작년 같은 날 기록)을 추가해. 먼저 API 계약을 `docs/data-api.md`에 정하고 `backend`와 `frontend`에 나눠 맡겨. 통합 뒤 `visitlog-verify`로 기록 없는 해, 다른 사용자 기록 제외, 390px 화면을 확인하고 `docs/status.md`를 갱신해.
