package ru.nanospora.speechblocker

import org.json.JSONArray
import org.json.JSONObject

enum class Source(val title: String, val detail: String) {
    SPEECH("Speech Masking", "Спектр речи · 300–4000 Гц"),
    PINK("Розовый шум", "Мягкий, сбалансированный"),
    BROWN("Коричневый шум", "Глубокие низкие частоты"),
    WHITE("Белый шум", "Равномерный широкополосный"),
    GREY("Серый шум", "Перцептивно скорректированный спектр"),
    BABBLE("Синтетическое многоголосие", "Прежние робоголоса · Speech Babble"),
    ORGANIC("Organic", "Медленно меняющаяся текстура"),
    FAN("Вентилятор", "Ровный гул и поток воздуха"),
    RAIN("Дождь", "Синтез капель и дождевой завесы"),
    WATERFALL("Водопад", "Плотный поток воды"),
    WIND("Ветер", "Плавные порывы"),
    CAFE("Кафе", "Синтез гула голосов и звона"),
    MURMUR("Речевое бормотание", "Новый экспериментальный синтез · мягче и менее ровно")
}

val frequencies = listOf(63, 125, 250, 500, 1000, 2000, 4000, 8000)
enum class BabbleMode(val title: String) {
    DISTANT("Далёкие разговоры"), DENSE("Плотное многоголосие")
}
enum class HeadphoneType(val title: String) {
    IN_EAR("Внутриканальные с насадками"), OVER_EAR("Полноразмерные")
}

data class Headphones(val type: HeadphoneType = HeadphoneType.IN_EAR, val anc: Boolean = false) {
    // Conservative broad corrections, never an automatic increase of master/music gain.
    fun apply(profile: Profile): Profile {
        val correction = if (type == HeadphoneType.IN_EAR)
            if (anc) listOf(-5f, -3f, -1f, 0f, 0f, -.5f, -1f, -1.5f)
            else listOf(-2f, -1f, 0f, 0f, 0f, -.5f, -1f, -1f)
        else if (anc) listOf(-4f, -2f, -1f, 0f, -.5f, -.5f, -1f, -2f)
            else listOf(-1f, 0f, 0f, 0f, -.5f, -.5f, -1f, -2f)
        return profile.copy(eq = profile.eq.mapIndexed { i, v -> (v + correction[i]).coerceIn(-12f, 12f) })
    }
    fun json() = JSONObject().put("type", type.name).put("anc", anc)
    companion object {
        fun parse(o: JSONObject?) = if (o == null) Headphones() else
            Headphones(HeadphoneType.valueOf(o.getString("type")), o.getBoolean("anc"))
    }
}

data class Profile(
    val name: String = "Маскировка речи — универсальная",
    val levels: List<Float> = Source.entries.map { if (it == Source.SPEECH) .65f else if (it == Source.PINK) .25f else 0f },
    val eq: List<Float> = listOf(-6f, -4f, 0f, 3f, 4f, 3f, 0f, -4f),
    val master: Float = .3f,
    val musicUri: String = "",
    val musicName: String = "",
    val musicVolume: Float = 0f,
    val babbleMode: BabbleMode = BabbleMode.DENSE,
    val walking: Boolean = false,
    val murmurMode: BabbleMode = BabbleMode.DISTANT
) {
    fun json() = JSONObject().put("name", name).put("levels", JSONArray(levels)).put("eq", JSONArray(eq))
        .put("master", master).put("musicUri", musicUri).put("musicName", musicName).put("musicVolume", musicVolume)
        .put("babbleMode", babbleMode.name).put("walking", walking).put("murmurMode", murmurMode.name)
    companion object {
        fun parse(o: JSONObject): Profile {
            fun values(key: String, size: Int, min: Float, max: Float): List<Float> {
                val array = o.getJSONArray(key)
                val legacyMix = key == "levels" && array.length() == 12 && size == 13
                require(array.length() == size || legacyMix) { "Неверное число полос или источников" }
                return List(size) { if (it >= array.length()) 0f else array.getDouble(it).toFloat().also { v ->
                    require(v.isFinite() && v in min..max) { "Недопустимое значение $key" }
                } }
            }
            fun volume(key: String): Float = o.getDouble(key).toFloat().also {
                require(it.isFinite() && it in 0f..1f) { "Недопустимая громкость" }
            }
            val uri = o.optString("musicUri")
            require(uri.isEmpty() || uri.startsWith("content://")) { "Разрешены только локальные аудиофайлы" }
            return Profile(o.getString("name").take(80), values("levels", Source.entries.size, 0f, 1f),
                values("eq", 8, -12f, 12f), volume("master"), uri, o.optString("musicName").take(200), volume("musicVolume"),
                BabbleMode.valueOf(o.optString("babbleMode", BabbleMode.DENSE.name)), o.optBoolean("walking", false),
                BabbleMode.valueOf(o.optString("murmurMode", BabbleMode.DISTANT.name)))
        }
    }
}

object Presets {
    private fun preset(name: String, mix: Map<Source, Float>, eq: List<Float>) =
        Profile(name, Source.entries.map { mix[it] ?: 0f }, eq)
    val all = listOf(
        Profile(),
        preset("Маскировка мужских голосов", mapOf(Source.SPEECH to .6f, Source.BROWN to .25f), listOf(-2f, 1f, 5f, 4f, 2f, 0f, -3f, -7f)),
        preset("Маскировка женских голосов", mapOf(Source.SPEECH to .65f, Source.PINK to .2f), listOf(-9f, -7f, -3f, 1f, 4f, 5f, 3f, -3f)),
        preset("Маскировка речи — громкий офис", mapOf(Source.SPEECH to .65f, Source.BABBLE to .25f, Source.RAIN to .15f), listOf(-6f, -3f, 1f, 4f, 5f, 4f, 2f, -3f)),
        preset("Маскировка фоновых разговоров", mapOf(Source.PINK to .45f, Source.SPEECH to .35f), listOf(-5f, -3f, 0f, 2f, 3f, 2f, -1f, -5f)),
        preset("Глубокий фокус", mapOf(Source.SPEECH to .5f, Source.BROWN to .3f, Source.FAN to .15f), listOf(-3f, -1f, 2f, 3f, 3f, 2f, -2f, -6f)),
        preset("Мягкий фон — длительная работа", mapOf(Source.PINK to .4f, Source.BROWN to .4f, Source.ORGANIC to .15f), listOf(0f, 1f, 1f, 0f, -1f, -3f, -5f, -8f)),
        preset("Чтение", mapOf(Source.PINK to .45f, Source.BROWN to .18f), listOf(-2f, 0f, 1f, .5f, -1f, -2f, -4f, -7f)),
        preset("Метро — пассажир", mapOf(Source.SPEECH to .55f, Source.PINK to .35f), listOf(-10f, -8f, -4f, 1f, 3f, 3f, 1f, -4f)),
        preset("Автобус / электричка — пассажир", mapOf(Source.PINK to .45f, Source.SPEECH to .4f, Source.FAN to .12f), listOf(-8f, -5f, -2f, 1f, 2f, 1f, 0f, -5f)),
        preset("Улица — вдоль дороги", emptyMap(), listOf(-12f, -10f, -8f, -6f, -5f, -5f, -6f, -9f)).copy(walking = true),
        preset("Далёкое кафе", mapOf(Source.CAFE to .65f, Source.PINK to .1f), listOf(-7f, -4f, -1f, 1f, 0f, -2f, -5f, -8f)).copy(babbleMode = BabbleMode.DISTANT),
        preset("Речевое бормотание — проба", mapOf(Source.MURMUR to .75f), listOf(-6f, -3f, 0f, .5f, 0f, -2f, -4f, -7f))
    )
    const val STREET = "Улица — вдоль дороги"
    private val legacyNames = mapOf(
        "Универсальное подавление речи" to all[0].name, "Мужские голоса" to all[1].name,
        "Женские голоса" to all[2].name, "Громкий офис" to all[3].name,
        "Разговоры на заднем плане" to all[4].name, "Максимальная концентрация" to all[5].name,
        "Мягкий шум" to all[6].name, "Пользовательский" to "Мой профиль"
    )
    fun migrateName(profile: Profile) = profile.copy(name = legacyNames[profile.name] ?: profile.name)
}
