# 데이터 모델과 API

## 주요 엔티티

| 엔티티 | 필드와 제약 |
| --- | --- |
| UploadBatch | id, userId, mode, status, createdAt. userId와 업로드용 멱등 키 조합에 유니크 제약 |
| Photo | id, batchId, 원본·썸네일 키, MIME, EXIF localDateTime·offset, nullable 위도·경도 |
| AnalysisJob | id, batchId, revision, status, attempts, availableAt, leaseUntil, leaseToken. 배치와 revision 조합에 유니크 제약 |
| VisitDraft | id, batchId, version, proposedLocalDate, proposedLocalTime, status, 편집 값 |
| DraftPhoto | draftId, photoId. 미확정 사진은 한 초안에만 배정 |
| PlaceCandidate | draftId, providerPlaceId, 표시 이름, 거리, 근거, 후보 순위. 저장 가능한 필드는 제공처 검증 후 결정 |
| Visit | id, userId, sourceDraftId, placeId, customPlaceName, localDate, localTime, companion, note, rating. sourceDraftId에 유니크 제약 |
| VisitPhoto | visitId, photoId, displayOrder. 같은 원본 사진을 두 번 확정하지 않도록 photoId에 유니크 제약 |
| Place | 내부 id, provider와 providerPlaceId, 위치. 직접 입력 장소는 사용자가 캡처한 이름과 선택한 핀을 기반으로 저장 |

## 날짜와 장소 조회

- 방문 날짜와 시각은 사용자가 확인한 현지 값입니다. 작업 및 업로드 이력은 UTC로 저장합니다.
- 기간은 현지 방문 날짜의 양 끝을 포함합니다. 시간 미상은 해당 날짜 마지막에 두고, 날짜 미상은 별도로 노출합니다.
- 날짜 필터는 지도와 타임라인에서 공유합니다. 날짜가 선택되면 그날 방문과 좌표가 있는 핀을 호출합니다. 좌표가 없는 방문은 타임라인과 목록에서 조회됩니다.
- 같은 장소 핀의 그룹 키는 내부 placeId입니다. 별도 근거 없이 좌표 근접만으로 같은 장소로 합치지 않습니다.
- 기본 목록은 `(user_id, local_date, local_time, id)`, 장소별 기록은 `(user_id, place_id, local_date, id)` 인덱스로 시작합니다. 이름·메모·동행인 키워드는 사용자 범위를 제한해 조회하고, 데이터와 실행 계획을 보며 검색 인덱스를 결정합니다.

## HTTP API 초안

| 메서드와 경로 | 요청·응답 |
| --- | --- |
| `POST /api/v1/uploads` | multipart `photos`, `Idempotency-Key`. `202`와 batchId, 파일별 수락·오류 목록 |
| `GET /api/v1/uploads/{batchId}` | 작업 상태, 파일별 경고, 분석 진행량, 검토 가능한 초안 수 |
| `GET /api/v1/uploads/{batchId}/drafts` | 초안, 연결 사진, 장소 후보와 근거 |
| `PATCH /api/v1/uploads/{batchId}/drafts` | 묶음 병합·분리·사진 이동. 변경 대상별 version으로 동시 편집 검증 |
| `PATCH /api/v1/drafts/{draftId}` | 날짜·장소·메모 등 편집, version으로 동시 편집 검증 |
| `POST /api/v1/drafts/{draftId}/confirm` | 검토한 version으로 확정. 최초 성공은 `201`, 재요청은 기존 Visit와 `200` |
| `GET /api/v1/visits` | `from`, `to`, `placeId`, `q`, `cursor`, `includeUnknownDate`로 조회 |
| `GET /api/v1/visits/map` | `from`, `to`, 선택 영역 `bounds`에 맞는 장소별 핀과 방문 수 |
| `GET /api/v1/visits/{visitId}` | 방문 상세 |
| `PATCH /api/v1/visits/{visitId}` | 날짜·장소·동행인·메모·별점 수정 |
| `DELETE /api/v1/visits/{visitId}` | `204`. 방문 참조를 제거하고 연결이 없는 원본의 삭제를 예약 |
| `GET /api/v1/photos/{photoId}/thumbnail` | 사용자 소유권 확인 뒤 썸네일 반환 |

## 오류와 제한

모든 읽기·쓰기는 인증 세션에서 userId를 사용합니다. 리소스가 없거나 소유자가 다르면 `404`를 반환합니다. 초안 version 충돌이나 동일 멱등 키의 다른 요청은 `409`로 처리합니다. 단일 배치는 최대 20장, 장당 10MB, 전체 60MB를 개발 초기값으로 사용하고 부하 측정 후 조정합니다. 컨테이너와 프록시의 업로드 제한도 함께 맞춥니다. 규격 위반은 `400` 또는 `413`과 원인을 돌려줍니다. 초기 접수 형식은 JPEG와 PNG로 정하고 HEIC는 샘플 확보 후 검증합니다.
