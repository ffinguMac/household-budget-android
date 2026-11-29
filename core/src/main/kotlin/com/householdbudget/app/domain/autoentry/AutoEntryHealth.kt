package com.householdbudget.app.domain.autoentry

/** 자동 기록(알림 읽기)이 제대로 돌고 있는지. 문제가 클수록 앞에 둔다. */
enum class AutoEntryHealth {
    OK, ACCESS_OFF, DISCONNECTED, QUIET;

    companion object {
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 24 * 60 * MINUTE_MS

        /** 끊긴 뒤 이만큼 다시 붙지 않으면 멈춘 것으로 본다(앱 업데이트 등으로 잠깐 끊기는 것은 넘긴다). */
        const val RECONNECT_GRACE_MS = 5 * MINUTE_MS
        const val QUIET_AFTER_MS = 4 * DAY_MS
        const val QUIET_DISMISS_MS = 7 * DAY_MS
        const val NUDGE_EVERY_MS = 2 * DAY_MS

        /**
         * 시각은 모두 epoch ms, 없으면 null. [setupAt]은 알림 접근이 처음 켜진 것을 본 때다.
         * 한 번도 켠 적 없는 사람에게는 꺼져 있다고 조르지 않는다.
         */
        fun evaluate(
            accessEnabled: Boolean,
            lastConnectedAt: Long?,
            lastDisconnectedAt: Long?,
            lastFinanceNotificationAt: Long?,
            setupAt: Long?,
            quietDismissedAt: Long?,
            now: Long,
        ): AutoEntryHealth {
            if (setupAt == null) return OK
            if (!accessEnabled) return ACCESS_OFF
            if (lastDisconnectedAt != null && (lastConnectedAt == null || lastConnectedAt < lastDisconnectedAt) &&
                now - lastDisconnectedAt >= RECONNECT_GRACE_MS
            ) {
                return DISCONNECTED
            }
            val quiet = now - setupAt >= QUIET_AFTER_MS &&
                (lastFinanceNotificationAt == null || now - lastFinanceNotificationAt >= QUIET_AFTER_MS)
            // "괜찮아요"는 새 금융 알림이 오거나 7일이 지나면 풀린다.
            val dismissed = quietDismissedAt != null && now - quietDismissedAt < QUIET_DISMISS_MS &&
                (lastFinanceNotificationAt == null || lastFinanceNotificationAt <= quietDismissedAt)
            return if (quiet && !dismissed) QUIET else OK
        }

        /** 백그라운드 알림은 확실한 고장(꺼짐·끊김)에만, 48시간에 한 번까지. */
        fun shouldNudge(health: AutoEntryHealth, lastNudgedAt: Long?, now: Long): Boolean =
            (health == ACCESS_OFF || health == DISCONNECTED) &&
                (lastNudgedAt == null || now - lastNudgedAt >= NUDGE_EVERY_MS)
    }
}
