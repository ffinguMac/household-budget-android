package com.householdbudget.app.domain.autoentry

import com.householdbudget.app.domain.CategoryKind.EXPENSE
import com.householdbudget.app.domain.CategoryKind.INCOME
import com.householdbudget.app.domain.category.CategoryPath

enum class ReviewReason { UNKNOWN_DIRECTION, UNCLASSIFIED, DUP_CROSS_APP, DUP_MANUAL, DUP_REPOST, RESTORED, SELF_TRANSFER, PERSON_TRANSFER, CHARGE, ASK_EVERY_TIME }

/**
 * 호출자가 (정규화한 이름, 방향)으로 찾아 넘긴 규칙. categoryId == null 이면 "기록 안 함".
 * [ask] = 매번 물어보기(네이버페이처럼 살 때마다 카테고리가 다른 곳). categoryId는 추천으로만 쓴다.
 */
data class LearnedRule(val categoryId: Long?, val ask: Boolean = false)

sealed interface Decision {
    data class RegisterById(val categoryId: Long) : Decision
    data class RegisterByPath(val path: CategoryPath) : Decision
    data object Ignore : Decision
    data class NeedsReview(val reason: ReviewReason) : Decision
}

object AutoClassifier {
    internal val CHARGE_PATH = CategoryPath(EXPENSE, "쇼핑", "간편결제 충전")
    internal val CASHBACK_INTEREST_PATH = CategoryPath(INCOME, "수입", "캐시백/이자")
    internal val REFUND_PATH = CategoryPath(INCOME, "수입", "기타")

    /** 정규화한 이름에 키워드가 들어 있으면 일치, 위에서부터 첫 일치. */
    internal val MERCHANT_RULES: List<Pair<List<String>, CategoryPath>> = listOf(
        listOf("배달의민족", "배민", "요기요", "쿠팡이츠") to CategoryPath(EXPENSE, "식비", "배달"),
        listOf("택시", "카카오t") to CategoryPath(EXPENSE, "교통", "택시"),
        listOf("버스", "지하철", "티머니") to CategoryPath(EXPENSE, "교통", "대중교통"),
        listOf("주유", "주차") to CategoryPath(EXPENSE, "교통", "주유/주차"),
        listOf("카페", "커피", "제과", "베이커리", "스타벅스") to CategoryPath(EXPENSE, "식비", "카페"),
        listOf("마트", "편의점", "gs25", "세븐일레븐", "씨유") to CategoryPath(EXPENSE, "식비", "장보기"),
        listOf("텔레콤", "유플러스", "케이티", "알뜰폰") to CategoryPath(EXPENSE, "생활", "통신"),
        listOf("넷플릭스", "netflix", "유튜브", "youtube") to CategoryPath(EXPENSE, "생활", "구독"),
    )

    // 이자카야, 발신자 이자영 같은 이름을 이자 수입으로 오인하지 않게 한다.
    private val INTEREST = Regex("이자(?![가-힣])")

    // "추가승인"의 가승인은 가승인이 아니다.
    private val PRE_AUTH = Regex("(?<!추)가승인")

    // 스마트스토어·스마트로 같은 가맹점이 마트로 잡히지 않게 한다.
    private val MART = Regex("(?<!스)마트")

    private fun matches(key: String, word: String) =
        if (word == "마트") MART.containsMatchIn(key) else key.contains(word)

    fun classify(
        parsed: ParsedNotification,
        fullText: String,
        sourcePackage: String,
        watchedPackages: Set<String>,
        learned: LearnedRule?,
    ): Decision {
        // 가승인(택시·주유소의 임시 결제)은 곧 취소·환불되고 실제 금액이 따로 승인된다.
        // 가승인·그 취소·환불 입금을 모두 건너뛰어야 실제 승인 한 건만 남는다. 건너뛴 항목에서 되살릴 수 있다.
        if (PRE_AUTH.containsMatchIn(fullText)) return Decision.Ignore
        // 사람에게 오간 돈은 배운 규칙보다 먼저 본다. 예전에 배운 사람 이름 규칙도 여기서 무시된다.
        if (PersonName.looksLikePerson(parsed.merchant, parsed.direction, fullText)) {
            return Decision.NeedsReview(ReviewReason.PERSON_TRANSFER)
        }
        if (learned != null) {
            if (learned.ask) return Decision.NeedsReview(ReviewReason.ASK_EVERY_TIME)
            return learned.categoryId?.let { Decision.RegisterById(it) } ?: Decision.Ignore
        }
        if (parsed.direction == Direction.UNKNOWN) return Decision.NeedsReview(ReviewReason.UNKNOWN_DIRECTION)
        val key = MerchantNormalizer.normalize(parsed.merchant)
        val text = MerchantNormalizer.normalize(fullText)

        if (parsed.direction == Direction.OUT) {
            // 지켜보는 간편결제 앱의 충전은 그 돈으로 결제할 때 따로 기록되므로, 조용히 건너뛰지 않고 매번 묻는다.
            KnownApps.CHARGE_APPS.firstOrNull { text.contains(it.keyword) }?.let { app ->
                if (sourcePackage in app.packages) {
                    if (text.contains("충전")) return Decision.NeedsReview(ReviewReason.CHARGE)
                } else {
                    return if (watchedPackages.any { it in app.packages }) Decision.NeedsReview(ReviewReason.CHARGE)
                    else Decision.RegisterByPath(CHARGE_PATH)
                }
            }
            MERCHANT_RULES.firstOrNull { (words, _) -> words.any { matches(key, it) } }
                ?.let { return Decision.RegisterByPath(it.second) }
        }
        if (parsed.direction == Direction.IN && (text.contains("캐시백") || INTEREST.containsMatchIn(fullText))) {
            return Decision.RegisterByPath(CASHBACK_INTEREST_PATH)
        }
        if (parsed.direction == Direction.REFUND) return Decision.RegisterByPath(REFUND_PATH)
        return Decision.NeedsReview(ReviewReason.UNCLASSIFIED)
    }
}
