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

    @Query("SELECT id FROM notification_templates WHERE sourceApp = :sourceApp AND pattern = :pattern COLLATE NOCASE LIMIT 1")
    suspend fun idFor(sourceApp: String, pattern: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(template: NotificationTemplateEntity): Long

    /** Writes [template] unless a different template of the same app already has this wording; nothing is replaced silently. */
    @androidx.room.Transaction
    suspend fun putChecked(template: NotificationTemplateEntity): Long {
        val clash = idFor(template.sourceApp, template.pattern)
        require(clash == null || clash == template.id) { "Another template for this app already uses this wording. Edit that one instead." }
        return put(template)
    }

    @Query("DELETE FROM notification_templates WHERE id = :id")
    suspend fun delete(id: Long)
}
