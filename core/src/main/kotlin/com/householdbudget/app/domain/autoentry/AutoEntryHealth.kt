package com.householdbudget.app.domain.autoentry

/** 자동 기록(알림 읽기)이 제대로 돌고 있는지. 문제가 클수록 앞에 둔다. */
enum class AutoEntryHealth {
    OK, ACCESS_OFF, DISCONNECTED, QUIET;

    /** 사용자가 손봐야 하는 고장. QUIET는 고장인지 알 수 없어 넣지 않는다. */
    val isFailure: Boolean get() = this == ACCESS_OFF || this == DISCONNECTED

    companion object {
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 24 * 60 * MINUTE_MS
        const val QUIET_AFTER_MS = 4 * DAY_MS
        const val QUIET_DISMISS_MS = 7 * DAY_MS
        const val NUDGE_EVERY_MS = 2 * DAY_MS

        /**
         * 시각은 모두 epoch ms, 없으면 null. [setupAt]은 알림 접근이 처음 켜진 것을 본 때다.
         * 한 번도 켠 적 없는(또는 "쓰지 않을게요"를 고른) 사람에게는 꺼져 있다고 조르지 않는다.
         * [listenerConnected]는 다시 붙여 달라고 한 번 요청한 뒤에 읽은 값이어야 한다.
         */
        fun evaluate(
            accessEnabled: Boolean,
            listenerConnected: Boolean,
            lastFinanceNotificationAt: Long?,
            setupAt: Long?,
            quietDismissedAt: Long?,
            now: Long,
        ): AutoEntryHealth {
            if (setupAt == null) return OK
            if (!accessEnabled) return ACCESS_OFF
            if (!listenerConnected) return DISCONNECTED
            val quiet = now - setupAt >= QUIET_AFTER_MS &&
                (lastFinanceNotificationAt == null || now - lastFinanceNotificationAt >= QUIET_AFTER_MS)
            // "괜찮아요"는 새 금융 알림이 오거나 7일이 지나면 풀린다.
            val dismissed = quietDismissedAt != null && now - quietDismissedAt < QUIET_DISMISS_MS &&
                (lastFinanceNotificationAt == null || lastFinanceNotificationAt <= quietDismissedAt)
            return if (quiet && !dismissed) QUIET else OK
        }

        /** 백그라운드 알림은 확실한 고장(꺼짐·끊김)에만, 고장 한 번에 한 번, 48시간에 한 번까지. */
        fun shouldNudge(health: AutoEntryHealth, nudgedThisEpisode: Boolean, lastNudgedAt: Long?, now: Long): Boolean =
            health.isFailure && !nudgedThisEpisode && (lastNudgedAt == null || now - lastNudgedAt >= NUDGE_EVERY_MS)
    }
}
