package ph.notifly.data.local

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class InstalledApps(private val context: Context, private val database: AppDatabase) {
    private val mutex = Mutex()
    // Null until the first successful refresh: unknown is not the same as nothing installed.
    private val mutablePackages = MutableStateFlow<Set<String>?>(null)
    val packages = mutablePackages.asStateFlow()

    /** Reconciles presence separately from the saved consent and financial history. */
    suspend fun refresh() = mutex.withLock { withContext(Dispatchers.IO) {
        // A visibility-filtered result cannot establish that a package was uninstalled.
        check(Build.VERSION.SDK_INT < 30 || context.checkSelfPermission(android.Manifest.permission.QUERY_ALL_PACKAGES) == PackageManager.PERMISSION_GRANTED)
        val manager = context.packageManager
        val installed = manager.getInstalledApplications(0)
        val apps = installed.filter {
            it.packageName != context.packageName &&
                (it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || manager.getLaunchIntentForPackage(it.packageName) != null)
        }.map { AllowedAppEntity(it.packageName, manager.getApplicationLabel(it).toString(), "Installed app", false) }
        database.allowedAppDao().reconcileInstalled(apps, installed.mapTo(mutableSetOf()) { it.packageName })
        mutablePackages.value = apps.mapTo(mutableSetOf()) { it.packageName }
    } }
}
