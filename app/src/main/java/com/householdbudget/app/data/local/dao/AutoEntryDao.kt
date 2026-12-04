package com.householdbudget.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.householdbudget.app.data.local.entity.AutoEntryEntity
import com.householdbudget.app.domain.autoentry.NotificationParsers
import kotlinx.coroutines.flow.Flow

@Dao
interface AutoEntryDao {
    @Insert
    suspend fun insert(e: AutoEntryEntity): Long

    @Update
    suspend fun update(e: AutoEntryEntity)

    @Query("SELECT * FROM auto_entries")
    suspend fun all(): List<AutoEntryEntity>

    @Query("SELECT * FROM auto_entries WHERE id = :id")
    suspend fun getById(id: Long): AutoEntryEntity?

    @Query("SELECT * FROM auto_entries WHERE transaction_id = :transactionId LIMIT 1")
    suspend fun findByTransactionId(transactionId: Long): AutoEntryEntity?

    @Query("SELECT * FROM auto_entries WHERE status = 'PENDING' AND merchant_key = :merchantKey AND direction = :direction")
    suspend fun listPendingByMerchantKey(merchantKey: String, direction: String): List<AutoEntryEntity>

    @Query("SELECT * FROM auto_entries WHERE status = :status ORDER BY posted_at_ms DESC")
    fun observeByStatus(status: String): Flow<List<AutoEntryEntity>>

    @Query("DELETE FROM auto_entries WHERE status != 'PENDING' AND posted_at_ms < :cutoffMs")
    suspend fun deleteResolvedOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM auto_entries WHERE occurred_epoch_day >= :startEx AND occurred_epoch_day < :endEx")
    suspend fun deleteBetween(startEx: Long, endEx: Long): Int

    @Query("SELECT COUNT(*) FROM auto_entries WHERE status = :status")
    fun observeCountByStatus(status: String): Flow<Int>

    /** 다른 앱이 같은 방향·금액·날짜로 이미 기록(또는 검토 대기)한 항목 수. 충전은 바로 뒤 같은 금액 결제를 중복으로 만들지 않게 뺀다. */
    @Query(
        "SELECT COUNT(*) FROM auto_entries WHERE direction = :direction AND amount_minor = :amountMinor " +
            "AND occurred_epoch_day = :epochDay AND package_name != :excludePackage " +
            "AND status IN ('REGISTERED', 'PENDING') AND (reason IS NULL OR reason != 'CHARGE') " +
            "AND posted_at_ms BETWEEN :fromMs AND :toMs",
    )
    suspend fun countCrossApp(direction: String, amountMinor: Long, epochDay: Long, excludePackage: String, fromMs: Long, toMs: Long): Int

    @Query(
        "SELECT EXISTS(SELECT 1 FROM auto_entries WHERE amount_minor = :amountMinor " +
            "AND direction = :direction AND package_name != :excludePackage AND reason = 'CHARGE' " +
            "AND posted_at_ms BETWEEN :fromMs AND :toMs)",
    )
    suspend fun hasChargeEcho(amountMinor: Long, direction: String, excludePackage: String, fromMs: Long, toMs: Long): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM auto_entries WHERE amount_minor = :amountMinor " +
            "AND direction = :oppositeDirection AND package_name != :excludePackage " +
            "AND status IN ('REGISTERED', 'PENDING') " +
            "AND (reason IS NULL OR reason NOT IN ('RESTORED', 'DUP_CROSS_APP', 'CHARGE')) " +
            "AND posted_at_ms BETWEEN :fromMs AND :toMs)",
    )
    suspend fun hasTransferCandidate(amountMinor: Long, oppositeDirection: String, excludePackage: String, fromMs: Long, toMs: Long): Boolean

    /** 같은 알림(앱·키)으로 앞서 온 알림의 "제목\n본문"(파서와 같은 길이로 자름). 상태와 상관없이 찾는다. */
    @Query(
        "SELECT substr(l.title, 1, ${NotificationParsers.TITLE_CAP}) || char(10) || " +
            "substr(l.body, 1, ${NotificationParsers.BODY_CAP}) FROM auto_entries e JOIN notification_log l ON l.id = e.log_id " +
            "WHERE l.package_name = :packageName AND l.notification_key = :notificationKey " +
            "AND e.amount_minor = :amountMinor AND e.direction = :direction " +
            "AND e.posted_at_ms BETWEEN :fromMs AND :toMs",
    )
    suspend fun textsWithSameNotificationKey(
        packageName: String, notificationKey: String, amountMinor: Long, direction: String, fromMs: Long, toMs: Long,
    ): List<String>
}
