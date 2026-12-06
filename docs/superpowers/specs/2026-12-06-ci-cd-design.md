# CI/CD 설계: dev → master(출시 브랜치) PR 자동 리뷰와 머지 후 자동 배포

작성일 2026-12-06 · 기준 브랜치 `master` (f55c489)

## 1. 의도

"dev 브랜치에서 main으로 PR이 생기면 자동 리뷰하고, 머지되면 자동으로 새 버전으로 배포되도록 하고 싶어."

지금은 버전 코드를 손으로 올리고, 로컬에서 AAB를 만들어 Play Console에 직접 올린다. 이걸 "dev에서 작업 → master로 PR → 자동 검사·AI 리뷰 → 머지 → Play 테스트 트랙에 새 버전"으로 바꾼다.

## 2. 지금 상태 (2026-12-06에 확인한 사실)

| 항목 | 값 |
|---|---|
| 저장소 | `ffinguMac/household-budget-android`, PUBLIC |
| 기본 브랜치 | `master`. `dev` 없음. 원격 브랜치 38개(대부분 머지 끝난 것) |
| 열린 PR | 0개 |
| 브랜치 보호·룰셋 | 없음 |
| 저장소 시크릿 | 없음 |
| GitHub Pages | `master` 브랜치 `/docs` (legacy 빌드). 개인정보처리방침 URL이 Play에 등록돼 있다 |
| `github-pages` 환경 | 배포 허용 브랜치가 `master`, `gh-pages`로 고정돼 있다 |
| Actions 설정 | 기본 토큰 권한 read, 모든 액션 허용, SHA 고정 강제 없음 |
| 머지 설정 | squash·merge·rebase 모두 허용, 머지 후 브랜치 자동 삭제 꺼짐 |
| 기존 워크플로 | `.github/workflows/android-checks.yml`: 모든 PR과 `master` push에서 `:core:test :app:testDebugUnitTest :app:assembleDebug`. 잡 이름 `build-and-test`. 최근 실행 약 2분 30초, 성공 |
| 린트 | `:app:lintDebug`가 지금 오류 없이 통과한다(로컬에서 확인) |
| 버전 | `app/build.gradle.kts`에 `versionCode = 2`, `versionName = "1.0.1"` 하드코딩 |
| 서명 | 루트 `keystore.properties`(gitignore)를 읽는다. 없으면 **경고만 내고 debug 키로 서명**한다 |
| Play | 패키지 `io.github.ffingumac.householdbudget`, Play 앱 서명 사용. 내부 테스트 v1, 비공개 테스트 "Alpha" v2(검토 중). 프로덕션은 테스터 12명 × 14일 뒤에 신청 가능 |
| 커밋 수 | 218 |

MoAI가 만든 추적 안 되는 파일과 이 설계의 관계:

| 파일 | MoAI가 기대하는 것 | 이 설계에서 |
|---|---|---|
| `.moai/config/sections/git-strategy.yaml` | `main_branch: main`, squash 머지, github-flow | 이 저장소의 출시 브랜치는 `master`라 어긋난다. MoAI 설정은 이 작업에서 고치지 않는다. 기능 PR의 base는 `dev`다(8절 위험 참고) |
| `.github/workflows/label-sync.yml` | `main` push에서 라벨 동기화 | `main` 브랜치가 없어 자동으로는 돌지 않는다(수동 실행만). 커밋 여부와 수정은 이 작업 범위 밖 |
| `.github/branch-protection.json.gtmpl` | 승인 1명 필수, `enforce_admins: true` | **쓰지 않는다.** 혼자 쓰는 저장소에서는 자기 PR을 승인할 수 없어 머지가 영원히 막힌다. 4.2의 룰셋으로 대신한다 |
| `.github/actions/detect-language` | 언어 감지 | 쓰는 워크플로가 없다. 건드리지 않는다 |
| `.git_hooks/pre-push` | `make ci-local` | Makefile이 없어 건너뛴다. 영향 없음 |

## 3. 목표와 하지 않는 것

목표
- `dev` → `master` PR이 열리면 빌드·단위 테스트·린트가 돌고, AI가 리뷰 코멘트를 단다.
- 그 PR이 머지되면 서명된 AAB가 새 버전 코드로 Play 내부 테스트 트랙에 올라간다.
- 포크 PR이나 다른 브랜치에서는 어떤 시크릿도 읽을 수 없다.
- 주인이 손으로 할 일은 처음 한 번의 설정뿐이다.

하지 않는 것
- 프로덕션 자동 출시(아직 프로덕션 접근 권한이 없다).
- 내부 → Alpha 자동 승격. Play Console의 "출시 승격" 버튼으로 한다.
- 스토어 등록정보·스크린샷 자동 업로드.
- 계측 테스트(에뮬레이터) CI.
- AI 리뷰어가 코드를 고치거나 머지를 막는 것.
- 버전 이름(`1.0.1`) 자동 증가.
- MoAI 파일 커밋 여부 결정.

## 4. 결정

### 4.1 브랜치 모델 — `master`를 그대로 두고 `dev`만 만든다 (주인 결정)

- `master`가 기본·출시 브랜치로 남는다. 요청 문장의 "master"은 이 저장소에서 `master`다.
- `dev`를 `master`에서 만든다. 이름 바꾸기가 없으므로 **Pages(`master /docs`), `github-pages` 환경, 로컬 클론, 워크트리는 건드리지 않는다.**
- 검토했다가 택하지 않은 안: `master` → `main` 이름 바꾸기. MoAI 설정과는 맞지만 Pages 소스와 환경 허용 브랜치를 옮겨야 하고 개인정보처리방침 URL이 끊길 위험이 있다.
- 기본 브랜치는 `master`로 둔다. `dev`를 기본으로 하면 PR base가 자동으로 `dev`가 되지만, README·Pages·`workflow_dispatch`가 보는 브랜치가 출시본과 달라진다.

머지 방식
- 기능 브랜치 → `dev`: squash (지금 관례와 MoAI 설정 그대로).
- `dev` → `master`: **merge commit만.** squash나 rebase로 합치면 `dev`와 `master`의 커밋이 갈라져서 다음 PR마다 이미 들어간 커밋이 다시 보이고 충돌이 난다. merge commit이면 `master`의 내용이 항상 `dev`의 머지 시점 내용과 같다.
- `master`에는 `dev`에서 온 PR만 들어간다. 급한 수정도 `dev`를 거친다. 이 규칙은 검사 잡에서 강제한다(4.2).

### 4.2 PR 검사

기존 `android-checks.yml` 하나를 고친다. 새 워크플로를 만들지 않는다.

- 트리거: 모든 `pull_request`, `master`·`dev`로의 push.
- 단계: 지금 명령에 `:app:lintDebug`를 더한다. 잡 이름 `build-and-test`는 그대로 둔다(필수 검사 이름으로 쓴다).
- 맨 앞 단계에서 "base가 `master`인데 head가 같은 저장소의 `dev`가 아니면 실패"를 검사한다. 필수 검사가 실패하므로 그런 PR은 머지할 수 없다.
- 캐시: 이미 쓰는 `gradle/actions/setup-gradle@v4`가 한다. 더할 것 없다.
- 동시 실행: 같은 PR에 새 커밋이 오면 앞 실행을 취소한다. push 실행은 취소하지 않는다.
- 권한: `contents: read` 그대로.

룰셋(브랜치 보호 대신 Repository rulesets)

| 대상 | 규칙 |
|---|---|
| `master` | 삭제 금지, 강제 push 금지, PR 필수(승인 0명), 허용 머지 방식 `merge`만, 필수 검사 `build-and-test` |
| `dev` | 삭제 금지, 강제 push 금지, PR 필수(승인 0명), 필수 검사 `build-and-test` |

- 우회 권한자는 두지 않는다. 주인도 같은 규칙을 따른다. 정말 급하면 룰셋을 잠깐 끈다.
- "base 브랜치 최신 상태 필수"는 **끈다.** `master`에는 `dev`만 들어오므로 PR에서 검사한 내용이 머지 결과와 같다. 켜면 머지할 때마다 `master`의 merge commit을 `dev`로 되돌려 받아야 하는데, `dev`도 PR 필수라 그게 막힌다.
- `dev` 삭제 금지 규칙 덕분에 나중에 "머지 후 브랜치 자동 삭제"를 켜도 `dev`는 남는다.

### 4.3 자동 리뷰 — `anthropics/claude-code-action`, 코멘트만

| 안 | 비용·준비 | 평가 |
|---|---|---|
| **A (추천)** claude-code-action + `CLAUDE_CODE_OAUTH_TOKEN` | Claude 구독(Pro/Max) 한도 안에서 동작. 토큰 1개 | 이미 Claude Code를 쓰고 있다. 추가 과금이 없다. Room 마이그레이션·개인정보 같은 이 앱의 맥락을 프롬프트로 줄 수 있다 |
| A' 같은 액션 + `ANTHROPIC_API_KEY` | 쓴 만큼 과금 | 구독이 없거나 구독 한도를 CI와 나누기 싫을 때. Console에서 월 한도를 건다 |
| B GitHub Copilot 코드 리뷰 | Copilot 유료 플랜 필요. 시크릿 없음, 룰셋에서 자동 요청 | 이미 Copilot을 쓰고 있을 때만 이득 |
| C 규칙 기반(lint만) | 무료 | 4.2에서 이미 한다. "리뷰"는 아니다 |

- 트리거: `pull_request`(base `master`; opened, synchronize, reopened, ready_for_review). **`pull_request_target`은 쓰지 않는다.**
- 조건: head가 같은 저장소의 `dev`이고 draft가 아닐 때만 돈다. 포크 PR은 조건에서 걸러지고, 걸러지지 않더라도 `pull_request` 이벤트라 시크릿을 못 받는다.
- 권한: `contents: read`, `pull-requests: write`뿐. 코드에 쓰기 권한이 없어 리뷰어가 커밋할 수 없다.
- 도구 제한: PR 보기·diff 읽기·코멘트 달기만 허용한다.
- **머지를 막지 않는다.** 필수 검사에 넣지 않는다. 이유: 결과가 실행마다 다르고, 구독 한도나 장애로 실패하면 배포가 막히고, 혼자 쓰는 저장소라 최종 판단은 어차피 주인이 한다. 막는 것은 4.2의 테스트와 린트다.
- 비용 상한: 잡 `timeout-minutes: 15`, `--max-turns 20`, PR당 동시 실행 1개(새 커밋이 오면 앞 리뷰 취소). `dev` → `master` PR에서만 돌므로 횟수는 출시 횟수와 비슷하다.
- 리뷰 프롬프트가 볼 것: 동작을 깨는 버그, Room 스키마 변경에 마이그레이션이 빠졌는지, 금융 데이터·알림 내용이 로그나 외부로 나가는지, 시크릿·키 파일이 섞였는지, 사용자에게 보이는 변경인데 `distribution/whatsnew/whatsnew-ko-KR`를 안 고쳤는지. 스타일 지적은 하지 않는다. 한국어로 요약 코멘트 하나와 필요한 줄 코멘트를 단다.
- 모델은 액션 기본값을 쓴다. 바꾸려면 `claude_args`에 `--model`을 준다.

### 4.4 자동 배포 — `master` push에서 내부 테스트 트랙으로

**트리거**: `master`으로의 push 중 `app/**`, `core/**`, `gradle/**`, `*.gradle.kts`, `gradle.properties`가 바뀐 것. 문서나 워크플로만 바뀐 머지는 배포하지 않는다. 손으로 돌리는 `workflow_dispatch`도 둔다.

**버전 코드**

| 안 | 평가 |
|---|---|
| **A (추천)** `GITHUB_RUN_NUMBER + 100` | 실행마다 1씩 늘고 겹치지 않는다. 첫 값이 101이라 지금의 2와 떨어져 있고, 3~100은 급할 때 손으로 올릴 여유로 남는다. 같은 실행을 다시 돌리면 같은 번호라 Play가 중복을 거절한다(조용히 두 번 올라가지 않는다). 약점: 워크플로 **파일 이름을 바꾸면 번호가 1부터 다시 시작**한다. 그때는 오프셋을 올린다 |
| B 커밋 수(`git rev-list --count`) | 지금 218. 파일 이름과 무관하다. 하지만 전체 히스토리 checkout이 필요하고, 같은 커밋에서 손으로 다시 돌리면 같은 값이다 |
| C Play에 물어서 최댓값 + 1 | 가장 안전하지만 플러그인이나 스크립트가 더 필요하다 |

- 값은 `gradle.properties`에 `appVersionCode=2`, `appVersionName=1.0.1`로 옮기고 `app/build.gradle.kts`가 읽는다. CI는 `-PappVersionCode=<계산값>`으로 덮어쓴다. 로컬 빌드는 파일의 값을 그대로 쓴다.
- **버전 이름은 사람이 정한다.** `gradle.properties`의 `appVersionName`을 PR에서 올린다. 안 올리면 같은 이름에 버전 코드만 다른 빌드가 올라가는데, Play는 이를 허용한다.
- 태그: `v<버전이름>-<버전코드>` (예: `v1.0.2-101`).

**업로드 도구**

| 안 | 평가 |
|---|---|
| **A (추천)** `r0adkll/upload-google-play` 액션 | 워크플로 단계 하나. Gradle 빌드를 건드리지 않는다. 트랙·상태·출시 노트 폴더를 입력으로 받는다. 서드파티 액션에 서비스 계정 키를 넘기므로 **커밋 SHA로 고정**한다 |
| B gradle-play-publisher 플러그인 | 로컬에서도 `publishBundle`을 쓸 수 있다. 하지만 모든 빌드에 플러그인이 붙고 AGP를 올릴 때마다 호환을 봐야 한다 |
| C fastlane supply | Ruby 설치와 Fastfile이 필요하다. 이 규모에는 과하다 |

**어느 트랙으로**: 자동 배포는 **내부 테스트(internal)**.
- 내부 테스트는 검토가 없어 바로 반영된다.
- Alpha(비공개)는 지금 검토 중이고, 올릴 때마다 검토가 붙는다. 14일 테스트 조건은 테스터가 계속 참여하고 있는지를 보므로 새 빌드를 올린다고 초기화되지 않지만, 머지할 때마다 12명에게 검증 안 된 빌드를 보낼 이유가 없다.
- 내부에서 확인한 빌드를 Play Console에서 Alpha로 승격한다(버튼 한 번).
- 트랙은 저장소 변수 `PLAY_TRACK`(기본 `internal`)으로 둔다. 나중에 Alpha 자동 배포로 바꾸려면 변수만 고친다.

**초안 앱 문제**: 한 번도 검토를 통과해 게시된 적이 없는 앱은 Play가 "초안 앱"으로 취급하고, API로는 `draft` 상태 출시만 받는다. Alpha가 아직 검토 중이라 지금 이 상태일 가능성이 높다. 그래서 출시 상태를 저장소 변수 `PLAY_RELEASE_STATUS`로 두고 **처음에는 `draft`로 시작**한다. draft 출시는 Console에 올라가지만 테스터에게 나가지 않으므로 첫 실행의 연습용으로도 맞다. Alpha 검토가 끝난 뒤 `completed`로 바꾼다. draft인 동안에는 Console에서 "출시" 버튼을 한 번 눌러야 한다.

**출시 노트**: 저장소의 `distribution/whatsnew/whatsnew-ko-KR`(500자 이하, 일반 텍스트). PR에서 사람이 고친다. 커밋 메시지에서 자동으로 만들지 않는다(사용자에게 보이는 글이다). 안 고치면 지난 노트가 다시 올라간다. Play Console의 기본 언어가 `ko-KR`인지 처음 한 번 확인한다.

**R8 매핑·네이티브 심볼**: AGP가 매핑 파일을 AAB 안에 넣으므로 Play가 알아서 읽는다. 따로 올리지 않는다. 이 앱에는 네이티브 코드(`jniLibs`, NDK)가 없어 디버그 심볼도 없다.

**GitHub Release**: 태그와 Release는 만들고(자동 생성 노트), **바이너리는 붙이지 않는다.**
- AAB는 기기에 바로 설치할 수 없어 받는 사람에게 쓸모가 없다.
- APK를 붙이면 업로드 키로 서명된 것이라 Play에서 받은 앱(Play 서명 키)과 서로 업데이트가 안 된다. 혼란만 생긴다.
- AAB를 공개해도 비밀이 새지는 않는다(소스가 이미 공개이고 업로드 키 자체는 들어 있지 않다). 숨길 이유가 아니라 쓸 데가 없어서 안 붙인다.
- 대신 AAB와 `mapping.txt`를 워크플로 아티팩트로 14일 보관한다. 문제를 살필 때 쓴다.

**잡 구성**: 둘로 나눈다.
1. `deploy` — 환경 `play`, 권한 `contents: read`. 빌드·서명·업로드.
2. `tag` — `deploy` 성공 뒤, 권한 `contents: write`, 시크릿 없음. 태그와 Release 생성.

나누는 이유: 시크릿을 읽는 잡에는 쓰기 권한이 없고 쓰기 권한이 있는 잡에는 시크릿이 없다. 그리고 태그만 실패했을 때 "실패한 잡만 다시 실행"으로 업로드를 건너뛸 수 있다.

**서명**: 시크릿의 base64 키스토어를 러너 임시 폴더에 풀고, 루트에 `keystore.properties`를 써 준다. `app/build.gradle.kts`의 서명 코드는 고치지 않는다. 이 파일이 없으면 Gradle이 debug 키로 조용히 넘어가므로, 워크플로가 (1) 시크릿이 비어 있으면 실패하고 (2) 빌드 뒤 AAB 인증서가 `CN=Android Debug`이면 실패하게 한다.

**환경 `play`**
- 배포 시크릿은 저장소 시크릿이 아니라 이 환경의 시크릿으로 넣는다.
- 배포 허용 브랜치: `master`만. 다른 브랜치에서 워크플로를 고쳐 push해도 이 환경의 시크릿은 못 읽는다.
- 필수 승인자는 **지금은 두지 않는다.** 혼자 쓰는 저장소에서 PR 머지가 곧 승인이고, 승인 단계를 넣으면 "자동"이 아니게 된다. 프로덕션 배포를 붙일 때 별도 환경에 승인자를 건다.

**동시 실행**: 그룹 `play-release`, 취소하지 않고 줄 세운다. 연달아 머지하면 가장 최신 것이 마지막에 올라간다.

## 5. 보안 모델

| 위협 | 막는 것 |
|---|---|
| 포크 PR이 시크릿을 읽음 | `pull_request`만 쓴다(`pull_request_target` 없음). 리뷰 잡은 같은 저장소 조건, 배포는 `master` push에서만 |
| 다른 브랜치에서 워크플로를 고쳐 배포 시크릿을 빼냄 | 배포 시크릿은 `play` 환경에만 있고 환경이 `master`만 허용. `master`은 룰셋으로 PR + 검사 필수 |
| 서드파티 액션이 바뀌어 시크릿 유출 | 시크릿을 받는 액션(`r0adkll/upload-google-play`, `anthropics/claude-code-action`)과 그 워크플로의 다른 서드파티 액션은 커밋 SHA로 고정 |
| 서비스 계정 키 유출 | Play Console에서 이 앱 하나, 테스트 트랙 출시 권한만 준다. 프로덕션 출시 권한을 주지 않는다. 유출되면 키 삭제 후 재발급 |
| 업로드 키 유출 | Play 앱 서명을 쓰고 있어 Play Console에서 업로드 키 재설정을 요청할 수 있다 |
| AI 리뷰어가 PR 내용의 지시문에 속음 | 같은 저장소 `dev`의 PR만 본다. 코드 쓰기 권한이 없고 배포 시크릿이 없는 워크플로다. 도구를 PR 읽기·코멘트로 제한 |
| 토큰 과권한 | 워크플로마다 최상위 `permissions: {}` 뒤 잡 단위로 필요한 것만 |
| 로그에 비밀번호 노출 | 시크릿은 `env`로만 넘기고 `run:` 본문에 `${{ secrets.* }}`를 직접 쓰지 않는다 |

나중에 올릴 수 있는 것: 서비스 계정 JSON 키 대신 Workload Identity Federation(키 없는 인증). 설정이 길어 지금은 하지 않는다.

## 6. 시크릿과 변수

| 이름 | 종류 | 어디에 | 내용 |
|---|---|---|---|
| `UPLOAD_KEYSTORE_BASE64` | 시크릿 | 환경 `play` | 업로드 키 `.jks`의 base64 |
| `UPLOAD_KEYSTORE_PASSWORD` | 시크릿 | 환경 `play` | 키스토어 비밀번호 |
| `UPLOAD_KEY_ALIAS` | 시크릿 | 환경 `play` | 키 별칭 |
| `UPLOAD_KEY_PASSWORD` | 시크릿 | 환경 `play` | 키 비밀번호 |
| `PLAY_SERVICE_ACCOUNT_JSON` | 시크릿 | 환경 `play` | 서비스 계정 JSON 키 전체 |
| `CLAUDE_CODE_OAUTH_TOKEN` | 시크릿 | 저장소 | `claude setup-token`이 준 토큰 (API 키를 쓰면 `ANTHROPIC_API_KEY`) |
| `PLAY_TRACK` | 변수 | 저장소 | `internal` |
| `PLAY_RELEASE_STATUS` | 변수 | 저장소 | 처음 `draft`, Alpha 검토 통과 뒤 `completed` |

## 7. 주인이 처음 한 번 손으로 할 일

터미널 명령은 저장소 폴더에서 실행한다. 비밀번호는 명령줄에 쓰지 말고, `gh secret set`이 물어볼 때 붙여 넣는다(셸 기록에 남지 않는다).

**가. Google Cloud 서비스 계정 만들기**
1. https://console.cloud.google.com 에 Play Console과 같은 Google 계정으로 들어간다.
2. 위쪽 프로젝트 선택에서 "새 프로젝트"를 만든다. 이름 예: `gangyebu-release`.
3. 왼쪽 메뉴 "API 및 서비스 → 라이브러리"에서 **Google Play Android Developer API**를 찾아 "사용"을 누른다.
4. "IAM 및 관리자 → 서비스 계정 → 서비스 계정 만들기". 이름 예: `play-uploader`. 역할은 아무것도 주지 않고 완료한다.
5. 만든 계정을 눌러 "키 → 키 추가 → 새 키 만들기 → JSON". 파일이 내려받아진다. 이 파일은 비밀번호와 같다.
6. 서비스 계정의 이메일 주소(`play-uploader@...iam.gserviceaccount.com`)를 복사해 둔다.

**나. Play Console에서 권한 주기**
1. Play Console → "사용자 및 권한" → "신규 사용자 초대".
2. 이메일에 위 서비스 계정 주소를 넣는다.
3. "앱 권한"에서 간계부 앱만 추가한다.
4. 권한은 두 가지만 켠다: "앱 정보 보기(읽기 전용)"와 "테스트 트랙으로 앱 출시". **프로덕션 출시 권한은 켜지 않는다.** (화면의 이름이 조금 다를 수 있다.)
5. 초대를 보낸다. 서비스 계정은 수락 절차 없이 바로 등록된다. 권한이 실제로 먹기까지 몇 분에서 길게는 하루가 걸릴 수 있다.

**다. GitHub 환경과 시크릿**
1. GitHub 저장소 → Settings → Environments → "New environment" → 이름 `play`.
2. 그 환경의 "Deployment branches and tags"를 "Selected branches and tags"로 바꾸고 `master`를 추가한다.
3. 터미널에서 키스토어를 넣는다. `<키파일경로>`는 내 `.jks` 파일 위치다:
   `base64 -i <키파일경로> | gh secret set UPLOAD_KEYSTORE_BASE64 --env play`
4. 비밀번호 세 개를 넣는다. 각 명령을 실행하면 값을 물어본다. `keystore.properties`에 적힌 값과 같다:
   `gh secret set UPLOAD_KEYSTORE_PASSWORD --env play`
   `gh secret set UPLOAD_KEY_ALIAS --env play`
   `gh secret set UPLOAD_KEY_PASSWORD --env play`
5. 서비스 계정 키를 넣는다:
   `gh secret set PLAY_SERVICE_ACCOUNT_JSON --env play < <내려받은-json-경로>`
6. 내려받은 JSON 파일을 지운다. (저장소 폴더 안에 두지 않는다.)
7. 변수 두 개를 만든다:
   `gh variable set PLAY_TRACK --body internal`
   `gh variable set PLAY_RELEASE_STATUS --body draft`

**라. Claude 리뷰 토큰**
1. 터미널에서 `claude setup-token`을 실행하고 브라우저에서 로그인한다. 긴 토큰이 나온다.
2. `gh secret set CLAUDE_CODE_OAUTH_TOKEN`을 실행하고 토큰을 붙여 넣는다. (환경이 아니라 저장소 시크릿이다.)
3. 구독 대신 API 키를 쓰려면: https://console.anthropic.com 에서 키를 만들고 월 사용 한도를 건 뒤 `gh secret set ANTHROPIC_API_KEY`로 넣는다.

**마. 확인**
1. `gh secret list --env play`에 5개, `gh secret list`에 1개, `gh variable list`에 2개가 보이면 끝이다.
2. Play Console → 앱 → "스토어 설정/기본 스토어 등록정보"에서 기본 언어가 한국어(ko-KR)인지 본다. 다르면 알려 준다(출시 노트 파일 이름이 달라진다).

**바. 나중에 한 번**
- Alpha 검토가 통과되면 `gh variable set PLAY_RELEASE_STATUS --body completed`를 실행한다. 그 뒤로는 Console에서 버튼을 누르지 않아도 내부 테스터에게 바로 나간다.

## 8. 실패 상황과 위험

| 상황 | 일어나는 일 | 대응 |
|---|---|---|
| Play가 "초안 앱에는 draft 출시만" 오류 | 업로드 실패 | `PLAY_RELEASE_STATUS=draft`로 시작하므로 피한다. `completed`로 바꾼 뒤 이 오류가 나면 다시 `draft` |
| 버전 코드가 이미 쓰였다는 오류 | 업로드 실패. 중복 배포는 없다 | 같은 실행을 다시 돌린 경우면 정상(이미 올라갔다). 워크플로 파일 이름을 바꿔 번호가 초기화된 경우면 오프셋 100을 지금 최댓값보다 크게 올린다 |
| 서비스 계정 권한 없음(401/403) | 업로드 실패 | 7절 나를 다시 확인. 방금 초대했다면 기다린다 |
| 시크릿이 없거나 비었음 | `deploy` 잡이 첫 단계에서 실패 | 7절 다. debug 키로 서명된 AAB가 올라가는 일은 없다(인증서 검사 + Play가 거절) |
| 비밀번호에 역슬래시(`\`)가 있음 | `keystore.properties` 해석이 달라져 서명 실패 | 워크플로가 역슬래시를 이스케이프해서 쓴다. 그래도 실패하면 키 비밀번호 확인 |
| `deploy` 성공, `tag` 실패 | Play에는 올라갔고 태그가 없다 | "Re-run failed jobs"로 `tag`만 다시 |
| 테스트가 가끔 실패 | PR 검사 빨강 | 다시 실행. 반복되면 그 테스트를 고친다. 자동 재시도는 넣지 않는다(문제를 가린다) |
| AI 리뷰 실패(한도 초과, 장애, 토큰 만료) | 리뷰 코멘트가 안 달림. 머지는 가능 | 필수 검사가 아니라 배포를 막지 않는다. 토큰 만료면 7절 라를 다시 |
| 포크에서 온 PR | 검사만 돈다. 리뷰·배포 없음 | 의도한 동작 |
| 나쁜 빌드가 배포됨 | Play는 버전 코드를 낮출 수 없다 | `dev`에서 되돌리는 PR → `master` 머지 → 더 높은 버전 코드로 다시 배포. 내부 트랙이라 영향은 내부 테스터까지 |
| MoAI·에이전트가 기능 PR을 `master`으로 엶 | 검사 잡의 base/head 검사에서 실패 | PR base를 `dev`로 바꾼다. `gh pr create --base dev` |
| `dev` → `master` PR을 squash로 합침 | 룰셋이 `merge`만 허용해 버튼이 없다 | — |
| 개인정보처리방침 수정이 늦게 반영 | Pages가 `master /docs`라 `dev` → `master` 머지 때 반영된다 | 급하면 그 PR을 바로 올린다. `docs/**`만 바뀐 머지는 배포를 돌리지 않는다 |
| 원격 브랜치 38개 | 동작에는 영향 없음 | 계획 마지막의 선택 작업으로 정리 |

## 9. 주인이 확정한 결정 (2026-12-06)

1. 브랜치: `master`를 기본·출시 브랜치로 유지하고 `dev`만 만든다. `master`로 가는 PR은 `dev`에서만.
2. AI 리뷰: `claude-code-action` + `CLAUDE_CODE_OAUTH_TOKEN`, 코멘트만, 머지를 막지 않는다.
3. 자동 배포 트랙: 내부 테스트(`PLAY_TRACK=internal`). Alpha 승격은 손으로.
4. 버전 이름은 사람이 올린다(`gradle.properties`의 `appVersionName`). 버전 코드 = `GITHUB_RUN_NUMBER + 100`.
5. `play` 환경에 필수 승인자를 두지 않는다(머지가 곧 승인).
