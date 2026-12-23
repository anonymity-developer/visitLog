# VisitLog — Claude Code 작업 지침

여행 사진을 한꺼번에 올리면 방문 초안을 만들고, 사용자가 확정하면 Places(장소·지도)와 Days(날짜별 기록·일기)에서 다시 보는 서비스다. 스택은 Java 21 / Spring Boot 3.5 / Vue 3 + TypeScript + Vite / MySQL 8.4 / Flyway / Docker Compose다.

공통 규칙의 단일 출처는 `AGENTS.md`다. Codex와 Claude Code가 같은 규칙을 쓰도록 여기서 가져온다. 아래 규칙을 이 파일에 복사하지 않는다.

@AGENTS.md

## 먼저 읽을 문서

| 작업 | 문서 |
| --- | --- |
| 지금 어디까지 됐고 무엇을 할지 | `docs/status.md` |
| 요구사항·화면·MVP 완료 조건 | `docs/product.md` |
| 화면별 기능과 동작 | `docs/features.md` |
| 구성, 기술 스택, 정합성, 인증, 데이터 모델 | `docs/architecture.md` |
| AI 색인·검색·일기 초안, 프롬프트 | `docs/ai.md` |
| 배포, CI/CD, 환경 변수, 외부 API | `docs/infra.md` |
| 엔티티, API 계약, 오류 코드 | `docs/data-api.md` |
| 평가표, 검증 시나리오와 지표, 검증 기록 | `docs/evaluation.md` |
| 브랜치·커밋·PR | `docs/contributing.md` |

## 명령어

| 목적 | 명령 |
| --- | --- |
| 백엔드 빌드·테스트 (`*IT`는 Docker 필요) | `cd backend && ./mvnw verify` |
| 백엔드 H2 테스트만 (Docker 불필요) | `cd backend && ./mvnw test` |
| 프런트 타입 검사·빌드 | `cd frontend && npm ci && npm run build` |
| 프런트 개발 서버 | `cd frontend && npm run dev` |
| DB만 실행 | `docker compose up -d --wait mysql` |
| 전체 기동·연결 검사 | `cp .env.example .env && bash scripts/smoke.sh` |
| 하네스 설정 검사 | `python3 .codex/check_harness.py && python3 .claude/check_claude.py` |

Docker가 없는 환경에서는 컨테이너 검증을 "미실행"으로 기록하고 성공으로 쓰지 않는다. 호스트 실행은 `README.md`의 "호스트에서 수정하면서 실행"을 따른다.

## 코드 규약

- 패키지 루트는 `com.visitlog.api`. 기능별로 `upload`, `analysis`, `draft`, `visit`, `photo` 하위 패키지를 둔다. 컨트롤러는 얇게, 규칙은 서비스에 둔다.
- DB 변경은 `backend/src/main/resources/db/migration/V{n}__{설명}.sql` 새 파일로만 추가한다. 적용된 마이그레이션을 수정하지 않는다.
- API는 `/api/v1` 아래에 `docs/data-api.md` 계약대로 만든다. 소유자가 아니거나 없으면 `404`, 버전 충돌·멱등 키 충돌은 `409`.
- 외부 호출(OCR, 장소 검색)은 어댑터 인터페이스 뒤에 두고 DB 트랜잭션 밖에서 실행한다. 테스트는 고정 응답 구현을 쓴다.
- 프런트는 `frontend/src` 아래 `api/`(HTTP 클라이언트), `views/`, `components/`, `types/`로 나누고 서버 계약 타입을 `types/`에 모은다. Places와 Days는 같은 확정 방문을 보여 주고, 날짜는 현지 방문일을 쓴다.
- 로그에 좌표, 파일 이름, 동행인, 메모를 남기지 않는다. 실제 사진, `.env`, 토큰은 커밋하지 않는다.
- 커밋은 `type: 변경 내용`(feat, fix, docs, test, chore). 브랜치 이름은 `feat/...`, `fix/...`, `docs/...`, `chore/...`.

## Claude Code 하네스

`.claude/agents/`의 서브에이전트에 역할을 나눈다. 같은 파일을 두 에이전트가 편집하지 않도록 경로를 지정해서 위임한다.

| 에이전트 | 편집 | 맡기는 일 |
| --- | --- | --- |
| `backend` | `backend/` | API, 인증·소유권, 마이그레이션, 작업 상태 |
| `frontend` | `frontend/` | 업로드, 초안 편집, Places(지도), Days |
| `photo-pipeline` | 분석 모듈과 샘플 | EXIF, OCR, 묶음, 장소 후보 순위 |
| `qa` | 불가 | 흐름·실패 시나리오 실행과 결과 보고 |
| `reviewer` | 불가 | diff와 계약 비교, 정합성·개인정보 검토 |

진행 순서는 `codex.md`와 같다. 메인이 공용 계약(DTO, 에러, 마이그레이션)을 먼저 확정하고, 독립 구현 두세 개를 병렬로 맡긴 뒤, 통합이 끝나면 `qa`와 `reviewer`를 병렬로 호출한다. 서브에이전트는 재위임하지 않고 커밋·푸시는 메인이 한다. 절차는 스킬 `visitlog-feature`, `visitlog-verify`에 있다.

소규모 수정(문구, 설정, 한두 파일)은 위임하지 말고 메인이 직접 한다.

## 작업 규칙

- 변경하기 전에 관련 코드와 문서를 읽고, 완료 조건과 검증 방법을 한두 줄로 정한다.
- API나 스키마를 바꾸면 `docs/data-api.md`와 테스트를 같은 변경에 넣는다.
- 단계가 끝나면 `docs/status.md`의 진행 표를 갱신한다.
- 실행한 빌드, 테스트, 브라우저 확인만 "확인함"으로 보고한다. 못 한 것은 미실행으로 적는다.
- 파괴적인 Git 명령(`reset --hard`, `push --force`, `clean -fd`)과 `main` 직접 푸시를 하지 않는다. 작업 브랜치에서 PR로 합친다.
- 개인 설정은 `CLAUDE.local.md`, `.claude/settings.local.json`에 둔다. 둘 다 Git에서 제외된다.
