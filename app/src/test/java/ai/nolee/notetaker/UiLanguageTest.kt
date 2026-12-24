package ai.nolee.notetaker

import org.junit.Assert.*
import org.junit.Test

class UiLanguageTest {
    private val zh = UiLanguage.CHINESE

    @Test fun localizesStatusWithoutChangingEnglish() {
        assertEquals("自动录音已开启",zh.face("auto record is on"))
        assertEquals("正在聆听",zh.face("listening..."))
        assertNull(zh.face(null))
        assertEquals("recording...",UiLanguage.ENGLISH.face("recording..."))
        assertEquals("语音识别",zh.label("Speech Recognition"))
    }

    @Test fun everyPaletteHasDistinctListeningFeedback() {
        for (theme in ai.nolee.notetaker.ui.FaceTheme.entries) {
            val normal = theme.listeningGlow(false)
            val alternate = theme.listeningGlow(true)
            assertNotEquals(theme.paper,normal)
            assertNotEquals(theme.alternate,alternate)
            assertNotEquals(normal,alternate)
            assertNotEquals(theme.accent,normal)
        }
    }

    @Test fun preservesContentAndIdentifiers() {
        assertEquals("摘要",zh.label("Summary"))
        assertEquals("work",zh.label("work"))
        assertEquals("Project Violet",zh.label("Project Violet"))
        assertEquals("等待同步到 GitHub，已安排第 2 次重试",zh.queue("GitHub sync pending; retry 2 scheduled"))
    }
}
