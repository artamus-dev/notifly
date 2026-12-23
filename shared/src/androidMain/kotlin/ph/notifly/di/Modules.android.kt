package ph.notifly.di

import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module
import ph.notifly.data.diagnostics.SentryErrorReporter
import ph.notifly.data.diagnostics.SentryTransactionMetrics
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.getDatabaseBuilder
import ph.notifly.data.local.getRoomDatabase
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.TransactionMetrics
import ph.notifly.domain.source.NotificationTransactionSource
import ph.notifly.domain.source.TransactionSource

actual val androidModule: Module = module {
    single<ph.notifly.domain.repository.ServerSync> { ph.notifly.data.local.AndroidServerSync(androidContext(), get<AppDatabase>()).apply { start() } }
    single { ph.notifly.data.local.InstalledApps(get(), get()) }
    single<ph.notifly.domain.repository.AllowListRepository> {
        ph.notifly.data.repository.AllowListRepositoryImpl(get<AppDatabase>().allowedAppDao(), get<ph.notifly.data.local.InstalledApps>().packages)
    }
    single { ph.notifly.data.local.appPreferences(get()) }
    single { ph.notifly.data.local.ScheduledBackupRunner(androidContext(), get<AppDatabase>(), get()) }
    single { ModelNotificationParser(get(), get(), get()) }
    single<TransactionSource> { NotificationTransactionSource(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { ph.notifly.data.share.SharedImageReader(get()) }
    single { ph.notifly.data.share.OcrModels(androidContext()) }
    single<ph.notifly.data.share.AccurateOcrModel> { get<ph.notifly.data.share.OcrModels>() }
    single<ph.notifly.data.share.TextRecognizer> { ph.notifly.data.share.TesseractTextRecognizer(get()) }
    single<ph.notifly.domain.source.SharedImageSource> {
        ph.notifly.domain.source.AndroidSharedImageSource(get(), get(), get(), get(), get(), get(), get())
    }
    single<ph.notifly.domain.repository.AppCatalogRepository> { ph.notifly.data.catalog.AndroidAppCatalog(androidContext()) }
    single<AppDatabase> {
        ph.notifly.data.local.AppBackup.clearAbandoned(get())
        ph.notifly.data.local.EncryptedDatabase.open(get())
    }
    single<ErrorReporter> { SentryErrorReporter() }
    single<TransactionMetrics> { SentryTransactionMetrics() }
}
