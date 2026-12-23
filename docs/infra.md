# 인프라와 외부 연동

실행 명령은 [README](../README.md#로컬-실행)에 있다. 이 문서는 구성, 배포 파이프라인, 설정, 외부 API를 정리한다.

## 실행 환경

| 구분 | 로컬 개발 `compose.yaml` | 서버 `compose.ec2.yaml` |
| --- | --- | --- |
| 대상 | 개발자 PC (Docker Desktop) | EC2 한 대 (t3.small 2GB + 스왑 2GB) |
| 프런트 | Vite 개발 서버 `:5173`, `/api`를 백엔드로 프록시 | 빌드한 정적 파일을 nginx `:80`이 서빙, `/api`만 백엔드로 |
| API | `backend` 컨테이너 | `backend` 컨테이너 (메모리 768MB, 힙 448MB, SerialGC) |
| 백그라운드 작업 | 별도 `worker` 컨테이너 (같은 이미지, 웹 서버 끔) | API 프로세스 안에서 함께 실행 |
| DB | MySQL 8.4 | MySQL 8.4 (512MB, 버퍼 풀 128MB, 연결 40) |
| 포트 노출 | 모두 `127.0.0.1`에만 | 80만 공개. MySQL·API는 외부에 열지 않음 |
| 로그인 | 카카오 + 데모 사용자 헤더 | 카카오만 (데모 헤더 강제 꺼짐) |
| 이미지 | 소스에서 빌드 | GHCR에서 커밋 태그 이미지를 받음 |

### 서버 구성

```mermaid
flowchart LR
  User["브라우저 / 휴대폰"] -->|"HTTP :80"| Nginx
  subgraph EC2["EC2 (Docker Compose)"]
    Nginx["web: nginx<br/>Vue 정적 빌드"] -->|"/api 프록시"| API["backend: Spring Boot<br/>API + 워커"]
    API --> MySQL[("mysql 8.4<br/>mysql-data 볼륨")]
    API --> Photos[("photo-data 볼륨<br/>{userId}/{uuid}")]
  end
  API -->|"REST"| Kakao["카카오 로컬 · 로그인"]
  API --> Gemini["Gemini (SSAFY GMS)"]
  API --> OpenAI["OpenAI (선택)"]
  API --> Meteo["Open-Meteo (선택)"]
  API --> Google["Google Places (선택)"]
  User -->|"지도 SDK"| KakaoMap["카카오맵 JS / OSM 타일"]
```

### 로컬 구성

```mermaid
flowchart LR
  Browser["브라우저 :5173"] --> Vite["frontend: Vite 개발 서버"]
  Vite -->|"/api 프록시"| API["backend: API"]
  Worker["worker: 분석 · AI 색인 · 날씨 · 분류 채우기"] --> DB
  API --> DB[("mysql")]
  API --> Vol[("photo-data")]
  Worker --> Vol
```

API와 워커를 나눠 두면 워커가 죽어도 업로드 접수와 기록 편집은 계속된다. 이 복구는 `scripts/verify_analysis_recovery.py`로 확인했다([평가](evaluation.md#비동기-분석-검증-2026-12-21)). 서버는 메모리가 작아 한 프로세스로 합쳤다.

## CI/CD

```mermaid
flowchart LR
  PR["PR 생성·푸시"] --> CI
  Merge["main 머지"] --> CI
  subgraph CI["GitHub Actions: CI"]
    BE["Backend verify<br/>H2 테스트 + Testcontainers MySQL 8.4"]
    FE["Frontend build<br/>vue-tsc 타입 검사 + Vite 빌드"]
  end
  CI -->|"main에서 성공"| Deploy
  subgraph Deploy["GitHub Actions: Deploy"]
    Build["backend · web 이미지 빌드<br/>GHA 캐시"] --> Push["GHCR 푸시<br/>커밋 SHA 12자리 + latest"]
    Push --> SSH["SSH로 EC2 접속"]
    SSH --> Pull["git checkout SHA<br/>compose pull"]
    Pull --> Up["up -d --no-build --wait<br/>.env에 이미지 태그 기록"]
    Up --> Health["/actuator/health 확인"]
  end
```

- CI가 검증한 커밋(`workflow_run.head_sha`)만 배포한다. 수동 실행(`workflow_dispatch`)도 된다.
- 배포 동시 실행은 막고(`concurrency: deploy-production`), 중간에 취소하지 않는다.
- GHCR 토큰은 그 작업에서만 유효하고, 서버에서 쓰고 바로 로그아웃한다.
- 배포한 태그를 서버 `.env`의 `VISITLOG_IMAGE_TAG`에 적는다. 그래서 서버에서 `.env`를 고쳐 재시작해도 오래된 `latest`로 돌아가지 않는다.

| 저장소 설정 | 용도 |
| --- | --- |
| Environment `production` | 배포 작업의 비밀값 범위 |
| `EC2_HOST`, `EC2_SSH_KEY`, `EC2_KNOWN_HOSTS` | 배포 전용 SSH 접속, 호스트 키 고정 |
| `VISITLOG_KAKAO_MAP_JS_KEY` | 웹 이미지 빌드에 넣는 카카오맵 키(도메인 제한된 공개 키) |

서버 쪽 비밀값(DB 비밀번호, 카카오 REST 키, AI 키)은 서버 `.env`에만 둔다.

## 백그라운드 작업

모두 `visitlog.analysis.worker.enabled=true`인 프로세스에서만 돈다. 작업은 MySQL 행을 조건부로 갱신해 선점하므로 워커가 여러 개여도 같은 일을 두 번 하지 않는다.

| 작업 | 주기 | 하는 일 | 실패 시 |
| --- | --- | --- | --- |
| `AnalysisWorker` | 1초 | 업로드 사진 EXIF 읽기, 시간·거리로 초안 묶기 | 임대(기본 60초) 만료 뒤 다른 워커가 재처리, 만료된 워커의 쓰기는 거부 |
| `VisitTaggerWorker` | 5초에 1건 | AI 검색 색인(태그·설명·임베딩) | 5초·60초 뒤 재시도, 3회째 `FAILED` |
| `DailyWeather` | 10초 | 기록 날짜·좌표의 날씨 조회와 캐시 | 다음 주기에 재시도, 기록 저장과 무관 |
| `PlaceCategoryBackfillJob` | 1분에 10곳 | 분류가 빈 카카오 장소의 분류·주소 채우기 | 다음 주기에 이어 감 |
| `OrphanPhotoCleanup` | 1시간 | DB가 참조하지 않는, 만든 지 24시간 지난 사진 파일 정리 | Compose에서만 기본으로 켬(다른 DB와 저장소를 같이 쓰면 위험) |

## 환경 변수

| 변수 | 기본 | 설명 |
| --- | --- | --- |
| `MYSQL_PASSWORD`, `MYSQL_ROOT_PASSWORD` | 필수 | DB 계정 |
| `VISITLOG_GROUPING_MAX_GAP`, `..._MAX_RADIUS_METERS` | `PT45M`, `120` | 사진 묶음 기준 |
| `VISITLOG_PLACE_KAKAO_API_KEY` | 없음 | 카카오 REST 키. 장소 검색·분류 채우기·카카오 로그인 |
| `VISITLOG_KAKAO_MAP_JS_KEY` | 없음 | 카카오맵 JS 키. 없으면 Leaflet + OSM |
| `VISITLOG_AUTH_KAKAO_CLIENT_SECRET`, `..._REDIRECT_URI` | 없음 / 로컬 주소 | 카카오 로그인 |
| `VISITLOG_AUTH_COOKIE_SECURE` | 로컬 `true`, 서버 `false` | HTTPS를 붙이면 서버도 `true` |
| `VISITLOG_AUTH_DEMO_HEADER_ENABLED` | 로컬 `true`, 서버 강제 `false` | 데모 사용자 헤더 |
| `VISITLOG_AI_ENABLED`, `GMS_KEY` | `false` | Gemini 색인·검색·일기 초안 |
| `VISITLOG_AI_MODEL`, `VISITLOG_AI_EMBEDDING_ENABLED` | `gemini-3.8-flash`, `true` | 모델, 벡터 검색만 끄기 |
| `VISITLOG_IMAGE_ENABLED`, `VISITLOG_IMAGE_OPENAI_API_KEY`, `VISITLOG_IMAGE_MODEL` | `false`, 없음, `gpt-4.1-mini` | 사진 단서 |
| `VISITLOG_WEATHER_ENABLED` | `false` | Open-Meteo 날씨 |
| `VISITLOG_RATINGS_ENABLED`, `VISITLOG_RATINGS_GOOGLE_API_KEY` | `false`, 없음 | Google 외부 평점 |
| `VISITLOG_STORAGE_CLEANUP_ENABLED` | Compose `true` | 고아 사진 파일 정리 |

키가 하나도 없어도 사진 올리기·자동 묶음·직접 장소 등록·별점·메모·일기·글자 검색은 동작한다.

## 외부 API

모든 외부 호출은 어댑터 클래스 뒤에 있고 DB 트랜잭션 밖에서 실행한다. 테스트는 가짜 HTTP 서버나 고정 응답을 쓴다. 로그에는 상태 코드만 남기고 좌표·파일 이름·메모·키를 남기지 않는다.

| 제공처 | 용도 | 호출 시점 | 보내는 데이터 | 실패·미설정 시 |
| --- | --- | --- | --- | --- |
| 카카오 로컬 REST | 장소 키워드·주소·주변 검색, 분류 채우기 | 사용자가 검색할 때, 백필 워커 | 검색어, 초안 사진의 대표 좌표 | `503`·`429`·`502`를 구분해 알리고 직접 장소 등록으로 |
| 카카오맵 JS SDK | 지도 표시 | 브라우저에서 지도를 열 때 | 보고 있는 지역 | 8초 안에 못 불러오면 Leaflet + OpenStreetMap |
| 카카오 로그인 (OAuth 2.0) | 회원 식별 | 로그인할 때 | 인가 코드(서버에서 교환) | `/login?error=kakao`. 회원 번호·닉네임·프로필 썸네일만 저장, 카카오 토큰은 저장 안 함 |
| Gemini (SSAFY GMS 프록시) | 검색 색인, 연관어, 임베딩, 일기 초안 | 확정 뒤 워커, 새 검색어, 초안 버튼 | 썸네일 ≤4장, 장소명, 메모, 검색어 ([AI](ai.md#데이터-수집전처리관리)) | 글자·태그 검색과 직접 쓰기는 그대로. 초안은 `503`·`429`·`502` |
| OpenAI Responses | 사진 간판 단서 | 사용자가 동의한 업로드만 | 배치당 썸네일 ≤4장 | 단서 없이 일반 검색 |
| Open-Meteo (Forecast·Archive) | 기록 날짜의 날씨 | 확정·수정 뒤 워커 | 소수 둘째 자리로 반올림한 좌표, 날짜 | 날씨 줄만 숨김 |
| Google Places (New) | 외부 평점 | 기록 상세에서 사용자가 누를 때 | 장소명, 좌표 | 이름 일치·50m 이내 후보가 하나일 때만 표시, 저장 안 함 |

## 보안 요약

- **인증.** 카카오 로그인 뒤 HttpOnly 세션 쿠키(30일). DB에는 토큰의 SHA-256만 둔다.
- **CSRF.** 쿠키 인증 쓰기 요청에 `X-Requested-With: VisitLog` 헤더가 필요하다.
- **소유권.** 모든 조회·수정이 `user_id` 조건을 건다. 남의 리소스는 `404`로 응답해 존재 여부도 알리지 않는다.
- **사진.** 원본과 썸네일 모두 소유권 확인 뒤 내려준다. 썸네일은 EXIF를 제거한다. 응답에는 좌표 대신 `hasGps`만 준다.
- **업로드 검사.** 확장자가 아니라 파일 시그니처와 실제 디코딩으로 검사한다. 장당 10MB, 배치당 10장, 거대 해상도 거부.
- **알려진 공백.** 서버는 아직 HTTP라 세션 쿠키가 Secure가 아니다. 실사용 전에 도메인과 HTTPS를 붙인다.
