# 시스템 아키텍처

배포·CI/CD·외부 API는 [인프라](infra.md), AI 파이프라인은 [AI 활용](ai.md), API 계약은 [데이터·API](data-api.md)에 있다.

![VisitLog 아키텍처](architecture/visitlog-architecture.png)

## 구성 한눈에

```mermaid
flowchart TB
  subgraph Client["클라이언트 (모바일 우선 웹)"]
    Vue["Vue 3 + TypeScript<br/>Home · Places · Days · 올리기 · 검색"]
    Map["지도 어댑터<br/>카카오맵 / Leaflet"]
  end
  subgraph Server["Spring Boot 3.5 (Java 21)"]
    direction TB
    Web["REST API /api/v1<br/>인증 인터셉터 · CurrentUser"]
    Svc["서비스<br/>upload · draft · visit · place · day · journal"]
    Jobs["백그라운드 작업<br/>분석 · AI 색인 · 날씨 · 분류 채우기 · 파일 정리"]
    Adapters["외부 어댑터<br/>Kakao · Gemini · OpenAI · Open-Meteo · Google"]
  end
  DB[("MySQL 8.4<br/>Flyway V1~V22")]
  Files[("사진 볼륨<br/>원본 + EXIF 없는 썸네일")]
  Vue -->|"fetch, 세션 쿠키"| Web
  Web --> Svc
  Svc --> DB
  Svc --> Files
  Jobs -->|"조건부 UPDATE로 선점"| DB
  Jobs --> Files
  Jobs --> Adapters
  Svc -->|"사용자가 요청한 검색만"| Adapters
```

요청 안에서는 DB와 파일만 다룬다. 느린 외부 호출(AI 색인, 날씨, 분류)은 워커가 DB 트랜잭션 밖에서 처리한다. 장소 검색과 일기 초안처럼 사용자가 결과를 기다리는 호출만 요청 안에서 부르고, 시간 제한과 호출 횟수 제한을 둔다.

## 기술 스택과 선정 이유

| 영역 | 선택 | 이유 | 대안과 판단 |
| --- | --- | --- | --- |
| 언어·프레임워크 | Java 21, Spring Boot 3.5 | 트랜잭션, 스케줄러, 검증, Actuator가 기본 제공. 팀이 익숙함 | — |
| DB 접근 | Spring `JdbcClient` (SQL 직접) | 선점(`UPDATE … WHERE lease_token = ?`), 소유권 조건(`user_id = ?`), 커서 페이지를 SQL로 드러내 검토하기 쉽다 | JPA: 조건부 갱신·복합 정렬을 숨겨 정합성 검토가 어려움 |
| DB | MySQL 8.4 LTS | 트랜잭션·FK cascade·유일 제약으로 멱등과 삭제 연쇄를 보장. 벡터도 BLOB으로 함께 둬 저장소를 하나로 | PostgreSQL+pgvector: 현재 규모에서 이점 없음([AI 판단](ai.md#설계-판단)) |
| 스키마 관리 | Flyway | 22개 마이그레이션으로 스키마 이력 추적, 적용된 파일은 수정 금지 | — |
| 이미지 | metadata-extractor, TwelveMonkeys WebP | EXIF 촬영 시각·GPS·방향, WebP 디코딩 | — |
| 테스트 | JUnit + MockMvc + H2(MySQL 모드), Testcontainers MySQL 8.4 | Docker 없이 빠른 H2 테스트, `*IT`는 실제 MySQL에서 동시성·마이그레이션 확인 | H2만: MySQL 잠금·타입 차이를 못 잡음 |
| 프런트 | Vue 3, TypeScript, Vite | 컴포넌트 단위 화면, 타입으로 API 계약 확인(`vue-tsc`) | — |
| UI 라이브러리 | v-calendar(달력), vaul-vue(바텀시트), reka-ui, lucide 아이콘, Pretendard | 모바일 바텀시트·달력을 직접 만들지 않음 | — |
| 상태·HTTP | Composition API composable, 기본 `fetch` | 전역 상태가 로그인 사용자 정도라 별도 스토어가 필요 없음 | Pinia, axios: 이점이 작음 |
| 지도 | 카카오맵 JS SDK, 실패 시 Leaflet + OSM | 국내 장소·주소 정확도. 키·도메인 문제에도 지도가 보이게 어댑터로 감쌈 | — |
| 장소 데이터 | 카카오 로컬 REST | 키워드·주소·주변 검색과 분류 경로를 한 공급자에서 | 네이버 지역 검색: 좌표 주변 검색 약함 |
| AI | Gemini(SSAFY GMS), OpenAI(선택) | GMS로 키 하나에 생성·임베딩 모두 사용 | [AI 활용](ai.md) |
| 실행·배포 | Docker Compose, nginx, GHCR, GitHub Actions, EC2 | 로컬과 서버를 같은 Compose로. 2GB 서버 한 대에 맞춤 | Kubernetes: 규모에 과함 |

## 백엔드 모듈

패키지 루트는 `com.visitlog.api`. 컨트롤러는 얇게, 규칙은 서비스에 둔다.

| 패키지 | 책임 |
| --- | --- |
| `upload` | 사진 접수, 파일 검사(`ImageInspector`), 멱등 키, 정리할 업로드 목록·버리기 |
| `analysis` | EXIF 추출, 시간·거리 묶음(`VisitGrouper`), 분석 작업 큐와 워커, 사진 단서(OpenAI) |
| `draft` | 초안 편집·사진 이동·분리·확정 |
| `visit` | 기록 조회·수정·삭제, 지도 핀, 최근 기록, 홈 누적 숫자 |
| `place` | 카카오 검색·가져오기, 내 장소, 찜 폴더, 분류 채우기 |
| `day`, `journal` | Days 피드, 하루 일기, AI 일기 초안 |
| `ai` | Gemini 클라이언트, 색인 워커, 검색어 해석, 벡터 연산 |
| `weather`, `ratings` | Open-Meteo 날씨 캐시, Google 외부 평점 |
| `photo` | 사진 저장소, 썸네일 전달, 고아 파일 정리 |
| `auth`, `common` | 카카오 로그인·세션, 인증 인터셉터, 오류 형식, 입력 검증 |

## 핵심 흐름: 사진에서 기록까지

```mermaid
sequenceDiagram
  actor U as 사용자
  participant FE as Vue
  participant API as API
  participant DB as MySQL
  participant W as 분석 워커
  participant K as 카카오 로컬
  U->>FE: 사진 최대 10장 선택
  FE->>API: POST /uploads (Idempotency-Key)
  API->>API: 시그니처·디코딩 검사, EXIF 없는 썸네일 생성
  API->>DB: 배치·사진·분석 작업 등록 (한 트랜잭션)
  API-->>FE: 202 batchId, 파일별 수락·거부
  W->>DB: 작업 선점 (임대 토큰)
  W->>W: EXIF 시각·GPS → 45분·120m로 묶기
  W->>DB: 초안 게시 (토큰이 맞을 때만)
  FE->>API: GET /uploads/{id}/drafts (진행 상태 폴링)
  U->>FE: 사진 옮기기·나누기, 장소 검색
  FE->>API: GET /places/search
  API->>K: 키워드·주소·주변 검색
  U->>FE: 장소·날짜 확인 후 확정
  FE->>API: POST /drafts/{id}/confirm (version)
  API->>DB: 기록 생성 + 사진 연결 + AI 색인 대기 (한 트랜잭션)
  API-->>FE: 201 (재요청이면 같은 기록 200)
```

확정한 기록은 Places(장소 축)와 Days(날짜 축)에서 같은 데이터를 다른 방향으로 보여 준다. 날짜는 업로드 날짜가 아니라 사용자가 확인한 현지 방문일이다.

## 비동기 작업과 정합성

| 위험 | 처리 |
| --- | --- |
| 업로드 재전송 | `(user_id, 멱등 키)` 유일 제약. 같은 키·같은 파일이면 기존 배치를 돌려주고, 다른 내용이면 `409` |
| 파일 쓰기 후 DB 실패 | 파일을 지우고, 프로세스 중단으로 남은 파일은 정리 작업이 회수 |
| 워커 중단 | 작업을 임대(기본 60초)로 선점. 만료되면 다른 워커가 재처리 |
| 늦게 깨어난 워커 | 게시 조건에 실행 토큰을 넣어, 만료된 워커의 초안 쓰기를 거부 |
| 재분석이 편집을 덮어씀 | 재분석은 새 revision으로 저장하고 제안으로만 보임. 사용자가 고친 장소·날짜는 바꾸지 않음 |
| 동시 편집 | 초안·기록·일기에 `version`. 충돌하면 `409`, 화면은 입력을 유지하고 최신 값을 불러올지 묻는다 |
| 확정 중복 | 초안당 기록 하나(`source_draft_id` 유일). 재요청은 같은 기록을 `200`으로 |
| 사진 이동과 확정 경합 | 이동은 `OPEN` 초안 조건으로 갱신, 확정된 사진은 가져갈 수 없음 |
| 날씨의 늦은 응답 | 조회 기준(날짜·반올림 좌표)이 지금 기록과 같을 때만 붙임 |

MySQL 8.4 Testcontainers 테스트에서 확정 10건 동시 × 10회, 같은 키 업로드 6건 동시 × 10회, 확정·이동 경합 20회를 돌려 한쪽만 성공함을 확인했다. 테스트 대상 코드를 일부러 망가뜨리면 해당 테스트가 실패하는 것도 확인했다([진행 현황](status.md#1단계-결정과-결과)).

## 인증

```mermaid
sequenceDiagram
  actor U as 사용자
  participant FE as Vue
  participant API as API
  participant K as 카카오
  participant DB as MySQL
  U->>FE: 카카오 로그인 버튼
  FE->>API: GET /auth/kakao/login
  API-->>U: 302 카카오 인가 (state를 HttpOnly 쿠키에)
  U->>K: 로그인·동의
  K-->>API: GET /auth/kakao/callback?code&state
  API->>API: state 쿠키와 비교
  API->>K: 코드 → 토큰 교환, 회원 정보 조회
  API->>DB: app_user 찾기/만들기, user_session에 토큰 SHA-256 저장
  API-->>U: 302 / + VL_SESSION 쿠키 (HttpOnly, 30일)
  FE->>API: GET /auth/me
  API-->>FE: onboarded=false면 /welcome (닉네임·약관)
```

- 카카오 토큰은 저장하지 않는다. 세션은 해시만 저장하고 로그아웃하면 지운다.
- 쿠키로 인증한 쓰기 요청은 `X-Requested-With: VisitLog`가 있어야 한다(CSRF 방어).
- 로컬 개발에서만 `X-User-Id` 헤더로 데모 사용자 1·2를 쓸 수 있고, 서버에서는 강제로 꺼진다.

## 데이터 모델

```mermaid
erDiagram
  app_user ||--o{ user_session : "로그인"
  app_user ||--o{ upload_batch : "올림"
  upload_batch ||--o{ photo : "포함"
  upload_batch ||--o{ analysis_job : "분석 revision"
  upload_batch ||--o{ visit_draft : "초안"
  visit_draft ||--o{ draft_photo : "사진 배정"
  photo ||--o| draft_photo : "초안에 하나"
  photo ||--o| photo_image_hint : "사진 단서"
  visit_draft ||--o| visit : "확정"
  visit ||--o{ visit_photo : "사진"
  photo ||--o| visit_photo : "기록에 하나"
  place ||--o{ visit : "같은 핀"
  app_user ||--o{ place : "내 장소"
  app_user ||--o{ saved_list : "찜 폴더"
  saved_list ||--o{ saved_list_place : "담음"
  place ||--o{ saved_list_place : "찜됨"
  app_user ||--o{ day_journal : "하루 하나"
  visit ||--o| visit_tagging : "AI 색인 큐"
  visit ||--o{ visit_search_tag : "숨은 태그"
  visit ||--o| visit_search_doc : "설명·벡터"
```

캐시 테이블 `daily_weather`(날짜·반올림 좌표 키)와 `search_interpretation`(검색어 키)은 사용자와 연결하지 않는다.

| 규칙 | 구현 |
| --- | --- |
| 같은 장소의 여러 방문 | 기록은 `place_id`로 묶인다. 지도 핀 하나에 기록 여러 개, Days에는 날짜마다 따로 |
| 좌표 근접만으로 합치지 않음 | 같은 핀은 같은 내부 장소 ID일 때만 |
| 하루 일기 | `(user_id, local_date)` 유일. 기록과 독립이라 기록을 지우거나 날짜를 옮겨도 남음 |
| 사진 중복 확정 방지 | `visit_photo.photo_id` 유일 |
| 기록 삭제 | 기록·원본 초안·사진 행과 파일, AI 태그·벡터(FK cascade)를 함께 삭제. 장소와 업로드 배치는 남김 |
| 날짜·시각 | 사용자가 확인한 현지 값 그대로(시간대 변환 없음). 작업 이력은 UTC |

## 개인정보

- 썸네일은 EXIF를 제거하고, 원본과 썸네일 모두 소유권을 확인한 뒤 전달한다.
- 애플리케이션 로그에 좌표·파일 이름·동행인·메모를 남기지 않는다.
- 외부에는 필요한 좌표·검색어·썸네일만 보낸다. 제공처별 전송 항목은 [인프라의 외부 API](infra.md#외부-api)에 있다.
- 저장소와 데모에는 공개용·합성 샘플만 쓴다.
