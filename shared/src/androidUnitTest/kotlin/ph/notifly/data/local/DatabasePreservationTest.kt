package ph.notifly.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DatabasePreservationTest {
    @Test fun incompatibleWorktreeSchemasFailWithoutChangingDatabase() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (version in listOf(DATABASE_VERSION + 1, DATABASE_VERSION)) {
            val name = "incompatible-schema-${System.nanoTime()}.db"
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { database ->
                database.execSQL("CREATE TABLE preserved (value TEXT NOT NULL)")
                database.execSQL("INSERT INTO preserved VALUES ('sentinel')")
                database.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
                database.execSQL("INSERT INTO room_master_table VALUES (42, 'other-worktree-schema')")
                database.version = version
            }

            val room = getRoomDatabase(Room.databaseBuilder<AppDatabase>(context, name), AndroidSQLiteDriver())
            val failed = try {
                room.useReaderConnection { }
                false
            } catch (_: Exception) {
                true
            } finally {
                room.close()
            }
            assertTrue(failed, "An incompatible schema must not open (version $version)")
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { database ->
                assertEquals(version, database.version)
                database.rawQuery("SELECT value FROM preserved", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("sentinel", cursor.getString(0))
                }
            }
            context.deleteDatabase(name)
        }
    }
}
