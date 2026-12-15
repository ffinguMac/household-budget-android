package com.householdbudget.app.domain.autoentry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DutchSplitTest {
    private fun share(total: Long, people: Int) = DutchSplit(people, "").share(total)

    @Test fun evenSplit_isExact() = assertEquals(7_500L, share(30_000, 4))

    @Test fun remainder_roundsToNearestWon() {
        assertEquals(3_334L, share(10_001, 3)) // 3333.67
        assertEquals(3_333L, share(10_000, 3)) // 3333.33
    }

    @Test fun exactHalf_roundsUp() {
        assertEquals(3L, share(5, 2)) // 2.5
        assertEquals(2_501L, share(5_001, 2)) // 2500.5
    }

    @Test fun tinyAmount_isAtLeastOneWon() = assertEquals(1L, share(1, 3))

    @Test fun largeAmount_doesNotOverflow() = assertEquals(500_000_000_000L, share(1_000_000_000_000, 2))

    @Test fun peopleOutsideRange_isRejected() {
        assertThrows(IllegalArgumentException::class.java) { DutchSplit(1, "") }
        assertThrows(IllegalArgumentException::class.java) { DutchSplit(DutchSplit.MAX_PEOPLE + 1, "") }
        DutchSplit(DutchSplit.MIN_PEOPLE, "")
        DutchSplit(DutchSplit.MAX_PEOPLE, "")
    }

    @Test fun memo_appendsSuffix_orIsJustSuffixWhenNameIsBlank() {
        val split = DutchSplit(3, "(3명 더치)")
        assertEquals("가짜식당 (3명 더치)", split.memoFor("가짜식당"))
        assertEquals("(3명 더치)", split.memoFor(""))
    }
}
