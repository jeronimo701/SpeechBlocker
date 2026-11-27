package ru.nanospora.speechblocker

import org.json.JSONArray
import org.json.JSONObject

enum class Source(val title: String, val detail: String) {
    SPEECH("Speech Masking", "Спектр речи · 300–4000 Гц"),
    PINK("Розовый шум", "Мягкий, сбалансированный"),
    BROWN("Коричневый шум", "Глубокие низкие частоты"),
    WHITE("Белый шум", "Равномерный широкополосный"),
    GREY("Серый шум", "Перцептивно скорректированный спектр"),
    BABBLE("Speech Babble", "Синтез неразборчивого многоголосия"),
    ORGANIC("Organic", "Медленно меняющаяся текстура"),
    FAN("Вентилятор", "Ровный гул и поток воздуха"),
    RAIN("Дождь", "Синтез капель и дождевой завесы"),
    WATERFALL("Водопад", "Плотный поток воды"),
    WIND("Ветер", "Плавные порывы"),
    CAFE("Кафе", "Синтез гула голосов и звона")
}

val frequencies = listOf(63, 125, 250, 500, 1000, 2000, 4000, 8000)
data class Profile(
    val name: String = "Универсальное подавление речи",
    val levels: List<Float> = Source.entries.map { if (it == Source.SPEECH) .65f else if (it == Source.PINK) .25f else 0f },
    val eq: List<Float> = listOf(-6f, -4f, 0f, 3f, 4f, 3f, 0f, -4f),
    val master: Float = .3f,
    val musicUri: String = "",
    val musicName: String = "",
    val musicVolume: Float = 0f
) {
    fun json() = JSONObject().put("name", name).put("levels", JSONArray(levels)).put("eq", JSONArray(eq))
        .put("master", master).put("musicUri", musicUri).put("musicName", musicName).put("musicVolume", musicVolume)
    companion object {
        fun parse(o: JSONObject): Profile {
            fun values(key: String, size: Int, min: Float, max: Float): List<Float> {
                val array = o.getJSONArray(key)
                require(array.length() == size) { "Неверное число полос или источников" }
                return List(size) { array.getDouble(it).toFloat().also { v ->
                    require(v.isFinite() && v in min..max) { "Недопустимое значение $key" }
                } }
            }
            fun volume(key: String): Float = o.getDouble(key).toFloat().also {
                require(it.isFinite() && it in 0f..1f) { "Недопустимая громкость" }
            }
            val uri = o.optString("musicUri")
            require(uri.isEmpty() || uri.startsWith("content://")) { "Разрешены только локальные аудиофайлы" }
            return Profile(o.getString("name").take(80), values("levels", Source.entries.size, 0f, 1f),
                values("eq", 8, -12f, 12f), volume("master"), uri, o.optString("musicName").take(200), volume("musicVolume"))
        }
    }
}

object Presets {
    private fun preset(name: String, mix: Map<Source, Float>, eq: List<Float>) =
        Profile(name, Source.entries.map { mix[it] ?: 0f }, eq)
    val all = listOf(
        Profile(),
        preset("Мужские голоса", mapOf(Source.SPEECH to .6f, Source.BROWN to .25f), listOf(-2f, 1f, 5f, 4f, 2f, 0f, -3f, -7f)),
        preset("Женские голоса", mapOf(Source.SPEECH to .65f, Source.PINK to .2f), listOf(-9f, -7f, -3f, 1f, 4f, 5f, 3f, -3f)),
        preset("Громкий офис", mapOf(Source.SPEECH to .65f, Source.BABBLE to .25f, Source.RAIN to .15f), listOf(-6f, -3f, 1f, 4f, 5f, 4f, 2f, -3f)),
        preset("Разговоры на заднем плане", mapOf(Source.PINK to .45f, Source.SPEECH to .35f), listOf(-5f, -3f, 0f, 2f, 3f, 2f, -1f, -5f)),
        preset("Максимальная концентрация", mapOf(Source.SPEECH to .5f, Source.BROWN to .3f, Source.FAN to .15f), listOf(-3f, -1f, 2f, 3f, 3f, 2f, -2f, -6f)),
        preset("Мягкий шум", mapOf(Source.PINK to .4f, Source.BROWN to .4f, Source.ORGANIC to .15f), listOf(0f, 1f, 1f, 0f, -1f, -3f, -5f, -8f))
    )
}
