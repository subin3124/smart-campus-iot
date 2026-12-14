# 스마트 캠퍼스 IoT 서비스

네트워크구조및설계 기말 프로젝트 (학번 202301641, 김수빈).
센서·액추에이터 장치가 MQTT로 보내는 데이터를 받아 저장하고, 상태 판정·경보·환기 제어·웹 대시보드를 제공한다.

## 실행 방법

필요한 것: Docker Desktop (Compose v2). 별도 설정 파일이나 `.env` 복사는 필요 없다.

```
git clone https://github.com/subin3124/smart-campus-iot.git
cd smart-campus-iot
docker compose up -d --build
```

- 대시보드: http://localhost:8000 (호스트에 열리는 포트는 8000 하나뿐)
- 로그인 계정(채점용 테스트 계정): `viewer / viewer-pass`(조회), `manager / manager-pass`(환기 제어)
- 로그인 화면에서 학번(202301641)과 시뮬레이터가 보여 주는 prefix(`inu/sb863`)를 확인한다.
- 종료: `docker compose down` (데이터까지 지우려면 `docker compose down -v`)

비밀값은 `compose.yaml`의 `${VAR:-기본값}` 형태라 `.env` 없이 뜬다. 바꾸고 싶으면 `.env.example`을 `.env`로 복사해 고친다(`.env`는 커밋하지 않는다).
JWT 서명 키(`JWT_SECRET`)에는 기본값이 없다. 비워 두면 앱이 시작할 때 무작위 키를 만들며, 재시작하면 기존 토큰은 무효가 된다.

## 구성

| 서비스 | 역할 | 호스트 포트 |
|---|---|---|
| `mosquitto` | MQTT 브로커 (계정·ACL로 접근 제한) | 없음 |
| `sim` | 센서 시뮬레이터 (`sensor-sim/`, 키트 원본 그대로) | 없음 |
| `app` | Spring Boot 앱 (MQTT 수신, REST, SSE, 대시보드) | 8000 |

데이터 흐름: MQTT 수신 → 검증·중복 제거·상태 판정·경보 → 저장 큐 → SQLite(WAL) → REST/SSE.

## 채점

공개 채점기(키트 `grader/grade.py`)로 확인한 결과는 `grade-report/report.md`에 있다.
저장소를 새로 clone한 폴더에서 다음처럼 실행했다(스택이 내려가 있어야 한다).

```
python grade.py <clone한 폴더> --sim-dir <키트>/sensor-sim
```

## 문서

`docs/`에 구현 정리와 기능명세·통신·UML 문서(PDF)가 있다. AI 사용 기록은 `AI_LOG.md`.
