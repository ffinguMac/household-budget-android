package com.householdbudget.app.domain.autoentry

/** 대표 가게의 지점·법인 이름을 브랜드명으로 줄인다. 메모에만 쓰고, 학습 규칙 비교 키는 원래 이름으로 만든다. */
object MerchantBrands {
    // 앞쪽 항목이 먼저 맞는다 → 이마트24는 이마트보다 위.
    // shortcut: 직접 고른 목록이라 목록에 없는 가게는 지점 이름이 그대로 남는다, 메모에서 눈에 띄면 줄 하나 추가.
    private val BRANDS: List<Pair<String, List<String>>> = listOf(
        "CU" to listOf("cu", "씨유", "bgf리테일"),
        "GS25" to listOf("gs25", "지에스25", "gs리테일"),
        "세븐일레븐" to listOf("세븐일레븐", "코리아세븐", "7-eleven", "7eleven"),
        "이마트24" to listOf("이마트24"),
        "미니스톱" to listOf("미니스톱", "한국미니스톱"),
        "이마트" to listOf("이마트", "신세계이마트"),
        "노브랜드" to listOf("노브랜드"),
        "홈플러스" to listOf("홈플러스"),
        "롯데마트" to listOf("롯데마트"),
        "다이소" to listOf("다이소", "아성다이소"),
        "올리브영" to listOf("올리브영", "씨제이올리브영", "cj올리브영"),
        "스타벅스" to listOf("스타벅스", "에스씨케이컴퍼니", "starbucks"),
        "메가커피" to listOf("메가커피", "메가엠지씨커피"),
        "컴포즈커피" to listOf("컴포즈커피"),
        "이디야커피" to listOf("이디야커피", "이디야"),
        "투썸플레이스" to listOf("투썸플레이스", "씨제이푸드빌투썸"),
        "빽다방" to listOf("빽다방"),
        "파리바게뜨" to listOf("파리바게뜨", "파리바게트"),
        "뚜레쥬르" to listOf("뚜레쥬르"),
        "맥도날드" to listOf("맥도날드", "한국맥도날드"),
        "롯데리아" to listOf("롯데리아"),
        "버거킹" to listOf("버거킹"),
    )

    // 4글자 미만 이름("씨유", "다이소")은 "씨유엔씨" 같은 다른 가게와 겹치기 쉬워, 지점 모양일 때만 인정한다.
    private const val SHORT_ALIAS = 4

    fun brandOf(merchant: String): String? {
        val shown = merchant.trim().lowercase()
        val compact = MerchantNormalizer.normalize(merchant)
        return BRANDS.firstOrNull { (_, aliases) ->
            aliases.any { alias ->
                compact.startsWith(alias) && (alias.length >= SHORT_ALIAS || isBranchShaped(shown, alias))
            }
        }?.first
    }

    // 이름 그대로, 뒤에 띄어쓰기가 오거나, "~점"으로 끝나는 모양.
    private fun isBranchShaped(shown: String, alias: String): Boolean =
        shown == alias || (shown.startsWith(alias) && (shown[alias.length].isWhitespace() || shown.endsWith("점")))
}
