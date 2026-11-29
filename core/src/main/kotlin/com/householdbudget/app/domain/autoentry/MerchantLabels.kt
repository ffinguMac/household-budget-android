package com.householdbudget.app.domain.autoentry

/** "가맹점명: 가짜커피" 같은 이름표. 파서와 예전 자료 정리가 함께 쓴다. */
object MerchantLabels {
    // 콜론이 없으면 이름표가 분명한 꼴(이용가맹점, 가맹점명)만, 같은 줄에 값이 이어질 때만 본다.
    internal val LABEL = Regex(
        """(?<![가-힣])(?:(?:이용)?가맹점(?:[^\S\n]*명)?|사용처|상호(?:[^\S\n]*명)?|결제처)[^\S\n]*[:：][^\S\n]*|""" +
            """(?<![가-힣])(?:이용가맹점|가맹점[^\S\n]*명)[^\S\n]+(?=\S)""",
    )
    internal val WORD = Regex("""(?<![가-힣])(?:(?:이용)?가맹점(?:[^\S\n]*명)?|사용처|결제처|상호(?:[^\S\n]*명)?)(?![가-힣])""")

    /** 앞에 붙은 이름표 뒤 값. 이름표만 있으면 null, 이름표가 없으면 [raw] 그대로. */
    fun strip(raw: String): String? {
        val text = raw.trim()
        LABEL.find(text)?.takeIf { it.range.first == 0 }?.let { return text.substring(it.range.last + 1).trim().ifEmpty { null } }
        return if (WORD.matches(text)) null else raw
    }
}
