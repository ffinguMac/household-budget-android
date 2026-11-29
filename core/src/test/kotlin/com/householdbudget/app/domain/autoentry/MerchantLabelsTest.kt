package com.householdbudget.app.domain.autoentry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MerchantLabelsTest {
    private fun strip(s: String) = MerchantLabels.strip(s)

    @Test fun labelWithColon_givesValue() {
        assertEquals("가짜커피", strip("가맹점 명: 가짜커피"))
        assertEquals("가짜커피", strip("가맹점명:가짜커피"))
        assertEquals("가짜커피", strip("가맹점: 가짜커피"))
        assertEquals("가짜커피", strip("사용처：가짜커피"))
        assertEquals("가짜커피", strip("이용가맹점 : 가짜커피"))
        assertEquals("가짜커피 강남점", strip("상호명: 가짜커피 강남점 "))
        assertEquals("가짜커피", strip("상호:가짜커피"))
        assertEquals("가짜커피", strip("결제처 ： 가짜커피"))
        assertEquals("가짜커피", strip("  가맹점명 :  가짜커피  "))
    }

    @Test fun clearLabelWithoutColon_givesValue() {
        assertEquals("가짜커피", strip("가맹점명 가짜커피"))
        assertEquals("가짜커피", strip("가맹점 명 가짜커피"))
        assertEquals("가짜커피", strip("이용가맹점 가짜커피"))
    }

    @Test fun normalizedKeys_areStrippedToo() {
        assertEquals("가짜커피", strip("가맹점명:가짜커피"))
        assertEquals("fakecafe", strip("사용처：fakecafe"))
    }

    @Test fun bareLabel_isNull() {
        assertNull(strip("가맹점 명:"))
        assertNull(strip("가맹점명:"))
        assertNull(strip("사용처："))
        assertNull(strip("가맹점명"))
        assertNull(strip("가맹점 명"))
        assertNull(strip("가맹점"))
        assertNull(strip("결제처"))
        assertNull(strip(" 상호 "))
    }

    @Test fun noLabel_isUnchanged() {
        assertEquals("가짜커피", strip("가짜커피"))
        assertEquals(" 가짜커피 강남점", strip(" 가짜커피 강남점"))
        assertEquals("가맹점 가짜커피", strip("가맹점 가짜커피")) // 콜론 없는 '가맹점'은 이름표가 분명하지 않다
        assertEquals("가맹점명가짜커피", strip("가맹점명가짜커피"))
        assertEquals("가짜가맹점: 가짜커피", strip("가짜가맹점: 가짜커피"))
        assertEquals("가짜커피 가맹점명: x", strip("가짜커피 가맹점명: x"))
        assertEquals("상호회관", strip("상호회관"))
        assertEquals("", strip(""))
    }
}
