package me.ash.reader.infrastructure.db

import android.database.Cursor
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiSummaryMigrationTest {

    @get:Rule
    val migrationHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AndroidDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory(),
        )

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun deleteTestDatabase() {
        context.deleteDatabase(TEST_DATABASE)
    }

    @After
    fun cleanUpTestDatabase() {
        context.deleteDatabase(TEST_DATABASE)
    }

    @Test
    fun migration13To14DropsOldBacklogAndPreservesArticleSummary() {
        migrationHelper.createDatabase(TEST_DATABASE, 13).apply {
            execSQL("INSERT INTO account(id, name, type) VALUES (1, 'Account', 0)")
            execSQL("INSERT INTO `group`(id, name, accountId) VALUES ('group-1', 'Group', 1)")
            execSQL(
                """
                INSERT INTO feed(
                    id, name, url, groupId, accountId, isNotification, isFullContent
                ) VALUES ('feed-1', 'Feed', 'https://example.com/feed', 'group-1', 1, 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO article(
                    id, date, title, rawDescription, shortDescription, link, feedId,
                    accountId, isUnread, isStarred, isReadLater, aiSummary
                ) VALUES (
                    'article-1', 1000, 'Article', 'Raw', 'Short',
                    'https://example.com/article-1', 'feed-1', 1, 1, 0, 0,
                    'existing summary'
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO pending_ai_summary_task(
                    articleId, accountId, createdAt, attemptCount, lastAttemptAt, nextRunAt
                ) VALUES ('article-1', 1, 1000, 2, 1500, 2000)
                """.trimIndent()
            )
            close()
        }

        val database =
            migrationHelper.runMigrationsAndValidate(
                TEST_DATABASE,
                14,
                true,
                MIGRATION_13_14,
            )

        assertFalse(database.tableExists("pending_ai_summary_task"))
        assertTrue(database.tableExists("ai_summary_task"))
        assertTrue(database.tableExists("ai_summary_run"))
        assertTrue(database.tableExists("ai_summary_run_item"))
        assertEquals(0, database.query("SELECT COUNT(*) FROM ai_summary_task").singleInt())
        assertEquals(0, database.query("SELECT COUNT(*) FROM ai_summary_run").singleInt())
        assertEquals(0, database.query("SELECT COUNT(*) FROM ai_summary_run_item").singleInt())
        assertEquals(
            "existing summary",
            database.query("SELECT aiSummary FROM article WHERE id = 'article-1'").singleString(),
        )
        database.close()
    }

    @Test
    fun migration14To15CascadesArticleDeletionToRunItems() {
        migrationHelper.createDatabase(TEST_DATABASE, 14).apply {
            execSQL("INSERT INTO account(id, name, type) VALUES (1, 'Account', 0)")
            execSQL("INSERT INTO `group`(id, name, accountId) VALUES ('group-1', 'Group', 1)")
            execSQL(
                """
                INSERT INTO feed(
                    id, name, url, groupId, accountId, isNotification, isFullContent
                ) VALUES ('feed-1', 'Feed', 'https://example.com/feed', 'group-1', 1, 0, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO article(
                    id, date, title, rawDescription, shortDescription, link, feedId,
                    accountId, isUnread, isStarred, isReadLater, aiSummary
                ) VALUES (
                    'article-1', 1000, 'Article', 'Raw', 'Short',
                    'https://example.com/article-1', 'feed-1', 1, 1, 0, 0, NULL
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO ai_summary_run(
                    id, accountId, trigger, syncRunId, status, supersededAt,
                    notificationSentAt, createdAt, startedAt, completedAt
                ) VALUES ('run-1', 1, 'AUTOMATIC', NULL, 'ACTIVE', NULL, NULL, 1000, 1000, NULL)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO ai_summary_run_item(
                    runId, articleId, selectionSource, state, articleTitleSnapshot,
                    feedNameSnapshot, articlePublishedAt, clientRequestId, providerRequestId,
                    requestStartedAt, responseReceivedAt, persistedAt, completedAt,
                    durationMs, errorType, errorMessage, createdAt
                ) VALUES (
                    'run-1', 'article-1', 'AUTOMATIC', 'RUNNING', 'Article', 'Feed',
                    1000, NULL, NULL, 1000, NULL, NULL, NULL, NULL, NULL, NULL, 1000
                )
                """.trimIndent()
            )
            close()
        }

        val database =
            migrationHelper.runMigrationsAndValidate(
                TEST_DATABASE,
                15,
                true,
                MIGRATION_14_15,
            )

        // The run item exists before the article is removed.
        assertEquals(
            1,
            database.query("SELECT COUNT(*) FROM ai_summary_run_item WHERE articleId = 'article-1'").singleInt(),
        )
        // Deleting the article must cascade the run item so runs cannot be left ACTIVE
        // with stranded WAITING/RUNNING items.
        database.execSQL("DELETE FROM article WHERE id = 'article-1'")
        assertEquals(
            0,
            database.query("SELECT COUNT(*) FROM ai_summary_run_item WHERE articleId = 'article-1'").singleInt(),
        )
        database.close()
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.tableExists(tableName: String): Boolean =
        query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf(tableName),
        ).singleInt() == 1

    private fun Cursor.singleInt(): Int = use {
        check(moveToFirst())
        getInt(0)
    }

    private fun Cursor.singleString(): String = use {
        check(moveToFirst())
        getString(0)
    }

    private companion object {
        const val TEST_DATABASE = "ai-summary-migration-test"
    }
}
