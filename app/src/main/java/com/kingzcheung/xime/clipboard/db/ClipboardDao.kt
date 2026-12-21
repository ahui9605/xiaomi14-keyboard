package com.kingzcheung.xime.clipboard.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ClipboardDao {

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 ORDER BY timestamp DESC, id DESC LIMIT 50")
    fun observeRecent(): Flow<List<ClipboardEntry>>

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 AND consumed = 0 " +
        "AND timestamp <= :now ORDER BY timestamp DESC, id DESC LIMIT 1")
    suspend fun newestTrigger(now: Long): ClipboardEntry?

    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isQuickSend = 0")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 AND isPinned = :pinned " +
        "AND timestamp <= :stamp AND (timestamp < :stamp OR id < :id) " +
        "AND (:links = 0 OR text LIKE '%http%://%') ORDER BY timestamp DESC, id DESC LIMIT :n")
    suspend fun older(pinned: Boolean, stamp: Long, id: Long, links: Boolean, n: Int): List<ClipboardEntry>

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 AND isPinned = :pinned " +
        "AND timestamp >= :stamp AND (timestamp > :stamp OR id > :id) " +
        "AND (:links = 0 OR text LIKE '%http%://%') ORDER BY timestamp ASC, id ASC LIMIT :n")
    suspend fun newer(pinned: Boolean, stamp: Long, id: Long, links: Boolean, n: Int): List<ClipboardEntry>

    /** 一次性取全部历史（对象存储同步构建 index 用，避免常驻 Flow 订阅）。 */
    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0")
    suspend fun allClipboardOnce(): List<ClipboardEntry>

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 1 ORDER BY timestamp DESC")
    fun observeQuickSend(): Flow<List<ClipboardEntry>>

    // 未做 ANALYZE 时 SQLite 可能只用 isQuickSend 的排序索引，导致每次去重扫完整个历史。
    @Query("SELECT * FROM clipboard_entries INDEXED BY index_clipboard_entries_text " +
        "WHERE text = :text AND isQuickSend = 0 LIMIT 1")
    suspend fun findByText(text: String): ClipboardEntry?

    @Query("SELECT * FROM clipboard_entries INDEXED BY index_clipboard_entries_text " +
        "WHERE text = :text AND isQuickSend = 1 LIMIT 1")
    suspend fun findQuickSendByText(text: String): ClipboardEntry?

    /** 图片条目按内容 hash 去重（仅剪贴板，不含快捷发送）。 */
    @Query("SELECT * FROM clipboard_entries INDEXED BY index_clipboard_entries_imageHash " +
        "WHERE imageHash = :hash AND isQuickSend = 0 LIMIT 1")
    suspend fun findImageByHash(hash: String): ClipboardEntry?

    /** 删除前取条目（图片条目需据此回收磁盘文件）。 */
    @Query("SELECT * FROM clipboard_entries WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<Long>): List<ClipboardEntry>

    /** 全部图片条目（含置顶），用于清空/孤儿清理。 */
    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 AND type = 'image'")
    suspend fun allImages(): List<ClipboardEntry>

    /** 图片条目总数（设置页统计）。 */
    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isQuickSend = 0 AND type = 'image'")
    suspend fun countImages(): Int

    /** 图片占用总字节（设置页统计）。 */
    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM clipboard_entries WHERE isQuickSend = 0 AND type = 'image'")
    suspend fun totalImageBytes(): Long

    /** 尚未消费的图片路径集合（孤儿清理时保护"刚复制还没用"的文件）。 */
    @Query("SELECT imagePath FROM clipboard_entries WHERE type = 'image' AND imagePath <> ''")
    suspend fun allImagePaths(): List<String>

    @Query("SELECT * FROM clipboard_entries WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): ClipboardEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ClipboardEntry): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<ClipboardEntry>)

    @Query("UPDATE clipboard_entries SET imagePath = :path, mimeType = :mime, sizeBytes = :size, " +
        "timestamp = :now, consumed = 0 WHERE id = :id")
    suspend fun repairImage(id: Long, path: String, mime: String, size: Long, now: Long)

    @Query("UPDATE clipboard_entries SET timestamp = :timestamp WHERE id = :id")
    suspend fun updateTimestamp(id: Long, timestamp: Long)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0 AND id = :id")
    suspend fun deleteClipboardById(id: Long)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 1 AND id = :id")
    suspend fun deleteQuickSendById(id: Long)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0 AND id IN (:ids)")
    suspend fun deleteClipboardByIds(ids: List<Long>)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0")
    suspend fun clearAllClipboard()

    @Query("DELETE FROM clipboard_entries WHERE isPinned = 0 AND isQuickSend = 0")
    suspend fun clearUnpinned()

    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isPinned = 0 AND isQuickSend = 0")
    fun observeUnpinnedCount(): Flow<Int>

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 AND isPinned = 0 " +
        "ORDER BY timestamp DESC, id DESC LIMIT 256 OFFSET :keep")
    suspend fun overflow(keep: Int): List<ClipboardEntry>

    @Query("SELECT EXISTS(SELECT 1 FROM clipboard_entries WHERE imagePath = :path)")
    suspend fun referencesPath(path: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM clipboard_entries WHERE imageHash = :hash)")
    suspend fun referencesImage(hash: String): Boolean

    /** 同一事务复核置顶和操作时间，避免误删。每批都重新读取设置。 */
    @Transaction
    suspend fun trimBatch(keep: Int): List<ClipboardEntry> {
        if (keep <= 0) return emptyList()
        val rows = overflow(keep)
        if (rows.isNotEmpty()) deleteClipboardByIds(rows.map { it.id })
        return rows
    }

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 1 AND id IN (SELECT id FROM clipboard_entries WHERE isQuickSend = 1 ORDER BY timestamp ASC LIMIT :limit)")
    suspend fun trimQuickSend(limit: Int)

    @Query("UPDATE clipboard_entries SET text = :text, timestamp = :now WHERE id = :id")
    suspend fun updateText(id: Long, text: String, now: Long)

    @Query("UPDATE clipboard_entries SET isPinned = :pinned WHERE id = :id")
    suspend fun updatePinned(id: Long, pinned: Boolean)

    @Query("UPDATE clipboard_entries SET text = :text, code = :code, timestamp = :now WHERE id = :id")
    suspend fun updateQuickSendItem(id: Long, text: String, code: String, now: Long)

    @Query("UPDATE clipboard_entries SET consumed = 1, timestamp = MAX(timestamp, :now) WHERE id = :id")
    suspend fun markConsumed(id: Long, now: Long)

    // 重新复制一律算新操作：时间戳在未来（系统时间往回调过）时也拉回现在，否则不会重新展开。
    @Query("UPDATE clipboard_entries SET consumed = 0, timestamp = :now WHERE id = :id")
    suspend fun recordCopy(id: Long, now: Long)

    @Query("DELETE FROM clipboard_entries")
    suspend fun deleteAll()

    /** 最旧的 n 个普通条目（置顶、快捷发送不参与条数淘汰）。 */
    @Query(
        "SELECT * FROM clipboard_entries " +
            "WHERE isPinned = 0 AND isQuickSend = 0 ORDER BY timestamp ASC, id ASC LIMIT :n"
    )
    suspend fun oldestUnpinned(n: Int): List<ClipboardEntry>

    /** 早于 [cutoff] 的普通条目（置顶、快捷发送不参与自动过期）。 */
    @Query(
        "SELECT * FROM clipboard_entries " +
            "WHERE isPinned = 0 AND isQuickSend = 0 AND timestamp < :cutoff"
    )
    suspend fun findExpired(cutoff: Long): List<ClipboardEntry>

    @Transaction
    suspend fun upsertText(text: String, now: Long) {
        val existing = findByText(text)
        if (existing != null) {
            recordCopy(existing.id, now)
        } else {
            insert(ClipboardEntry(text = text, timestamp = now))
        }
    }

    @Transaction
    suspend fun addQuickSend(sourceId: Long, now: Long, maxQuickSend: Int) {
        val source = findById(sourceId) ?: return
        val existing = findQuickSendByText(source.text)
        if (existing != null) {
            updateTimestamp(existing.id, now)
        } else {
            insert(
                ClipboardEntry(
                    text = source.text,
                    timestamp = now,
                    isPinned = true,
                    isQuickSend = true
                )
            )
        }
        val count = countQuickSend()
        if (count > maxQuickSend) {
            trimQuickSend(count - maxQuickSend)
        }
    }

    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isQuickSend = 1")
    suspend fun countQuickSend(): Int

    @Transaction
    suspend fun insertQuickSend(text: String, code: String, now: Long, maxQuickSend: Int) {
        val existing = findQuickSendByText(text)
        if (existing != null) {
            updateQuickSendItem(existing.id, text, code, now)
        } else {
            insert(
                ClipboardEntry(
                    text = text,
                    code = code,
                    timestamp = now,
                    isPinned = true,
                    isQuickSend = true
                )
            )
        }
        val count = countQuickSend()
        if (count > maxQuickSend) {
            trimQuickSend(count - maxQuickSend)
        }
    }
}
