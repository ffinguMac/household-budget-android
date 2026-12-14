package com.householdbudget.app.domain.category

import com.householdbudget.app.domain.CategoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FixedCategoriesTest {
    @Test fun tree_hasNineParentsAndThirtyTwoLeaves() {
        assertEquals(9, FixedCategories.TREE.size)
        assertEquals(32, FixedCategories.TREE.sumOf { it.children.size })
    }

    @Test fun incomeParent_hasSettlementLeafBeforeOther() {
        val income = FixedCategories.TREE.single { it.kind == CategoryKind.INCOME }
        assertEquals(listOf("월급", "캐시백/이자", "용돈", "정산금", "기타"), income.children)
    }

    @Test fun floatingExpense_hasSingleDefaultLeaf() {
        val p = FixedCategories.TREE.single { it.name == "유동 지출" }
        assertEquals(CategoryKind.EXPENSE, p.kind)
        assertEquals(listOf("기본"), p.children)
    }

    @Test fun otherLeaf_existsInTreeForEveryKind() {
        for (k in CategoryKind.entries) {
            val o = FixedCategories.otherLeaf(k)
            assertTrue(FixedCategories.TREE.any { it.kind == k && it.name == o.parent && o.child in it.children })
        }
    }
}
