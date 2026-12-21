# Codex 개발 환경

## 저장소에서 제공하는 설정

| 위치 | 역할 |
| --- | --- |
| [AGENTS.md](../AGENTS.md) | 에이전트가 시작할 때 읽는 프로젝트 지침 |
| [codex.md](../codex.md) | 역할 배정, 파일 소유권, 검증, 작업 인수인계 |
| [프로젝트 설정](../.codex/config.toml) | 서브에이전트 동시 실행 최대 3개, VisitLog 플러그인 활성화 |
| [에이전트 예시](../.codex/agents/backend.toml) | 역할별 TOML. 모델과 권한은 상위 세션 설정을 따름 |
| [VisitLog Dev 플러그인](../plugins/visitlog-dev/plugin.json) | 기능 개발용 `visitlog-feature`, 검증용 `visitlog-verify` 스킬 |
| [로컬 마켓플레이스](../.agents/plugins/marketplace.json) | VisitLog Dev의 저장소 배포 설정 |

로컬 Codex에서 저장소 루트를 열고 이 프로젝트를 신뢰한 뒤 새 세션을 시작한다. CLI에서는 `/plugins`에서 **VisitLog Development** 카탈로그와 **VisitLog Dev**를 확인한다. 자동 활성화가 안 되면 카탈로그에서 직접 활성화하고 새 세션을 연다. 데스크톱에서는 같은 저장소를 연 뒤 Plugins에서 확인한다.

CLI의 목록에 로컬 카탈로그가 없으면 저장소 루트에서 아래 명령을 실행하고 새 세션을 연다.

```bash
codex plugin marketplace add .
codex plugin add visitlog-dev@visitlog-local
```

다른 편집기에서 플러그인을 사용할 수 없더라도 `AGENTS.md`와 `codex.md`로 작업 흐름을 적용할 수 있다.

## 선택 설치 및 연동

| 플러그인·도구 | 개발에 쓰는 경우 | 연결 방식 |
| --- | --- | --- |
| GitHub | 이슈의 완료 조건 확인, PR diff·CI 결과 읽기 | 워크스페이스에서 GitHub를 연결하고 VisitLog에 접근 가능한 계정을 사용한다. CLI만 쓰면 `gh`로도 검토할 수 있다. |
| Browser | 사진 업로드, 초안 편집, 날짜 필터와 지도 연동을 실제 화면에서 확인 | 사용 중인 Codex에서 Browser 도구를 연결한다. 로컬 화면에 접근할 수 없으면 로컬 브라우저나 프로젝트에 도입한 E2E 도구로 실행한다. |
| 공식 문서 조회 | Spring Boot·Vue·MySQL 버전이나 SDK 옵션 확인 | 공식 문서 링크를 우선 사용한다. |

GitHub와 Browser 활성화는 계정과 환경에 따라 결정한다. 로컬 플러그인에는 외부 인증, MCP 서버, 셸 훅이 포함돼 있지 않다. 서브에이전트는 부모의 권한을 상속하므로 QA·리뷰의 파일 편집 제한은 작업 지침으로 적용한다.

Codex 공식 참고 문서 [프로젝트 지침](https://developers.openai.com/codex/guides/agents-md) · [서브에이전트](https://developers.openai.com/codex/subagents) · [플러그인](https://developers.openai.com/codex/plugins)

## 첫 개발 요청 예시

> VisitLog의 Phase 0 개발 기반을 구현해. AGENTS.md와 codex.md를 적용하고, backend에게 Java 21 Spring Boot·MySQL·Compose 기반을, frontend에게 Vue 3 초기 화면과 API 환경 설정을 맡겨. 메인 에이전트가 폴더, API base URL, 환경 변수 이름을 먼저 정하고 파일 소유권을 나눠 줘. 통합 후 qa에게 기동·빌드 확인을, reviewer에게 .env와 Compose 설정을 검토해 달라고 해. 실행한 명령과 결과를 보고하고 README에 로컬 실행 방법을 반영해.

하네스를 바꾼 경우 Python 3.11 이상으로 아래 검증을 실행한다. 이 검증은 저장소 설정과 링크를 검사한다. 실제 에이전트 실행 여부는 새 Codex 세션의 서브에이전트 활동에서 확인한다.

```bash
python3 .codex/check_harness.py
git diff --check
```
