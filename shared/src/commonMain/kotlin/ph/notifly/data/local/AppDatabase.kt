package ph.notifly.data.local

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

const val DATABASE_VERSION = 52

@Database(
    entities = [PurchaseLineEntity::class, ExpectedIncomeEntity::class, SpendableChoiceEntity::class, RecurringDismissalEntity::class, PurchaseRefundEntity::class, PurchaseShareEntity::class, MissionTransactionExclusionEntity::class, ReconciliationEvidenceEntity::class, ReconciliationEntity::class, TransactionEntity::class, RawCaptureEntity::class, AllowedAppEntity::class, BlockedSenderEntity::class, PendingChangeEntity::class, CaptureReceiptEntity::class, AccountEntity::class, AccountAppEntity::class, CategoryEntity::class, CapturedDraftEntity::class, BillEntity::class, BillPaymentEntity::class, BudgetGroupEntity::class, BudgetGroupCategoryEntity::class, FinancialConfigEntity::class, RecordIdentityAliasEntity::class, DebtEntity::class, DebtPaymentEntity::class, GoalEntity::class, GoalEntryEntity::class, GoalImageEntity::class, TodoEntity::class, NoteEntity::class, MerchantRuleEntity::class, NotificationTemplateEntity::class, CardStatementEntity::class, StatementDraftEntity::class, ImportBatchEntity::class, ImportBatchRowEntity::class, CsvColumnMappingEntity::class, TagEntity::class, TransactionTagEntity::class, SyncRecordEntity::class, SyncStateEntity::class],
    version = DATABASE_VERSION,
    // Reconciliation evidence is local and travels only in encrypted database backups.
)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ledgerDao(): LedgerDao
    abstract fun transactionDao(): TransactionDao
    abstract fun rawCaptureDao(): RawCaptureDao
    abstract fun allowedAppDao(): AllowedAppDao
    abstract fun billDao(): BillDao
    abstract fun debtDao(): DebtDao
    abstract fun goalDao(): GoalDao
    abstract fun plannerDao(): PlannerDao
    abstract fun reconciliationDao(): ReconciliationDao
    abstract fun cardStatementDao(): CardStatementDao
    abstract fun spendableDao(): SpendableDao
    abstract fun notificationTemplateDao(): NotificationTemplateDao
    abstract fun syncDao(): SyncDao
}

// The Room compiler generates the `actual` implementation for each platform target.
@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
    override fun initialize(): AppDatabase
}

val databaseMigrations = arrayOf(
    object : androidx.room.migration.Migration(51, 52) {
        /**
         * Older versions kept the fingerprint of the capture whose ID a merged transfer lost, so it looks unused. Detaching
         * every entry nothing points to keeps those receipts blocked. Unrecognized entries never reached a merge.
         */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("UPDATE raw_captures SET fingerprint = NULL WHERE fingerprint IS NOT NULL AND result <> 'UNRECOGNIZED' " +
                "AND NOT EXISTS (SELECT 1 FROM captured_drafts d WHERE d.captureId = raw_captures.id) " +
                "AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.captureId = raw_captures.id)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(50, 51) {
        /** Adds two-way sync bookkeeping. Sync IDs come later: rows already uploaded must adopt the server's. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS sync_records (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, syncId TEXT NOT NULL, transactionId INTEGER, baseRevision INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL DEFAULT 'SETTLED', remoteRevision INTEGER, remoteDeleted INTEGER NOT NULL DEFAULT 0, title TEXT, amountMinor INTEGER, currency TEXT, type TEXT, category TEXT, occurredAtMillis INTEGER, feeMinor INTEGER, reason TEXT)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_sync_records_syncId ON sync_records (syncId)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_sync_records_transactionId ON sync_records (transactionId)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS sync_state (id INTEGER NOT NULL PRIMARY KEY, serverId TEXT, cursor INTEGER NOT NULL DEFAULT 0, comparing INTEGER NOT NULL DEFAULT 1, compared INTEGER NOT NULL DEFAULT 0, ownChangeFloor INTEGER NOT NULL DEFAULT 0)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(49, 50) {
        /** Lets an expense category count as fees and borrowing costs; no existing category does until the person says so. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE categories ADD COLUMN countsAsFees INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(48, 49) {
        /** Adds statement drafts read from bank notices; existing data is unchanged. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS card_statement_drafts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, cardAccountId INTEGER NOT NULL, closingDay INTEGER, closingBalanceMinor INTEGER, minimumDueMinor INTEGER, dueDay INTEGER, noticedDay INTEGER NOT NULL, sourceApp TEXT NOT NULL)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_card_statement_drafts_cardAccountId ON card_statement_drafts (cardAccountId)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(47, 48) {
        /** Gives every account a currency; existing accounts are pesos. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE accounts ADD COLUMN currency TEXT NOT NULL DEFAULT 'PHP'").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(46, 47) {
        /** Adds tags and their transaction links; no existing row changes. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS tags (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, nameKey TEXT NOT NULL)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_tags_nameKey ON tags (nameKey)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS transaction_tags (transactionId INTEGER NOT NULL, tagId INTEGER NOT NULL, PRIMARY KEY(transactionId, tagId), FOREIGN KEY(transactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(tagId) REFERENCES tags(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_transaction_tags_tagId ON transaction_tags (tagId)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(45, 46) {
        /** Adds statement-relative and billing-window schedule fields; existing bills keep fixed dates. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE bills ADD COLUMN statementDay INTEGER").use { it.step() }
            connection.prepare("ALTER TABLE bills ADD COLUMN daysAfterStatement INTEGER NOT NULL DEFAULT 0").use { it.step() }
            connection.prepare("ALTER TABLE bills ADD COLUMN windowDays INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(44, 45) {
        /** Saves per-app unverified messaging choices and exact sender block labels. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE allowed_apps ADD COLUMN unverifiedMessagingSource INTEGER NOT NULL DEFAULT 0").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS blocked_senders (packageName TEXT NOT NULL, normalizedLabel TEXT NOT NULL, senderLabel TEXT NOT NULL, PRIMARY KEY(packageName, normalizedLabel), FOREIGN KEY(packageName) REFERENCES allowed_apps(packageName) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_blocked_senders_packageName ON blocked_senders (packageName)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(43, 44) {
        /** Stores source-scoped user templates locally; existing data is unchanged. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS notification_templates (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sourceApp TEXT NOT NULL, pattern TEXT NOT NULL, type TEXT NOT NULL, merchant TEXT, enabled INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_notification_templates_sourceApp_pattern ON notification_templates (sourceApp, pattern)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(42, 43) {
        /** Adds split-purchase membership; no existing row changes. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS purchase_lines (transactionId INTEGER NOT NULL, anchorId INTEGER NOT NULL, PRIMARY KEY(transactionId), FOREIGN KEY(transactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(anchorId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_purchase_lines_anchorId ON purchase_lines (anchorId)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(41, 42) {
        /** Adds expected income and the spendable estimate's choices; no existing row changes. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS expected_incomes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, amountMinor INTEGER NOT NULL, onDay INTEGER NOT NULL, accountId INTEGER)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS spendable_choices (`key` TEXT NOT NULL, PRIMARY KEY(`key`))").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(40, 41) {
        /** Adds import batches (for undo) and saved CSV column mappings; no existing row changes. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS import_batches (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, importedAtMillis INTEGER NOT NULL, insertedCount INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS import_batch_rows (transactionId INTEGER NOT NULL, batchId INTEGER NOT NULL, PRIMARY KEY(transactionId), FOREIGN KEY(transactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(batchId) REFERENCES import_batches(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_import_batch_rows_batchId ON import_batch_rows (batchId)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS csv_column_mappings (name TEXT NOT NULL, dateColumn TEXT NOT NULL, descriptionColumn TEXT NOT NULL, amountColumn TEXT, debitColumn TEXT, creditColumn TEXT, referenceColumn TEXT, dateFormat TEXT NOT NULL, PRIMARY KEY(name))").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(39, 40) {
        /** Adds the dismissed recurring suggestions; no suggestion is stored. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS recurring_dismissals (suggestionKey TEXT NOT NULL, PRIMARY KEY(suggestionKey))").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(38, 39) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE transactions ADD COLUMN revision INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(37, 38) {
        /** Adds the budget period and per-budget rollover; existing budgets stay calendar-month and reset. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            for (table in listOf("categories", "budget_groups")) {
                connection.prepare("ALTER TABLE $table ADD COLUMN rollover TEXT NOT NULL DEFAULT 'RESET'").use { it.step() }
                connection.prepare("ALTER TABLE $table ADD COLUMN rolloverStartDay INTEGER DEFAULT NULL").use { it.step() }
                connection.prepare("ALTER TABLE $table ADD COLUMN carryMinor INTEGER NOT NULL DEFAULT 0").use { it.step() }
            }
            connection.prepare("ALTER TABLE financial_config ADD COLUMN budgetCadence TEXT NOT NULL DEFAULT 'MONTHLY'").use { it.step() }
            connection.prepare("ALTER TABLE financial_config ADD COLUMN budgetAnchorDay INTEGER NOT NULL DEFAULT 19723").use { it.step() }
            connection.prepare("ALTER TABLE financial_config ADD COLUMN capRollover TEXT NOT NULL DEFAULT 'RESET'").use { it.step() }
            connection.prepare("ALTER TABLE financial_config ADD COLUMN capRolloverStartDay INTEGER DEFAULT NULL").use { it.step() }
            connection.prepare("ALTER TABLE financial_config ADD COLUMN capCarryMinor INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(36, 37) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS purchase_refunds (purchaseId INTEGER NOT NULL, refundTransactionId INTEGER NOT NULL, personalMinor INTEGER NOT NULL, friendMinor INTEGER NOT NULL, PRIMARY KEY(refundTransactionId), FOREIGN KEY(purchaseId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE RESTRICT, FOREIGN KEY(refundTransactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE RESTRICT)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_purchase_refunds_purchaseId ON purchase_refunds(purchaseId)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS purchase_shares (purchaseId INTEGER NOT NULL, debtId INTEGER NOT NULL, shareMinor INTEGER NOT NULL, PRIMARY KEY(purchaseId), FOREIGN KEY(purchaseId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE RESTRICT, FOREIGN KEY(debtId) REFERENCES debts(id) ON UPDATE NO ACTION ON DELETE RESTRICT)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_purchase_shares_debtId ON purchase_shares(debtId)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS mission_transaction_exclusions (todoId INTEGER NOT NULL, transactionId INTEGER NOT NULL, PRIMARY KEY(todoId, transactionId), FOREIGN KEY(todoId) REFERENCES todos(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(transactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_mission_transaction_exclusions_transactionId ON mission_transaction_exclusions(transactionId)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(35, 36) {
        /** Lets a bill point at the debt that replaced it; existing bills point at none. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE bills ADD COLUMN replacedByDebtId INTEGER DEFAULT NULL").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(34, 35) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS reconciliations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, accountId INTEGER NOT NULL, accountType TEXT NOT NULL, anchorMinor INTEGER NOT NULL, anchorMillis INTEGER NOT NULL, startMillis INTEGER NOT NULL, endMillis INTEGER NOT NULL, day TEXT NOT NULL, zone TEXT NOT NULL, externalMinor INTEGER NOT NULL, ledgerMinor INTEGER NOT NULL, reconciled INTEGER NOT NULL, changed INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS reconciliation_evidence (recordId INTEGER NOT NULL, transactionId INTEGER NOT NULL, amountMinor INTEGER NOT NULL, feeMinor INTEGER NOT NULL, currency TEXT NOT NULL, type TEXT NOT NULL, status TEXT NOT NULL, atMillis INTEGER NOT NULL, accountId INTEGER NOT NULL, toAccountId INTEGER, matched INTEGER NOT NULL, PRIMARY KEY(recordId, transactionId), FOREIGN KEY(recordId) REFERENCES reconciliations(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(33, 34) {
        /** Adds card statements; existing data is unchanged. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS `card_statements` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cardAccountId` INTEGER NOT NULL, `closingDay` INTEGER NOT NULL, `closingBalanceMinor` INTEGER NOT NULL, `minimumDueMinor` INTEGER NOT NULL, `dueDay` INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS `index_card_statements_cardAccountId_closingDay` ON `card_statements` (`cardAccountId`, `closingDay`)").use { it.step() }

        }
    },
    object : androidx.room.migration.Migration(32, 33) {
        /** Lets a hand-set merchant rule name an account for one app; existing rules name none. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE merchant_rules ADD COLUMN accountId INTEGER").use { it.step() }
            connection.prepare("ALTER TABLE merchant_rules ADD COLUMN sourceApp TEXT NOT NULL DEFAULT ''").use { it.step() }
            // One rule per merchant and app, so the same merchant can name a different account in each app.
            connection.prepare("DROP INDEX IF EXISTS `index_merchant_rules_pattern_match_type`").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS `index_merchant_rules_pattern_match_type_sourceApp` ON `merchant_rules` (`pattern`, `match`, `type`, `sourceApp`)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(31, 32) {
        /** Adds merchant rules; existing data is unchanged. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS `merchant_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pattern` TEXT NOT NULL, `match` TEXT NOT NULL, `type` TEXT NOT NULL, `categoryId` INTEGER NOT NULL, `source` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `settled` INTEGER NOT NULL, `candidateId` INTEGER, `streak` INTEGER NOT NULL, `learnedAtMillis` INTEGER)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS `index_merchant_rules_pattern_match_type` ON `merchant_rules` (`pattern`, `match`, `type`)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(30, 31) {
        /** Lets an expense be tagged to a to-do; existing rows stay untagged. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE transactions ADD COLUMN todoId INTEGER").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(29, 30) {
        /** Adds to-dos and notes; existing data is untouched. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS todos (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, period TEXT NOT NULL, kind TEXT NOT NULL, categoryId INTEGER, accountId INTEGER, targetCount INTEGER, minEachMinor INTEGER, targetMinor INTEGER, repeats INTEGER NOT NULL, doneForDay INTEGER, startedOnDay INTEGER NOT NULL, createdAtMillis INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, pinned INTEGER NOT NULL, createdAtMillis INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(28, 29) {
        /** Adds Delivery and Clothing for existing users; same-name categories (any case, archived too) are kept as is. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("INSERT OR IGNORE INTO categories(name,nameKey,type,archived,preferencesImported) SELECT n, lower(n), 'EXPENSE', 0, 0 FROM (SELECT 'Delivery' AS n UNION ALL SELECT 'Clothing') WHERE EXISTS (SELECT 1 FROM categories WHERE type = 'EXPENSE')").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(27, 28) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE allowed_apps ADD COLUMN categoryId INTEGER").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(26, 27) {
        /** Lets an installment plan be billed to a card; existing debts stay unbilled to any card. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE debts ADD COLUMN cardAccountId INTEGER").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(25, 26) {
        /** Adds goal cover photos; existing data is untouched. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS goal_images (goalId INTEGER NOT NULL, bytes BLOB NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(goalId), FOREIGN KEY(goalId) REFERENCES goals(id) ON UPDATE NO ACTION ON DELETE CASCADE )").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(24, 25) {
        /** Adds savings goals and their set-asides; existing data is untouched. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS goals (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, targetMinor INTEGER NOT NULL, plan TEXT NOT NULL, deadlineDay INTEGER, perCadenceMinor INTEGER, cadence TEXT NOT NULL, accountId INTEGER, remind INTEGER NOT NULL, paused INTEGER NOT NULL, remindedForDay INTEGER, archivedAtMillis INTEGER, createdAtMillis INTEGER NOT NULL, startedOnDay INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS goal_entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, goalId INTEGER NOT NULL, kind TEXT NOT NULL, amountMinor INTEGER NOT NULL, onDay INTEGER NOT NULL, reminderDay INTEGER, createdAtMillis INTEGER NOT NULL, FOREIGN KEY(goalId) REFERENCES goals(id) ON UPDATE NO ACTION ON DELETE CASCADE )").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_goal_entries_goalId ON goal_entries(goalId)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_goal_entries_goalId_reminderDay ON goal_entries(goalId, reminderDay)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(23, 24) {
        /** Adds missing account flags from either pre-merge version-23 schema. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            fun hasColumn(table: String, column: String) = connection.prepare("PRAGMA table_info($table)").use { statement ->
                var found = false
                while (statement.step()) if (statement.getText(1) == column) found = true
                found
            }
            if (!hasColumn("accounts", "pinned"))
                connection.prepare("ALTER TABLE accounts ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0").use { it.step() }
            if (!hasColumn("account_apps", "isPrimary"))
                connection.prepare("ALTER TABLE account_apps ADD COLUMN isPrimary INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(20, 21) {
        /** Confirms transfers still awaiting review and queues them for sync like any confirmed row. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("INSERT OR REPLACE INTO pending_changes(transactionId, operation) SELECT id, 'UPSERT' FROM transactions WHERE type = 'TRANSFER' AND status = 'NEEDS_REVIEW' AND currency = 'PHP'").use { it.step() }
            connection.prepare("UPDATE transactions SET status = 'CONFIRMED' WHERE type = 'TRANSFER' AND status = 'NEEDS_REVIEW'").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(21, 22) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            for (table in listOf("transactions", "raw_captures", "captured_drafts")) {
                connection.prepare("ALTER TABLE $table ADD COLUMN identifiers TEXT").use { it.step() }
            }
        }
    },
    object : androidx.room.migration.Migration(19, 20) {
        /** Adds the optional parent category; every existing category stays top-level. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE categories ADD COLUMN parentId INTEGER").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(18, 19) {
        /** Adds the partial debt credit; existing links keep counting their whole transaction. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE debt_payments ADD COLUMN creditedMinor INTEGER").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(17, 18) {
        /** Adds the debt fee; existing debts have no fee. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE debts ADD COLUMN feeMinor INTEGER NOT NULL DEFAULT 0").use { it.step() }
            connection.prepare("ALTER TABLE debts ADD COLUMN feeUpfront INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(16, 17) {
        /** Adds debts and their payment links; existing data is untouched. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS debts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, counterparty TEXT NOT NULL, direction TEXT NOT NULL, kind TEXT NOT NULL, principalMinor INTEGER NOT NULL, totalPayableMinor INTEGER NOT NULL, paidBeforeMinor INTEGER NOT NULL, installmentMinor INTEGER, installmentCount INTEGER, repeats TEXT, firstDueDay INTEGER, disbursementTransactionId INTEGER, note TEXT NOT NULL, paidOffAtMillis INTEGER, remindedForDay INTEGER, createdAtMillis INTEGER NOT NULL, FOREIGN KEY(disbursementTransactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE SET NULL)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_debts_disbursementTransactionId ON debts(disbursementTransactionId)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS debt_payments (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, debtId INTEGER NOT NULL, transactionId INTEGER NOT NULL, linkedAtMillis INTEGER NOT NULL, FOREIGN KEY(debtId) REFERENCES debts(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(transactionId) REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_debt_payments_debtId ON debt_payments(debtId)").use { it.step() }
            connection.prepare("CREATE UNIQUE INDEX IF NOT EXISTS index_debt_payments_transactionId ON debt_payments(transactionId)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(15, 16) {
        /** Adds the locked-funds flag; every existing account keeps counting toward the balance. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE accounts ADD COLUMN excludedFromBalance INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(13, 14) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS budget_groups (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, fixedLimitMinor INTEGER, incomeBasisPoints INTEGER)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS budget_group_categories (categoryId INTEGER NOT NULL PRIMARY KEY, groupId INTEGER NOT NULL, FOREIGN KEY(groupId) REFERENCES budget_groups(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(categoryId) REFERENCES categories(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_budget_group_categories_groupId ON budget_group_categories(groupId)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS financial_config (id INTEGER NOT NULL PRIMARY KEY, monthlyCapMinor INTEGER, plannedIncomeMinor INTEGER, legacyMonthlyBudgetImported INTEGER NOT NULL DEFAULT 0)").use { it.step() }
            connection.prepare("INSERT OR IGNORE INTO financial_config(id) VALUES (1)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS record_identity_aliases (entityType TEXT NOT NULL, recordId INTEGER NOT NULL, originId TEXT NOT NULL, PRIMARY KEY(entityType, recordId, originId))").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(14, 15) {
        /** Adds the fee a shared receipt shows for a transfer; existing drafts receive 0. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE captured_drafts ADD COLUMN feeMinor INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(12, 13) {
        /** Adds optional credit limits in centavos; existing accounts receive null. Database errors propagate. */
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE accounts ADD COLUMN creditLimitMinor INTEGER").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(11, 12) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE transactions ADD COLUMN feeMinor INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(10, 11) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE TABLE IF NOT EXISTS bills (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, amountMinor INTEGER NOT NULL, category TEXT NOT NULL, accountId INTEGER, startsOnDay INTEGER NOT NULL, repeats TEXT NOT NULL, settled INTEGER NOT NULL, status TEXT NOT NULL, detected INTEGER NOT NULL, sourceApp TEXT, captureId INTEGER, remindedForDay INTEGER, createdAtMillis INTEGER NOT NULL)").use { it.step() }
            connection.prepare("CREATE TABLE IF NOT EXISTS bill_payments (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, billId INTEGER NOT NULL, dueOnDay INTEGER NOT NULL, transactionId INTEGER, settledAtMillis INTEGER NOT NULL, FOREIGN KEY(billId) REFERENCES bills(id) ON UPDATE NO ACTION ON DELETE CASCADE)").use { it.step() }
            connection.prepare("CREATE INDEX IF NOT EXISTS index_bill_payments_billId ON bill_payments(billId)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(9, 10) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE raw_captures ADD COLUMN extras TEXT").use { it.step() }
        }
    },
    ledgerMigration,
    object : androidx.room.migration.Migration(7, 8) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE transactions ADD COLUMN fromApp TEXT").use { it.step() }
            connection.prepare("ALTER TABLE transactions ADD COLUMN toApp TEXT").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(6, 7) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE allowed_apps ADD COLUMN finance INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(5, 6) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("CREATE INDEX IF NOT EXISTS index_transactions_status_occurredAtMillis_createdAtMillis ON transactions(status, occurredAtMillis, createdAtMillis)").use { it.step() }
        }
    },
    object : androidx.room.migration.Migration(4, 5) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE transactions ADD COLUMN createdAtMillis INTEGER NOT NULL DEFAULT 0").use { it.step() }
            connection.prepare("UPDATE transactions SET createdAtMillis = occurredAtMillis WHERE createdAtMillis = 0").use { it.step() }
        }
    },
        object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("CREATE TABLE IF NOT EXISTS capture_receipts (fingerprint TEXT NOT NULL PRIMARY KEY)").use { it.step() }
                connection.prepare("INSERT OR IGNORE INTO capture_receipts SELECT fingerprint FROM raw_captures WHERE fingerprint IS NOT NULL").use { it.step() }
            }
        },
        object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("ALTER TABLE raw_captures ADD COLUMN fingerprint TEXT").use { it.step() }
                connection.prepare("CREATE UNIQUE INDEX index_raw_captures_fingerprint ON raw_captures(fingerprint)").use { it.step() }
            }
        },
        object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("CREATE TABLE IF NOT EXISTS pending_changes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, transactionId INTEGER NOT NULL, operation TEXT NOT NULL)").use { it.step() }
                connection.prepare("CREATE UNIQUE INDEX index_pending_changes_transactionId ON pending_changes(transactionId)").use { it.step() }
                connection.prepare("INSERT INTO pending_changes(transactionId, operation) SELECT id, 'UPSERT' FROM transactions WHERE status = 'CONFIRMED' AND currency = 'PHP'").use { it.step() }
            }
        },
    object : androidx.room.migration.Migration(22, 23) {
        override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
            connection.prepare("ALTER TABLE accounts ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0").use { it.step() }
        }
    },
)

fun getRoomDatabase(builder: RoomDatabase.Builder<AppDatabase>, driver: androidx.sqlite.SQLiteDriver = BundledSQLiteDriver()): AppDatabase =
    builder
        .addMigrations(*databaseMigrations)
        .setDriver(driver)
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
