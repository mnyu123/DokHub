# DokHub 인수인계

최종 정리: 2026-12-22 (v1.6). 다른 PC에서 이어서 작업할 때 이 문서부터 읽습니다.
Claude에게는 "HANDOFF.md 읽고 이어서 하자"라고 하면 됩니다.

> 공개 저장소입니다. 키, 비밀번호, 토큰, 쿠키, 대화 내보내기 파일은 올리지 않습니다.

## 1. 현재 상태

v1.5와 v1.6 모두 `main`에 병합되어 운영에 배포됐습니다.

| 버전 | 내용 |
|---|---|
| v1.5 | 방송 중일 때 홈에 방송 제목, 게임, 시청자 수, 방송 시간 표시 |
| v1.6 | 치지직 앱 삭제 방지용 토큰 로그인, 하루 1회 `유저 정보 조회` 호출 |

### 아직 확인할 것

- [ ] 2026-12-23 오전 11시~정오쯤 Render 로그에 `[DOKHUB] Chzzk 앱 유지용 토큰 갱신 및 유저 정보 조회 완료`가 찍히는지
- [ ] 며칠 안에 치지직 개발자센터의 `유저 정보 조회` 사용량이 0에서 올라가는지
- [ ] 다음 방송 때 홈에 제목, 게임, 시청자 수, 방송 시간이 나오는지
- [ ] (선택) Netlify PR 미리보기를 끌지 결정 (5번 항목)

## 2. 무슨 일이 있었나

**증상:** 방송 중에도 사이트가 계속 오프라인으로 표시됐습니다.

**원인:** 치지직 개발자센터의 앱이 삭제되어 API가 `401 INVALID_CLIENT`를 반환했습니다. 조회에 실패하면 마지막 상태를 유지하는데, 서버가 재시작되면 그 값이 `off`로 초기화됩니다.

**앱이 삭제된 이유:** [공식 문서](https://chzzk.gitbook.io/chzzk/chzzk-api/tips)에 "최근 90일간 API Scope 사용량이 0인 애플리케이션은 삭제됩니다"라고 적혀 있습니다. 방송 조회(`/open/v1/lives`)는 Client ID/Secret만 쓰는 API이고 문서의 Scope 목록에 없습니다. 그래서 매일 호출해도 사용량이 0이었던 것으로 **추정**합니다. 개발자센터 사용량이 올라가면 확정됩니다.

**해결:** 새 앱의 키를 Render에 등록하고, Access Token으로 Scope API를 하루 한 번 호출하게 했습니다(v1.6).

오류 구분: `INVALID_CLIENT`는 앱 삭제나 키 불일치, `INVALID_TOKEN`은 토큰 만료입니다.

## 3. 작업 규칙

- **커밋 메시지:** `v1.x 설명` 형식. 버전은 특별하게 바뀐 것이 있을 때만 올리고, 그 외에는 현재 버전(지금은 `v1.6`)을 그대로 씁니다.
- **로그:** 모든 로그는 `[DOKHUB]`로 시작합니다. 토큰, 키, 응답 본문은 남기지 않습니다.
- **배포:** `master`에 푸시 → PR(master → main) → 병합. `main`에 병합되면 Render(서버)와 Netlify(화면)가 자동 배포합니다. Render는 약 4분 걸립니다.
- **DB 변경:** 이미 적용된 `V1`~`V5` 파일은 수정하지 않고 `V6__이름.sql`부터 새로 만듭니다.
- **방송 표시 항목:** 제목, 게임, 시청자 수, 방송 시간만 보여줍니다. 팔로워 수는 넣지 않기로 했습니다.

## 4. 다른 PC에서 시작하기

필요한 것: JDK 17, Node.js, Git. 로컬 서버까지 켜려면 MySQL도 필요합니다.

```powershell
git clone https://github.com/mnyu123/DokHub.git
```

이미 받아둔 폴더가 있으면 그 폴더에서 실행합니다. 수정 중인 파일이 있으면 먼저 커밋해 둡니다.

```powershell
git checkout master
```

```powershell
git pull origin master
```

**백엔드 테스트** (`backend` 폴더, MySQL 없이 실행됩니다)

```powershell
.\mvnw.cmd test
```

JDK 버전 오류가 나면 `JAVA_HOME`이 JDK 17을 가리키는지 확인합니다.

**화면** (`frontend` 폴더)

```powershell
npm ci
```

```powershell
npm run serve
```

`http://localhost:3000`에서 열리고, `/api` 요청은 `localhost:8080`의 로컬 서버로 갑니다.

**로컬 서버 환경변수:** 항목은 `backend/.env.example`에 있습니다. 실제 값은 Git에 없으므로 안전한 방법으로 따로 옮깁니다.

> **주의:** 로컬 서버를 운영 DB에 연결하지 마세요. 치지직 Refresh Token은 일회용이라, 로컬에서 갱신되면 운영 서버와 충돌해 다시 로그인해야 할 수 있습니다.

## 5. 운영 방법

### 치지직 다시 로그인

아래 경우에 필요합니다.

- 로그에 `다시 로그인해 주세요`가 나왔을 때
- 앱을 새로 만들거나 Client Secret을 재발급했을 때 (Render의 `CHZZK_CLIENT_ID`, `CHZZK_CLIENT_SECRET`도 교체)
- 30일 넘게 토큰을 갱신하지 못했을 때

개발자센터 앱 설정: Scope는 `유저 정보 조회`, 로그인 리디렉션 URL은 `https://dokhub-api.onrender.com/api/chzzk/auth/callback`입니다.

PowerShell에서 실행하고 Render에 등록한 `ADMIN_API_KEY`를 입력한 뒤, 열린 페이지에서 10분 안에 로그인합니다.

```powershell
Start-Process (Invoke-RestMethod -Method Post -Uri "https://dokhub-api.onrender.com/api/chzzk/auth/start" -Headers @{ "X-Admin-Key" = (Read-Host "ADMIN_API_KEY") }).loginUrl
```

### 문제가 생겼을 때

| 증상 | 확인할 것 |
|---|---|
| 방송 중인데 오프라인 표시 | Render 로그에서 `INVALID_CLIENT` 검색 → 개발자센터에 앱이 있는지, 키가 맞는지 |
| 채팅이 안 쌓임 | 방송 상태가 `on`이어야 연결됩니다. 그다음 `CHZZK_NID_AUT`, `CHZZK_NID_SES` 쿠키 만료 여부 |
| 서버가 느리거나 꺼짐 | cron 사이트의 `dokhub-keepalive` 실행 기록. 서버가 켜지는 데 2분 넘게 걸립니다 |
| PR에서 Netlify 체크 4개 실패 | 로그가 `git ref pull/번호/head does not exist`이면 미리보기만 실패한 것이라 병합해도 됩니다 |

Netlify 미리보기 실패는 PR을 만든 직후 GitHub이 준비되기 전에 가져가려는 타이밍 문제로 보이지만 확정하지는 못했습니다. 미리보기를 안 쓴다면 Netlify 설정의 Deploy Previews를 끄면 됩니다. 운영 배포에는 영향이 없습니다.

## 6. 관련 코드

| 파일 | 역할 |
|---|---|
| `backend/.../service/ChzzkLiveService.java` | 방송 상태와 정보 조회 (2분 캐시, 실패 시 마지막 값 유지) |
| `backend/.../service/ChzzkTokenService.java` | 토큰 발급, 암호화 저장, 갱신, Scope 호출 |
| `backend/.../controller/ChzzkAuthController.java` | 관리자용 로그인 시작·상태 조회, 로그인 콜백 |
| `backend/.../service/ChzzkChatService.java` | 독채팅 수집 (chzzk4j, 네이버 쿠키 로그인) |
| `backend/src/main/resources/db/migration/V5__chzzk_token.sql` | 토큰 테이블 |
| `frontend/src/state/liveStatus.js`, `frontend/src/components/LiveStatus.vue` | 방송 상태 갱신과 표시 |

토큰 동작: 1시간마다 확인해 마지막 갱신 후 24시간이 지났으면 갱신합니다. 서버가 꺼져 있었어도 켜지면 이어서 처리합니다. 암호화 키는 Client Secret에서 만들기 때문에 Secret이 바뀌면 기존 토큰은 읽을 수 없습니다.

## 7. 나중에 해볼 만한 것

- **방송 조회 대체 수단:** 공식 API가 실패하면 치지직 웹의 비공식 상태 API로 확인하는 방법. 앱이 또 삭제돼도 방송 체크가 유지되지만, 비공식이라 예고 없이 바뀔 수 있습니다.
- **독채팅을 공식 API로 전환:** 네이버 쿠키가 필요 없어지지만, 스트리머 본인이 직접 로그인하고 동의해야 합니다.

배포 환경변수와 체크리스트는 [DEPLOYMENT.md](DEPLOYMENT.md)에 있습니다.
