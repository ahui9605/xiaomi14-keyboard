package com.kingzcheung.xime.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 备份恢复统计的纯 JVM 回归：走 TypingStats.restoreFromBackup，不需要 Android Context。
 *
 * 覆盖空/坏条目保护（老包或损坏包不得抹掉本机统计）与合法文本原子落盘。
 */
class TypingStatsBackupRestoreTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    private fun target(filesDir: File) = File(filesDir, "typing_stats.txt")

    @Test
    fun `valid backup text replaces local stats file`() {
        val filesDir = tempDir.newFolder("files")
        target(filesDir).writeText("v=1\ntotal=1,0,0,0,0,0,0,0,0,0,0\n")
        val restored = "v=1\ntotal=12,0,40,0,0,0,0,0,0,0,0\n"

        assertTrue(TypingStats.restoreFromBackup(filesDir, restored))

        assertEquals(restored, target(filesDir).readText())
        assertFalse(File(filesDir, "typing_stats.txt.tmp").exists())
    }

    @Test
    fun `empty or invalid backup text never wipes local stats`() {
        val filesDir = tempDir.newFolder("files")
        val existing = "v=1\ntotal=5,0,0,0,0,0,0,0,0,0,0\n"
        target(filesDir).writeText(existing)

        assertFalse(TypingStats.restoreFromBackup(filesDir, ""))
        assertFalse(TypingStats.restoreFromBackup(filesDir, "not a stats file"))
        assertFalse(TypingStats.restoreFromBackup(filesDir, "v=1\ntotal=0,0,0,0,0,0,0,0,0,0,0\n"))

        assertEquals(existing, target(filesDir).readText())
    }

    @Test
    fun `legacy stats without newer columns still restores`() {
        val filesDir = tempDir.newFolder("files")
        val legacy = "v=1\ntotal=8\nd3=8\n"

        assertTrue(TypingStats.restoreFromBackup(filesDir, legacy))

        assertEquals(legacy, target(filesDir).readText())
    }
}
