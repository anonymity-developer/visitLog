# VisitLog | 방문첩

여행이나 일상에서 찍은 사진을 한꺼번에 올리면, 촬영 시각과 위치, 사진 속 글자를 바탕으로 장소별 방문 기록을 제안합니다. 사용자가 장소와 날짜를 확인하고 저장하면, 같은 기록을 지도나 날짜별 타임라인에서 다시 볼 수 있습니다.

예를 들어 부산 여행 사진을 올리면 첫날의 식당과 카페, 둘째 날의 시장과 전시를 각각 묶어 보여줍니다. 같은 카페에 두 번 갔다면 지도에서는 한 장소로, 타임라인에서는 서로 다른 방문으로 표시합니다.

## 핵심 기능

- 사진 일괄 업로드와 촬영 시각·GPS 추출
- 시간과 거리 기반 방문 묶음, OCR과 장소 검색을 활용한 후보 순위 산정
- 방문 초안에서 사진 묶음, 장소, 날짜 수정 및 확정. 동행인과 메모는 선택 입력
- 장소별 지도(Places), 현지 방문 날짜별 기록·일기(Days), 통합 검색

## 로컬 실행

Java 21·Spring Boot, Vue 3·TypeScript·Vite, MySQL 8.4를 Docker Compose로 실행합니다. Maven Wrapper와 npm 잠금 파일로 빌드 환경을 맞추고, Flyway로 DB 변경 이력을 관리합니다. 첫 화면은 최근 방문 사진이 모이는 기록장이고, 사진 업로드는 `/upload`에서 시작합니다.

Docker Desktop 또는 Docker Engine과 Compose v2를 설치한 뒤 저장소 루트에서 실행합니다.

```bash
cp .env.example .env
docker compose up --build --wait
```

PowerShell에서는 첫 명령으로 `Copy-Item .env.example .env`를 사용합니다.

| 주소 | 용도 |
| --- | --- |
| [http://localhost:5173](http://localhost:5173) | Vue 개발 화면 |
| [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health) | Spring Boot 상태 확인 |
| `127.0.0.1:3306` | MySQL 개발 연결. DB와 사용자 이름은 `visitlog` |

포트가 이미 사용 중이면 `.env`의 `FRONTEND_PORT`, `BACKEND_PORT`, `MYSQL_PORT`를 바꿉니다. `.env.example`은 로컬 전용 예시이며 실제 비밀번호는 `.env`로 관리합니다. MySQL 초기 계정과 비밀번호는 볼륨이 처음 만들어질 때 반영됩니다. `docker compose down`으로 종료하면 DB 볼륨은 보존됩니다.

### 호스트에서 수정하면서 실행

Java 21과 Node.js 24가 설치된 환경에서 MySQL만 Compose로 실행할 수 있습니다. 아래 세 블록은 각각 저장소 루트에서 실행합니다.

```bash
docker compose up -d --wait mysql
```

백엔드 터미널에서는 `.env`에 적은 MySQL 비밀번호를 지정합니다. 호스트 실행에서는 같은 프로세스에서 분석 워커도 실행할 수 있습니다.

```bash
cd backend
SPRING_DATASOURCE_PASSWORD=visitlog_local_dev VISITLOG_ANALYSIS_WORKER_ENABLED=true VISITLOG_AUTH_DEMO_HEADER_ENABLED=true ./mvnw spring-boot:run
```

프런트엔드는 별도 터미널에서 실행합니다.

```bash
cd frontend
npm ci
npm run dev
```

카카오맵을 쓰려면 프런트 터미널에 `VISITLOG_KAKAO_MAP_JS_KEY`를 지정하거나 `frontend/.env.local`에 적습니다. 키는 브라우저 번들에 포함되므로 도메인 제한이 걸린 JavaScript 키만 사용합니다.

PowerShell에서는 백엔드 디렉터리에서 `$env:SPRING_DATASOURCE_PASSWORD = 'visitlog_local_dev'`, `$env:VISITLOG_ANALYSIS_WORKER_ENABLED = 'true'`, `$env:VISITLOG_AUTH_DEMO_HEADER_ENABLED = 'true'` 설정 후 `.\mvnw.cmd spring-boot:run`을 사용합니다. 호스트의 DB 포트를 변경했다면 `SPRING_DATASOURCE_URL`에도 같은 포트를 지정합니다.

DB에 없는 사진 파일을 지우는 정리 작업은 Compose에서만 기본으로 켜집니다. 호스트에서 켜려면 `VISITLOG_STORAGE_CLEANUP_ENABLED=true`를 지정하되, 저장소 폴더를 다른 DB와 함께 쓰지 않을 때만 사용합니다.

사진을 묶는 기준은 기본 45분, 120m입니다. `VISITLOG_GROUPING_MAX_GAP`(예: `PT30M`)과 `VISITLOG_GROUPING_MAX_RADIUS_METERS`로 바꾸며, 이후 실행하는 분석부터 적용됩니다. Compose에서는 API와 분석 워커가 별도 컨테이너에서 같은 DB와 사진 볼륨을 사용합니다.

### 선택 연동

기존 `.env`에 필요한 항목만 추가하고 `docker compose up -d --build --wait`로 반영합니다. 키가 없어도 EXIF 자동 묶음, 직접 장소 등록, 내 별점·소감, 일기를 사용할 수 있습니다.

| 기능 | `.env` 설정과 동작 |
| --- | --- |
| 카카오 장소·주소 검색 | `VISITLOG_PLACE_KAKAO_API_KEY`에 카카오 개발자 앱의 REST API 키를 입력합니다. 장소 후보는 선택 화면에서 확인하며, 내 장소명과 핀을 입력해 저장합니다. 지도 화면의 위치 검색도 이 키를 씁니다. |
| 카카오맵 표시 | `VISITLOG_KAKAO_MAP_JS_KEY`에 같은 카카오 앱의 JavaScript 키를 입력합니다. [카카오 개발자 콘솔](https://developers.kakao.com)에서 제품 설정 > 카카오맵의 사용 설정을 켜고, 앱 > 플랫폼 키 > JavaScript 키의 JavaScript SDK 도메인에 `http://localhost:5173`(호스트 실행 시 `http://127.0.0.1:5173`도)을 등록합니다. 키가 없거나 SDK를 불러오지 못하면 Leaflet + OpenStreetMap으로 표시합니다. 어느 쪽이든 보고 있는 지역의 지도 요청이 해당 제공처로 전송됩니다. |
| 카카오 로그인 | 장소 검색과 같은 카카오 앱을 씁니다(REST API 키 `VISITLOG_PLACE_KAKAO_API_KEY`). [카카오 개발자 콘솔](https://developers.kakao.com)에서 제품 설정 > 카카오 로그인을 켜고, Redirect URI에 `http://localhost:5173/api/v1/auth/kakao/callback`을 등록합니다. 동의 항목은 닉네임(필수), 프로필 사진(선택)입니다. 보안 > Client Secret을 만들어 `VISITLOG_AUTH_KAKAO_CLIENT_SECRET`에 넣는 것을 권장합니다. 로컬 `compose.yaml`은 개발용 데모 계정 버튼도 함께 보여 주고, 호스트 실행에서 데모 계정을 쓰려면 백엔드에 `VISITLOG_AUTH_DEMO_HEADER_ENABLED=true`를 지정합니다. |
| 방문 날씨 | `VISITLOG_WEATHER_ENABLED=true`. 현재 구현의 Open-Meteo 기본 엔드포인트에 별도 키는 사용하지 않습니다. 저장된 날짜와 좌표가 있는 방문을 워커가 순차 조회합니다. 장소 좌표는 소수점 둘째 자리로 반올림합니다. 서비스 공개 전에 사용 조건을 확인합니다. |
| 이미지 단서 | `VISITLOG_IMAGE_ENABLED=true`, `VISITLOG_IMAGE_OPENAI_API_KEY`에 OpenAI API 키를 입력합니다. 기본 모델은 `VISITLOG_IMAGE_MODEL=gpt-4.1-mini`입니다. 업로드에서 사용자가 선택한 배치에만 EXIF가 제거된 대표 썸네일을 최대 4장 전송합니다. |
| 외부 장소 평점 | `VISITLOG_RATINGS_ENABLED=true`, `VISITLOG_RATINGS_GOOGLE_API_KEY`에 Google Cloud의 Places API (New) 키를 입력합니다. 결제가 설정된 프로젝트와 API 활성화가 필요합니다. 사용자가 상세에서 조회한 경우에 표시하며, 배포 전에 표시 정책과 이용약관·개인정보 안내를 확인합니다. |

### 검증

| 검증 | 명령 |
| --- | --- |
| 백엔드 빌드·테스트 | `cd backend && ./mvnw verify`. MySQL 8.4 테스트(`*IT`)에 Docker 필요. Docker 없이 H2 테스트만 돌리려면 `./mvnw test` |
| 방문 묶음 precision·recall·F1 측정 | `cd backend && ./mvnw test -Dtest=GroupingEvaluationTest`. Docker 불필요 |
| Vue 타입 검사·빌드 | `cd frontend && npm ci && npm run build` |
| Compose 구성 확인 | `docker compose config --quiet` |
| 분석 워커 중단·복구 검사 | 저장소 루트에서 `python scripts/verify_analysis_recovery.py` 실행. 별도 Compose 프로젝트와 합성 PNG 사용 |
| 기동 및 연결 검사 | 저장소 루트에서 `bash scripts/smoke.sh` 실행. Docker, curl, Python 3 필요 |

PR과 `main` 푸시마다 GitHub Actions가 백엔드 `verify`와 프런트 `build`를 실행합니다.

스모크 검사는 MySQL 준비 상태, 백엔드 Actuator, Vue 화면 응답, Vue 개발 서버를 통한 API 프록시를 확인합니다.

## 서버 배포 (EC2 한 대)

2GB 메모리 서버(예: EC2 t3.small + 스왑 2GB) 한 대에서 MySQL, API(분석 워커 포함), nginx를 띄운다. 구성은 [compose.ec2.yaml](compose.ec2.yaml)이다. 프런트는 빌드해서 nginx로 서빙하고 `/api`만 백엔드로 넘긴다. MySQL과 백엔드 포트는 외부에 열지 않는다.

처음 한 번은 서버에서 직접 준비한다.

```bash
sudo apt-get install -y docker.io docker-compose-v2 git && sudo usermod -aG docker ubuntu
git clone https://github.com/anonymity-developer/visitLog.git && cd visitLog
cp .env.example .env   # MYSQL_PASSWORD, MYSQL_ROOT_PASSWORD를 새 값으로 바꾸고 필요한 키를 넣는다
docker compose -f compose.ec2.yaml up -d --build --wait
```

이후 배포는 [Deploy 워크플로](.github/workflows/deploy.yml)가 한다. `main`에서 CI가 성공하면 백엔드·웹 이미지를 커밋 태그로 빌드해 `ghcr.io/anonymity-developer/visitlog-*`에 올리고, 서버에 SSH로 들어가 이미지를 받아 교체한 뒤 `/actuator/health`를 확인한다. Actions 탭에서 수동 실행(`workflow_dispatch`)도 된다.

| 저장소 설정 | 값 |
| --- | --- |
| Environment | `production` |
| Secret `EC2_HOST` | 서버 공인 IP 또는 도메인(탄력적 IP 권장) |
| Secret `EC2_SSH_KEY` | 배포 전용 SSH 개인 키(서버 `~/.ssh/authorized_keys`에 공개 키 등록) |
| Secret `EC2_KNOWN_HOSTS` | `ssh-keyscan -t ed25519 <서버>` 결과 |
| Secret `VISITLOG_KAKAO_MAP_JS_KEY` | 카카오 JavaScript 키(웹 이미지 빌드에 들어감, 카카오 콘솔에 서버 도메인 등록 필요) |

서버 쪽 비밀값(DB 비밀번호, 카카오 REST 키, 선택 연동 키)은 서버의 `.env`에만 둔다. 배포가 끝나면 워크플로가 서버 `.env`의 `VISITLOG_IMAGE_TAG`를 배포한 커밋 태그로 갱신한다. 그래서 서버에서 `.env`를 고친 뒤 `docker compose -f compose.ec2.yaml up -d --no-build`로 재시작해도 현재 배포 버전이 유지된다. 보안 그룹은 80(필요하면 443)과 Actions가 접속할 22를 연다. 서버에서는 데모 사용자 헤더가 꺼져 있어 **카카오 로그인으로만 들어갈 수 있다.** 서버 `.env`에 `VISITLOG_AUTH_KAKAO_REDIRECT_URI=http://<서버 주소>/api/v1/auth/kakao/callback`(그리고 권장 `VISITLOG_AUTH_KAKAO_CLIENT_SECRET`)를 넣고, 같은 주소를 카카오 콘솔에 등록한다. HTTP 서버라 세션 쿠키가 Secure가 아니므로, 실사용 전에 도메인과 HTTPS를 붙이고 `VISITLOG_AUTH_COOKIE_SECURE=true`로 바꾼다.

## 개발 문서

| 문서 | 내용 |
| --- | --- |
| [기획 개요](docs/product.md) | 대상 사용자, 주요 화면, 사용 흐름, MVP 완료 조건 |
| [아키텍처](docs/architecture.md) | 모듈 구성, 비동기 분석, 재시도, 장소 매칭 |
| [데이터 모델과 API](docs/data-api.md) | 데이터 책임, 조회 기준, API 계약과 오류 |
| [구현 및 검증 계획](docs/implementation.md) | 2인 2주 일정, 테스트, 데모, 리스크 |
| [협업 규칙](docs/contributing.md) | 브랜치, 커밋, PR, 설정 파일 관리 |
| [Codex 개발 환경](docs/codex-setup.md) | 서브에이전트, 개발 플러그인, 첫 작업 시작 방법 |
| [Claude Code 개발 환경](docs/claude-setup.md) | CLAUDE.md, 서브에이전트, 스킬, 권한 설정 |
| [진행 현황](docs/status.md) | 완료한 것, 다음 단계, 알려진 공백 |
| [기록장 개선 계획](docs/experience-roadmap.md) | 홈 개편, 장소 확인, 후기·일기, 날씨, 이미지 단서의 구현 단위 |
| [프로젝트 평가 기준](docs/evaluation.md) | 완성도·사용성·AI 활용성·발표·팀워크 점수와 검증 증거 |
