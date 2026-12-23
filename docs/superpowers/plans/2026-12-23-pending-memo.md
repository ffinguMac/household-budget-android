# 확인할 거래 메모 수정·자동 적용 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans. Steps use checkbox (`- [ ]`) syntax.

**Goal:** "확인할 거래"에서 고친 메모를 저장 거래와 같은 가게의 다음 자동 기록에 적용한다.

**Architecture:** `merchant_rules`에 nullable `memo` 칸을 추가한다. `AutoEntryRepository`가 저장·자동 등록 때 이 값을 거래 메모로 쓴다. 화면에는 메모 입력 칸 하나를 더한다.

**Tech Stack:** Kotlin, Room, Jetpack Compose, Robolectric

**변경(구현 중):** 별도 메모 칸 대신 카드의 가게 이름을 직접 고친다(설계 문서 기준).

**Spec:** `docs/superpowers/specs/2026-12-23-pending-memo-design.md`

## Global Constraints

- DB 구조 변경은 한 세트: 마이그레이션 + 마이그레이션 테스트 + 백업 `dbVersion` 올림 + 예전 백업 복원 테스트
- 화면 문구는 `strings_auto.xml`에만 둔다
- 금액·예산 계산은 건드리지 않는다
- 알림 관련 변경은 테스트를 먼저 쓰고 실패를 확인한다
- 커밋은 사용자가 요청할 때만. 형식 `[FEAT] 확인할 거래 메모 수정 추가`, 경로 지정 스테이징, 서명 줄 없음
- 브랜치: `git log master..HEAD`를 확인한 뒤 새 브랜치 `feat/pending-memo`

- 더치페이: 거래 메모는 `dutch.memoFor(고친 메모)`, 규칙에는 표시 없는 메모만 저장. 연쇄 기록은 표시 없이 메모만

## Review Focus

- 메모를 비우고 저장: 거래 메모는 가게 이름, 규칙 메모는 지움 (Task 2)
- 메모를 불러오기 전에 분류를 누름: 규칙의 기존 메모를 유지 (Task 2)
- "기록 안 함": 규칙의 기존 메모를 유지 (Task 2)
- 거래 분류를 나중에 고침: 규칙의 메모가 지워지지 않음 (Task 2)
- 키보드가 올라온 상태: 분류 버튼까지 스크롤 가능 (Task 3, 에뮬레이터 확인)

---

### Task 1: DB와 백업

**Files:**
- Modify (`app/src/main/java/com/householdbudget/app/data/`): `local/entity/MerchantRuleEntity.kt`, `local/AppDatabase.kt`, `backup/BackupCodec.kt`
- Create: `app/src/test/java/com/householdbudget/app/data/local/Migration12To13Test.kt`
- Test: `app/src/test/java/com/householdbudget/app/data/backup/BackupRepositoryTest.kt`

**Interfaces:**
- Produces: `MerchantRuleEntity(..., askEveryTime: Boolean = false, memo: String? = null)` (칸 이름 `memo`, `TEXT` nullable)

- [ ] **Step 1: 실패하는 테스트**
  - `Migration12To13Test`: `Migration9To10Test` 방식. v6 DB를 만들고 열어 v13 스키마 대조를 통과한 뒤, `memo = "아침 커피"` 규칙을 upsert하고 `getByKey(...)!!.memo`가 같음. 별도로 v6에서 `MIGRATION_7_8`~`11_12`을 직접 적용해 규칙 한 줄을 넣고 열었을 때 그 규칙의 `memo == null`, 나머지 값 유지.
  - `BackupRepositoryTest`: 시드 규칙 하나에 `memo = "아침 커피"`를 주어 `roundTrip_restoresEverythingExactly`가 검증하게 함. 새 테스트 `oldBackupWithoutRuleMemo_restores`: `dbVersion` 12, `memo` 키 제거 → 복원 후 모든 규칙 `memo == null`. 기존 기대값 `12` → `13`, "future db" `13` → `14`.
- [ ] **Step 2: 실패 확인** — `./gradlew :app:testDebugUnitTest --tests '*Migration12To13Test' --tests '*BackupRepositoryTest'` → FAIL
- [ ] **Step 3: 구현** — 엔티티 칸, `version = 13`, `MIGRATION_12_13`(`ALTER TABLE merchant_rules ADD COLUMN memo TEXT`)를 `ALL_MIGRATIONS`에 추가, `DB_VERSION = 13`, 내보내기에 `memo`(null은 JSON null), 읽기는 키가 없으면 null.
- [ ] **Step 4: 통과 확인** — 같은 명령 → PASS

### Task 2: 저장소

**Files:**
- Modify: `app/src/main/java/com/householdbudget/app/data/repository/AutoEntryRepository.kt`
- Test: `app/src/test/java/com/householdbudget/app/data/repository/AutoEntryRepositoryTest.kt`

**Interfaces:**
- Consumes: `MerchantRuleEntity.memo`
- Produces:
  - `resolvePending(entryId: Long, categoryId: Long?, autoRecord: Boolean = true, dutch: DutchSplit? = null, memo: String? = null): List<AutoEntryEntity>` — `null` = 규칙 메모 그대로, 빈 문자열 = 가게 이름
  - `suspend fun suggestedMemo(entry: AutoEntryEntity): String?` — 규칙 메모. 가게 키가 없거나 `PERSON_TRANSFER`면 null

- [ ] **Step 1: 실패하는 테스트** (기존 `handle`/`n` 헬퍼와 가짜 알림 사용)
  - `memoIsSavedAndReusedForNextNotification`: 모르는 가게 → `memo = "아침 커피"`로 저장 → 거래 메모 "아침 커피", 같은 가게의 다음 알림은 `REGISTERED`이고 메모 "아침 커피"
  - `memoAppliesToOtherPendingOfSameMerchant`: 대기 2건을 한 번 저장 → 두 거래 메모 동일
  - `blankMemoFallsBackToMerchant`: `memo = "  "` → 거래 메모 = 가게 이름, 규칙 `memo == null`
  - `nullMemoAndSkipKeepRuleMemo`: 메모 규칙이 있는 상태에서 `memo = null` 저장, `categoryId = null` 저장 각각 → 규칙 메모 유지
  - `askEveryTimeKeepsMemoAsSuggestion`: `autoRecord = false` → 다음 알림은 `PENDING`, `suggestedMemo` = 저장한 값
  - `categoryCorrectionKeepsMemo`: `learnFromCorrection` 뒤 규칙 메모 유지
- [ ] **Step 2: 실패 확인** — `./gradlew :app:testDebugUnitTest --tests '*AutoEntryRepositoryTest'` → FAIL (`memo` 인자 없음)
- [ ] **Step 3: 구현** — 메모는 trim 후 저장. 비었거나 가게 이름과 같으면 규칙에는 null. `register`가 메모를 받아 비면 `entry.merchant`. `handleNotification` 경로는 `ruleDao.getByKey(...)?.memo`. `upsertRule`은 REPLACE라서 모든 호출이 유지할 메모를 넘겨야 함.
- [ ] **Step 4: 통과 확인** — 같은 명령 → PASS

### Task 3: 화면

**Files:**
- Modify: `app/src/main/java/com/householdbudget/app/ui/autoentry/PendingReviewScreen.kt`, `app/src/main/res/values/strings_auto.xml`

**Interfaces:**
- Consumes: Task 2의 `suggestedMemo`, `resolvePending(..., memo)`

- [ ] **Step 1: 메모 칸** — 카드 아래 한 줄 `OutlinedTextField`, 라벨 `auto_pending_memo` = "메모". 상태는 `current.id`별 `rememberSaveable`, 처음 null. 불러온 값(`suggestedMemo ?: merchant`)은 아직 입력이 없을 때만 채움. `onResolve`의 모든 경로(추천 카드, 분류, 검색 시트, 새 분류, 기록 안 함)가 같은 값을 넘김.
- [ ] **Step 2: 완료 화면** — `resolved` 항목에 저장한 메모를 함께 담아 `TransactionRow`에 표시(빈 값이면 가게 이름).
- [ ] **Step 3: 문구** — `auto_pending_auto_record_on` = "같은 곳에서 결제하면 이 카테고리와 메모로 바로 적어요"
- [ ] **Step 4: 전체 검증** — `./gradlew test :app:assembleDebug` → BUILD SUCCESSFUL
- [ ] **Step 5: 에뮬레이터 확인** — `docs/dev-setup.md`의 가짜 알림 → 메모 수정 → 분류 선택 → 가계부에 메모 표시 → 같은 알림 한 번 더 → 같은 메모로 자동 기록. 키보드가 올라온 상태의 스크롤 확인.
- [ ] **Step 6: 기록** — PR을 머지할 때 `docs/releases.md` "미배포 변경"에 한 줄 추가
