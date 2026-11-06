package ph.notifly.android.widget

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalPlan
import ph.notifly.domain.model.GoalStatus
import kotlinx.datetime.LocalDate
import kotlin.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GoalWidgetPrivacyTest {
    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    @Test fun pinAndHiddenAmountsRenderOnlyTheGenericPresentation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val day = LocalDate(2026, 10, 21)
        val status = GoalStatus(Goal(id = 1, name = "[TEST] private goal", targetMinor = 10000,
            plan = GoalPlan.BY_DATE, deadline = LocalDate(2027, 1, 1), createdAt = Instant.fromEpochMilliseconds(0), startedOn = day),
            emptyList(), null, day)
        val photo = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        for (pin in listOf(false, true)) {
            val store = object : DataStore<Preferences> {
                val values = MutableStateFlow(emptyPreferences())
                override val data = values
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                    transform(values.value).also { values.value = it }
            }
            val preferences = AppPreferences(store)
            if (pin) preferences.setPin("123456") else preferences.setHideAmounts(true)
            val quiet = looks(preferences).first().quiet
            val widget = object : GlanceAppWidget() {
                override suspend fun provideGlance(context: Context, id: GlanceId) {
                    val colors = schemes(context, Appearance())
                    provideContent { WidgetTheme(colors) {
                        GoalBody(1, status, photo, quiet, colors, open(context, "goals"))
                    } }
                }
            }
            for (size in listOf(DpSize(250.dp, 40.dp), DpSize(250.dp, 110.dp))) {
                val views = widget.compose(context, size = size).apply(context, null)
                fun descendants(view: View): List<View> = if (view.visibility != View.VISIBLE) emptyList() else listOf(view) +
                    if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
                val children = descendants(views)
                assertEquals(if (size.height < 64.dp) listOf("Notifly · Open app to view") else listOf("Notifly", "Open app to view"),
                    children.filterIsInstance<TextView>().map { it.text.toString() })
                assertFalse(children.any { it is ProgressBar })
                assertFalse(children.filterIsInstance<ImageView>().any { it.drawable is BitmapDrawable })
            }
        }
    }
}
