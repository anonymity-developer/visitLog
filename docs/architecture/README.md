# 아키텍처 그림

발표 자료에 붙이는 그림이다. 배경은 투명하고, PNG는 2배 해상도다.

| 파일 | 내용 |
| --- | --- |
| `visitlog-architecture.png` / `.svg` | 기술 스택 구성: GitHub → CI → (main 성공 시) CD → GHCR → EC2(Nginx·Spring Boot API+워커·MySQL·사진 볼륨), 브라우저의 카카오맵 SDK, 외부 API(Gemini·Kakao·Open-Meteo·OpenAI·Google Places) |
| `visitlog-search-flow.png` / `.svg` | AI 검색 흐름: 기록을 확정할 때 색인(Gemini 태그·임베딩), 기록·일기를 검색할 때 하이브리드 순위 |

## 다시 그리기

SVG는 스크립트로 만든다. 로고는 [Simple Icons](https://simpleicons.org)(CC0)에서 받아 `icons/`에 두었다. AWS·OpenAI·Open-Meteo는 Simple Icons에 없어 글자 배지로 그린다.

```bash
cd docs/architecture
python make_architecture.py icons visitlog-architecture.svg
python make_search_flow.py icons visitlog-search-flow.svg
```

PNG는 SVG를 브라우저에서 2배로 렌더링해 저장한다. 예: Chrome `--headless --force-device-scale-factor=2 --default-background-color=00000000 --screenshot`.

그림 내용은 [compose.ec2.yaml](../../compose.ec2.yaml), [CI](../../.github/workflows/ci.yml), [Deploy](../../.github/workflows/deploy.yml), [데이터·API](../data-api.md)의 AI 검색 절과 맞춘다. 설정이 바뀌면 그림도 같이 고친다.
