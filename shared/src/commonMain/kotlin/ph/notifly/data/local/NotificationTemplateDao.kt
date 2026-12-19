package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NotificationTemplateDao {
    @Query("SELECT * FROM notification_templates ORDER BY sourceApp, pattern")
    fun observe(): Flow<List<NotificationTemplateEntity>>

    @Query("SELECT * FROM notification_templates WHERE sourceApp = :sourceApp AND enabled = 1")
    suspend fun enabledFor(sourceApp: String): List<NotificationTemplateEntity>

    @Query("SELECT COUNT(*) FROM notification_templates WHERE sourceApp = :sourceApp")
    suspend fun countFor(sourceApp: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM notification_templates WHERE sourceApp = :sourceApp AND pattern = :pattern)")
    suspend fun exists(sourceApp: String, pattern: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(template: NotificationTemplateEntity): Long

    @Query("DELETE FROM notification_templates WHERE id = :id")
    suspend fun delete(id: Long)
}
