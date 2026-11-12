package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class LicensesTest {
    private data class Lib(val id: String, val name: String, val licenses: Set<String>)

    private fun List<Lib>.merged() = mergeSameProject({ it.id }, { it.name to it.licenses }).map { it.id }

    @Test fun modulesOfOneProjectCollapseToTheRootArtifact() {
        val libs = listOf(
            Lib("io.sentry:sentry-android-core", "Sentry SDK", setOf("MIT")),
            Lib("io.sentry:sentry", "Sentry SDK", setOf("MIT")),
            Lib("io.sentry:sentry-native-ndk", "Sentry SDK", setOf("MIT")),
        )
        assertEquals(listOf("io.sentry:sentry"), libs.merged())
    }

    @Test fun composeRepublishCollapsesButDistinctNamesAndLicensesStay() {
        val libs = listOf(
            Lib("androidx.compose.ui:ui", "Compose UI", setOf("Apache-2.0")),
            Lib("org.jetbrains.compose.ui:ui", "Compose UI", setOf("Apache-2.0")),
            Lib("androidx.compose.ui:ui-text", "Compose UI Text", setOf("Apache-2.0")),
            Lib("example:compose-ui-fork", "Compose UI", setOf("MIT")),
        )
        assertEquals(
            listOf("androidx.compose.ui:ui", "androidx.compose.ui:ui-text", "example:compose-ui-fork"),
            libs.merged(),
        )
    }
}
