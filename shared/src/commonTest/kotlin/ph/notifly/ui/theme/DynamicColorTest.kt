package ph.notifly.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals

class DynamicColorTest {
    @Test fun unavailableWallpaperFallsBackToUbeInBothModes() {
        listOf(false, true).forEach { dark ->
            assertEquals(schemeFor(NotiflyPalette.Ube, dark), schemeFor(NotiflyPalette.Wallpaper, dark))
            assertEquals(accentsFor(NotiflyPalette.Ube, dark), accentsFor(NotiflyPalette.Wallpaper, dark))
        }
    }
}
