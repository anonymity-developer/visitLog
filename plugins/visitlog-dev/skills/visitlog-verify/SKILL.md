---
name: visitlog-verify
description: Verify VisitLog behavior and regressions before handoff, including analysis failures, visit confirmation, and date-filtered map and timeline.
---

1. `codex.md`의 검증 표와 `docs/implementation.md`를 읽고 변경 범위에 맞는 시나리오를 고른다.
2. 가능하면 QA와 리뷰를 독립적으로 진행한다. QA는 실제 명령과 시나리오를 실행하고 리뷰는 계약과 diff를 확인한다.
3. 사진 분석을 바꿨다면 GPS·날짜 누락, 인접 후보, 공급자 실패를 확인한다. 확정·조회를 바꿨다면 중복 확정, 다른 사용자 접근, 같은 장소 재방문과 날짜 필터를 확인한다.
4. 명령, 통과·실패·미실행, 실호출·고정 응답 여부를 남긴다. 필요한 의존성이 아직 없으면 실행 가능한 정적 검증까지만 기록한다.
