package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PackageForTest {
    private val apps = mapOf("ph.test.one" to "[TEST] Bank", "ph.test.two" to "[TEST] Bank", "ph.test.wallet" to "[TEST] Wallet")

    @Test fun sharedLabelsLeaveTheSenderUnknownButUniqueOnesResolve() {
        assertNull(apps.uniquePackageFor("[TEST] Bank"))
        assertEquals("ph.test.wallet", apps.uniquePackageFor("[TEST] Wallet"))
        assertEquals("ph.test.two", apps.uniquePackageFor("ph.test.two"))
        assertNull(apps.uniquePackageFor(null))
    }
}
