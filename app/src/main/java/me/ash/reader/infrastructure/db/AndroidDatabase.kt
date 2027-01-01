package me.ash.reader.infrastructure.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.ash.reader.domain.model.account.*
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.model.ai.AiChatSession
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.model.account.security.DESUtils
import me.ash.reader.domain.model.article.ArchivedArticle
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.filter.FilterRule
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.AccountDao
import me.ash.reader.domain.repository.AiChatDao
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FilterRuleDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.infrastructure.preference.*
import me.ash.reader.ui.ext.toInt
import java.util.*

@Database(
    entities = [
        Account::class,
        Feed::class,
        Article::class,
        Group::class,
        ArchivedArticle::class,
        AiChatSession::class,
        AiChatMessage::class,
        AiSummaryTask::class,
        AiSummaryRun::class,
        AiSummaryRunItem::class,
        FilterRule::class,
    ],
    version = 20,
    autoMigrations = [
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 5, to = 7),
        AutoMigration(from = 6, to = 7),
    ]
)
@TypeConverters(
    AndroidDatabase.DateConverters::class,
    AccountTypeConverters::class,
    SyncIntervalConverters::class,
    SyncOnStartConverters::class,
    SyncOnlyOnWiFiConverters::class,
    SyncOnlyWhenChargingConverters::class,
    KeepArchivedConverters::class,
    AutoMarkReadConverters::class,
    MaxArticlesPerFeedConverters::class,
    SyncBlockListConverters::class,
)
abstract class AndroidDatabase : RoomDatabase() {

    abstract fun accountDao(): AccountDao
    abstract fun feedDao(): FeedDao
    abstract fun articleDao(): ArticleDao
    abstract fun groupDao(): GroupDao
    abstract fun aiChatDao(): AiChatDao
    abstract fun aiSummaryTaskDao(): AiSummaryTaskDao
    abstract fun aiSummaryRunDao(): AiSummaryRunDao
    abstract fun filterRuleDao(): FilterRuleDao

    companion object {

        private var instance: AndroidDatabase? = null

        fun getInstance(context: Context): AndroidDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AndroidDatabase::class.java,
                    "Reader"
                ).addMigrations(*allMigrations).build().also {
                    instance = it
                }
            }
        }
    }

    class DateConverters {

        @TypeConverter
        fun toDate(dateLong: Long?): Date? {
            return dateLong?.let { Date(it) }
        }

        @TypeConverter
        fun fromDate(date: Date?): Long? {
            return date?.time
        }
    }
}

val allMigrations = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
    MIGRATION_10_11,
    MIGRATION_11_12,
    MIGRATION_12_13,
    MIGRATION_13_14,
    MIGRATION_14_15,
    MIGRATION_15_16,
    MIGRATION_16_17,
    MIGRATION_17_18,
    MIGRATION_18_19,
    MIGRATION_19_20,
)

@Suppress("ClassName")
object MIGRATION_1_2 : Migration(1, 2) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN img TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_2_3 : Migration(2, 3) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN updateAt INTEGER DEFAULT ${System.currentTimeMillis()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncInterval INTEGER NOT NULL DEFAULT ${SyncIntervalPreference.default.value}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncOnStart INTEGER NOT NULL DEFAULT ${SyncOnStartPreference.default.value.toInt()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncOnlyOnWiFi INTEGER NOT NULL DEFAULT ${SyncOnlyOnWiFiPreference.default.value.toInt()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncOnlyWhenCharging INTEGER NOT NULL DEFAULT ${SyncOnlyWhenChargingPreference.default.value.toInt()}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN keepArchived INTEGER NOT NULL DEFAULT ${KeepArchivedPreference.default.value}
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN syncBlockList TEXT NOT NULL DEFAULT ''
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_3_4 : Migration(3, 4) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN securityKey TEXT DEFAULT '${DESUtils.empty}'
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_4_5 : Migration(4, 5) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN lastArticleId TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_7_8 : Migration(7, 8) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN aiSummary TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_8_9 : Migration(8, 9) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE feed ADD COLUMN isTranslationEnabled INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE feed ADD COLUMN isAutoTranslate INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN translationBlocksZh TEXT DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN translationSourceHash TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_9_10 : Migration(9, 10) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE feed ADD COLUMN isAutoSummary INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_10_11 : Migration(10, 11) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `ai_chat_session` (
                `articleId` TEXT NOT NULL,
                `includeFullContent` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`articleId`),
                FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `ai_chat_message` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `articleId` TEXT NOT NULL,
                `role` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `contextType` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`articleId`) REFERENCES `ai_chat_session`(`articleId`) ON UPDATE CASCADE ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS `index_ai_chat_message_articleId` ON `ai_chat_message` (`articleId`)
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_11_12 : Migration(11, 12) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `pending_ai_summary_task` (
                `articleId` TEXT NOT NULL,
                `accountId` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`articleId`),
                FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS `index_pending_ai_summary_task_accountId` ON `pending_ai_summary_task` (`accountId`)
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS `index_pending_ai_summary_task_createdAt` ON `pending_ai_summary_task` (`createdAt`)
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_12_13 : Migration(12, 13) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE pending_ai_summary_task ADD COLUMN attemptCount INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE pending_ai_summary_task ADD COLUMN lastAttemptAt INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE pending_ai_summary_task ADD COLUMN nextRunAt INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS `index_pending_ai_summary_task_nextRunAt` ON `pending_ai_summary_task` (`nextRunAt`)
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_13_14 : Migration(13, 14) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP TABLE IF EXISTS `pending_ai_summary_task`")
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `ai_summary_task` (
                `articleId` TEXT NOT NULL,
                `accountId` INTEGER NOT NULL,
                `source` TEXT NOT NULL,
                `priority` INTEGER NOT NULL,
                `state` TEXT NOT NULL,
                `syncRunId` TEXT,
                `leaseId` TEXT,
                `leaseExpiresAt` INTEGER,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`articleId`),
                FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_task_accountId` ON `ai_summary_task` (`accountId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_task_syncRunId` ON `ai_summary_task` (`syncRunId`)"
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS `index_ai_summary_task_accountId_state_priority_createdAt`
            ON `ai_summary_task` (`accountId`, `state`, `priority`, `createdAt`)
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `ai_summary_run` (
                `id` TEXT NOT NULL,
                `accountId` INTEGER NOT NULL,
                `trigger` TEXT NOT NULL,
                `syncRunId` TEXT,
                `status` TEXT NOT NULL,
                `supersededAt` INTEGER,
                `notificationSentAt` INTEGER,
                `createdAt` INTEGER NOT NULL,
                `startedAt` INTEGER,
                `completedAt` INTEGER,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_accountId` ON `ai_summary_run` (`accountId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_trigger` ON `ai_summary_run` (`trigger`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_syncRunId` ON `ai_summary_run` (`syncRunId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_createdAt` ON `ai_summary_run` (`createdAt`)"
        )

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `ai_summary_run_item` (
                `runId` TEXT NOT NULL,
                `articleId` TEXT NOT NULL,
                `selectionSource` TEXT NOT NULL,
                `state` TEXT NOT NULL,
                `articleTitleSnapshot` TEXT NOT NULL,
                `feedNameSnapshot` TEXT NOT NULL,
                `articlePublishedAt` INTEGER NOT NULL,
                `clientRequestId` TEXT,
                `providerRequestId` TEXT,
                `requestStartedAt` INTEGER,
                `responseReceivedAt` INTEGER,
                `persistedAt` INTEGER,
                `completedAt` INTEGER,
                `durationMs` INTEGER,
                `errorType` TEXT,
                `errorMessage` TEXT,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`runId`, `articleId`),
                FOREIGN KEY(`runId`) REFERENCES `ai_summary_run`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_runId` ON `ai_summary_run_item` (`runId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_articleId` ON `ai_summary_run_item` (`articleId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_state` ON `ai_summary_run_item` (`state`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_runId_state` ON `ai_summary_run_item` (`runId`, `state`)"
        )
    }
}

@Suppress("ClassName")
object MIGRATION_14_15 : Migration(14, 15) {

    // Backfills the article foreign key on ai_summary_run_item so that deleting an article
    // (clear-account-articles, feed/group delete, single delete) cascades its run items,
    // preventing runs from being left ACTIVE with stranded WAITING/RUNNING items. The
    // existing index_ai_summary_run_item_articleId already covers the new FK's child column,
    // so no extra index is needed.
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `_new_ai_summary_run_item` (
                `runId` TEXT NOT NULL,
                `articleId` TEXT NOT NULL,
                `selectionSource` TEXT NOT NULL,
                `state` TEXT NOT NULL,
                `articleTitleSnapshot` TEXT NOT NULL,
                `feedNameSnapshot` TEXT NOT NULL,
                `articlePublishedAt` INTEGER NOT NULL,
                `clientRequestId` TEXT,
                `providerRequestId` TEXT,
                `requestStartedAt` INTEGER,
                `responseReceivedAt` INTEGER,
                `persistedAt` INTEGER,
                `completedAt` INTEGER,
                `durationMs` INTEGER,
                `errorType` TEXT,
                `errorMessage` TEXT,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`runId`, `articleId`),
                FOREIGN KEY(`runId`) REFERENCES `ai_summary_run`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`articleId`) REFERENCES `article`(`id`) ON UPDATE CASCADE ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            INSERT INTO `_new_ai_summary_run_item` (
                `runId`, `articleId`, `selectionSource`, `state`, `articleTitleSnapshot`,
                `feedNameSnapshot`, `articlePublishedAt`, `clientRequestId`, `providerRequestId`,
                `requestStartedAt`, `responseReceivedAt`, `persistedAt`, `completedAt`,
                `durationMs`, `errorType`, `errorMessage`, `createdAt`
            )
            SELECT
                `runId`, `articleId`, `selectionSource`, `state`, `articleTitleSnapshot`,
                `feedNameSnapshot`, `articlePublishedAt`, `clientRequestId`, `providerRequestId`,
                `requestStartedAt`, `responseReceivedAt`, `persistedAt`, `completedAt`,
                `durationMs`, `errorType`, `errorMessage`, `createdAt`
            FROM `ai_summary_run_item`
            """.trimIndent()
        )
        database.execSQL("DROP TABLE IF EXISTS `ai_summary_run_item`")
        database.execSQL("ALTER TABLE `_new_ai_summary_run_item` RENAME TO `ai_summary_run_item`")
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_runId` ON `ai_summary_run_item` (`runId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_articleId` ON `ai_summary_run_item` (`articleId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_state` ON `ai_summary_run_item` (`state`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ai_summary_run_item_runId_state` ON `ai_summary_run_item` (`runId`, `state`)"
        )
    }
}

@Suppress("ClassName")
object MIGRATION_15_16 : Migration(15, 16) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN autoMarkRead INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE account ADD COLUMN maxArticlesPerFeed INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE archived_article ADD COLUMN articleId TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_16_17 : Migration(16, 17) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE `group` ADD COLUMN keepArchivedOverrideMillis INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE `group` ADD COLUMN autoMarkReadOverrideMillis INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE `group` ADD COLUMN maxArticlesPerFeedOverride INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE `feed` ADD COLUMN keepArchivedOverrideMillis INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE `feed` ADD COLUMN autoMarkReadOverrideMillis INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE `feed` ADD COLUMN maxArticlesPerFeedOverride INTEGER DEFAULT NULL
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_17_18 : Migration(17, 18) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            DELETE FROM archived_article
            WHERE articleId IS NOT NULL
            AND id NOT IN (
                SELECT MIN(id) FROM archived_article
                WHERE articleId IS NOT NULL
                GROUP BY feedId, articleId
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS index_archived_article_feedId
            ON archived_article(feedId)
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS index_archived_article_articleId
            ON archived_article(articleId)
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_18_19 : Migration(18, 19) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN isHidden INTEGER NOT NULL DEFAULT 0
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN highlightLabel TEXT DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS filter_rule (
                id TEXT NOT NULL PRIMARY KEY,
                accountId INTEGER NOT NULL,
                name TEXT NOT NULL,
                pattern TEXT NOT NULL,
                isRegex INTEGER NOT NULL,
                ignoreCase INTEGER NOT NULL,
                targetField INTEGER NOT NULL,
                scopeType INTEGER NOT NULL,
                scopeId TEXT,
                action INTEGER NOT NULL,
                isEnabled INTEGER NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE INDEX IF NOT EXISTS index_filter_rule_accountId
            ON filter_rule(accountId)
            """.trimIndent()
        )
    }
}

@Suppress("ClassName")
object MIGRATION_19_20 : Migration(19, 20) {

    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN aiValueScore INTEGER DEFAULT NULL
            """.trimIndent()
        )
        database.execSQL(
            """
            ALTER TABLE article ADD COLUMN aiValueReason TEXT DEFAULT NULL
            """.trimIndent()
        )
    }
}
