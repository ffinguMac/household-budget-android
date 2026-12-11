package com.householdbudget.app.domain.autoentry

import com.householdbudget.app.domain.CategoryKind
import com.householdbudget.app.domain.CategoryKind.EXPENSE
import com.householdbudget.app.domain.CategoryKind.INCOME
import com.householdbudget.app.domain.autoentry.Direction.IN
import com.householdbudget.app.domain.autoentry.Direction.OUT
import com.householdbudget.app.domain.autoentry.Direction.REFUND
import com.householdbudget.app.domain.autoentry.Direction.UNKNOWN
import com.householdbudget.app.domain.autoentry.ReviewReason.UNCLASSIFIED
import com.householdbudget.app.domain.autoentry.ReviewReason.UNKNOWN_DIRECTION
import com.householdbudget.app.domain.category.CategoryPath
import com.householdbudget.app.domain.category.FixedCategories
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

private val KBANK = "com.kbankwith.smartbank"
private val NPAY = "com.naverfin.payapp"
private fun c(
    amount: Long, dir: Direction, merchant: String, text: String = merchant, pkg: String = KBANK,
    watched: Set<String> = setOf(KBANK), learned: LearnedRule? = null,
) = AutoClassifier.classify(ParsedNotification(amount, dir, merchant), text, pkg, watched, learned)
private fun path(k: CategoryKind, p: String, ch: String) = Decision.RegisterByPath(CategoryPath(k, p, ch))

class AutoClassifierTest {
    @Test fun builtinRules() {
        assertEquals(path(EXPENSE, "식비", "카페"), c(4500, OUT, "가짜커피 강남점"))
        assertEquals(path(EXPENSE, "식비", "장보기"), c(4800, OUT, "가짜마트"))
        assertEquals(path(EXPENSE, "교통", "택시"), c(9800, OUT, "카카오T 택시"))
        assertEquals(path(EXPENSE, "교통", "대중교통"), c(1500, OUT, "가짜버스운송"))
        assertEquals(path(EXPENSE, "식비", "배달"), c(23000, OUT, "배달의민족"))
        assertEquals(path(EXPENSE, "생활", "구독"), c(17000, OUT, "NETFLIX"))
    }

    @Test fun smartStore_isNotGrocery() =
        assertEquals(Decision.NeedsReview(UNCLASSIFIED), c(12000, OUT, "스마트스토어가짜"))
    @Test fun unknownMerchant_needsReview() = assertEquals(Decision.NeedsReview(UNCLASSIFIED), c(30000, OUT, "김가짜"))
    @Test fun unknownDirection_needsReview() = assertEquals(Decision.NeedsReview(UNKNOWN_DIRECTION), c(7000, UNKNOWN, "가짜커피"))
    @Test fun learnedRule_beatsBuiltin() =
        assertEquals(Decision.RegisterById(77), c(4500, OUT, "가짜커피", learned = LearnedRule(77)))
    @Test fun learnedIgnore() = assertEquals(Decision.Ignore, c(4500, OUT, "가짜커피", learned = LearnedRule(null)))
    @Test fun learnedRule_appliesToUnknownDirection() =
        assertEquals(Decision.RegisterById(77), c(7000, UNKNOWN, "김가짜", learned = LearnedRule(77)))
    @Test fun charge_whenPayAppWatched_asksAsCharge() =
        assertEquals(Decision.NeedsReview(ReviewReason.CHARGE), c(10000, OUT, "네이버페이", "출금 10,000원 네이버페이 충전", watched = setOf(KBANK, NPAY)))
    @Test fun charge_whenPayAppNotWatched_isRecordedAsCharge() =
        assertEquals(path(EXPENSE, "쇼핑", "간편결제 충전"), c(10000, OUT, "네이버페이", "출금 10,000원 네이버페이 충전"))
    @Test fun payAppOwnPurchase_usesBuiltinRule() =
        assertEquals(path(EXPENSE, "식비", "카페"), c(4500, OUT, "가짜커피", "네이버페이 결제 4,500원 가짜커피", pkg = NPAY, watched = setOf(KBANK, NPAY)))
    @Test fun payAppOwnTopUp_asksAsCharge() =
        assertEquals(Decision.NeedsReview(ReviewReason.CHARGE), c(10000, OUT, "", "네이버페이 충전 10,000원 완료", pkg = NPAY, watched = setOf(KBANK, NPAY)))
    @Test fun cashbackAndInterest_goToIncome() {
        assertEquals(path(INCOME, "수입", "캐시백/이자"), c(120, IN, "캐시백", "입금 120원 캐시백"))
        assertEquals(path(INCOME, "수입", "캐시백/이자"), c(35, IN, "가짜은행", "입금 35원 예금이자"))
    }
    @Test fun parsedCashbackDeposit_goesToCashbackIncome() {
        val text = "입금 45원 | 가짜카드 캐시백"
        val parsed = NotificationParsers.parse("com.fake.bank", "가짜은행", text)!!
        assertEquals(path(INCOME, "수입", "캐시백/이자"), AutoClassifier.classify(parsed, "가짜은행\n" + text, "com.fake.bank", setOf(KBANK), null))
    }
    @Test fun plainDeposit_needsReview() = assertEquals(Decision.NeedsReview(UNCLASSIFIED), c(50000, IN, "가짜상회", "입금 50,000원 가짜상회"))
    @Test fun depositFromPerson_needsPersonReview() =
        assertEquals(Decision.NeedsReview(ReviewReason.PERSON_TRANSFER), c(50000, IN, "김가짜", "입금 50,000원 김가짜"))
    @Test fun depositFromSenderNamedLikeInterest_isNotInterest() =
        assertEquals(Decision.NeedsReview(ReviewReason.PERSON_TRANSFER), c(50000, IN, "이자영", "입금 50,000원 이자영"))
    @Test fun refund_goesToIncomeOther() = assertEquals(path(INCOME, "수입", "기타"), c(8900, REFUND, "테스트상점"))

    @Test fun everyBuiltinPath_existsInFixedTree() {
        val paths = AutoClassifier.MERCHANT_RULES.map { it.second } +
            listOf(AutoClassifier.CHARGE_PATH, AutoClassifier.CASHBACK_INTEREST_PATH, AutoClassifier.REFUND_PATH)
        val tree = FixedCategories.TREE.flatMap { p -> p.children.map { CategoryPath(p.kind, p.name, it) } }.toSet()
        paths.forEach { assertTrue("missing in TREE: $it", it in tree) }
    }

    // 케이뱅크 실제 알림(택시 가승인 → 실제 승인 → 가승인 취소 → 환불 입금). 실제 승인 한 건만 기록돼야 한다.
    @Test fun taxiPreAuthorization_onlyFinalApprovalIsRecorded() {
        fun decide(title: String, body: String): Decision {
            val parsed = NotificationParsers.parse(KBANK, title, body)!!
            return AutoClassifier.classify(parsed, "$title\n$body", KBANK, setOf(KBANK), null)
        }
        assertEquals(Decision.Ignore, decide("승인 5,300원", "티머니 onda_가승인"))
        assertEquals(path(EXPENSE, "교통", "대중교통"), decide("승인 5,600원", "티머니 onda(법인)_3"))
        assertEquals(Decision.Ignore, decide("승인취소 5,300원", "티머니 onda_가승인"))
        assertEquals(Decision.Ignore, decide("입금 5,300원", "티머니 onda_가승인 | 듀얼K입출금통장"))
    }

    // 배운 규칙이 있어도 가승인은 기록하지 않는다.
    @Test fun preAuthorization_beatsLearnedRule() =
        assertEquals(Decision.Ignore, c(5300, IN, "티머니 onda_가승인", "입금 5,300원\n티머니 onda_가승인", learned = LearnedRule(77)))

    @Test fun additionalApproval_isNotPreAuthorization() =
        assertEquals(path(EXPENSE, "교통", "택시"), c(3000, OUT, "카카오T 택시", "추가승인 3,000원 카카오T 택시"))

    @Test fun askEveryTimeRule_needsReview() =
        assertEquals(Decision.NeedsReview(ReviewReason.ASK_EVERY_TIME), c(4500, OUT, "가짜커피", learned = LearnedRule(77, ask = true)))
}
