package com.scliuxx.shurufa

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardHistoryTest {
    @Test fun pastingAgainMovesTheExactTextToTheTop() {
        val lines = "第一行\n第二行 "
        val history = listOf("最近一条", lines, "更早")
        assertEquals(listOf(lines, "最近一条", "更早"), ClipboardHistory.recent(history, lines))
    }

    @Test fun historyKeepsTwentyEntriesAndRejectsEmptyOrOversizedItems() {
        val history = (1..20).map(Int::toString)
        assertEquals(listOf("最新") + history.take(19), ClipboardHistory.recent(history, "最新"))
        assertEquals(history, ClipboardHistory.recent(history, ""))
        assertEquals(history, ClipboardHistory.recent(history, "字".repeat(8_193)))
    }
}
