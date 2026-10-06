package ph.notifly.ui

import com.mikepenz.aboutlibraries.entity.Library
import com.mikepenz.aboutlibraries.entity.License
import kotlin.test.Test
import kotlin.test.assertEquals

class LicensesTest {
    private val mit = License("MIT License", null, spdxId = "MIT", hash = "mit")
    private val apache = License("Apache License 2.0", null, spdxId = "Apache-2.0", hash = "apache")

    private fun lib(id: String, name: String, version: String, license: License) =
        Library(id, version, name, null, null, emptyList(), null, null, setOf(license))

    @Test fun modulesOfOneProjectCollapseToTheRootArtifact() {
        val merged = listOf(
            lib("io.sentry:sentry-android-core", "Sentry SDK", "8.57.0", mit),
            lib("io.sentry:sentry", "Sentry SDK", "8.57.0", mit),
            lib("io.sentry:sentry-native-ndk", "Sentry SDK", "0.16.6", mit),
        ).mergeSameProject()
        assertEquals(listOf("io.sentry:sentry"), merged.map { it.uniqueId })
    }

    @Test fun composeRepublishCollapsesButDistinctNamesAndLicencesStay() {
        val merged = listOf(
            lib("androidx.compose.ui:ui", "Compose UI", "1.13.0", apache),
            lib("org.jetbrains.compose.ui:ui", "Compose UI", "1.13.0", apache),
            lib("androidx.compose.ui:ui-text", "Compose UI Text", "1.13.0", apache),
            lib("example:compose-ui-fork", "Compose UI", "1.0.0", mit),
        ).mergeSameProject()
        assertEquals(
            listOf("androidx.compose.ui:ui", "androidx.compose.ui:ui-text", "example:compose-ui-fork"),
            merged.map { it.uniqueId },
        )
    }
}
