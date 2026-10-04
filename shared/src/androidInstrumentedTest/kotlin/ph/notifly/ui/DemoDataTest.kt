package ph.notifly.ui

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import ph.notifly.domain.model.TransactionStatus

@RunWith(AndroidJUnit4::class)
class DemoDataTest {
    @get:Rule val compose = createComposeRule()

    @Test fun demoBalanceAndConfirmsSurviveRecreation() {
        val restorer = StateRestorationTester(compose)
        var data: DemoDataModel.Data? = null
        restorer.setContent { data = rememberDemoData(demo = true) }
        val before = data!!
        val confirmed = runBlocking {
            val row = before.transactions.observeAll().first().first { it.status == TransactionStatus.NEEDS_REVIEW }
            before.transactions.upsert(row.copy(status = TransactionStatus.CONFIRMED))
            row.id
        }
        val balance = runBlocking { before.transactions.observeConfirmedNetMinor().first() }

        restorer.emulateSavedInstanceStateRestore()

        val after = data!!
        Assert.assertSame(before, after)
        runBlocking {
            Assert.assertEquals(TransactionStatus.CONFIRMED, after.transactions.byId(confirmed)?.status)
            Assert.assertEquals(balance, after.transactions.observeConfirmedNetMinor().first())
        }
    }
}
