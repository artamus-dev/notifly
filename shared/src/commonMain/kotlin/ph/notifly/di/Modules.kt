package ph.notifly.di

import org.koin.core.module.Module
import org.koin.dsl.module
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.domain.model.RawCapture
import kotlin.time.Duration.Companion.hours

val sharedModule: Module = module {
    single<ph.notifly.domain.repository.ReconciliationRepository> { ph.notifly.data.repository.ReconciliationRepositoryImpl(get<AppDatabase>().reconciliationDao()) }
    single { NotificationParser() }
    single { ph.notifly.data.parser.BillReminderParser(get()) }
    single { ph.notifly.data.parser.CardStatementParser(get(), get()) }
    single<ph.notifly.domain.repository.LedgerRepository> { ph.notifly.data.repository.LedgerRepositoryImpl(get<AppDatabase>().ledgerDao(), get()) }
    single<TransactionRepository> { TransactionRepositoryImpl(get<AppDatabase>().transactionDao(), get(), get<AppDatabase>().billDao(), get()) }
    single { ph.notifly.data.local.SyncLedger(get(), get()) }
    single<ph.notifly.domain.repository.SyncReviewRepository> { get<ph.notifly.data.local.SyncLedger>() }
    single<CaptureRepository> {
        val hours = RawCapture.RETENTION_HOURS
        CaptureRepositoryImpl(get<AppDatabase>().rawCaptureDao(), preferences = get(), retention = hours.hours, database = get())
    }
    single<ph.notifly.domain.repository.MerchantRuleRepository> {
        ph.notifly.data.repository.MerchantRuleRepositoryImpl(get<AppDatabase>().transactionDao(), get())
    }
    single<ph.notifly.domain.repository.NotificationTemplateRepository> {
        ph.notifly.data.repository.NotificationTemplateRepositoryImpl(get<AppDatabase>().notificationTemplateDao())
    }
    single<ph.notifly.domain.repository.BillRepository> { ph.notifly.data.repository.BillRepositoryImpl(get<AppDatabase>().billDao()) }
    single<ph.notifly.domain.repository.DebtRepository> { ph.notifly.data.repository.DebtRepositoryImpl(get<AppDatabase>().debtDao()) }
    single<ph.notifly.domain.repository.CardStatementRepository> { ph.notifly.data.repository.CardStatementRepositoryImpl(get<AppDatabase>().cardStatementDao()) }
    single<ph.notifly.domain.repository.SpendableRepository> { ph.notifly.data.repository.SpendableRepositoryImpl(get<AppDatabase>().spendableDao()) }
    single<ph.notifly.domain.repository.GoalRepository> { ph.notifly.data.repository.GoalRepositoryImpl(get<AppDatabase>().goalDao()) }
    single<ph.notifly.domain.repository.PlannerRepository> { ph.notifly.data.repository.PlannerRepositoryImpl(get<AppDatabase>().plannerDao()) }
}

/** Platform wiring: DB builder, TransactionSource, Context-dependent pieces. */
expect val androidModule: Module
