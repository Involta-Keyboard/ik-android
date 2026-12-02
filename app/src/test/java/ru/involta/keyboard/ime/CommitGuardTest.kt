package ru.involta.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitGuardTest {
    private val chat = FieldSnapshot("org.telegram.messenger", 7, "message", InputType.TYPE_CLASS_TEXT, 3)

    private fun guard() = CommitGuard().apply { bind(chat) }

    @Test
    fun commitsExactlyOnce() {
        val g = guard()
        var calls = 0
        assertEquals(CommitOutcome.COMMITTED, g.commitOnce(chat) { calls++; true })
        assertEquals(CommitOutcome.ALREADY_COMMITTED, g.commitOnce(chat) { calls++; true })
        assertEquals(1, calls)
    }

    @Test
    fun refusesAnotherField() {
        val g = guard()
        var calls = 0
        assertEquals(CommitOutcome.FIELD_CHANGED, g.commitOnce(chat.copy(fieldId = 8)) { calls++; true })
        assertEquals(CommitOutcome.FIELD_CHANGED, g.commitOnce(chat.copy(packageName = "com.whatsapp")) { calls++; true })
        assertEquals(0, calls)
    }

    @Test
    fun refusesTheSameFieldAfterRebinding() {
        // Same EditText, new input binding (e.g. Telegram switched chats): a new generation.
        val g = guard()
        var calls = 0
        assertEquals(CommitOutcome.FIELD_CHANGED, g.commitOnce(chat.copy(generation = 4)) { calls++; true })
        assertEquals(0, calls)
    }

    @Test
    fun refusesWithoutFieldOrBinding() {
        assertEquals(CommitOutcome.NO_FIELD, guard().commitOnce(null) { true })
        assertEquals(CommitOutcome.NOT_BOUND, CommitGuard().commitOnce(chat) { true })
    }

    @Test
    fun deadConnectionIsNotRetried() {
        val g = guard()
        var calls = 0
        assertEquals(CommitOutcome.REJECTED, g.commitOnce(chat) { calls++; false })
        assertEquals(CommitOutcome.ALREADY_COMMITTED, g.commitOnce(chat) { calls++; true })
        assertEquals(1, calls)
    }

    @Test
    fun reentrantTapCannotCommitTwice() {
        val g = guard()
        var calls = 0
        val outcome = g.commitOnce(chat) {
            calls++
            assertEquals(CommitOutcome.ALREADY_COMMITTED, g.commitOnce(chat) { calls++; true })
            true
        }
        assertEquals(CommitOutcome.COMMITTED, outcome)
        assertEquals(1, calls)
    }

    @Test
    fun releaseAndRebindStartsAFreshSession() {
        val g = guard()
        g.commitOnce(chat) { true }
        g.release()
        assertFalse(g.isBound)
        g.bind(chat)
        assertTrue(g.matches(chat))
        assertEquals(CommitOutcome.COMMITTED, g.commitOnce(chat) { true })
    }
}

class RotationRebindTest {
    private val chat = FieldSnapshot("org.telegram.messenger", 7, "message", InputType.TYPE_CLASS_TEXT, 3)

    @Test
    fun sameFieldRightAfterRotationIsRebound() {
        val g = CommitGuard().apply { bind(chat) }
        val recreated = chat.copy(generation = 4)
        assertTrue(g.rebindAfterConfigChange(recreated, 400))
        assertEquals(CommitOutcome.COMMITTED, g.commitOnce(recreated) { true })
    }

    @Test
    fun rebindingDoesNotResetCommitOnce() {
        val g = CommitGuard().apply { bind(chat) }
        assertEquals(CommitOutcome.COMMITTED, g.commitOnce(chat) { true })
        assertTrue(g.rebindAfterConfigChange(chat.copy(generation = 4), 100))
        assertEquals(CommitOutcome.ALREADY_COMMITTED, g.commitOnce(chat.copy(generation = 4)) { true })
    }

    @Test
    fun noRebindWithoutRecentConfigChange() {
        val g = CommitGuard().apply { bind(chat) }
        assertFalse(g.rebindAfterConfigChange(chat.copy(generation = 4), CommitGuard.CONFIG_CHANGE_WINDOW_MS + 1))
        assertFalse(g.matches(chat.copy(generation = 4)))
    }

    @Test
    fun noRebindToAnotherField() {
        val g = CommitGuard().apply { bind(chat) }
        assertFalse(g.rebindAfterConfigChange(chat.copy(fieldId = 8, generation = 4), 100))
        assertFalse(g.rebindAfterConfigChange(chat.copy(packageName = "com.whatsapp", generation = 4), 100))
        assertFalse(g.rebindAfterConfigChange(null, 100))
        assertFalse(CommitGuard().rebindAfterConfigChange(chat, 100))
    }
}

class FieldPolicyTest {
    @Test
    fun passwordsAreSensitive() {
        assertTrue(FieldPolicy.isSensitive(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(FieldPolicy.isSensitive(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(FieldPolicy.isSensitive(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(FieldPolicy.isSensitive(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(FieldPolicy.isSensitive(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        assertFalse(FieldPolicy.isSensitive(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
    }

    @Test
    fun noFullscreenFlagsFallBackToInline() {
        assertTrue(FieldPolicy.fullscreenAllowed(EditorInfo.IME_ACTION_SEND))
        assertFalse(FieldPolicy.fullscreenAllowed(EditorInfo.IME_FLAG_NO_FULLSCREEN))
        assertFalse(FieldPolicy.fullscreenAllowed(EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE))
    }
}
