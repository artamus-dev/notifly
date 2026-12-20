package ph.notifly.android.service

import android.app.Application
import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class MessagingSenderLabelsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun messaging(build: NotificationCompat.MessagingStyle.() -> Unit): Notification =
        NotificationCompat.Builder(context, "test").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setStyle(NotificationCompat.MessagingStyle(Person.Builder().setName("Me").build()).apply(build)).build()

    @Test fun readsPersonSendersFromEveryMessage() {
        val note = messaging {
            addMessage("hi", 1L, Person.Builder().setName("[TEST] Alice").build())
            addMessage("hello", 2L, Person.Builder().setName("[TEST] Bob").build())
        }
        assertEquals(listOf("[TEST] Alice", "[TEST] Bob"), note.messagingSenderLabels())
    }

    @Test fun readsLegacySenderNames() {
        @Suppress("DEPRECATION")
        val note = messaging { addMessage("hi", 1L, "[TEST] Legacy") }
        assertEquals(listOf("[TEST] Legacy"), note.messagingSenderLabels())
    }

    @Test fun notificationWithoutMessagingStyleHasNoSenders() {
        val plain = NotificationCompat.Builder(context, "test").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("[TEST] Title").build()
        assertTrue(plain.messagingSenderLabels().isEmpty())
        assertTrue((null as Notification?).messagingSenderLabels().isEmpty())
    }
}
