package ru.nanospora.speechblocker

import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class AppState(
    val profile: Profile = Profile(), val saved: List<Profile> = emptyList(),
    val theme: String = "system", val playing: Boolean = false,
    val timerEnd: Long = 0, val timerMinutes: Int = 0, val error: String? = null,
    val headphones: Headphones = Headphones()
)

class BlockerApp : Application() {
    private val mutable = MutableStateFlow(AppState())
    val state = mutable.asStateFlow()
    private val prefs by lazy { getSharedPreferences("profiles", MODE_PRIVATE) }
    override fun onCreate() {
        super.onCreate()
        prefs.getString("settings", null)?.let { raw ->
            runCatching { decode(raw) }.onSuccess { mutable.value = it }
        }
    }
    fun update(change: (AppState) -> AppState) {
        mutable.value = change(mutable.value)
    }
    fun edit(change: (Profile) -> Profile) {
        update { it.copy(profile = change(it.profile).copy(name = "Мой профиль")) }
    }
    fun persist() { prefs.edit().putString("settings", export()).apply() }
    fun select(profile: Profile) {
        if (profile.walking && state.value.playing) PlaybackService.command(this, false)
        update { it.copy(profile = profile.copy(master = it.profile.master, musicUri = it.profile.musicUri,
            musicName = it.profile.musicName, musicVolume = if (profile.walking) 0f else it.profile.musicVolume)) }; persist()
    }
    fun renderProfile(): Profile = state.value.headphones.apply(state.value.profile)
    fun setHeadphones(headphones: Headphones) { update { it.copy(headphones = headphones) }; persist() }
    fun save(name: String) {
        val p = mutable.value.profile.copy(name = name.trim().take(80).ifBlank { "Мой профиль" })
        update { it.copy(profile = p, saved = (it.saved.filterNot { s -> s.name == p.name } + p).takeLast(40)) }; persist()
    }
    fun export(): String = JSONObject().put("version", 3).put("profile", state.value.profile.json())
        .put("saved", JSONArray(state.value.saved.map { it.json() })).put("theme", state.value.theme)
        .put("timerMinutes", state.value.timerMinutes).put("headphones", state.value.headphones.json()).toString(2)
    fun import(raw: String) {
        val decoded = decode(raw)
        update { it.copy(profile = decoded.profile, saved = decoded.saved, theme = decoded.theme, headphones = decoded.headphones,
            timerMinutes = decoded.timerMinutes, timerEnd = if (it.playing && decoded.timerMinutes > 0)
                android.os.SystemClock.elapsedRealtime() + decoded.timerMinutes * 60000L else 0) }; persist()
    }
    private fun decode(raw: String): AppState {
        require(raw.length <= 262144) { "Файл настроек слишком большой" }
        val json = JSONObject(raw)
        val version = json.getInt("version")
        require(version in 1..3) { "Неизвестная версия настроек" }
        val saved = json.getJSONArray("saved")
        require(saved.length() <= 40) { "Слишком много профилей" }
        val theme = json.optString("theme", "system")
        require(theme in listOf("system", "dark", "light"))
        val minutes = json.optInt("timerMinutes", 0)
        require(minutes in 0..480)
        val profiles = List(saved.length()) { Profile.parse(saved.getJSONObject(it)) }
        val current = Profile.parse(json.getJSONObject("profile"))
        return AppState(if (version == 1 && profiles.none { it.name == current.name }) Presets.migrateName(current) else current,
            profiles, theme, timerMinutes = minutes, headphones = Headphones.parse(json.optJSONObject("headphones")))
    }
}
