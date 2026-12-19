package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AllowedAppDao {
    @Query("SELECT * FROM allowed_apps ORDER BY label COLLATE NOCASE")
    fun observeAll(): Flow<List<AllowedAppEntity>>

    @Query("SELECT * FROM blocked_senders ORDER BY senderLabel COLLATE NOCASE")
    fun observeBlockedSenders(): Flow<List<BlockedSenderEntity>>

    @Query("SELECT senderLabel FROM blocked_senders WHERE packageName = :packageName ORDER BY senderLabel COLLATE NOCASE")
    suspend fun blockedSenderLabels(packageName: String): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM allowed_apps WHERE packageName = :packageName AND listening = 1)")
    suspend fun isAllowed(packageName: String): Boolean

    @Upsert
    suspend fun upsert(entity: AllowedAppEntity)

    /** Inserts newly discovered packages without overwriting listening state or capture counts. */
    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun addInstalled(entities: List<AllowedAppEntity>)

    @Query("SELECT packageName FROM allowed_apps WHERE listening = 1")
    suspend fun listeningPackages(): List<String>

    /** Keep saved rows and account links; an observed uninstall revokes listening consent. */
    @androidx.room.Transaction
    suspend fun reconcileInstalled(entities: List<AllowedAppEntity>, installedPackages: Set<String>) {
        addInstalled(entities)
        listeningPackages().filter { it !in installedPackages }.forEach {
            setListening(it, false)
        }
    }

    @Query("UPDATE allowed_apps SET listening = :listening WHERE packageName = :packageName")
    suspend fun setListening(packageName: String, listening: Boolean)

    @Query("UPDATE allowed_apps SET finance = :finance WHERE packageName = :packageName")
    suspend fun setFinance(packageName: String, finance: Boolean)

    @Query("UPDATE allowed_apps SET categoryId = :categoryId WHERE packageName = :packageName AND listening = 1 AND finance = 0 AND NOT EXISTS (SELECT 1 FROM account_apps WHERE packageName = :packageName) AND (:categoryId IS NULL OR EXISTS (SELECT 1 FROM categories WHERE id = :categoryId AND archived = 0 AND type = 'EXPENSE'))")
    suspend fun setCategory(packageName: String, categoryId: Long?)

    @Query("UPDATE allowed_apps SET unverifiedMessagingSource = :enabled WHERE packageName = :packageName")
    suspend fun setUnverifiedMessagingSource(packageName: String, enabled: Boolean)

    @Query("DELETE FROM blocked_senders WHERE packageName = :packageName")
    suspend fun clearBlockedSenders(packageName: String)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun insertBlockedSenders(senders: List<BlockedSenderEntity>)

    @Transaction
    suspend fun setMessagingSettings(packageName: String, unverifiedSource: Boolean, senders: List<BlockedSenderEntity>) {
        setUnverifiedMessagingSource(packageName, unverifiedSource)
        clearBlockedSenders(packageName)
        if (senders.isNotEmpty()) insertBlockedSenders(senders)
    }

    @Query("UPDATE allowed_apps SET capturedCount = capturedCount + 1 WHERE packageName = :packageName")
    suspend fun incrementCapturedCount(packageName: String)
}
