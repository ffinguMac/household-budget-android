# Household Budget (Android)

월급일 기준 "한 달"로 수입·지출을 관리하는 안드로이드 가계부 앱입니다. 은행·카드 앱의 결제 알림을 읽어 자동으로 기록하고, 기록은 기기 안에만 저장합니다.

## 주요 기능

- **월급일 기준 한 달**: 월급일(1–31)부터 다음 월급일 전날까지를 한 달로 계산합니다. 주말·공휴일이면 앞 평일로, 31일이 없는 달은 말일로 맞춥니다. 월급일이 지나면 지난 한 달은 자동으로 "지난 기록"에 보관합니다.
- **알림 자동 기록**: 정해 둔 금융 앱의 결제 알림에서 금액·가맹점·시각만 읽어 가계부에 적습니다. 알림 접근을 켜기 전에 안내와 동의 화면을 거칩니다.
  - 어디에 쓴 돈인지 모르는 알림은 **확인할 거래**에 모아 한 건씩 정리합니다.
  - "다음부터 자동 기록"을 켜 두면 같은 가맹점은 선택한 카테고리로 바로 적고, 끄면 매번 물어봅니다.
  - 모임통장 입금, 이자, 캐시백 알림은 제외하고, 내 계좌 간 이체로 의심되는 알림은 확인할 거래에 올립니다.
- **더치페이**: 확인할 거래에서 인원수(2~20명)를 고르면 나눈 내 몫(원 단위 반올림)만 기록하고, 메모에 "(N명 더치)"를 남깁니다.
- **화면**: 가계부(요약·목록·필터), 달력(날짜별 거래), 통계(주별·카테고리별 지출), 설정. 가운데 + 버튼으로 직접 입력합니다.
- **예산·현금·고정지출**: 카테고리별 예산, 예산과 따로 모아 두는 현금, 매달 정한 날 자동으로 적는 고정지출(WorkManager로 하루에 한 번쯤 확인).
- **백업과 복원**: 파일로 백업하고 복원하며, 복원 직전 상태로 되돌릴 수 있습니다. 거래 내역은 파일로 내보낼 수 있습니다.
- **그 밖에**: 금액 가리기(블러), 라이트·다크·휴대폰 설정 따라가기 테마, 기록 리마인더, 앱 안 **사용 방법**(설정 → 사용 방법, 업데이트 후 처음 한 번 안내).

## 기술 구성

- Kotlin, Jetpack Compose, **Room**(로컬 DB, 현재 버전 12), **DataStore**, **WorkManager**
- 모듈
  - `:core`: 안드로이드와 무관한 순수 Kotlin 도메인(월급일 기준 기간 계산 `PeriodResolver`, 알림 문구 해석, 가맹점 이름 정리, 더치페이 계산 등)
  - `:app`: 화면, DB, 알림 수신 서비스, 백업
- `minSdk` 26, `compileSdk`·`targetSdk` 36, 패키지 `io.github.ffingumac.householdbudget`
- 인터넷 권한을 쓰지 않습니다. 기록은 기기 밖으로 나가지 않습니다.

## 문서

- [`docs/SPEC.md`](docs/SPEC.md): 월급일 기준 기간 계산 명세
- [`docs/play/`](docs/play/README.md): Google Play 제출 체크리스트, 스토어 등록정보, 데이터 보안 답변, 테스터 안내
- [`docs/privacy/index.html`](docs/privacy/index.html): 개인정보처리방침
- [`docs/superpowers/`](docs/superpowers): 기능별 설계·구현 계획
- [`.cursor/rules/android-budget.mdc`](.cursor/rules/android-budget.mdc): Cursor 규칙

## 빌드와 테스트

1. Android Studio에서 이 폴더(`household-budget-android`)를 연다.
2. 루트에 `local.properties`를 두고 `sdk.dir=...`를 설정한다.
   - 처음 받았다면 [`local.properties.example`](local.properties.example)을 복사해서 경로를 고친다.
   - 또는 환경 변수 `ANDROID_HOME`(또는 `ANDROID_SDK_ROOT`)에 SDK 위치를 지정한다.
3. JDK 17이 필요하다.
4. 명령어 (Windows는 `gradlew.bat`)

   ```bash
   ./gradlew :core:test                 # 도메인 단위 테스트 (SDK 불필요)
   ./gradlew :app:testDebugUnitTest     # 앱 단위 테스트 (SDK 필요, Robolectric이 처음에 파일을 내려받음)
   ./gradlew :app:assembleDebug         # 디버그 APK
   ```

`master`에 올리는 변경은 PR로 올리고, GitHub Actions의 `Android checks`(`build-and-test`)가 위 테스트와 디버그 빌드를 통과해야 합니다.

## 릴리스 빌드

Play에 올리는 서명 키는 저장소 밖에 둡니다. [`keystore.properties.example`](keystore.properties.example)을 복사해 루트에 `keystore.properties`로 만들고 값을 채웁니다(이 파일은 커밋하지 않습니다).

```bash
./gradlew :app:bundleRelease
```

`keystore.properties`가 없으면 release 빌드가 debug 키로 서명되며, 그 결과물은 Play에 올릴 수 없습니다. 올리기 전에 `keytool -printcert -jarfile <aab>` 결과에 "Android Debug"가 없는지 확인합니다. 버전 코드는 Play에 올라간 최대 코드보다 커야 합니다.
