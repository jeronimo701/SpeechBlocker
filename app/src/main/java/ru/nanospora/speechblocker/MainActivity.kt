package ru.nanospora.speechblocker

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Mint = Color(0xFF63DEA1)
private val DarkColors = darkColorScheme(primary = Mint, onPrimary = Color(0xFF083522),
    secondary = Mint, secondaryContainer = Color(0xFF2B4435), onSecondaryContainer = Color(0xFFD0EFDB),
    primaryContainer = Color(0xFF234737), onPrimaryContainer = Color(0xFFAEF3C9),
    background = Color(0xFF101311), surface = Color(0xFF191D1A), surfaceContainer = Color(0xFF202622),
    onBackground = Color(0xFFE5EAE4), onSurface = Color(0xFFE5EAE4), onSurfaceVariant = Color(0xFFA3AEA5),
    outlineVariant = Color(0xFF354039))
private val LightColors = lightColorScheme(primary = Color(0xFF166C43), onPrimary = Color.White,
    secondary = Color(0xFF166C43), secondaryContainer = Color(0xFFD2EEDC), onSecondaryContainer = Color(0xFF153D28),
    primaryContainer = Color(0xFFD2EEDC), background = Color(0xFFF3F6F1), surface = Color(0xFFFCFDF9),
    surfaceContainer = Color(0xFFE8EEE7))

class MainActivity : ComponentActivity() {
    private val model get() = application as BlockerApp
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val musicPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            runCatching {
                val name = withContext(Dispatchers.IO) {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else "Мой аудиофайл"
                    } ?: "Мой аудиофайл"
                }
                model.edit { it.copy(musicUri = uri.toString(), musicName = name, musicVolume = .25f) }; model.persist()
            }.onFailure { showError("Не удалось открыть файл: ${it.message}") }
        }
    }
    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) lifecycleScope.launch {
            val json = model.export()
            runCatching { withContext(Dispatchers.IO) {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
            } }.onFailure { showError("Не удалось сохранить настройки: ${it.message}") }
        }
    }
    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    requireNotNull(contentResolver.openInputStream(uri)).use { stream ->
                        val buffer = ByteArray(262145)
                        var size = 0
                        while (size < buffer.size) {
                            val n = stream.read(buffer, size, buffer.size - size)
                            if (n < 0) break
                            size += n
                        }
                        require(size <= 262144) { "Размер файла превышает 256 КБ" }
                        String(buffer, 0, size, Charsets.UTF_8)
                    }
                }
                model.import(raw)
            }.onFailure { showError("Настройки не импортированы: ${it.message}") }
        }
    }
    private fun showError(message: String) = model.update { it.copy(error = message) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val dark = when (state.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            MaterialTheme(colorScheme = if (dark) DarkColors else LightColors) {
                BlockerScreen(state, model, onPlay = {
                    if (!state.playing && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    PlaybackService.command(this, !state.playing)
                }, onMusic = { musicPicker.launch(arrayOf("audio/*")) },
                    onExport = { exportPicker.launch("speech-blocker-settings.json") },
                    onImport = { importPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
            }
        }
    }
    override fun onStop() { model.persist(); super.onStop() }
}

@Composable
private fun BlockerScreen(state: AppState, model: BlockerApp, onPlay: () -> Unit, onMusic: () -> Unit,
                          onExport: () -> Unit, onImport: () -> Unit) {
    var settings by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    var timer by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.timerEnd) { while (state.timerEnd > 0) { now = SystemClock.elapsedRealtime(); delay(1000) } }
    val remaining = ((state.timerEnd - now).coerceAtLeast(0) / 1000)
    val timerLabel = if (state.timerEnd > 0) "%02d:%02d".format(remaining / 60, remaining % 60)
        else if (state.timerMinutes > 0) "${state.timerMinutes} мин" else "Без таймера"
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { PlayerBar(state, model, onPlay, timerLabel) { timer = true } }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val wide = maxWidth >= 840.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 36.dp else 20.dp)
                .padding(top = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WaveLogo()
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("SPEECH BLOCKER", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                        Text("Пространство для фокуса", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { settings = true }) { Text("Настройки", fontSize = 12.sp) }
                }
                Text("Приглушите разговоры. Сохраните внимание.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                ProfileCard(state, model, if (wide) 4 else 2) { save = true }
                HeadphoneCard(state, model)
                if (state.profile.walking) SectionCard {
                    Text("Улица — слышать окружающее", fontWeight = FontWeight.SemiBold)
                    Text("При выборе профиля шумы и музыка выключены. Для ходьбы вдоль дороги используйте прозрачность наушников, если она есть. Добавляйте фон только вручную и тихо: маскировка может скрыть транспорт и сигналы. Приложение не обнаруживает машины и не гарантирует их слышимость.", style = MaterialTheme.typography.bodySmall)
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.weight(1f)) { MixerCard(state, model, onMusic) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) { EqualizerCard(state, model); ComfortCard() }
                } else {
                    MixerCard(state, model, onMusic)
                    EqualizerCard(state, model)
                    ComfortCard()
                }
            }
        }
    }
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text("Настройки") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Оформление", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("system" to "Авто", "dark" to "Тёмная", "light" to "Светлая").forEach { (id, label) ->
                        FilterChip(state.theme == id, { model.update { it.copy(theme = id) }; model.persist() }, { Text(label) })
                    }
                }
                HorizontalDivider()
                Text("Профили и настройки", fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text("Экспорт в JSON") }
                OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Импорт из JSON") }
                Text("Импорт заменяет текущие настройки и сохранённые профили. Аудиофайлы не включаются; на другом устройстве выберите их заново.",
                    style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("Speech Blocker · 1.2.0", fontWeight = FontWeight.SemiBold)
                Text("Всё работает на устройстве. Без микрофона, сети, рекламы и аналитики. Природные фоны и многоголосие синтезируются в реальном времени.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = { settings = false }) { Text("Готово") } })
    if (save) {
        var name by remember { mutableStateOf(state.profile.name) }
        AlertDialog(onDismissRequest = { save = false }, title = { Text("Сохранить профиль") },
            text = { OutlinedTextField(name, { name = it.take(80) }, label = { Text("Название") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { model.save(name); save = false }, enabled = name.isNotBlank()) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { save = false }) { Text("Отмена") } })
    }
    if (timer) AlertDialog(onDismissRequest = { timer = false }, title = { Text("Таймер отключения") },
        text = { Column {
            listOf(0, 15, 30, 45, 60, 90, 120).forEach { minutes ->
                TextButton(onClick = {
                    model.update { it.copy(timerMinutes = minutes, timerEnd = if (it.playing && minutes > 0) SystemClock.elapsedRealtime() + minutes * 60000L else 0) }
                    model.persist(); timer = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (minutes == 0) "Без таймера" else "$minutes минут", modifier = Modifier.weight(1f))
                    if (state.timerMinutes == minutes) Text("✓")
                }
            }
        } }, confirmButton = { TextButton(onClick = { timer = false }) { Text("Закрыть") } })
    state.error?.let { error -> AlertDialog(onDismissRequest = { model.update { it.copy(error = null) } },
        title = { Text("Не удалось выполнить действие") }, text = { Text(error) },
        confirmButton = { TextButton(onClick = { model.update { it.copy(error = null) } }) { Text("Понятно") } }) }
}

@Composable
private fun WaveLogo() {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(42.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp))) {
        listOf(.22f, .45f, .7f, .45f, .22f).forEachIndexed { i, h ->
            val x = size.width * (.22f + i * .14f)
            drawLine(color, Offset(x, size.height * (.5f - h / 2)), Offset(x, size.height * (.5f + h / 2)), 2.5.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun SectionCard(compact: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp), content = content)
    }
}

@Composable
private fun ProfileCard(state: AppState, model: BlockerApp, columns: Int, onSave: () -> Unit) = SectionCard(compact = true) {
    var choose by remember { mutableStateOf(false) }
    Text("АКТИВНЫЙ ПРОФИЛЬ", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(state.profile.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    val choices = listOf(0, 3, 8, 10).map { Presets.all[it].name to Presets.all[it] }
    choices.chunked(columns).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (name, p) ->
                val label = when (name) {
                    "Маскировка речи — универсальная" -> "Маскировка речи"
                    "Маскировка речи — громкий офис" -> "Громкий офис"
                    "Метро — пассажир" -> "Метро · пассажир"
                    "Улица — вдоль дороги" -> "Улица · пешком"
                    else -> name
                }
                FilterChip(state.profile.name == name, { model.select(p) },
                    { Text(label, fontSize = 12.sp, lineHeight = 15.sp) }, modifier = Modifier.weight(1f).semantics { contentDescription = name })
            }
        }
    }
    OutlinedButton(onClick = { choose = true }, modifier = Modifier.fillMaxWidth()) { Text("Выбрать профиль · ${Presets.all.size} вариантов") }
    if (choose) AlertDialog(onDismissRequest = { choose = false }, title = { Text("Готовые профили") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Presets.all.forEach { p -> TextButton(onClick = { model.select(p); choose = false }, modifier = Modifier.fillMaxWidth()) {
                Text(p.name, modifier = Modifier.weight(1f)); if (state.profile.name == p.name) Text(" ✓")
            } }
            TextButton(onClick = { model.edit { it }; model.persist(); choose = false }, modifier = Modifier.fillMaxWidth()) { Text("Мой профиль") }
        } }, confirmButton = { TextButton(onClick = { choose = false }) { Text("Закрыть") } })
    if (state.saved.isNotEmpty()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("МОИ ПРОФИЛИ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.saved.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { model.update { it.copy(profile = p) }; model.persist() }, modifier = Modifier.weight(1f)) { Text(p.name) }
                TextButton(onClick = { model.update { it.copy(saved = it.saved.filterNot { s -> s.name == p.name }) }; model.persist() }) { Text("Удалить", fontSize = 12.sp) }
            }
        }
    }
    TextButton(onClick = onSave, contentPadding = PaddingValues(0.dp)) { Text("+  Сохранить текущий профиль") }
}

@Composable
private fun HeadphoneCard(state: AppState, model: BlockerApp) = SectionCard(compact = true) {
    Text("Ваши наушники", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    HeadphoneType.entries.forEach { type ->
        FilterChip(state.headphones.type == type, { model.setHeadphones(state.headphones.copy(type = type)) },
            { Text(type.title) }, modifier = Modifier.fillMaxWidth())
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("ANC включён в наушниках", style = MaterialTheme.typography.bodyMedium)
            Text(if (state.headphones.anc) "Меньше добавленного низкого гула" else "Настройка для работы без ANC", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(state.headphones.anc, { model.setHeadphones(state.headphones.copy(anc = it)) },
            modifier = Modifier.semantics { contentDescription = "ANC включён в наушниках" })
    }
    Text("Коррекция спектра шумов без повышения общей громкости. ANC включается на самих наушниках. Это стартовая настройка, а не калибровка модели.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MixerCard(state: AppState, model: BlockerApp, onMusic: () -> Unit) = SectionCard {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Микшер звуков", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("${state.profile.levels.count { it > 0 }} активны", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
    Source.entries.filter { expanded || it in listOf(Source.SPEECH, Source.PINK, Source.RAIN, Source.BABBLE, Source.MURMUR) || state.profile.levels[it.ordinal] > 0 }.forEach { source ->
        LevelSlider(source.title, source.detail, state.profile.levels[source.ordinal], onChange = { value ->
            model.edit { it.copy(levels = it.levels.toMutableList().apply { set(source.ordinal, value) }) }
        }, onFinish = model::persist)
        if ((source == Source.BABBLE || source == Source.MURMUR) && (expanded || state.profile.levels[source.ordinal] > 0f)) {
            BabbleMode.entries.forEach { mode ->
                FilterChip((if (source == Source.BABBLE) state.profile.babbleMode else state.profile.murmurMode) == mode, { model.edit { if (source == Source.BABBLE) it.copy(babbleMode = mode) else it.copy(murmurMode = mode) }; model.persist() },
                    { Text(mode.title) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${source.title}: ${mode.title}" })
            }
            Text(if (source == Source.BABBLE) "Прежние робоголоса без изменений. В «Кафе» используется их далёкий вариант." else "Экспериментальное бормотание без слов и записей: мягче голосовой импульс, связные слоги и придыхание. Естественность оцените на слух.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) { Text(if (expanded) "−  Свернуть источники" else "+  Все источники шума") }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    LevelSlider("Моя музыка", state.profile.musicName.ifEmpty { "Lo-Fi, Ambient или любой аудиофайл" }, state.profile.musicVolume,
        enabled = state.profile.musicUri.isNotEmpty(), onChange = { value -> model.edit { it.copy(musicVolume = value) } }, onFinish = model::persist)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onMusic) { Text(if (state.profile.musicUri.isEmpty()) "+  Добавить аудио" else "Выбрать файл") }
        if (state.profile.musicUri.isNotEmpty()) TextButton(onClick = {
            model.edit { it.copy(musicUri = "", musicName = "", musicVolume = 0f) }; model.persist()
        }) { Text("Убрать") }
    }
}

@Composable
private fun LevelSlider(title: String, detail: String, value: Float, enabled: Boolean = true,
                        onChange: (Float) -> Unit, onFinish: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("${(value * 100).roundToInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        Slider(value, onChange, enabled = enabled, onValueChangeFinished = onFinish,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title })
    }
}

@Composable
private fun EqualizerCard(state: AppState, model: BlockerApp) = SectionCard {
    var edit by remember { mutableStateOf(false) }
    val appliedEq = state.headphones.apply(state.profile).eq
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Частотный профиль", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton(onClick = { edit = !edit }) { Text(if (edit) "Готово" else "Настроить", fontSize = 12.sp) }
    }
    Text("Спектр с учётом наушников · 300–4000 Гц", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(130.dp).semantics { contentDescription = "Эквалайзер с учётом наушников: " + appliedEq.mapIndexed { i, v -> "${frequencies[i]} Гц ${v.roundToInt()} дБ" }.joinToString() }) {
        val slot = size.width / 8
        drawRoundRect(accent.copy(alpha = .06f), Offset(slot * 2.2f, 0f), Size(slot * 4.6f, size.height), CornerRadius(8.dp.toPx()))
        for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1.dp.toPx())
        appliedEq.forEachIndexed { i, gain ->
            val h = (gain + 15) / 30 * (size.height - 8.dp.toPx())
            drawRoundRect(if (i in 2..6) accent else muted.copy(alpha = .65f),
                Offset(slot * i + slot * .25f, size.height - h), Size(slot * .5f, h), CornerRadius(5.dp.toPx()))
        }
    }
    Row { frequencies.forEach { hz -> Text(if (hz >= 1000) "${hz / 1000}k" else "$hz", modifier = Modifier.weight(1f),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    Text("−12 … +12 дБ · ползунки меняют профиль, график включает коррекцию наушников. Только для шумов.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (edit) {
        frequencies.forEachIndexed { index, hz ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$hz Гц", modifier = Modifier.width(58.dp), fontSize = 12.sp)
                Slider(state.profile.eq[index], { value -> model.edit { it.copy(eq = it.eq.toMutableList().apply { set(index, value) }) } },
                    valueRange = -12f..12f, steps = 23, onValueChangeFinished = model::persist,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Эквалайзер $hz Гц" })
                Text("%+.0f".format(state.profile.eq[index]), modifier = Modifier.width(32.dp), fontSize = 12.sp)
            }
        }
        TextButton(onClick = { model.edit { it.copy(eq = List(8) { 0f }) }; model.persist() }) { Text("Ровный спектр") }
    }
}

@Composable
private fun ComfortCard() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("◉", color = MaterialTheme.colorScheme.primary, fontSize = 18.sp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Меньше громкости. Больше комфорта.", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Включите ANC и начните с тихого уровня. Добавляйте шум лишь до снижения разборчивости разговоров.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlayerBar(state: AppState, model: BlockerApp, onPlay: () -> Unit, timer: String, onTimer: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 12.dp) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp).widthIn(max = 1000.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (state.playing) "●  Фокус включён" else "Готовы сосредоточиться?", color = if (state.playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    TextButton(onClick = onTimer, contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = 40.dp)) { Text("Таймер · $timer", fontSize = 12.sp) }
                }
                Button(onClick = onPlay, shape = RoundedCornerShape(18.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)) {
                    Text(if (state.playing) "Ⅱ  Пауза" else "▶  Запустить", fontWeight = FontWeight.SemiBold)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Громкость", fontSize = 12.sp)
                Slider(state.profile.master, { value -> model.update { it.copy(profile = it.profile.copy(master = value)) } },
                    onValueChangeFinished = model::persist, modifier = Modifier.weight(1f).semantics { contentDescription = "Общая громкость" })
                Text("${(state.profile.master * 100).roundToInt()}%", fontSize = 12.sp, modifier = Modifier.width(36.dp))
            }
        }
    }
}

