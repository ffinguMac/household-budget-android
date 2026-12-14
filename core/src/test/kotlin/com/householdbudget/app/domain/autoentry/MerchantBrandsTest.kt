package com.householdbudget.app.domain.autoentry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MerchantBrandsTest {
    private fun brand(name: String) = MerchantBrands.brandOf(name)

    @Test fun branchSuffix_isCutToBrand() {
        assertEquals("CU", brand("씨유창원대원룸점"))
        assertEquals("세븐일레븐", brand("세븐일레븐 창원대원룸점"))
        assertEquals("CU", brand("CU창원점"))
        assertEquals("GS25", brand("GS25 창원중앙점"))
        assertEquals("다이소", brand("다이소 창원상남점"))
        assertEquals("올리브영", brand("올리브영 창원롯데점"))
    }

    @Test fun corporateName_mapsToBrand() {
        assertEquals("세븐일레븐", brand("코리아세븐 창원"))
        assertEquals("CU", brand("BGF리테일 창원"))
        assertEquals("GS25", brand("GS리테일 창원"))
    }

    @Test fun brandAlone_isKept() = assertEquals("다이소", brand("다이소"))

    @Test fun longerBrandWins_over_shorterPrefix() {
        assertEquals("이마트24", brand("이마트24 창원점"))
        assertEquals("이마트", brand("이마트 창원점"))
    }

    @Test fun shortAlias_needsBranchShape_soUnrelatedNamesAreKept() {
        assertNull(brand("씨유엔씨"))
        assertNull(brand("cucumber shop"))
        assertNull(brand("다이소프트"))
    }

    @Test fun unknownMerchant_isNull() {
        assertNull(brand("가짜식당"))
        assertNull(brand("창원서점"))
        assertNull(brand(""))
    }
}
