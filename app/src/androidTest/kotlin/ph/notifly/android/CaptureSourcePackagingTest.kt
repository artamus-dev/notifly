package ph.notifly.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.catalog.trustedFinancePackage

@RunWith(AndroidJUnit4::class)
class CaptureSourcePackagingTest {
    @Test fun captureActionsRequireABundledFinanceSource() = runBlocking {
        assertTrue(trustedFinancePackage("com.globe.gcash.android"))
        assertFalse(trustedFinancePackage("com.google.android.apps.messaging"))
        assertFalse(trustedFinancePackage("ph.test.unknown.wallet"))
    }
}
