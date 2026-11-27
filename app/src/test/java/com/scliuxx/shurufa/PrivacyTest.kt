package com.scliuxx.shurufa

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test

class PrivacyTest {
    @Test fun passwordVariationsUseDirectInput() {
        val passwordFields = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        for (type in passwordFields) {
            val policy = EditorPolicy.from(type, 0)
            assertTrue(policy.privateField)
            assertFalse(policy.chinese)
            assertFalse(policy.learningAllowed)
            assertFalse(policy.clipboardAllowed)
            assertFalse(policy.clipboardHistoryAllowed)
        }
        assertTrue(EditorPolicy.from(passwordFields.last(), 0).numeric)
    }

    @Test fun theClipboardIsAvailableForLinksAndEmailButNotNumericFields() {
        val text = InputType.TYPE_CLASS_TEXT
        assertTrue(EditorPolicy.from(text or InputType.TYPE_TEXT_VARIATION_URI, 0).clipboardAllowed)
        assertTrue(EditorPolicy.from(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 0).clipboardAllowed)
        assertFalse(EditorPolicy.from(InputType.TYPE_CLASS_NUMBER, 0).clipboardAllowed)
    }

    @Test fun hostPrivacyFlagKeepsStaticPinyinAvailable() {
        val field = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        assertTrue(EditorPolicy.from(field, 0).learningAllowed)
        assertTrue(EditorPolicy.from(field, 0).clipboardHistoryAllowed)
        val private = EditorPolicy.from(field, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertTrue(private.chinese)
        assertFalse(private.learningAllowed)
        assertTrue(private.clipboardAllowed)
        assertFalse(private.clipboardHistoryAllowed)
    }

    @Test fun learningAcceptsShortHanWordsOnly() {
        assertTrue(PinyinEngine.isLearnable("nihao", "你好"))
        assertTrue(PinyinEngine.isLearnable("xi'an", "西安"))
        assertFalse(PinyinEngine.isLearnable("1234", "你好"))
        assertFalse(PinyinEngine.isLearnable("abc", "1234"))
        assertFalse(PinyinEngine.isLearnable("nihaoshijie", "你好世界你好世界"))
    }

    @Test fun learningDoesNotPromoteShortCandidatesOverWholeInput() {
        val first = PinyinCandidate("你好", 5)
        val second = PinyinCandidate("拟好", 5)
        val partial = PinyinCandidate("你", 2)
        val base = listOf(first, partial, second)
        val uses = mapOf(("ni" to "你") to 100, ("nihao" to "拟好") to 3)
        assertEquals(base, PinyinEngine.rankCandidates("nihao", base, emptyMap()))
        assertEquals(listOf(second, partial, first), PinyinEngine.rankCandidates("nihao", base, uses))
        assertEquals("xi", PinyinCandidate("西", 3).reading("xi'an"))
    }
}
