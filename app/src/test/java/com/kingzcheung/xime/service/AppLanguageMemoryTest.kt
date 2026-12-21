package com.kingzcheung.xime.service

import com.kingzcheung.xime.service.AppLanguageRule.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 按 App 记住中英（BRO-493）：纯规则 + 记录层（内存版存储、可调时钟）。
 * 覆盖：有记录 / 没记录 / 正好 30 天 / 超 30 天 / 密码框 / 面板同步不写 / 封顶淘汰。
 */
class AppLanguageMemoryTest {

    private val day = 24L * 60 * 60 * 1000
    private val t0 = 1_800_000_000_000L

    private class MapStore : AppLanguageStore {
        val map = LinkedHashMap<String, String>()
        var puts = 0
        override fun get(pkg: String): String? = map[pkg]
        override fun all(): Map<String, String> = LinkedHashMap(map)
        override fun put(pkg: String, value: String) {
            puts++
            map[pkg] = value
        }
        override fun remove(pkgs: Collection<String>) {
            pkgs.forEach { map.remove(it) }
        }
    }

    private var now = t0
    private val store = MapStore()
    private val memory = AppLanguageMemory(store) { now }

    // ── 纯规则 ──

    @Test
    fun `no record is english`() {
        assertTrue(AppLanguageRule.startAscii(null, isPassword = false, nowMs = t0))
    }

    @Test
    fun `fresh record is used`() {
        assertFalse(AppLanguageRule.startAscii(Entry(false, t0 - 3 * day), isPassword = false, nowMs = t0))
        assertTrue(AppLanguageRule.startAscii(Entry(true, t0 - 3 * day), isPassword = false, nowMs = t0))
    }

    @Test
    fun `exactly 30 days still counts`() {
        assertEquals(30L * day, AppLanguageRule.TTL_MS)
        val entry = Entry(false, t0 - 30 * day)
        assertTrue(AppLanguageRule.isFresh(entry, t0))
        assertFalse(AppLanguageRule.startAscii(entry, isPassword = false, nowMs = t0))
    }

    @Test
    fun `over 30 days is english`() {
        val entry = Entry(false, t0 - 30 * day - 1)
        assertFalse(AppLanguageRule.isFresh(entry, t0))
        assertTrue(AppLanguageRule.startAscii(entry, isPassword = false, nowMs = t0))
        assertTrue(AppLanguageRule.startAscii(Entry(false, t0 - 31 * day), isPassword = false, nowMs = t0))
    }

    @Test
    fun `clock moved back still counts`() {
        assertFalse(AppLanguageRule.startAscii(Entry(false, t0 + day), isPassword = false, nowMs = t0))
    }

    @Test
    fun `password is english even with chinese record`() {
        assertTrue(AppLanguageRule.startAscii(Entry(false, t0), isPassword = true, nowMs = t0))
    }

    @Test
    fun `only user toggle outside password with package is recorded`() {
        val user = AsciiModeController.Reason.USER_TOGGLE
        val panel = AsciiModeController.Reason.PANEL_SYNC
        assertTrue(AppLanguageRule.shouldRecord(user, isPassword = false, pkg = "com.android.chrome"))
        assertFalse(AppLanguageRule.shouldRecord(panel, isPassword = false, pkg = "com.android.chrome"))
        assertFalse(AppLanguageRule.shouldRecord(user, isPassword = true, pkg = "com.android.chrome"))
        assertFalse(AppLanguageRule.shouldRecord(user, isPassword = false, pkg = null))
        assertFalse(AppLanguageRule.shouldRecord(user, isPassword = false, pkg = ""))
    }

    @Test
    fun `encode and decode round trip, bad values are no record`() {
        val zh = Entry(false, t0)
        val en = Entry(true, 5L)
        assertEquals(zh, AppLanguageRule.decode(AppLanguageRule.encode(zh)))
        assertEquals(en, AppLanguageRule.decode(AppLanguageRule.encode(en)))
        assertNull(AppLanguageRule.decode(null))
        assertNull(AppLanguageRule.decode(""))
        assertNull(AppLanguageRule.decode("zh"))
        assertNull(AppLanguageRule.decode("fr:123"))
        assertNull(AppLanguageRule.decode("zh:abc"))
        assertNull(AppLanguageRule.decode("true"))
    }

    @Test
    fun `evictions drop the oldest beyond the cap`() {
        val entries = (1..5).associate { "app$it" to Entry(false, it * day) }
        assertEquals(emptyList<String>(), AppLanguageRule.evictions(entries, max = 5))
        assertEquals(listOf("app1", "app2"), AppLanguageRule.evictions(entries, max = 3))
    }

    // ── 记录层 ──

    @Test
    fun `app never switched stays english and gets no record`() {
        assertTrue(memory.decideOnShow("com.android.messaging", isPassword = false))
        memory.touch("com.android.messaging", isPassword = false)
        assertTrue(store.map.isEmpty())
    }

    @Test
    fun `switch to chinese is remembered per app`() {
        memory.record("com.android.chrome", ascii = false)
        now += 2 * day
        assertFalse(memory.decideOnShow("com.android.chrome", isPassword = false))
        // 别的 App 不受影响
        assertTrue(memory.decideOnShow("com.android.messaging", isPassword = false))
    }

    @Test
    fun `show refreshes last used time so a month of use never expires`() {
        memory.record("com.android.chrome", ascii = false)
        repeat(3) {
            now += 20 * day
            assertFalse(memory.decideOnShow("com.android.chrome", isPassword = false))
        }
        assertEquals(Entry(false, now), AppLanguageRule.decode(store.map["com.android.chrome"]))
    }

    @Test
    fun `hide refreshes time only for existing record`() {
        memory.record("com.android.chrome", ascii = false)
        now += 10 * day
        memory.touch("com.android.chrome", isPassword = false)
        assertEquals(now, AppLanguageRule.decode(store.map["com.android.chrome"])?.lastUsedMs)
    }

    @Test
    fun `exactly 30 days later still chinese`() {
        memory.record("com.android.chrome", ascii = false)
        now += 30 * day
        assertFalse(memory.decideOnShow("com.android.chrome", isPassword = false))
    }

    @Test
    fun `31 days later english and the stale record is cleared`() {
        memory.record("com.android.chrome", ascii = false)
        now += 31 * day
        assertTrue(memory.decideOnShow("com.android.chrome", isPassword = false))
        assertFalse(store.map.containsKey("com.android.chrome"))
    }

    @Test
    fun `stale record is cleared on hide too`() {
        memory.record("com.android.chrome", ascii = false)
        now += 31 * day
        memory.touch("com.android.chrome", isPassword = false)
        assertFalse(store.map.containsKey("com.android.chrome"))
    }

    @Test
    fun `password field neither reads nor writes the record`() {
        memory.record("com.android.chrome", ascii = false)
        val before = store.map.toMap()
        val putsBefore = store.puts
        now += day
        assertTrue(memory.decideOnShow("com.android.chrome", isPassword = true))
        memory.touch("com.android.chrome", isPassword = true)
        assertEquals(before, store.map)
        assertEquals(putsBefore, store.puts)
        // 离开密码框回到普通框：还是中文
        assertFalse(memory.decideOnShow("com.android.chrome", isPassword = false))
    }

    @Test
    fun `switching back to english is remembered too`() {
        memory.record("com.android.chrome", ascii = false)
        memory.record("com.android.chrome", ascii = true)
        assertTrue(memory.decideOnShow("com.android.chrome", isPassword = false))
        assertEquals(true, AppLanguageRule.decode(store.map["com.android.chrome"])?.ascii)
    }

    @Test
    fun `cap evicts least recently used apps`() {
        val max = AppLanguageRule.MAX_ENTRIES
        for (i in 0 until max) {
            now = t0 + i
            memory.record("app$i", ascii = false)
        }
        // app0 最近又用过，不该被淘汰；最旧的变成 app1
        now = t0 + max
        memory.decideOnShow("app0", isPassword = false)
        now = t0 + max + 1
        memory.record("new.app", ascii = false)
        assertEquals(max, store.map.size)
        assertTrue(store.map.containsKey("app0"))
        assertFalse(store.map.containsKey("app1"))
        assertTrue(store.map.containsKey("new.app"))
    }

    @Test
    fun `broken values are cleared when over cap`() {
        val max = AppLanguageRule.MAX_ENTRIES
        store.map["broken"] = "???"
        for (i in 0 until max) {
            now = t0 + i
            memory.record("app$i", ascii = false)
        }
        assertEquals(max, store.map.size)
        assertFalse(store.map.containsKey("broken"))
        assertTrue(store.map.containsKey("app0"))
    }

    @Test
    fun `store failure falls back to english without crashing`() {
        val broken = object : AppLanguageStore {
            override fun get(pkg: String): String? = throw IllegalStateException("disk")
            override fun all(): Map<String, String> = throw IllegalStateException("disk")
            override fun put(pkg: String, value: String) = throw IllegalStateException("disk")
            override fun remove(pkgs: Collection<String>) = throw IllegalStateException("disk")
        }
        val m = AppLanguageMemory(broken) { now }
        assertTrue(m.decideOnShow("com.android.chrome", isPassword = false))
        m.touch("com.android.chrome", isPassword = false)
        m.record("com.android.chrome", ascii = false)
    }
}
