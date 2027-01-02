package me.ash.reader.domain.service

import java.io.File
import java.nio.file.Files
import java.util.Date
import me.ash.reader.domain.repository.ReadArticleCleanupCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCleanupServiceTest {

    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun selectReadArticlesForCleanup_respectsWindowAndFallsBackToDate() {
        val now = 200L * dayMs
        val candidates =
            listOf(
                ReadArticleCleanupCandidate(
                    id = "recent-updated",
                    feedId = "f1",
                    link = "https://example.com/1",
                    date = Date(now - 40 * dayMs),
                    updateAt = Date(now - 2 * dayMs),
                ),
                ReadArticleCleanupCandidate(
                    id = "old-updated-10d",
                    feedId = "f1",
                    link = "https://example.com/2",
                    date = Date(now - 50 * dayMs),
                    updateAt = Date(now - 10 * dayMs),
                ),
                ReadArticleCleanupCandidate(
                    id = "null-updateAt-40d",
                    feedId = "f2",
                    link = "https://example.com/3",
                    date = Date(now - 40 * dayMs),
                    updateAt = null,
                ),
                ReadArticleCleanupCandidate(
                    id = "exact-boundary-30d",
                    feedId = "f2",
                    link = "https://example.com/4",
                    date = Date(now - 30 * dayMs),
                    updateAt = Date(now - 30 * dayMs),
                ),
                ReadArticleCleanupCandidate(
                    id = "very-old-100d",
                    feedId = "f2",
                    link = "https://example.com/5",
                    date = Date(now - 100 * dayMs),
                    updateAt = Date(now - 100 * dayMs),
                ),
            )

        val older7 =
            selectReadArticlesForCleanup(
                candidates,
                OldReadArticleRetentionWindow.OLDER_THAN_7_DAYS,
                now,
            ).map { it.id }
        assertEquals(
            listOf("old-updated-10d", "null-updateAt-40d", "exact-boundary-30d", "very-old-100d"),
            older7,
        )

        val older30 =
            selectReadArticlesForCleanup(
                candidates,
                OldReadArticleRetentionWindow.OLDER_THAN_30_DAYS,
                now,
            ).map { it.id }
        assertEquals(listOf("null-updateAt-40d", "very-old-100d"), older30)

        val older90 =
            selectReadArticlesForCleanup(
                candidates,
                OldReadArticleRetentionWindow.OLDER_THAN_90_DAYS,
                now,
            ).map { it.id }
        assertEquals(listOf("very-old-100d"), older90)

        val allRead =
            selectReadArticlesForCleanup(
                candidates,
                OldReadArticleRetentionWindow.ALL_READ,
                now,
            ).map { it.id }
        assertEquals(candidates.map { it.id }, allRead)
    }

    @Test
    fun directorySizeBytesAndDeleteDirectoryContents_handlesNestedDirectories() {
        val tempRoot = Files.createTempDirectory("readyou-storage-test").toFile()
        try {
            val nested = File(tempRoot, "sub/dir").apply { mkdirs() }
            File(tempRoot, "a.bin").writeBytes(ByteArray(1200))
            File(nested, "b.bin").writeBytes(ByteArray(3400))

            assertEquals(4600L, directorySizeBytes(tempRoot))
            assertEquals(0L, directorySizeBytes(File(tempRoot, "missing")))

            deleteDirectoryContents(tempRoot)

            assertTrue(tempRoot.exists())
            assertEquals(0L, directorySizeBytes(tempRoot))
            assertFalse(File(tempRoot, "a.bin").exists())
            assertFalse(nested.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun formatStorageSize_formatsUnitsCleanly() {
        assertEquals("0 B", formatStorageSize(-10L))
        assertEquals("0 B", formatStorageSize(0L))
        assertEquals("512 B", formatStorageSize(512L))
        assertEquals("1.0 KB", formatStorageSize(1024L))
        assertEquals("1.5 MB", formatStorageSize((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.00 GB", formatStorageSize(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun storageUsageSummary_computesTotals() {
        val summary =
            StorageUsageSummary(
                imageCacheBytes = 100L,
                fullContentCacheBytes = 200L,
                httpCacheBytes = 300L,
                onlineTtsCacheBytes = 250L,
                tempAndLogsBytes = 400L,
                databaseBytes = 5000L,
                readArticlesCount = 12,
                aiSummaryRunsCount = 3,
            )

        assertEquals(1250L, summary.totalCacheBytes)
        assertEquals(6250L, summary.totalMeasuredBytes)
    }
}
