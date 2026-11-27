package ru.nanospora.speechblocker

import android.content.Context
import android.os.SystemClock
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.Lifecycle
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val model get() = compose.activity.application as BlockerApp

    @Test fun notificationPlaybackTimerAndProfileRestore() {
        compose.onNodeWithText("Пространство для фокуса").assertIsDisplayed()
        compose.runOnIdle {
            model.edit { it.copy(musicUri = "content://ru.nanospora.speechblocker.test.audio/tone.wav", musicName = "Test tone", musicVolume = .25f) }
            PlaybackService.command(compose.activity, true)
        }
        compose.waitUntil(10000) { model.state.value.playing }
        compose.onNodeWithText("●  Фокус включён").assertIsDisplayed()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        SystemClock.sleep(1200)
        assertTrue("Playback must survive backgrounding", model.state.value.playing)
        assertNull("Media3 must decode the local WAV", model.state.value.error)
        compose.activity.contentResolver.query(Uri.parse("content://ru.nanospora.speechblocker.test.audio/tone.wav"), null, null, null, null)!!.use {
            assertTrue(it.moveToFirst()); assertTrue("Media3 must open imported audio", it.getInt(0) > 0)
        }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle {
            model.update { it.copy(timerEnd = SystemClock.elapsedRealtime() + 500) }
        }
        compose.waitUntil(10000) { !model.state.value.playing }
        compose.onNodeWithText("Готовы сосредоточиться?").assertIsDisplayed()
        compose.runOnIdle {
            model.select(Presets.all[1]); model.save("Тестовый профиль")
            val json = model.export()
            model.select(Presets.all[2]); model.import(json)
            assertEquals("Тестовый профиль", model.state.value.profile.name)
            assertEquals(Presets.all[1].eq, model.state.value.profile.eq)
            val before = model.state.value
            assertTrue(runCatching { model.import("{\"version\":9}") }.isFailure)
            assertEquals(before, model.state.value)
            model.update { AppState() }; model.persist()
        }
    }
    @Test fun settingsAndThemeAreAvailable() {
        compose.onNodeWithText("Настройки").performClick()
        compose.onNodeWithText("Светлая").performClick()
        compose.runOnIdle { assertEquals("light", model.state.value.theme) }
        compose.onNodeWithText("Тёмная").performClick()
        compose.runOnIdle { assertEquals("dark", model.state.value.theme) }
        compose.onNodeWithText("Готово").performClick()
        compose.onNodeWithText("Пространство для фокуса").assertIsDisplayed()
    }
}
