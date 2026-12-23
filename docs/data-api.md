# 데이터 모델과 API

## 주요 엔티티

전체 관계도는 [아키텍처의 데이터 모델](architecture.md#데이터-모델)에 있다. 스키마는 `backend/src/main/resources/db/migration`의 V1~V22다.

| 엔티티 | 필드와 제약 |
| --- | --- |
| upload_batch | 사용자, 상태, 멱등 키. `(user_id, 멱등 키)` 유일 |
| photo | 배치, 원본·썸네일 키, MIME, EXIF 현지 시각·오프셋, 위도·경도(선택), 방향 |
| analysis_job | 배치, revision, 상태, 시도 횟수, 임대 만료·토큰. `(batch_id, revision)` 유일 |
| visit_draft / draft_photo | 초안 편집 값과 version, 묶음 근거. 확정 전 사진은 한 초안에만 |
| visit / visit_photo | 확정 기록: 장소, 현지 날짜·시각, 동행, 메모, 별점, version. `source_draft_id`·`photo_id` 유일 |
| place | 사용자 장소: 이름, 좌표, 주소, 제공처·제공처 ID, 카카오 분류 |
| day_journal | `(user_id, local_date)` 유일. 감정, 제목, 내용, version |
| saved_list / saved_list_place | 찜 폴더(이름·색)와 장소 |
| visit_tagging / visit_search_tag / visit_search_doc | AI 색인 큐, 숨은 태그, 장면 설명·벡터·모델명 |
| search_interpretation, daily_weather | 검색어 해석 캐시, 날씨 캐시(사용자와 무관) |
| app_user / user_session | 카카오 회원, 세션 토큰 해시 |

## 날짜와 장소 조회

- 방문 날짜와 시각은 사용자가 확인한 현지 값입니다. 작업 및 업로드 이력은 UTC로 저장합니다.
- 기간은 현지 방문 날짜의 양 끝을 포함합니다. 시간 미상은 해당 날짜 마지막에 두고, 날짜 미상은 별도로 노출합니다.
- Places(장소·지도)와 Days(날짜별 기록·일기)는 같은 확정 방문을 조회합니다. 좌표가 없는 방문은 지도 핀 없이 Places 목록과 Days에서 조회되고, 날짜 미상 방문은 Days에 나오지 않으며 Places와 검색에서 조회됩니다.
- 같은 장소 핀의 그룹 키는 내부 placeId입니다. 별도 근거 없이 좌표 근접만으로 같은 장소로 합치지 않습니다.
- 기본 목록은 `(user_id, local_date, local_time, id)`, 장소별 기록은 `(user_id, place_id, local_date, id)` 인덱스로 시작합니다. 이름·메모·동행인 키워드는 사용자 범위를 제한해 조회하고, 데이터와 실행 계획을 보며 검색 인덱스를 결정합니다.

## 엔드포인트 한눈에

모두 `/api/v1` 아래에 있다. 세부 계약은 아래 절에 있다.

| 영역 | 메서드와 경로 | 용도 |
| --- | --- | --- |
| 인증 | `GET /auth/kakao/login`, `GET /auth/kakao/callback` | 카카오 로그인 시작·콜백 |
| 인증 | `GET /auth/me`, `GET /auth/config`, `PUT /auth/profile`, `POST /auth/logout` | 내 정보, 로그인 선택지, 첫 로그인 정보, 로그아웃 |
| 올리기 | `POST /uploads`, `GET /uploads`, `GET·DELETE /uploads/{batchId}` | 사진 접수(멱등 키), 정리할 업로드 목록, 상태, 버리기 |
| 올리기 | `GET·POST /uploads/{batchId}/photos`, `DELETE /uploads/{batchId}/photos/{photoId}` | 배치 사진 보기·추가·빼기 |
| 올리기 | `POST /uploads/{batchId}/analysis` | 재분석 |
| 초안 | `GET·POST /uploads/{batchId}/drafts`, `POST /uploads/{batchId}/drafts/move` | 초안 목록, 새 초안으로 나누기, 사진 옮기기 |
| 초안 | `PATCH·DELETE /drafts/{draftId}`, `POST /drafts/{draftId}/confirm` | 편집(version), 삭제, 확정(201, 재요청 200) |
| 초안 | `GET /drafts/{draftId}/weather`, `GET /drafts/{draftId}/image-hints` | 초안 날씨, 사진 단서 |
| 기록 | `GET /visits`, `GET /visits/page`, `GET /visits/recent`, `GET /visits/map` | 목록, 커서 페이지·검색, 홈 최근 기록, 지도 핀 |
| 기록 | `GET·PATCH·DELETE /visits/{visitId}` | 상세, 수정(version, 날짜 필수), 삭제 |
| 기록 | `PUT /visits/{visitId}/photos` | 사진 추가·삭제·순서(첫 장이 대표), version |
| 기록 | `GET /visits/weather`, `GET /visits/weather/capabilities` | 기록별 날씨 |
| 홈 | `GET /me/summary` | 다녀온 장소·사진·일기 수 |
| Days | `GET /days/page` | 날짜별 기록·일기 피드 |
| 일기 | `GET /journals`, `GET /journals/page`, `GET·PUT·DELETE /journals/{date}` | 목록, 페이지·검색, 하루 일기 |
| 일기 | `POST /journals/{date}/draft` | AI 일기 초안 |
| 장소 | `GET·POST /places`, `PATCH·DELETE /places/{id}`, `GET /places/{placeId}` | 내 장소 목록·직접 등록·수정·목록에서 빼기·상세 |
| 장소 | `GET /places/search`, `POST /places/import` | 카카오 검색, 검색 결과를 내 장소로 |
| 장소 | `GET /places/{id}/external-rating`, `GET /places/external-ratings/capabilities` | Google 외부 평점 |
| 찜 | `GET·POST /lists`, `PATCH·DELETE /lists/{listId}`, `GET /lists/places`, `PUT /places/{placeId}/lists` | 찜 폴더와 폴더별 장소 |
| AI | `GET /ai/capabilities`, `GET /search/interpret` | AI 기능 여부, 검색어 연관어 안내 |
| 기타 | `GET /analysis/capabilities`, `GET /photos/{photoId}/thumbnail` | 사진 단서 사용 여부, 썸네일(소유권 확인) |

## 오류와 제한

모든 읽기·쓰기는 인증 세션에서 userId를 사용합니다. 리소스가 없거나 소유자가 다르면 `404`를 반환합니다. 초안 version 충돌이나 동일 멱등 키의 다른 요청은 `409`로 처리합니다. 단일 배치는 최대 10장, 장당 10MB(전체 100MB)로 제한합니다. 사진 수를 줄여 분석·AI 호출량을 일정하게 유지합니다. 컨테이너와 프록시의 업로드 제한도 함께 맞춥니다. 규격 위반은 `400` 또는 `413`과 원인을 돌려줍니다. 접수 형식은 JPEG, PNG, WebP이고 HEIC는 샘플 확보 후 검증합니다.

## 1단계 확정 계약 (수동 방문 사이클)

처음 만든 수동 기록 사이클(업로드 → 초안 편집 → 확정 → 조회)의 계약이다. 이후 절은 이 위에 기능을 더한다. 스키마는 `V1__visit_cycle.sql`, 데모 사용자는 `V2__demo_users.sql`이다.

### 공통

- **로그인과 세션 (V20).** 카카오 로그인(OAuth 2.0 인가 코드, 서버에서 교환)으로 회원을 식별한다.
  - `GET /api/v1/auth/kakao/login`은 임의 `state`를 `VL_OAUTH_STATE` 쿠키(HttpOnly, SameSite=Lax, 10분, 경로 `/api/v1/auth/kakao`)에 넣고 카카오 인가 페이지로 `302`. 카카오 로그인이 설정되지 않았으면 `/login?error=disabled`로 보낸다.
  - `GET /api/v1/auth/kakao/callback?code&state`는 쿠키의 `state`와 비교한 뒤 코드를 토큰으로 바꾸고 `/v2/user/me`로 회원 번호·닉네임·프로필 썸네일(https만)을 읽는다. 카카오 토큰은 저장하지 않는다. 회원 번호로 `app_user`를 찾거나 만들고(`provider='KAKAO'`), 세션을 만들어 `VL_SESSION` 쿠키(HttpOnly, SameSite=Lax, 30일, 경로 `/`, `visitlog.auth.cookie-secure`에 따라 Secure)를 주고 `/`로 `302`. 사용자가 취소하면 `/login?error=cancelled`, state 불일치는 `error=state`, 카카오 호출 실패는 `error=kakao`.
  - 세션은 `user_session`에 쿠키 토큰의 SHA-256만 저장한다. `POST /api/v1/auth/logout`은 그 행을 지우고 쿠키를 비우며 항상 `204`. `GET /api/v1/auth/me`는 `{id, nickname, profileImageUrl, demo}`, 세션이 없으면 `401`. `GET /api/v1/auth/config`는 `{kakao, demo}`(로그인 화면에 보일 선택지). `config`, `kakao/**`, `logout`은 세션 없이 호출할 수 있다.
  - 세션 쿠키로 인증된 요청 중 `GET`·`HEAD`·`OPTIONS`가 아닌 것은 `X-Requested-With: VisitLog` 헤더가 있어야 한다. 없으면 `403 CSRF_REJECTED`(다른 사이트가 쿠키는 보내게 할 수 있어도 사용자 정의 헤더는 붙일 수 없다).
  - **첫 로그인 정보 입력 (V21·V22).** 새 카카오 회원은 `onboarded=false`로 시작하고, 화면은 `/welcome`에서 닉네임(1~20자, 필수)과 서비스 이용약관·개인정보 수집·이용 동의(필수, AI 분석 안내 포함)를 받는다. `PUT /api/v1/auth/profile`에 `{nickname, termsAgreed}`를 보내면 저장하고 `onboarded`가 된다. 약관에 한 번 동의한 뒤에는 `termsAgreed`를 생략하고 닉네임만 바꿀 수 있다. 정한 닉네임은 다음 카카오 로그인에서 덮어쓰지 않는다. `GET /auth/me`는 `onboarded`도 돌려준다. 데모 사용자는 입력을 마친 것으로 이전했다.
  - **데모 사용자 헤더.** `visitlog.auth.demo-header.enabled=true`(테스트와 로컬 `compose.yaml`)일 때만, 세션이 없는 요청을 `X-User-Id` 헤더(데모 사용자 `1`, `2`)로 식별한다. 누구나 아무 사용자로 행세할 수 있으므로 EC2(`compose.ec2.yaml`)에서는 항상 꺼져 있다. 기존 데모 데이터는 데모 사용자에 남고, 카카오 회원은 빈 상태로 시작한다.
- **오류 형식.** `{"code": "...", "message": "...", "details": [...]?}`
- **오류 코드.** `UNAUTHORIZED` 401, `CSRF_REJECTED` 403, `NOT_FOUND` 404(없음 또는 다른 사용자 소유), `VALIDATION` 400, `PAYLOAD_TOO_LARGE` 413, `VERSION_CONFLICT` 409, `IDEMPOTENCY_CONFLICT` 409, `DRAFT_CONFIRMED` 409(확정된 초안 편집·이동 시도), `METHOD_NOT_ALLOWED` 405, `NOT_ACCEPTABLE` 406, `INTERNAL_ERROR` 500. AI 기능은 `AI_DISABLED` 503, `AI_RATE_LIMITED` 429, `AI_UNAVAILABLE` 502, `NO_VISITS` 422를 추가로 쓴다(아래 AI 절).
- **날짜·시각.** `localDate`는 `YYYY-MM-DD`, `localTime`은 `HH:mm`. 둘 다 사용자가 입력한 현지 값이며 시간대 변환을 하지 않는다.
- **사진 URL.** 응답의 `thumbnailUrl`은 `/api/v1/photos/{id}/thumbnail`. 카카오 세션은 `<img>` 요청에도 쿠키로 인증된다. 데모 사용자 헤더가 켜진 환경에서만 `<img>`가 헤더를 못 보내는 대신 `?u={userId}` 쿼리를 허용한다(소유권 검증은 동일).

### 객체

```text
Photo      { id, fileName, width, height, thumbnailUrl,
             takenAt|null ("YYYY-MM-DDTHH:mm:ss"), takenOffset|null ("+09:00"), hasGps }
Place      { id, name, latitude|null, longitude|null, address|null, categoryCode|null, categoryName|null }
Draft      { id, batchId, version, status: "OPEN"|"CONFIRMED", localDate|null, localTime|null,
             place: Place|null, companion|null, note|null, photos: Photo[], visitId|null,
             grouping: Grouping|null }
Grouping   { kind: "AUTO"|"REVIEW", reviewReason: "NO_GPS"|"NO_TIME"|null, gapLimitMinutes, radiusLimitMeters,
             firstTakenAt|null, lastTakenAt|null, longestGapMinutes|null, radiusMeters|null, edited }
Visit      { id, version, localDate|null, localTime|null, place: Place|null, companion|null, note|null,
             photos: Photo[], sourceDraftId }
MapPin     { place: Place(providerUrl 포함), visitCount, visits: [{ id, localDate|null, localTime|null, coverThumbnailUrl|null, rating|null }] }
```

### 엔드포인트

| 메서드·경로 | 요청 | 응답 |
| --- | --- | --- |
| `POST /api/v1/uploads` | multipart `photos`(1~10개), 헤더 `Idempotency-Key`(필수, 1~100자) | `202` `{batchId, accepted: Photo[], rejected: [{index, fileName, code, message}], draftIds}`. 신규 응답의 `draftIds`는 빈 배열이다. 분석 전 사진은 `takenAt`, `takenOffset`이 null이고 `hasGps`는 false다. 같은 키·같은 파일 내용(파일 이름 제외) 재전송은 `200`과 그 배치의 현재 상태(`accepted`는 배치 사진, `draftIds`는 현재 초안, `rejected`는 빈 배열), 같은 키·다른 파일은 `409 IDEMPOTENCY_CONFLICT`. 유효한 파일이 0개면 배치를 만들지 않고 `400 VALIDATION`(details에 rejected) |
| `GET /api/v1/uploads` | | `200` `[{batchId, status, createdAt, photoCount, pendingPhotoCount, processedPhotoCount, openDraftCount, thumbnailUrls}]` 최신 업로드순, 최대 50개. 분석 작업이 `QUEUED`·`RUNNING`·`RETRY_WAIT`이거나 확정 방문에 들어가지 않은 사진(`pendingPhotoCount`)이 1장 이상인 배치만 담는다. 모두 확정했거나 비운 배치는 빠진다. `thumbnailUrls`는 확정하지 않은 사진 썸네일 최대 4개(접수순). 업로드 화면과 홈의 "이어서 정리"가 이 목록을 쓰고, 브라우저에 업로드 번호를 따로 저장하지 않는다 |
| `DELETE /api/v1/uploads/{batchId}` | 본문 없음 | `204`. OPEN 초안과 확정 방문에 들어가지 않은 사진(파일 포함)을 지운다. 확정한 방문과 그 사진, 배치 자체는 남는다. 지울 것이 없어도 `204`. 분석 작업이 진행 중이면 `409 ANALYSIS_ACTIVE`, 다른 사용자의 배치나 없는 배치는 `404` |
| `GET /api/v1/uploads/{batchId}` | | `{batchId, status, photoCount, draftCount, openDraftCount, createdAt, revision, attempts, processedPhotoCount, editable, proposedDraftCount}` |
| `GET /api/v1/uploads/{batchId}/photos` | | `200 Photo[]` 접수순. 분석 전에 접수된 사진과 이미 확정한 사진도 포함 |
| `POST /api/v1/uploads/{batchId}/photos` | multipart `photos` | `202` 신규 사진만 담은 `UploadResponse`. 미분류 사진을 분석하는 작업을 접수하며 `draftIds`는 비어 있다. 배치 내 전체 사진은 최대 10장·100MB |
| `DELETE /api/v1/uploads/{batchId}/photos/{photoId}` | 본문 없음 | `204`. 확정 전 사진만 삭제한다. 연결된 초안은 version을 올리고, 남은 사진이 없으면 초안도 삭제한다. 확정한 사진은 `409 DRAFT_CONFIRMED`. 사진의 배치·소유자 불일치 또는 삭제된 사진은 `404` |
| `POST /api/v1/uploads/{batchId}/analysis` | 본문 없음 | `202` 배치 상태. 실패 후 다시 시도하거나 완료한 배치를 재분석한다. 활성 작업이 있으면 `409 ANALYSIS_ACTIVE` |
| `GET /api/v1/uploads/{batchId}/drafts` | | `Draft[]` id 오름차순 |
| `POST /api/v1/uploads/{batchId}/drafts` | `{}` | `201 Draft` 빈 초안 |
| `POST /api/v1/uploads/{batchId}/drafts/move` | `{photoIds: [..], targetDraftId, targetVersion}` | `200 Draft[]`(배치의 전체 초안). 사진은 같은 배치의 OPEN 초안에서만 이동. 원본·대상 초안의 version을 1 올림. 사진이 모두 빠진 원본 초안은 삭제. 날짜가 없는 대상 초안은 가장 이른 촬영 시각의 날짜(시각도 비어 있으면 그 시각, 분 단위)로 채움. 대상 version 불일치 `409 VERSION_CONFLICT` |
| `PATCH /api/v1/drafts/{draftId}` | `{version, localDate, localTime, placeId, companion, note}` (편집 가능 필드 전체를 보냄, null은 비움) | `200 Draft` version+1 |
| `DELETE /api/v1/drafts/{draftId}` | | `204`. 사진이 없는 OPEN 초안만. 사진이 있으면 `400` |
| `POST /api/v1/drafts/{draftId}/confirm` | `{version}` | 최초 `201 Visit`, 이미 확정된 초안이면 version과 상관없이 `200`과 기존 Visit. 조건은 사진 1장 이상, 방문 날짜 입력이다. 시각과 장소는 비워 둘 수 있다. 방문이 삭제된 초안은 `404` |
| `GET /api/v1/places` | | 내 장소 목록에 표시되는 `Place[]` 이름순 |
| `POST /api/v1/places` | `{name(1~100자), latitude, longitude, address(선택, 200자 이하)}` 좌표는 둘 다 있거나 둘 다 null, 범위 검사 | `201 Place` |
| `PATCH /api/v1/places/{id}` | `{name(1~100자)}` | `200 Place`. 내 장소의 별명을 바꾸고, 연결된 기록에도 반영 |
| `DELETE /api/v1/places/{id}` | | `204`. 내 장소 목록에서만 제거하며 기존 기록에서 계속 조회 가능 |
| `GET /api/v1/visits` | `from`, `to`(선택, 포함 범위), `placeId`(선택) | `Visit[]` `localDate` 오름차순(null은 마지막), 같은 날 `localTime` 오름차순(null은 마지막), id |
| `GET /api/v1/visits/map` | `from`, `to`(선택) | `MapPin[]`. 좌표 있는 장소만, 기간 내 방문이 있는 장소만. 핀은 placeId 기준으로 묶음 |
| `GET /api/v1/visits/{visitId}` | | `Visit` |
| `PATCH /api/v1/visits/{visitId}` | `{version, localDate, localTime, placeId, companion, note}` (편집 가능 필드 전체를 보냄, null은 비움) | `200 Visit` version+1. version 불일치 `409 VERSION_CONFLICT` |
| `PUT /api/v1/visits/{visitId}/photos` | multipart `version`(필수), `order`(1~10개, 순서대로 기존 사진 id 또는 새 파일 자리 `new:i`), `photos`(새 파일, 선택) | `200 Visit` version+1. 기록의 사진 목록을 `order`대로 통째로 바꾼다. 첫 장이 대표 사진이다. 빠진 사진은 행과 파일을 지운다. 새 사진은 원본 업로드 배치와 원본 초안에 붙여 재분석·정리할 업로드에 다시 잡히지 않는다. 새 사진은 분석하지 않으므로 날짜·시각·장소는 그대로다. 순서가 바뀌면 AI 색인을 다시 대기열에 넣는다. version 없음, 0장·11장 이상, 중복, 이 기록에 없는 사진 id, 자리를 받지 못한 파일, 읽을 수 없는 파일은 `400`(저장한 파일은 지움). version 불일치 `409 VERSION_CONFLICT`, 남의 기록은 `404` |
| `DELETE /api/v1/visits/{visitId}?version=n` | version 필수 | `204`. version 불일치 `409 VERSION_CONFLICT`, 이미 삭제됐으면 `404` |
| `GET /api/v1/photos/{photoId}/thumbnail` | | `image/jpeg`, 긴 변 480px, EXIF 없음 |

### 방문 수정·삭제 계약

스키마는 `V3__visit_edit_delete.sql`이다. `visit.version`(기존 행은 0)을 추가하고 `visit.local_date`를 nullable로 바꾼다.

- **날짜 미상.** `localDate`가 null인 방문이다. 확정과 수정 모두 날짜가 필수라 새로 생기지 않으며, 이 규칙 전에 저장된 방문만 해당한다. 그런 방문은 수정할 때 날짜를 넣어야 한다. `from`과 `to`가 모두 없으면 목록과 지도에 포함하고(각 목록의 마지막), 하나라도 있으면 둘 다에서 제외한다. 날짜가 없어도 `localTime`은 그대로 저장한다.
- **삭제 범위.** 한 트랜잭션에서 방문, 원본 초안, 사진 행과 연결을 삭제하고 커밋 뒤 원본·썸네일 파일을 지운다. 복구할 수 없다. 장소는 남긴다.
- **업로드 배치.** 삭제 후에도 남긴다. 같은 멱등 키로 같은 파일을 다시 보내면 사진을 되살리지 않고 `200`과 남아 있는 사진·초안(없으면 빈 배열)을 돌려준다.
- **확정된 초안.** `CONFIRMED` 초안 응답의 날짜·시각·장소·동행인·메모는 연결된 방문의 현재 값이다.
- **고아 파일 정리.** 1시간마다 저장소를 훑어 `photo` 행이 없고 마지막 수정이 24시간 지난 파일을 지운다. 앱이 만든 이름 형식(`{userId}/{uuid}.jpg|png`, `{userId}/{uuid}_thumb.jpg`)만 대상이다. `photo` 테이블이 비어 있는데 지울 파일이 있으면 DB 연결 오류일 수 있어 건너뛰고 경고를 남긴다. 설정은 `visitlog.storage.cleanup.enabled`, `interval`, `grace`다. 같은 저장소를 다른 DB로 실행하면 원래 DB의 사진을 지울 수 있어 기본은 꺼 두고, DB와 볼륨이 짝지어진 Compose에서만 켠다(`VISITLOG_STORAGE_CLEANUP_ENABLED`).

### 자동 묶음 계약

스키마는 `V4__photo_metadata_grouping.sql`이다. `photo`에 촬영 시각·오프셋·좌표를, `visit_draft`에 묶음 종류와 당시 기준을 추가한다. 기존 초안은 `MANUAL`이고 기존 사진은 다시 분석하지 않는다. 접수 후 별도의 분석 워커가 처리한다.

**EXIF.** JPEG만 읽는다. 값이 없거나 잘못되면 누락으로 처리하고 업로드는 거부하지 않는다.

- 촬영 시각은 `DateTimeOriginal`만 쓴다. 수정 시각, 업로드 시각, GPS 시각으로 대신하지 않는다. 형식이 잘못됐거나 1900~2100년을 벗어나면 누락이다.
- `takenAt`은 카메라에 기록된 현지 시각이고 시간대를 변환하지 않는다. 오프셋을 모르면 `takenOffset`이 null이다.
- 좌표 (0, 0)과 범위를 벗어난 좌표는 누락이다. 사진 응답에는 `hasGps`만 보낸다. 같은 묶음 내 모든 사진에 유효한 좌표가 있고 반경 기준을 만족하면 소유자의 초안에 첫 사진의 좌표를 `사진 촬영 위치`로 넣는다. 이 장소는 내 장소 목록에 표시되지 않으며 초안에서 변경하거나 비울 수 있다.

**묶음 규칙.** 시각과 좌표가 모두 있는 사진만 자동으로 묶는다.

- 시각이 있는 사진 전체에 오프셋이 있으면 실제 시점순, 하나라도 없으면 현지 시각순으로 정렬한다.
- 직전 사진과 45분 이하, 120m 이하이고, 묶음의 평균 좌표에서 모든 사진까지 120m 이하이면 같은 묶음이다(경계 포함).
- 기준은 `visitlog.grouping.max-gap`(분 단위), `visitlog.grouping.max-radius-meters`이며 환경 변수 `VISITLOG_GROUPING_MAX_GAP`, `VISITLOG_GROUPING_MAX_RADIUS_METERS`로 바꾼다. 이후 실행하는 분석부터 적용한다.

| 초안 | 담는 사진 | 제안 값 |
| --- | --- | --- |
| `AUTO` | 같은 묶음 | 첫 사진의 날짜, 시각, 위치. 자정을 넘겨도 첫 사진 날짜 |
| `REVIEW` / `NO_GPS` | 시각은 있고 좌표가 없는 사진. 촬영 날짜마다 1개 | 날짜. 촬영 시각이 모두 같은 분이면 시각도 제안. 같은 방문이라는 뜻이 아님 |
| `REVIEW` / `NO_TIME` | 시각이 없는 사진(PNG 포함). 분석 대상마다 1개 | 유효한 좌표가 모두 반경 기준을 만족하면 위치 |
| `MANUAL` | 사용자가 만든 초안, V4 이전 초안 | 없음. 응답의 `grouping`은 null |

`draftIds`와 초안 목록은 `AUTO`(시간순), `NO_GPS`(날짜순), `NO_TIME` 순서다.

**근거.** `gapLimitMinutes`와 `radiusLimitMeters`는 묶을 당시의 기준이다. 나머지 수치는 현재 초안에 있는 사진으로, 묶을 때와 같은 시각 비교 방식을 써서 계산하고 올림한다. `longestGapMinutes`와 `radiusMeters`는 `AUTO`에만 있다. 사진이 들어오거나 나가면 `edited`가 true가 된다. 이때 제안된 날짜와 시각은 바꾸지 않는다. 같은 멱등 키의 재전송은 다시 묶지 않으므로 사용자가 고친 값이 유지된다.

### 비동기 분석 계약

스키마는 `V5__async_analysis.sql`이다. 배치에는 현재 revision을 기록하고, `analysis_job`은 배치와 revision의 조합을 유일하게 유지한다. 임대 시각과 실행 토큰은 서버 내부에서 관리한다.

- 최초 업로드는 배치, 수락한 사진, revision 1 작업을 한 트랜잭션에서 기록한다. 워커는 사진 원본에서 EXIF 촬영 정보를 읽고 기존 시간·거리 규칙으로 묶는다. 요청은 파일 검증과 썸네일 생성에 필요한 회전값을 처리한다.
- 작업 상태는 `QUEUED`, `RUNNING`, `RETRY_WAIT`, `READY`, `FAILED`다. `attempts`는 현재 revision에서 선점한 횟수이고, `processedPhotoCount`는 해당 실행에서 분석을 끝낸 사진 수다. 재선점 시 분석 진행량이 초기화된다. 배치 상태와 재분석은 소유자에게만 공개한다.
- 워커는 60초 임대를 기본으로 사용한다. 임대가 만료되면 다른 실행이 다시 선점할 수 있다. 한 revision당 실행은 최대 3회이며, 일시 오류 후 기본 대기는 5초와 15초다. 현재 실행 토큰과 유효한 임대 조건을 만족해야 진행과 완료를 기록할 수 있다.
- `editable`은 최초 분석 결과가 게시된 뒤 true가 된다. 최초 게시 전 빈 초안 생성은 `409 ANALYSIS_PENDING`를 반환한다. 최초 게시와 작업 완료는 한 트랜잭션이다. V5 이전 배치는 `READY`, revision 0, `editable: true`다.
- 수동 재시도와 재분석은 다음 revision을 만든다. 배치에 아직 초안에 연결되지 않은 사진이 있으면 그 사진만 분석해서 새 초안을 만든다. 일반 재분석의 제안은 별도로 저장되며 `proposedDraftCount`로 확인할 수 있다. 사용자는 분석 중에도 기존 초안을 편집할 수 있다. 방문 삭제로 배치의 사진이 제거되면 기존 재분석 제안을 지우고, 삭제 전 사진을 읽은 일반 재분석의 제안은 게시하지 않는다.
- 사진 추가와 삭제는 활성 분석 중에 `409 ANALYSIS_ACTIVE`를 반환한다. 사진을 추가하면 분석 작업이 함께 접수된다. 추가 사진끼리 새 초안으로 묶은 뒤 기존 초안으로 옮길 수 있다. 추가 사진을 받은 배치는 이후 분석에서 OpenAI 이미지 분석을 사용하지 않으며 이미 저장한 힌트는 유지한다. 삭제는 사진·초안 연결과 재분석 제안을 정리하며 커밋 뒤 원본과 썸네일 파일을 삭제한다. 기존 초안의 방문 정보와 다른 사진은 보존한다.

### 업로드 검증

- 형식은 JPEG·PNG·WebP. 확장자나 Content-Type이 아니라 파일 시그니처와 실제 디코딩으로 판단한다. 실패 코드는 `UNSUPPORTED_TYPE`(시그니처 불일치), `DECODE_FAILED`(디코딩 실패), `EMPTY_FILE`.
- 장당 10MB, 파일 합계 100MB(multipart 요청은 헤더 포함 105MB), 11장 이상은 `400`. 촬영 시각·위치·방향은 JPEG와 WebP의 EXIF에서 읽고 PNG는 읽지 않는다. 한도 초과 요청은 `413 PAYLOAD_TOO_LARGE`. 프런트는 한도를 넘는 선택을 전송 전에 막는다.
- 디코딩은 썸네일 크기에 맞춰 서브샘플링하고, 4천만 화소를 넘는 이미지는 `DECODE_FAILED`로 거부한다. 썸네일과 `width`·`height`에는 EXIF 회전값을 반영한다(V4 이전에 올린 사진은 그대로).
- 원본은 `visitlog.storage.dir`(기본 `./.data/photos`) 아래 사용자별 디렉터리에 무작위 키로 저장한다. 원래 파일 이름은 DB와 응답에만 두고 로그에 남기지 않는다.
- DB 기록이 실패하면 저장한 파일을 지운다.

### 1단계 완료 조건

1. 이틀치 샘플(6장 이상)을 올리고 초안을 나눠 사진을 옮긴 뒤 각 초안에 장소·날짜를 지정해 확정할 수 있다.
2. 같은 장소를 서로 다른 날짜에 두 번 확정하면 지도 핀 1개(방문 2개), 타임라인 카드 2개로 보인다. 날짜 필터를 바꾸면 지도와 타임라인이 같이 바뀐다.
3. 이미지가 아닌 파일, 확장자 위조, 깨진 이미지는 파일별로 거부되고 나머지는 접수된다.
4. 같은 초안 확정을 다시 보내면 방문이 하나만 남고 `200`으로 같은 방문을 돌려준다.
5. 다른 사용자의 배치, 초안, 방문, 사진, 장소는 모든 경로에서 `404`다.

### 홈의 최근 방문과 누적 숫자

`GET /api/v1/visits/recent?limit=8`은 날짜가 있는 내 확정 방문을 1~8건까지 조회한다. 기본 한도는 8이다. 날짜와 알려진 시각의 내림차순으로 조회하고, 같은 날의 시간 미상 방문은 알려진 시각 뒤에 둔다. 정렬 값이 같으면 ID 내림차순을 사용한다. 응답은 `[{id, localDate, localTime, placeName, note, coverThumbnailUrl}]`이다. 날짜 미상은 타임라인에서 볼 수 있다.

`GET /api/v1/me/summary`는 홈 `내 기록` 카드의 누적 숫자 `{placeCount, photoCount, journalCount}`를 돌려준다. `placeCount`는 내 확정 방문에 지정된 서로 다른 장소 수(장소 미정 방문은 세지 않음), `photoCount`는 확정 방문에 들어 있는 사진 수(초안 사진 제외), `journalCount`는 일기를 쓴 날 수다. 기간 조건은 없다.

### 장소 검색과 확정

- `GET /api/v1/places/search`는 `mode=keyword|address|nearby|suggest`, 검색어 `q`, 선택적인 `draftId`와 `wide`, 주변 검색용 `category=food|cafe|tourism|culture`를 받는다. 응답은 `{items, center, mine}`다(`mine`은 `suggest`에서만 채운다). 사용자 소유 초안의 사진 좌표만 검색 중심으로 쓴다.
- **주변 장소 추천 (`mode=suggest&draftId=`).** 초안 사진에 좌표가 있으면 초안 카드에 "이 근처 장소일까요?"를 보여 준다. 좌표가 없으면 빈 결과다.
  - `mine`: 내가 저장한 장소(임시 "사진 촬영 위치" 제외) 중 사진에서 300m 안의 것, 가까운 순 최대 3곳, `{place, distanceMeters}`. 카카오 분류 그룹이 없는 장소(예: `교육,학문 > 교육단체`)는 카카오 주변 검색으로 찾을 수 없어서 내 장소로 보완한다. 고르면 그 장소를 바로 쓴다.
  - `items`: 카카오 분류 그룹 `FD6`·`CE7`·`AT4`·`CT1`·`AC5`·`SW8`·`AD5`를 각각 주변 검색해 300m 안의 장소를 합치고 가까운 순 최대 5곳. 내가 이미 저장한 카카오 장소는 `mine`으로만 보인다. 결과는 사진 좌표(약 10m 칸) 기준으로 10분 메모리 캐시한다. 일부 그룹 호출이 실패하면 나머지로 답하고, 모두 실패하면 오류를 돌려준다.
  - 카카오 결과를 고르면 `POST /api/v1/places/import`에 `mode=suggest`, `draftId`로 보내 기존 가져오기와 같이 검증한다.
  - 상가 밀집 지역에서는 GPS 오차로 실제 장소가 5곳 밖으로 밀릴 수 있다. 그때는 장소 고르기의 이름 검색을 쓴다.
- `POST /api/v1/places/import`는 검색 조건, `providerPlaceId`, 사용자가 확인한 `name`, 선택적 `latitude`·`longitude`를 받아 `Place`를 반환한다. 같은 사용자·제공처·장소 ID는 같은 장소를 다시 사용하고, 이번 요청의 이름과 좌표(있을 때)로 바꾼 뒤 내 장소 목록에 다시 표시한다. 이 장소를 쓰는 기존 기록에도 반영된다. `address`는 서버가 다시 조회한 검색 결과의 주소를 저장한다. 카카오 결과를 고르면 화면이 결과의 상호를 별명 입력란에, 결과 좌표를 핀에 미리 채운다. 사용자는 저장 전에 별명과 핀을 고치거나 사진 촬영 위치로 바꿀 수 있고, 기록에는 카카오 장소 ID와 사용자가 확인한 별명·핀을 저장한다. 제공처 장소 ID가 없는 주소 결과는 직접 쓴 별명과 결과 주소로 `POST /api/v1/places`에 저장한다. 내 장소 목록과 장소 선택 칸은 이름 아래에 주소를 표시한다. 검색 결과의 `categoryCode`(카카오 그룹 코드, 예: `FD6`, `CE7`, 없으면 null)와 `category`(카카오 분류 경로, 예: `음식점 > 한식`)도 서버가 다시 조회한 결과에서 장소의 `categoryCode`·`categoryName`으로 저장한다. 분류는 카카오 값을 그대로 쓰고 사용자가 고치지 않는다. 직접 찍은 장소와 주소 결과로 만든 장소는 둘 다 null이다. [카카오 장소 정보 저장 안내](https://devtalk.kakao.com/t/api/152312/2)
- 키 미설정 `503 PLACE_SEARCH_DISABLED`, 공급자 요청 제한 `429 PLACE_RATE_LIMITED`, 조회 실패 `502 PLACE_SEARCH_UNAVAILABLE`, 선택한 결과 변경 `409 PLACE_RESULT_CHANGED`에서 직접 장소 등록을 사용할 수 있다.

### 내 별점과 하루 일기

- 초안과 방문에 `rating`을 추가한다. 정수 1~5 또는 미입력(`null`)이며, 편집 요청에서 키를 생략하면 저장된 별점을 유지하고 명시적 `null`로 지울 수 있다. 기존 `note`는 화면에서 `메모`로 이어 쓰고, 확정 시 초안의 별점과 메모를 함께 저장한다.
- `GET /api/v1/journals?from&to`는 양 끝을 포함한 기간의 내 일기 목록을 날짜 오름차순으로 반환한다. `GET /api/v1/journals/{localDate}`는 해당 날짜의 `{localDate, version, title, body, mood}` 또는 `404`를 반환한다.
- `PUT /api/v1/journals/{localDate}`에 `{version, title, body, mood}`를 보낸다. 새 일기는 `version: null`로 요청하고 `201`, 수정은 현재 버전으로 요청하고 `200`을 받는다. 제목(필수, 100자)과 감정(필수)을 보내고, 내용(`body`)은 4,000자까지 선택이다. 감정은 `LOVED`, `JOYFUL`, `EXCITED`, `CALM`, `NEUTRAL`, `DISAPPOINTED`, `SAD`, `TIRED` 중 하나다. 제목이나 감정이 없으면 `400`이다. 이 규칙 전에 저장된 감정·제목 없는 일기는 그대로 조회되며, 수정할 때 두 항목을 채운다.
- `DELETE /api/v1/journals/{localDate}?version=N`는 내 일기를 삭제하고 `204`를 반환한다. 저장·삭제 시 버전 충돌은 `409`다. 일기는 방문과 독립적이라 방문을 삭제하거나 다른 날짜로 옮겨도 유지된다.

### 방문 날씨

`GET /api/v1/visits/weather?visitIds=1,2`는 한 번에 최대 50개의 ID를 받는다. 키는 내 방문 ID이며 값은 `{code, lowC, highC, timeZone, provisional, areaKey}`이다. 캐시에 값이 없는 방문과 다른 사용자 ID는 응답에 나타나지 않는다. 저장한 장소 좌표를 소수점 둘째 자리로 반올림하고 현지 방문 날짜와 짝지어 캐시 키로 쓴다. `areaKey`는 이 반올림 좌표를 기준으로 같은 날짜에 날씨를 공유하는 방문을 묶을 때 사용한다. 날짜와 위치가 바뀌면 새 기준으로 조회하므로 늦게 도착한 이전 응답이 현재 기록에 붙지 않는다. 워커 오류는 방문 저장과 독립적으로 재시도한다. `GET /api/v1/drafts/{draftId}/weather`는 소유한 편집 중 초안의 저장된 날짜와 장소 좌표에 대한 날씨를 같은 형식으로 반환한다. 값이 아직 없거나 조회 조건이 없으면 `204`, 소유한 초안이 없으면 `404`다. 워커는 확정 방문을 우선하고 초안도 같은 캐시에서 갱신한다.

새 일기 날짜 선택의 기본값은 한국시간의 오늘이다. 하루 일기 화면은 선택한 날에 위치가 있는 확정 방문의 날씨를 열 때 조회한다. 같은 날씨 조회 위치는 한 줄로 묶고 첫 두 곳을 먼저 표시한다. 일기 본문에는 날씨를 복사하지 않으며 방문을 수정하면 해당 날짜 화면의 날씨도 최신 방문 기준으로 갱신된다.

### 방문과 일기 페이지

- `GET /api/v1/visits/page`는 방문 목록(검색 결과 등)용이다. `from`, `to`는 양 끝을 포함한다. `dates=all`(기본)은 조건에 맞는 확정 방문, `dates=unknown`은 날짜 미상 방문만 조회하며 날짜 범위와 함께 쓸 수 없다. 전체 기간에서는 날짜 미상 방문을 양쪽 정렬 모두 끝에 둔다. 같은 날짜의 시각 미상 방문도 알려진 시각 뒤에 둔다. 날짜·시각이 같으면 ID로 순서를 결정한다.
- `GET /api/v1/journals/page`는 사용자 일기를 일기 날짜로 정렬한다. 선택적인 `from`, `to`로 기간을 제한할 수 있다.
- 두 API는 `order=newest|oldest`(기본 `newest`), `limit`(기본 20, 범위 1~50), 선택적인 `cursor`를 받고 `{items, nextCursor}`를 돌려준다. `items`는 기존 방문 또는 일기 객체 배열이고, `nextCursor: null`은 마지막 페이지다. 다음 호출에는 직전 커서와 같은 정렬·필터를 전달한다. 조건을 바꾸면 커서 없이 첫 페이지부터 조회한다. 잘못된 커서나 조회 조건은 `400`이다. 기존 배열 조회 경로 `/visits`, `/journals`는 유지한다.

### 이미지 장소 단서와 외부 평가

- `GET /api/v1/analysis/capabilities`는 `{imageHints}`를 돌려준다. 켜져 있으면 신규 업로드 요청에서 `imageAnalysis=true`를 보낼 수 있다. 기본은 false다. 파일 배열과 이미지 분석 동의가 모두 같아야 기존 멱등 키에 대한 재전송이다. 기존 배치는 동의하지 않은 상태에서 시작한다.
- 동의한 배치는 초안마다 대표 사진을 우선 고르고 배치 전체 최대 4장의 EXIF 없는 썸네일을 OpenAI에 보낸다. `GET /api/v1/drafts/{draftId}/image-hints`는 초기 분석이나 재분석에서 얻은 사진별 `{photoId,name,category}` 배열을 반환한다. 소유 초안에 현재 들어 있는 사진만 포함한다. 상호·종류는 카카오 장소 검색에 넣을 수 있으며, 기존 방문과 초안을 자동 변경하지 않는다.
- 분류가 저장되기 전에 연결된 카카오 장소는 워커가 1분마다 최대 10곳씩 장소 이름과 좌표로 카카오 키워드 검색을 다시 하고, 같은 장소 ID의 결과에서 분류와(비어 있으면) 주소를 채운다. 찾지 못한 장소는 빈 그룹 코드로 표시해 다시 검색하지 않는다. 카카오 REST 키가 없으면 건너뛰고, 제공처 오류가 나면 다음 실행에서 이어 간다. 로그에 장소 정보를 남기지 않는다.
### Days 피드

- `GET /api/v1/days/page`는 확정 기록이나 일기가 있는 현지 날짜를 하루에 하나씩 돌려준다. 일기만 있는 날도 포함하고, 날짜가 없는 기록은 어느 날에도 넣지 않는다.
- `order=newest|oldest`(기본 `newest`), `limit`(날짜 수, 기본 20, 1~50), `cursor`, 선택적인 `from`·`to`(양 끝 포함)를 받는다. 응답은 `{items, nextCursor}`이고 `items`는 `{localDate, visits: Visit[], journal: Journal|null}`이다. `visits`는 그날 기록을 시각순(시각 없는 기록은 끝)으로 담는다.
- 커서는 사용자·기간마다 다르다. 다른 조건의 커서, 잘못된 커서, `from`이 `to`보다 늦은 요청은 `400`이다. 날씨는 기존 `GET /visits/weather`로 따로 조회한다.

### 찜 폴더

- `GET /api/v1/lists`는 내 폴더를 만든 순서로 `[{id, name, color, placeCount}]` 반환한다. `POST /api/v1/lists`에 `{name(1~30자), color}`를 보내 `201`로 만들고, `PATCH /api/v1/lists/{listId}`로 이름과 색을 바꾸고, `DELETE /api/v1/lists/{listId}`(`204`)로 지운다. 색은 `red|orange|yellow|green|blue|purple|pink|gray`이고 폴더는 사용자당 50개까지다. 폴더를 지워도 장소와 기록은 남는다.
- `GET /api/v1/places/{placeId}`는 `{place: Place, listIds}`를 반환한다. 방문 기록이 없는 장소(찜만 한 장소)도 조회된다.
- `PUT /api/v1/places/{placeId}/lists`에 `{listIds}`를 보내 그 장소가 들어 있는 폴더 목록을 통째로 바꾸고 `{place, listIds}`를 받는다. 빈 배열은 모든 폴더에서 뺀다. 같은 요청을 다시 보내도 결과가 같다. 폴더에 넣은 장소는 내 장소 목록에도 다시 보인다.
- `GET /api/v1/lists/places`는 폴더에 하나 이상 들어 있는 내 장소를 최근에 넣은 순서로 `[{place, listIds, savedAt}]` 반환한다.
- 안 가 본 장소는 지도 위치 검색 결과를 `POST /api/v1/places/import`로 내 장소로 만든 뒤 폴더에 넣는다. 내 것이 아닌 폴더나 장소는 `404`다.

- `GET /api/v1/places/external-ratings/capabilities`는 `{googleMaps}`를 돌려준다. 방문 상세에서 명시적으로 요청하는 `GET /api/v1/places/{id}/external-rating`은 사용자가 저장한 장소명과 좌표를 기준으로 Google Places에서 명확한 후보 하나(정규화한 이름 일치, 50m 이내)를 찾았을 때 `{rating,count,sourceUrl}`를 돌려준다. 결과가 없거나 애매하면 `204`다. 외부 평점은 저장하거나 내 별점과 함께 계산하지 않는다. 지도 화면에는 이 평점을 표시하지 않는다. 지도 화면은 `GET /visits/map`의 방문별 `rating`(내 별점)으로 장소별 평균을 보여 주고, 카카오에서 가져온 장소는 `place.providerUrl`로 카카오맵 장소 페이지를 연결한다. 지도 화면의 위치 검색은 `GET /places/search`(`mode=keyword|address`, `draftId` 없음)를 지도 이동에만 쓰고 장소를 저장하지 않는다.

### AI 검색·일기 초안

설계 이유, 프롬프트, 측정, 규모가 바뀔 때 검토할 것은 [AI 활용](ai.md)에 있다.

외부 호출은 SSAFY GMS 프록시의 Gemini Interactions API(`visitlog.ai.endpoint`, 기본 `https://gms.ssafy.io/gmsapi/generativelanguage.googleapis.com/v1beta/interactions`, 모델 `gemini-3.8-flash`, `store:false`)와 임베딩 API(`visitlog.ai.embedding.endpoint`, 기본 `.../v1beta/models/gemini-embedding-2:embedContent`, 768차원)를 쓴다. GMS는 `gemini-embedding-001`을 지원하지 않는다. 키는 환경 변수 `GMS_KEY`를 `VISITLOG_AI_API_KEY`로 넘기고, `VISITLOG_AI_ENABLED=true`일 때만 호출한다. 벡터 검색만 끄려면 `VISITLOG_AI_EMBEDDING_ENABLED=false`. 외부 호출은 DB 트랜잭션 밖에서 실행하고, 로그에는 상태 코드만 남긴다.

- **숨은 검색 색인(V15).** 초안을 확정하면 같은 트랜잭션에서 색인 대기 행(`visit_tagging`)을 만든다. 워커는 대기 행이 없는 기존 방문도 차례로 넣는다. 방문 수정에서 장소나 메모가 바뀌면 다시 대기열에 넣는다(별점·날짜·동행만 바뀌면 그대로).
  - 워커는 사진 썸네일(EXIF 없음) 최대 4장, 장소명, 메모를 Gemini에 보내 검색 태그 5~10개와 한두 문장 설명을 받는다. 동행·파일 이름·좌표는 보내지 않는다. 태그는 소문자·앞뒤 공백 제거·중복 제거 후 20자 이하만 최대 10개를 `visit_search_tag`에, 설명(200자)은 `visit_search_doc`에 저장한다.
  - 이어서 `장소: …/태그: …/설명: …` 문서를 `RETRIEVAL_DOCUMENT`로 임베딩해 단위 벡터(float32 리틀 엔디언)와 모델 이름을 `visit_search_doc`에 저장한다. 메모 원문과 동행은 이 문서에 넣지 않는다. 임베딩만 실패하면 태그는 저장하고 벡터는 비운다(`DONE`). 다음 색인 때 다시 만든다.
  - 사진·장소명·메모가 모두 없으면 `SKIPPED`, Gemini 실패는 5초·60초 뒤 재시도하고 3회째에 `FAILED`다. AI가 꺼져 있으면 대기 상태로 남는다. AI 분석은 서비스의 일부로, 첫 로그인 때 받는 필수 약관 설명에 Gemini로 보내는 항목(썸네일·장소명·메모·검색어, 동행인 제외)을 적어 알린다. 별도의 선택 동의는 두지 않는다(V22에서 `ai_consent` 제거).
  - 태그와 설명은 화면과 `Visit` 응답에 보이지 않는다. 검색과 일기 초안에만 쓴다.
- `GET /api/v1/ai/capabilities`는 `{search, vectorSearch, journalDraft}`를 돌려준다. `vectorSearch`는 AI와 임베딩 설정이 모두 켜져 있을 때 true다.
- **검색.** `GET /api/v1/visits/page`와 `GET /api/v1/journals/page`는 선택적인 `q`(앞뒤 공백 제거 후 1~50자, 넘으면 `400`)를 받는다. 커서는 `q`까지 같은 조건에서만 유효하다.
  - 방문 검색은 관련도 순이다. 한 방문은 가장 높은 단계에 한 번만 나온다.
    1. 장소명·메모·동행이 `q`를 포함
    2. AI 태그가 `q`를 포함
    3. AI 연관어(Gemini가 `q`를 넓힌 최대 10개, 예: 햄버거 → 버거·피자·치킨·패스트푸드) 중 하나를 태그·장소명·메모가 포함. 동행은 보지 않는다.
    4. `q`의 `RETRIEVAL_QUERY` 임베딩과 방문 문서 임베딩(같은 모델)의 코사인 유사도가 `visitlog.ai.embedding.min-similarity`(기본 0.65) 이상이고, 그 검색어의 최고 점수에서 `relative-margin`(기본 0.05) 이내, 최대 30건
  - 1~3단계 안은 요청한 날짜 정렬(`order`), 4단계는 유사도 내림차순이다. 날짜 필터와 `dates=unknown`을 함께 쓸 수 있다. 검색 결과는 전체 최대 200건이고, 커서는 이 순위의 위치를 담는다.
  - `ai=false`(기본 `true`)는 1·2단계만으로 모델을 부르지 않고 바로 답한다. 화면은 이 결과를 먼저 보여 주고 전체 결과로 바꾼다. 1·2단계는 두 응답에서 같은 순서로 맨 앞에 온다. 커서는 같은 `ai` 값에서만 유효하다.
  - **검색어 해석 저장(V16).** 연관어(온도 0)와 검색어 임베딩은 성공한 부분만 `search_interpretation`에 검색어(앞뒤 공백 제거, 소문자) 기준으로 저장해 계속 쓴다. 같은 검색어는 서버를 재시작해도 같은 연관어·벡터로 찾고, 설정한 모델이 바뀐 부분만 다시 묻는다. 사용자 ID는 저장하지 않고 화면에 보이지 않는다. 결과가 바뀌는 것은 기록이 새로 색인될 때뿐이다.
  - 없는 부분은 두 호출을 병렬로 보낸다(각 8초 제한). 조회 결과는 메모리에도 10분 캐시하고, 실패한 부분은 저장하지 않고 30초만 비워 둔다. 같은 검색어의 동시 해석은 한 번만 호출하고, 모델 호출은 서버 전체에서 1분에 30회로 제한한다(넘으면 저장된 부분과 1·2단계만). AI가 꺼져 있거나 실패해도 검색은 `200`이다.
  - 일기 검색은 제목·본문이 `q`를 포함하는 일기다(날짜 정렬, 기존 커서). `ai=true`(기본 `false`)이면 방문 검색과 같은 검색어 해석의 연관어 중 하나를 포함하는 일기도 찾는다(예: 고기 → 삼겹살). 해석은 검색어마다 저장된 값을 같이 쓰므로 같은 검색어로 방문을 함께 찾으면 모델을 한 번만 부른다. 커서는 같은 `ai` 값에서만 유효하다.
  - `GET /api/v1/search/interpret?q=`는 `{terms:[string], vector:boolean}`로 AI가 더한 연관어와 벡터 사용 여부를 돌려준다. 검색 화면의 안내 문구에 쓴다.
- **일기 초안.** `POST /api/v1/journals/{localDate}/draft`는 선택 본문 `{mood?, keywords?}`(폼에서 고른 기분 코드, 사용자가 적은 키워드 50자 이내)를 받는다. 그날 내 확정 방문(시각순)의 장소명·시각·AI 태그(방문당 5개)·사진 장면 설명(색인 때 저장한 한두 문장, 사진은 다시 보내지 않음)·별점·메모와 날씨, 기분(본문 값, 없으면 저장된 일기의 기분), 키워드를 보내 아주 짧은 `{title, body}`(방문이 있으면 2~3문장, 없으면 1~2문장. 서버에서 제목 20자, 본문 150자로 자름)를 돌려준다. 저장하지 않는다. 동행 필드의 이름은 보내지 않고 "동행 있음"으로만 알린다. 메모는 원문(방문당 500자까지)을 보내므로 메모에 적은 내용은 외부로 나간다. 하루 일기 화면의 초안 버튼 아래에 이를 알린다. 그날 방문이 없고 키워드도 없으면 `422 NO_VISITS`, 기분 코드가 틀리거나 키워드가 50자를 넘으면 `400`, AI가 꺼져 있으면 `503 AI_DISABLED`, 사용자당 1분에 5회를 넘으면 `429 AI_RATE_LIMITED`, 공급자 실패는 `502 AI_UNAVAILABLE`이다.
