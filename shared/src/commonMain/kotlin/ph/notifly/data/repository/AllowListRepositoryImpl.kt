package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import ph.notifly.data.local.AllowedAppDao
import ph.notifly.data.local.BlockedSenderEntity
import ph.notifly.data.local.toDomain
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.model.normalizeSenderLabel
import ph.notifly.domain.repository.AllowListRepository

class AllowListRepositoryImpl(
    private val dao: AllowedAppDao,
    /** Emits null until the first installed-app snapshot; saved rows stand in until then. */
    private val installedPackages: Flow<Set<String>?>? = null,
) : AllowListRepository {

    override fun observeAll(): Flow<List<AllowedApp>> = combine(dao.observeAll(), dao.observeBlockedSenders()) { apps, senders ->
        val labelsByPackage = senders.groupBy { it.packageName }.mapValues { (_, rows) -> rows.map { it.senderLabel } }
        apps.map { it.toDomain().copy(blockedSenderLabels = labelsByPackage[it.packageName].orEmpty()) }
    }

    override fun observeInstalled(): Flow<List<AllowedApp>> = installedPackages?.let { packages ->
        combine(observeAll(), packages) { apps, installed -> if (installed == null) apps else apps.filter { it.packageName in installed } }
    } ?: observeAll()

    override suspend fun isAllowed(packageName: String): Boolean =
        dao.isAllowed(packageName)

    override suspend fun setListening(packageName: String, listening: Boolean) =
        dao.setListening(packageName, listening)

    override suspend fun setFinance(packageName: String, finance: Boolean) =
        dao.setFinance(packageName, finance)

    override suspend fun setCategory(packageName: String, categoryId: Long?) = dao.setCategory(packageName, categoryId)

    override suspend fun incrementCapturedCount(packageName: String) =
        dao.incrementCapturedCount(packageName)

    override suspend fun blockedSenderLabels(packageName: String) = dao.blockedSenderLabels(packageName)

    override suspend fun setMessagingSettings(packageName: String, unverifiedSource: Boolean, blockedSenderLabels: List<String>) {
        val senders = blockedSenderLabels.mapNotNull { label ->
            val displayLabel = label.trim()
            val normalized = normalizeSenderLabel(displayLabel)
            if (normalized.isBlank()) null else BlockedSenderEntity(packageName, normalized, displayLabel)
        }.distinctBy { it.normalizedLabel }
        dao.setMessagingSettings(packageName, unverifiedSource, senders)
    }
}
