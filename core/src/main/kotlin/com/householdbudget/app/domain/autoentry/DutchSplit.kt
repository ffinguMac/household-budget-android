package com.householdbudget.app.domain.autoentry

/** 더치페이: 결제 금액을 [people]명이 나눈 내 몫만 거래로 기록한다. [memoSuffix]는 메모 끝에 붙는 표시. */
data class DutchSplit(val people: Int, val memoSuffix: String) {
    init {
        require(people in MIN_PEOPLE..MAX_PEOPLE) { "people must be $MIN_PEOPLE..$MAX_PEOPLE: $people" }
    }

    /** 내 몫: 총액 ÷ 인원수를 원 단위로 반올림(딱 절반은 올림). 아주 작은 금액도 최소 1원. */
    fun share(total: Long): Long = ((total * 2 + people) / (people * 2L)).coerceAtLeast(1)

    fun memoFor(merchant: String): String = if (merchant.isBlank()) memoSuffix else "$merchant $memoSuffix"

    companion object {
        const val MIN_PEOPLE = 2
        const val MAX_PEOPLE = 20
    }
}
