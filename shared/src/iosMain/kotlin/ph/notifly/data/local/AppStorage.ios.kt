package ph.notifly.data.local

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

/** Must match the App Group in iosApp/project.yml. */
private const val APP_GROUP = "group.ph.notifly"

/** The share extension runs in its own sandbox; only the App Group container is visible to both. */
@OptIn(ExperimentalForeignApi::class)
fun sharedStorageAvailable(): Boolean =
    NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(APP_GROUP) != null

/** App Group container, or the app's Documents when the group is not provisioned (sharing is then refused). */
@OptIn(ExperimentalForeignApi::class)
internal fun storageDirectory(): String {
    val manager = NSFileManager.defaultManager
    return manager.containerURLForSecurityApplicationGroupIdentifier(APP_GROUP)?.path
        ?: requireNotNull(manager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)?.path) {
            "Could not resolve iOS document directory"
        }
}
