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
import org.junit.After
import android.content.Intent
import org.json.JSONObject
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val model get() = compose.activity.application as BlockerApp

    @After fun cleanup() {
        compose.runOnIdle {
            compose.activity.stopService(Intent(compose.activity, PlaybackService::class.java))
            model.update { AppState() }; model.persist()
        }
    }

    @Test fun murmurCanBeSelectedAndStoredIndependentlyOfRobotBabble() {
        compose.onNodeWithText("Выбрать профиль", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Речевое бормотание — проба").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Речевое бормотание: Плотное многоголосие").performScrollTo().performClick()
        compose.runOnIdle {
            assertTrue(model.state.value.profile.levels[Source.MURMUR.ordinal] > 0f)
            assertEquals(0f, model.state.value.profile.levels[Source.BABBLE.ordinal])
            model.edit { it.copy(babbleMode = BabbleMode.DISTANT) }
            model.save("Два независимых характера")
            val exported = model.export()
            model.select(Presets.all[0]); model.import(exported)
            assertEquals(BabbleMode.DENSE, model.state.value.profile.murmurMode)
            assertEquals(BabbleMode.DISTANT, model.state.value.profile.babbleMode)
            // A real v2-shaped mix has twelve channels and must not turn the new voice on.
            val legacy = JSONObject(exported).put("version", 2)
            legacy.getJSONObject("profile").getJSONArray("levels").remove(12)
            legacy.getJSONObject("profile").remove("murmurMode")
            model.import(legacy.toString())
            assertEquals(0f, model.state.value.profile.levels[Source.MURMUR.ordinal])
            assertEquals(BabbleMode.DISTANT, model.state.value.profile.murmurMode)
        }
    }

    @Test fun headphoneControlsAndTransportProfilesPersistThroughImport() {
        compose.onNodeWithText("Полноразмерные").performScrollTo().performClick()
        compose.onNodeWithContentDescription("ANC включён в наушниках").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(Headphones(HeadphoneType.OVER_EAR, true), model.state.value.headphones) }
        compose.onNodeWithText("Выбрать профиль", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Автобус / электричка — пассажир").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("Автобус / электричка — пассажир", model.state.value.profile.name)
            val exported = model.export()
            assertEquals(3, JSONObject(exported).getInt("version"))
            model.setHeadphones(Headphones())
            model.import(exported)
            assertEquals(Headphones(HeadphoneType.OVER_EAR, true), model.state.value.headphones)
            val original = model.state.value
            val invalid = JSONObject(exported).put("headphones", JSONObject().put("type", "INVALID").put("anc", true)).toString()
            assertTrue(runCatching { model.import(invalid) }.isFailure)
            assertEquals(original, model.state.value)
            val legacy = JSONObject(exported).put("version", 1)
            legacy.remove("headphones")
            legacy.getJSONObject("profile").put("name", "Мужские голоса").remove("babbleMode")
            model.import(legacy.toString())
            assertEquals("Маскировка мужских голосов", model.state.value.profile.name)
            assertEquals(Headphones(), model.state.value.headphones)
        }
    }

    @Test fun streetSilencesMusicAndSourcesWithoutRaisingMaster() {
        compose.runOnIdle {
            model.update { it.copy(profile = it.profile.copy(master = .14f, musicVolume = .7f)) }
            PlaybackService.command(compose.activity, true)
        }
        compose.waitUntil(10000) { model.state.value.playing }
        compose.runOnIdle { model.select(Presets.all.single { it.walking }) }
        compose.waitUntil(10000) { !model.state.value.playing }
        compose.runOnIdle {
            assertEquals(.14f, model.state.value.profile.master)
            assertEquals(0f, model.state.value.profile.musicVolume)
            assertTrue(model.state.value.profile.levels.all { it == 0f })
            model.edit { it.copy(levels = it.levels.toMutableList().apply { set(Source.PINK.ordinal, .05f) }) }
            assertTrue("Walking context must survive manual editing", model.state.value.profile.walking)
        }
        compose.onNodeWithText("Улица — слышать окружающее").performScrollTo().assertIsDisplayed()
    }

    @Test fun notificationPlaybackTimerAndProfileRestore() {
        compose.onNodeWithText("Пространство для фокуса").assertIsDisplayed()
        compose.runOnIdle {
            model.edit { it.copy(musicUri = "content://ru.nanospora.speechblocker.test.audio/tone.wav", musicName = "Test tone", musicVolume = .25f,
                levels = Source.entries.map { source -> if (source == Source.BABBLE) .3f else if (source == Source.MURMUR) .4f else if (source == Source.PINK) .2f else 0f }) }
            PlaybackService.command(compose.activity, true)
        }
        compose.waitUntil(10000) { model.state.value.playing }
        compose.onNodeWithText("●  Фокус включён").assertIsDisplayed()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        SystemClock.sleep(1200)
        assertTrue("Playback must survive backgrounding; state=${model.state.value}", model.state.value.playing)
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

