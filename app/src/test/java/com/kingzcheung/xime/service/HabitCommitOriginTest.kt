package com.kingzcheung.xime.service

import com.kingzcheung.xime.association.CommitOrigin
import com.kingzcheung.xime.association.HabitFixture
import com.kingzcheung.xime.association.Kind
import org.junit.Assert.*
import org.junit.Test

class HabitCommitOriginTest {
    @Test fun pastePluginAndOtherNonKeyboardSourcesNeverLearn() {
        for (source in CommitOrigin.entries.filterNot { it.manual || it == CommitOrigin.ASSOCIATION_PICK }) {
            val f = HabitFixture()
            f.type("今天")
            f.session.committed(++f.id, "字", source)
            f.session.committed(++f.id, "字".repeat(100000), source)
            f.type("下午")
            f.nextDay()
            assertFalse(f.events.any { it.word.startsWith("字") || it.key.kind == Kind.BIGRAM })
        }
    }

    @Test fun onlySuccessfulWhitelistedCommitsLearn() {
        for (origin in listOf(CommitOrigin.RIME_AUTO_COMMIT, CommitOrigin.RIME_SELECTED,
            CommitOrigin.T9_SELECTED, CommitOrigin.GLIDE_CONFIRMED)) {
            val f = HabitFixture()
            f.session.committed(1, "错误", origin, success = false)
            f.session.committed(2, "成功", origin)
            f.nextDay()
            assertEquals("成功", f.events.single { it.key.kind == Kind.WORD }.word)
        }
    }
}
