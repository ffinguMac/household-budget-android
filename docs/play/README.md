# Google Play 제출 체크리스트

문서: [스토어 등록정보](store-listing.md) · [데이터 보안·선언 답변](data-safety.md) · [테스터 안내](tester-guide.md)

## 준비
- [ ] `ffingumac@gmail.com` 정하고 스토어 문서와 `docs/privacy/index.html`에 채우기
- [ ] 개인정보처리방침 공개 확인: https://ffingumac.github.io/household-budget-android/privacy/ (GitHub Pages가 /docs에서 서빙되는지)
- [ ] release 서명(keystore.properties)으로 AAB 빌드, Play 앱 서명 사용
- [ ] 아이콘 512x512, 피처 그래픽 1024x500, 휴대폰 스크린샷 2장 이상(샘플 데이터, 실제 거래·은행 로고 없이)
- [ ] 데모 영상(알림 접근 안내 시트 포함) 비공개 링크 준비

## 콘솔 입력
- [ ] 앱 만들기(이름, 한국어, 앱, 무료)
- [ ] 스토어 등록정보 입력 → store-listing.md
- [ ] 개인정보처리방침 URL
- [ ] 앱 액세스 → data-safety.md 4
- [ ] 광고: 없음 → data-safety.md 9
- [ ] 콘텐츠 등급 → data-safety.md 7
- [ ] 타겟층: 18+ → data-safety.md 8
- [ ] 데이터 보안 → data-safety.md 1~3 (시스템 백업 항목 직접 확인)
- [ ] 금융 기능 선언 → data-safety.md 5
- [ ] 권한 선언(알림 리스너) → data-safety.md 6
- [ ] 트레이더 상태: 비판매자 → data-safety.md 9
- [ ] 카테고리: 금융

## 테스트와 출시
- [ ] 비공개 테스트 트랙 만들기, 테스터 목록 등록 → tester-guide.md
- [ ] 테스터 12명 이상, 14일 연속 유지(개인 계정 조건, 최신 값 확인)
- [ ] 프로덕션 액세스 신청 후 프로덕션 출시

## 공식 도움말 (제가 아는 한 맞는 주소예요. 열어서 확인하세요)
- 데이터 보안 섹션: https://support.google.com/googleplay/android-developer/answer/10787469
- 개인정보처리방침/사용자 데이터 정책 센터: https://support.google.com/googleplay/android-developer/topic/9858052
- 앱 콘텐츠 정보 입력: https://support.google.com/googleplay/android-developer/answer/9859455
- 테스트 요구사항(개인 계정 신규 앱): https://support.google.com/googleplay/android-developer/answer/14151465
- 자동 백업(Android 개발자): https://developer.android.com/identity/data/autobackup
- 알림 리스너 API: https://developer.android.com/reference/android/service/notification/NotificationListenerService
