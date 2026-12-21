package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.clipboard.RecentMediaCollector.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 新截图 / 新照片进剪贴板：路径识别和候选栏规则。 */
class RecentMediaCollectorTest {

    @Test
    fun xiaomiScreenshotIsScreenshot() {
        val path = "/storage/emulated/0/DCIM/Screenshots/Screenshot_2026-12-16-08-00-00-123_com.tencent.mm.jpg"
        assertEquals(Kind.SCREENSHOT, RecentMediaCollector.kindOf(path, "Screenshots"))
    }

    @Test
    fun aospScreenshotIsScreenshot() {
        val path = "/storage/emulated/0/Pictures/Screenshots/Screenshot_20261216-080000.png"
        assertEquals(Kind.SCREENSHOT, RecentMediaCollector.kindOf(path, "Screenshots"))
    }

    @Test
    fun chineseScreenshotFolderIsScreenshot() {
        assertEquals(Kind.SCREENSHOT, RecentMediaCollector.kindOf("/storage/emulated/0/Pictures/截屏/a.png", "截屏"))
    }

    @Test
    fun cameraPhotoIsPhoto() {
        val path = "/storage/emulated/0/DCIM/Camera/IMG_20261216_080000.jpg"
        assertEquals(Kind.PHOTO, RecentMediaCollector.kindOf(path, "Camera"))
        assertEquals(Kind.PHOTO, RecentMediaCollector.kindOf(path, null))
    }

    @Test
    fun otherPicturesAreIgnored() {
        assertNull(RecentMediaCollector.kindOf("/storage/emulated/0/Pictures/WeiXin/mmexport1.jpg", "WeiXin"))
        assertNull(RecentMediaCollector.kindOf("/storage/emulated/0/Download/Xime/abcd.png", "Xime"))
        assertNull(RecentMediaCollector.kindOf(null, null))
    }

    @Test
    fun relativePathsAndCase() {
        assertEquals(Kind.PHOTO, RecentMediaCollector.kindOf("DCIM/camera/", null))
        assertEquals(Kind.SCREENSHOT, RecentMediaCollector.kindOf("Pictures/screenshots/", null))
        assertNull(RecentMediaCollector.kindOf("DCIM/CameraBackup/", null))
    }

    private val now = 1_000_500L
    private val a = ClipboardItem(1, "A", timestamp = now - 200)
    private val b = ClipboardItem(2, "B", timestamp = now - 100)
    private val photo = ClipboardItem(-7, "", type = "image", mediaUri = "content://media/external/images/media/7",
        mimeType = "image/heic", timestamp = now - 500)

    private fun trigger(vararg items: ClipboardItem, dismissed: ClipboardRow.Dismissal = ClipboardRow.Dismissal()) =
        ClipboardRow.latestTrigger(items.sortedWith(ClipboardRow.order), dismissed, now)

    @Test
    fun emptyOrFutureDoesNotOpen() {
        assertNull(trigger())
        assertNull(trigger(b.copy(timestamp = now + 1)))
        assertEquals(b, trigger(b))
    }

    @Test
    fun unusedTextSurvivesSixMinutesAndReopening() {
        val old = a.copy(timestamp = now - 360_000L)
        val saved = ClipboardRow.Dismissal(old.timestamp - 1)
        assertEquals(old, trigger(old, dismissed = saved))
        assertEquals(old, ClipboardRow.latestTrigger(listOf(old), saved, now + 86_400_000L))
    }

    @Test
    fun oldPhotoAndScreenshotDoNotExpire() {
        val old = photo.copy(timestamp = now - 600_000L)
        assertEquals(old, trigger(old))
        val screen = old.copy(isScreenshot = true)
        assertEquals(screen, trigger(screen))
        assertNull(trigger(old.copy(consumed = true)))
    }

    @Test
    fun typingDismissesUntilNextCopy() {
        assertTrue(ClipboardRow.shouldDismissOnInput(true, key = "p"))
        assertTrue(ClipboardRow.shouldDismissOnInput(true, key = "space"))
        val saved = ClipboardRow.dismissal(listOf(photo), now - 1)
        assertNull(trigger(a, b, photo, dismissed = saved))
        val fresh = b.copy(timestamp = now)
        assertEquals(fresh, trigger(fresh, a, photo, dismissed = saved))
    }

    @Test
    fun commitDismissesCopyReceivedDuringComposition() {
        assertTrue(ClipboardRow.shouldDismissOnInput(true, committed = "拼音"))
        assertFalse(ClipboardRow.shouldDismissOnInput(true, committed = ""))
        assertFalse(ClipboardRow.shouldDismissOnInput(false, committed = "拼音"))
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "ime_switch"))
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "shift"))
    }

    @Test
    fun languageSwitchKeepsRowButDoesNotRevive() {
        // 地球键 / 面板中英键都不算收起
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "ime_switch"))
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "ime_switch_panel"))
        // 切换中重建候选栏：正在显示、未收起的一排保留
        assertTrue(ClipboardRow.keepsOnRebuild(switchingLanguage = true, showing = true, pending = true, composing = false))
        // 不是切换引起的重建（光标移动等）维持原样
        assertFalse(ClipboardRow.keepsOnRebuild(switchingLanguage = false, showing = true, pending = true, composing = false))
        // 已收起（点卡片 / 退格 / 四方块 / 打字会清掉 pending）或本来没显示：切换不会让它冒出来
        assertFalse(ClipboardRow.keepsOnRebuild(switchingLanguage = true, showing = true, pending = false, composing = false))
        assertFalse(ClipboardRow.keepsOnRebuild(switchingLanguage = true, showing = false, pending = true, composing = false))
        // 已经在编码：让位给候选
        assertFalse(ClipboardRow.keepsOnRebuild(switchingLanguage = true, showing = true, pending = true, composing = true))
    }

    @Test
    fun numberPanelKeepsRowButCalculatorResultsStillClear() {
        // 进出 ?123 发的 mode_change / abc 不算收起；在面板里打数字算开始打字
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "mode_change"))
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "clear_composition"))
        assertFalse(ClipboardRow.shouldDismissOnInput(true, key = "abc"))
        assertTrue(ClipboardRow.shouldDismissOnInput(true, key = "1"))
        // 回主键盘清计算器：剪贴板一排不是计算结果，不清
        assertFalse(ClipboardRow.calculatorClearsCandidates(hasCandidates = true, calculatorActive = false, showingRow = true))
        // 计算结果照旧清掉；计算器还在算或候选本来为空时不动
        assertTrue(ClipboardRow.calculatorClearsCandidates(hasCandidates = true, calculatorActive = false, showingRow = false))
        assertFalse(ClipboardRow.calculatorClearsCandidates(hasCandidates = true, calculatorActive = true, showingRow = false))
        assertFalse(ClipboardRow.calculatorClearsCandidates(hasCandidates = false, calculatorActive = false, showingRow = false))
    }

    @Test
    fun upgradeSkipsUnusedHistoryIncludingSameSecondPhoto() {
        val initial = ClipboardRow.initialDismissal(ClipboardRow.Dismissal(), now - 1)
        assertEquals(now - 1, initial.at)
        assertNull(trigger(a, b, photo, dismissed = initial))
        val newPhoto = photo.copy(timestamp = now)
        assertEquals(newPhoto, trigger(newPhoto, dismissed = initial))
    }

    @Test
    fun restartPreservesExistingDismissalAndPendingItems() {
        val saved = ClipboardRow.Dismissal(now - 150, 7)
        val restored = ClipboardRow.initialDismissal(saved, now)
        assertEquals(saved, restored)
        assertEquals(b, trigger(a, b, photo, dismissed = restored))
    }

    @Test
    fun galleryEchoIsIgnoredWithoutExtras() {
        assertTrue(ClipboardManager.isGalleryEcho("media", photo.mediaUri, photo.mediaUri))
    }

    @Test
    fun otherCopiesAreNotGalleryEchoes() {
        assertFalse(ClipboardManager.isGalleryEcho("media", photo.mediaUri + "0", photo.mediaUri))
        assertFalse(ClipboardManager.isGalleryEcho("media", photo.mediaUri, null))
        val external = "content://test.imgpaste.img/copied.png"
        assertFalse(ClipboardManager.isGalleryEcho("test.imgpaste.img", external, external))
        assertFalse(ClipboardManager.isGalleryEcho(null, null, null))
    }

    @Test
    fun pinDoesNotOverrideRecencyInRow() {
        assertEquals(b, trigger(a.copy(isPinned = true), b, photo))
    }

    @Test
    fun usedIsPromotedButDoesNotTrigger() {
        val used = a.copy(timestamp = now, consumed = true)
        assertNull(trigger(used))
        assertEquals(b, trigger(used, b))
        assertEquals(listOf(used, b, photo), listOf(photo, b, used).sortedWith(ClipboardRow.order))
    }

    @Test
    fun freshClipboardOpensFullHistory() {
        val old = (1..100).map { a.copy(id = 100L + it, timestamp = it.toLong(), consumed = true) }
        assertNull(trigger(*old.toTypedArray()))
        assertEquals(photo, trigger(photo, *old.toTypedArray()))
        val cards = ClipboardRow.cards(listOf(photo) + old, true)
        assertEquals(101, cards.size)
        assertEquals(old.last(), cards.last())
        assertEquals("image/heic", cards.first().mimeType)
        assertTrue(cards.first().imagePath.isEmpty())
    }

    @Test
    fun dismissedStaysClosedUntilNewCopy() {
        val dismissal = ClipboardRow.Dismissal(now - 50, 7)
        assertNull(trigger(a, b, photo, dismissed = dismissal))
        val copied = a.copy(timestamp = now)
        assertEquals(copied, trigger(copied, b, dismissed = dismissal))
    }

    @Test
    fun newMediaInSameSecondIsNotLost() {
        val next = photo.copy(id = -8)
        assertEquals(next, trigger(photo, next, dismissed = ClipboardRow.Dismissal(now - 10, 7)))
        assertEquals(next, trigger(next, photo))
        assertNull(trigger(photo, next, dismissed = ClipboardRow.Dismissal(now, 8)))
    }

    @Test
    fun usedMediaMovesAheadButDoesNotReviveDeletedImage() {
        val screen = photo.copy(id = -9, timestamp = now - 1, isScreenshot = true,
            mediaUri = "content://media/external/images/media/9")
        val usage = mapOf(photo.id to now, -10L to now)
        val cards = ClipboardRow.applyUsage(listOf(screen, photo)) { usage[it] ?: 0L }
        assertEquals(listOf(-7L, -9L), cards.map { it.id })
        assertTrue(cards.first().consumed)
        assertEquals(screen, trigger(*cards.toTypedArray()))
        assertEquals(ClipboardRow.Dismissal(now, 9), ClipboardRow.dismissal(cards, now))
        assertEquals(listOf(screen), ClipboardRow.applyUsage(listOf(screen)) { usage[it] ?: 0L })
    }

    @Test
    fun staleUsageCannotHideNewImageWithReusedId() {
        assertEquals(photo, ClipboardRow.applyUsage(listOf(photo)) { photo.timestamp - 1 }.single())
        assertEquals(ClipboardRow.Dismissal(now, 0), ClipboardRow.dismissal(emptyList(), now))
    }

    @Test
    fun imageAndLinkIndicesSurviveMerge() {
        val share = a.copy(text = "分享 https://example.org/a")
        val items = listOf(b, share, photo)
        val cards = ClipboardRow.cards(items, true)
        assertEquals(listOf(2L, 1L, 1L, -7L), cards.map { it.id })
        assertTrue(cards[2].isExtractedLink)
        assertFalse(cards[1].isExtractedLink)
        assertEquals(photo.mediaUri, cards[3].mediaUri)
        assertEquals(items, ClipboardRow.cards(items, false))
    }
}
