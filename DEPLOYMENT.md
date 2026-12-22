# DokHub 운영 배포 체크리스트

## 1. 노출된 인증정보 교체

과거 Git 이력에 들어간 값은 현재 파일에서 제거했더라도 이미 노출된 것으로 간주합니다.

- YouTube Data API 키 폐기 후 새 키 발급
- Chzzk Client ID/Secret 재발급
- NID_AUT, NID_SES 세션 폐기 후 새 세션 발급
- MySQL 사용자 암호 변경
- Git 이력을 `git filter-repo` 또는 BFG로 정리한 뒤 원격 저장소 강제 푸시

이력 재작성 전에는 저장소 백업과 협업자 공지가 필요합니다.

## 2. Render 백엔드 환경변수

다음 값을 Render의 Secret/Environment 설정에 등록합니다.

- `DB_URL`: `jdbc:mysql://.../dokhub?...` 형식
- `DB_USERNAME`
- `DB_PASSWORD`
- `YOUTUBE_API_KEY`
- `CHZZK_CLIENT_ID`
- `CHZZK_CLIENT_SECRET`
- `CHZZK_NID_AUT`
- `CHZZK_NID_SES`
- `CHZZK_LIVE_ENABLED=true`
- `CHZZK_CHAT_ENABLED=true`
- `ADMIN_API_KEY`: 충분히 긴 임의 문자열
- `CORS_ALLOWED_ORIGINS`: 실제 프런트 도메인을 쉼표로 구분

Docker 이미지는 `prod` 프로필로 실행하며 Render가 제공하는 `PORT` 값을 자동으로 사용합니다.

## 3. 데이터베이스

1. 운영 DB를 먼저 백업합니다.
2. 제공된 세 테이블이 `V1__baseline.sql`과 일치하는지 확인합니다.
3. 애플리케이션 DB 사용자에게 테이블 조회 권한과 `flyway_schema_history` 생성 권한을 부여합니다.
4. 첫 배포 로그에서 Flyway baseline 등록과 Hibernate validation 성공을 확인합니다.

기존 비어 있지 않은 DB는 버전 1로 baseline 처리되며 기존 테이블을 다시 만들지 않습니다.

## 4. Netlify

- Base directory: `frontend`
- Build command: `npm run build`
- Publish directory: `dist`
- `/api/*` 프록시 대상이 현재 Render 백엔드 주소인지 확인
- 커스텀 도메인을 사용하면 해당 도메인을 `CORS_ALLOWED_ORIGINS`에도 추가

프런트엔드는 기본적으로 같은 도메인의 `/api`를 사용하므로 `VUE_APP_API_BASE_URL` 설정은 필요하지 않습니다.

## 5. 배포 후 확인

- `GET /api/health`가 `status: ok` 반환
- 홈의 각 채널 탭과 다음 페이지 동작
- AI 채널 활동 요약 표시
- 다시보기 목록 표시
- 방송 ON/OFF 상태 전환
- 독채팅 DB 저장 및 조회
- 영상 클릭 시 `video_click_log` 적재
- 관리 캐시 API가 키 없이 401/503을 반환하고 올바른 `X-Admin-Key`에서만 동작

## 6. Render 무료 인스턴스의 메모리와 통신량

Docker 기본 실행 옵션은 힙을 192MB로 제한하고 Serial GC를 사용합니다. 코드 캐시는 48MB, 직접 버퍼는 32MB로 제한합니다. 힙 외에도 메타스페이스, 스레드, 네이티브 라이브러리 메모리가 필요하므로 이 설정이 프로세스 전체의 512MB 이하 사용을 보장하지는 않습니다.

- Render에 기존 `JAVA_TOOL_OPTIONS`가 있으면 이미지의 기본값을 덮어쓰므로 확인합니다. 다른 JVM 옵션 변수의 `-Xmx` 중복 지정도 확인합니다.
- 이미지 기본값: `-Xms64m -Xmx192m -Xss512k -XX:+UseSerialGC -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError`
- `prod` 프로필은 Tomcat 작업 스레드 최대 16개, DB 연결 최대 3개/유휴 최소 1개로 제한합니다. 부하가 몰리면 요청 대기나 시간 초과가 발생할 수 있습니다.
- YouTube 캐시는 종류별 64~256개/6시간으로 제한하고 동일 키의 동시 요청을 합칩니다. Spring에서 관리하는 채널 활동 요약 캐시도 최대 128개로 제한합니다.
- 클릭 분석은 기본 조건(30일/5개)만 30분마다 미리 계산합니다. 다른 조건은 최대 32개/30분 동안 보관하고 요청할 때 계산합니다.
- Chzzk 방송 상태 조회 간격은 기본 2분입니다. `CHZZK_LIVE_CACHE_MILLIS`로 조절할 수 있으며, 방송 시작·종료 표시와 채팅 연결 시작도 그만큼 늦어질 수 있습니다.
- 방송 상태 API 오류나 조회 한도에 도달하면 마지막 상태를 유지합니다. 정상 조회가 성공하기 전까지 방송 상태 표시가 오래된 값일 수 있습니다.
- 채팅 재연결은 한 번씩 실행하며 방송 종료 시 예약을 취소합니다. 공식 Session 연결이 종료되면 이벤트 리스너를 제거합니다.
- 외부 REST 호출은 연결 5초/읽기 10초 시간 제한을 적용합니다. 전체 방송 목록을 여러 페이지 조회하는 작업 전체의 시간 제한은 아닙니다.

### 통신량 확인

Render의 `Service-Initiated`는 Aiven으로 보내는 DB 요청, YouTube/Chzzk API 요청 등 서비스에서 외부로 보내는 통신을 포함합니다. 외부 DB/API에서 Render로 들어오는 응답은 송신량과 구분합니다. 월 누적 합계만으로 어느 목적지가 원인인지 확정할 수 없습니다.

1. 배포 전후 같은 길이의 구간에서 Render 서비스 Metrics의 `Service-Initiated` 증가량과 메모리 그래프를 비교합니다. 이미 누적된 월 사용량은 배포로 감소하지 않습니다.
2. 서비스 시작 직후뿐 아니라 방송 중, 재연결 후, 6시간 캐시 갱신 이후에도 메모리를 확인합니다.
3. `CHZZK_CHAT_ENABLED=false`로 배포하면 채팅 수집이 중단되므로, 원인 분리 목적으로 사용할 때 수집 공백을 감수할 수 있는 시간에만 적용합니다. 방송 상태 조회는 별도 `CHZZK_LIVE_ENABLED`로 제어합니다.
4. Aiven 연결은 기존 TLS 설정을 유지합니다. 비밀번호·쿠키·API 키·실제 접속 URL을 로그에 출력하지 않습니다.

Render 무료 웹 서비스는 15분 동안 들어오는 요청이 없으면 중지되며 임의 재시작도 가능합니다. 메모리 최적화만으로 무료 무중단 운영을 보장할 수 없습니다. 현재 제한과 송신량 정책은 [무료 서비스 문서](https://render.com/docs/free)와 [대역폭 문서](https://render.com/docs/outbound-bandwidth)를 확인합니다.
