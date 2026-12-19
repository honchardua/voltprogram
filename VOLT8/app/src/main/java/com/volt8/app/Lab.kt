package com.volt8.app

import android.Manifest
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// =====================================================================
//  Микрофон: один поток читает звук и отдаёт пачки отсчётов
// =====================================================================
object AudioMic {
    const val SR = 44100
    const val N = 2048
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var onData: ((FloatArray) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(min, N * 4))
            } catch (e: Exception) { running = false; return@Thread }
            val buf = ShortArray(N)
            try { rec.startRecording() } catch (e: Exception) { running = false; return@Thread }
            while (running) {
                var got = 0
                while (got < N && running) {
                    val r = rec.read(buf, got, N - got)
                    if (r <= 0) break
                    got += r
                }
                val f = FloatArray(N) { buf[it] / 32768f }
                main.post { onData?.invoke(f) }
            }
            try { rec.stop(); rec.release() } catch (_: Exception) {}
        }.also { it.start() }
    }

    fun stop() { running = false; thread = null; onData = null }
}

@Composable
fun micSamples(): FloatArray {
    var data by remember { mutableStateOf(FloatArray(AudioMic.N)) }
    DisposableEffect(Unit) {
        AudioMic.onData = { data = it }
        AudioMic.start()
        onDispose { AudioMic.stop() }
    }
    return data
}

// Простое быстрое преобразование Фурье (radix-2), длина — степень двойки
fun fft(re: FloatArray, im: FloatArray) {
    val n = re.size
    var j = 0
    for (i in 1 until n) {
        var bit = n shr 1
        while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
        j = j or bit
        if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
    }
    var len = 2
    while (len <= n) {
        val ang = -2.0 * PI / len
        val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
        var i = 0
        while (i < n) {
            var cr = 1f; var ci = 0f
            for (k in 0 until len / 2) {
                val ur = re[i + k]; val ui = im[i + k]
                val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                re[i + k] = ur + vr; im[i + k] = ui + vi
                re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
            }
            i += len
        }
        len = len shl 1
    }
}

@Composable
fun MicPage(title: String, back: () -> Unit, body: @Composable (FloatArray) -> Unit) {
    Page(title, back) {
        PermGate(listOf(Manifest.permission.RECORD_AUDIO), "Этим приборам нужен микрофон, чтобы слышать звук.") {
            val s = micSamples()
            body(s)
        }
    }
}

// =====================================================================
//  1. Осциллограф
// =====================================================================
@Composable
fun ScopeScreen(back: () -> Unit) {
    MicPage("Осциллограф", back) { s ->
        Lcd {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.6f)) {
                drawLine(Ink.copy(alpha = 0.25f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
                val show = minOf(s.size, 700)
                val step = size.width / (show - 1)
                var px = 0f; var py = size.height / 2 * (1 - s[0] * 4f).coerceIn(-1f, 1f) / 1f
                for (i in 1 until show) {
                    val y = size.height / 2 * (1 - (s[i] * 4f).coerceIn(-1f, 1f))
                    drawLine(Ink, Offset(px, py), Offset(i * step, y), strokeWidth = 2f)
                    px = i * step; py = y
                }
            }
        }
        Gap()
        T("Это форма звуковой волны в реальном времени. Посвисти или поиграй ноту — увидишь волну. Ровная линия — тишина.", 13, color = Pale)
    }
}

// =====================================================================
//  2. Анализатор спектра (FFT)
// =====================================================================
@Composable
fun SpectrumScreen(back: () -> Unit) {
    MicPage("Спектр звука", back) { s ->
        val n = 1024
        val re = FloatArray(n) { if (it < s.size) s[it] * (0.5f - 0.5f * cos(2f * PI.toFloat() * it / (n - 1))) else 0f }
        val im = FloatArray(n)
        fft(re, im)
        val bins = 110  // до ~4700 Гц
        val mags = FloatArray(bins) { i -> sqrt(re[i] * re[i] + im[i] * im[i]) }
        var peak = 0; var pv = 0f
        for (i in 2 until bins) if (mags[i] > pv) { pv = mags[i]; peak = i }
        val peakHz = peak * AudioMic.SR / n
        Lcd {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.5f)) {
                val bw = size.width / bins
                val mx = max(0.5f, mags.maxOrNull() ?: 0.5f)
                for (i in 0 until bins) {
                    val h = (mags[i] / mx) * size.height
                    drawRect(if (i == peak) Coral else Ink, Offset(i * bw, size.height - h), androidx.compose.ui.geometry.Size(bw - 1, h))
                }
            }
            T(if (pv > 0.3f) "Главная частота: $peakHz Гц" else "Тихо — издай звук", 15, true)
        }
        Gap()
        T("Высокий столбик — громкая частота. Гул от зарядки даёт пик у 50 Гц, свист — высоко справа.", 13, color = Pale)
    }
}

// =====================================================================
//  3. Шумомер
// =====================================================================
@Composable
fun NoiseScreen(back: () -> Unit) {
    var peak by remember { mutableFloatStateOf(0f) }
    MicPage("Шумомер", back) { s ->
        var sum = 0f
        for (v in s) sum += v * v
        val rms = sqrt(sum / s.size)
        val db = (94f + 20f * log10(max(rms, 1e-6f))).coerceIn(0f, 120f)  // примерно, относительно
        if (db > peak) peak = db
        Lcd {
            T("%.0f дБ".format(db), 44, true)
            Canvas(Modifier.fillMaxWidth().aspectRatio(6f)) {
                drawRect(Ink.copy(alpha = 0.12f), size = size)
                drawRect(if (db > 85) Coral else Ink, size = androidx.compose.ui.geometry.Size(size.width * db / 120f, size.height))
            }
            T(
                when {
                    db < 40 -> "Тихо, как ночью"
                    db < 60 -> "Обычный разговор"
                    db < 75 -> "Шумная улица"
                    db < 85 -> "Громко"
                    else -> "Очень громко — береги уши!"
                }, 16, true
            )
            T("Максимум: %.0f дБ".format(peak), 13)
        }
        Gap()
        T("Это приблизительно: микрофон телефона не эталонный. Выше 85 дБ долго слушать вредно для слуха.", 13, color = Pale)
    }
}

// =====================================================================
//  4. Генератор сигналов (формы волны + свип)
// =====================================================================
class WaveGen {
    @Volatile var freq = 440.0
    @Volatile var wave = 0        // 0 синус, 1 квадрат, 2 пила, 3 треугольник
    @Volatile var sweep = false
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val sr = 44100
            val min = android.media.AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = android.media.AudioTrack.Builder()
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(min * 2).setTransferMode(android.media.AudioTrack.MODE_STREAM).build()
            val buf = ShortArray(1024)
            var ph = 0.0; var sweepT = 0.0
            track.play()
            while (running) {
                for (i in buf.indices) {
                    val f = if (sweep) 100.0 * 100.0.pow((sin(sweepT) + 1) / 2) else freq
                    val x = ph % 1.0
                    val v = when (wave) {
                        1 -> if (x < 0.5) 1.0 else -1.0
                        2 -> 2 * x - 1
                        3 -> if (x < 0.5) 4 * x - 1 else 3 - 4 * x
                        else -> sin(2 * PI * x)
                    }
                    buf[i] = (v * 9000).toInt().toShort()
                    ph += f / sr
                    if (ph > 1e6) ph = 0.0
                    sweepT += 0.00002
                }
                track.write(buf, 0, buf.size)
            }
            track.stop(); track.release()
        }.also { it.start() }
    }

    fun stop() { running = false; thread = null }
}

@Composable
fun SigGenScreen(back: () -> Unit) {
    val gen = remember { WaveGen() }
    var t by remember { mutableFloatStateOf((ln(440.0 / 50.0) / ln(320.0)).toFloat()) }
    var playing by remember { mutableStateOf(false) }
    var wave by remember { mutableFloatStateOf(0f) }
    var sweep by remember { mutableStateOf(false) }
    val f = 50.0 * 320.0.pow(t.toDouble())
    androidx.compose.runtime.SideEffect { gen.freq = f; gen.wave = wave.toInt(); gen.sweep = sweep }
    DisposableEffect(Unit) { onDispose { gen.stop() } }
    val names = listOf("Синус", "Квадрат", "Пила", "Треуг.")
    Page("Генератор сигналов", back) {
        Lcd {
            T(if (sweep) "Свип 100–10000 Гц" else "%.0f Гц".format(f), 40, true)
            T("Форма: ${names[wave.toInt()]}", 15, true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                names.forEachIndexed { i, nm -> Btn(if (wave.toInt() == i) "●$nm" else nm) { wave = i.toFloat() } }
            }
            if (!sweep) {
                T("Частота", 13)
                Slider(value = t, onValueChange = { t = it }, colors = SliderDefaults.colors(thumbColor = Coral, activeTrackColor = Coral))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (playing) "Стоп" else "Играть") { if (playing) gen.stop() else gen.start(); playing = !playing }
                Btn(if (sweep) "Свип ВКЛ" else "Свип") { sweep = !sweep }
            }
        }
        Gap()
        T("Разные формы волны звучат по-разному при одной частоте. Свип плавно проходит все частоты снизу вверх.", 13, color = Pale)
    }
}

// =====================================================================
//  5. Морзе-приём (слушает писк и расшифровывает)
// =====================================================================
val MORSE_REV = MORSE.entries.filter { it.key in 'A'..'Z' || it.key in '0'..'9' }.associate { it.value to it.key }

@Composable
fun MorseRxScreen(back: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    val st = remember { MorseState() }
    MicPage("Морзе-приём", back) { s ->
        var sum = 0f; for (v in s) sum += v * v
        val loud = sqrt(sum / s.size) > 0.02f
        val now = System.currentTimeMillis()
        val r = st.feed(loud, now)
        if (r.symbol != null) current += r.symbol
        if (r.letterEnd && current.isNotEmpty()) {
            text += MORSE_REV[current] ?: '?'
            current = ""
        }
        if (r.wordEnd && text.isNotEmpty() && !text.endsWith(' ')) text += ' '
        Lcd {
            T("Принято:", 14, true)
            T(text.ifEmpty { "…" }, 22, true)
            T("Сейчас: $current", 14)
            Btn("Очистить") { text = ""; current = ""; st.reset() }
        }
        Gap()
        T("Поднеси телефон к пищалке стика (команда beep) или свисти длинно/коротко. Короткий звук — точка, длинный — тире.", 13, color = Pale)
    }
}

class MorseState {
    private var wasLoud = false
    private var edge = 0L
    private var unit = 150L
    private var letterDone = false
    private var wordDone = false
    fun reset() { wasLoud = false; edge = 0; letterDone = false; wordDone = false }
    data class R(val symbol: Char?, val letterEnd: Boolean, val wordEnd: Boolean)
    fun feed(loud: Boolean, now: Long): R {
        var sym: Char? = null; var le = false; var we = false
        if (loud != wasLoud) {
            val dur = now - edge
            if (!loud && edge != 0L) { sym = if (dur < unit * 2) '.' else '-'; if (dur > unit) unit = (unit + dur / 3) / 2 }
            wasLoud = loud; edge = now; letterDone = false; wordDone = false
        } else if (!loud && edge != 0L) {
            val gap = now - edge
            if (!letterDone && gap > unit * 3) { le = true; letterDone = true }
            if (!wordDone && gap > unit * 7) { we = true; wordDone = true }
        }
        return R(sym, le, we)
    }
}

// =====================================================================
//  6. Измеритель ЭМ-поля (магнитометр)
// =====================================================================
@Composable
fun EmfScreen(back: () -> Unit) {
    val v = sensorValues(android.hardware.Sensor.TYPE_MAGNETIC_FIELD)
    Page("ЭМ-поле", back) {
        if (v == null) { Lcd { T("В телефоне нет магнитометра.") }; return@Page }
        val mag = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        val over = abs(mag - 45) > 40
        Lcd {
            T("%.0f мкТл".format(mag), 40, true)
            Canvas(Modifier.fillMaxWidth().aspectRatio(6f)) {
                drawRect(Ink.copy(alpha = 0.12f), size = size)
                drawRect(if (over) Coral else Ink, size = androidx.compose.ui.geometry.Size(size.width * (mag / 200f).coerceIn(0f, 1f), size.height))
            }
            T(if (over) "Поле! Рядом провод или магнит" else "Обычный фон Земли (~45 мкТл)", 16, true)
        }
        Gap()
        T("Поднеси телефон к зарядке в розетке, к ноутбуку или проводке в стене — цифра подскочит. Так ищут скрытую проводку.", 13, color = Pale)
    }
}

// =====================================================================
//  7. Справочник-калькулятор
// =====================================================================
val RES_COLORS = listOf(
    "чёрный" to 0, "коричневый" to 1, "красный" to 2, "оранжевый" to 3, "жёлтый" to 4,
    "зелёный" to 5, "синий" to 6, "фиолетовый" to 7, "серый" to 8, "белый" to 9
)

@Composable
fun RefScreen(back: () -> Unit) {
    var c1 by remember { mutableFloatStateOf(1f) }
    var c2 by remember { mutableFloatStateOf(0f) }
    var mult by remember { mutableFloatStateOf(2f) }
    var volt by remember { mutableStateOf("5") }
    var res by remember { mutableStateOf("220") }
    var freqMhz by remember { mutableStateOf("433") }
    Page("Справочник", back) {
        Lcd {
            T("Резистор по цветам", 16, true)
            val value = ((c1.toInt() * 10 + c2.toInt()) * 10.0.pow(mult.toDouble()))
            T(formatOhm(value), 20, true, Coral)
            T("1-я полоса: ${RES_COLORS[c1.toInt()].first}", 13)
            Slider(value = c1, onValueChange = { c1 = it }, valueRange = 0f..9f, steps = 8, colors = SliderDefaults.colors(thumbColor = Coral, activeTrackColor = Ink))
            T("2-я полоса: ${RES_COLORS[c2.toInt()].first}", 13)
            Slider(value = c2, onValueChange = { c2 = it }, valueRange = 0f..9f, steps = 8, colors = SliderDefaults.colors(thumbColor = Coral, activeTrackColor = Ink))
            T("множитель: ×10^${mult.toInt()} (${RES_COLORS[mult.toInt()].first})", 13)
            Slider(value = mult, onValueChange = { mult = it }, valueRange = 0f..6f, steps = 5, colors = SliderDefaults.colors(thumbColor = Coral, activeTrackColor = Ink))
        }
        Gap()
        Lcd {
            T("Закон Ома", 16, true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("U, В", volt, Modifier.weight(1f)) { volt = it }
                NumField("R, Ом", res, Modifier.weight(1f)) { res = it }
            }
            val u = volt.toFloatOrNull(); val r = res.toFloatOrNull()
            if (u != null && r != null && r > 0) {
                val i = u / r
                T("Ток I = %.3f А (%.0f мА)".format(i, i * 1000), 15, true)
                T("Мощность P = %.2f Вт".format(u * i), 15, true)
            }
        }
        Gap()
        Lcd {
            T("Длина антенны", 16, true)
            NumField("Частота, МГц", freqMhz, Modifier.fillMaxWidth()) { freqMhz = it }
            val fm = freqMhz.toFloatOrNull()
            if (fm != null && fm > 0) {
                val full = 300f / fm  // метры, волна
                T("Полная волна: %.2f м".format(full), 14)
                T("Четверть волны (штырь): %.1f см".format(full * 100 / 4), 15, true, Coral)
            }
        }
        Gap()
        T("Четверть волны — самая частая длина простой антенны. Для 433 МГц это примерно 17 см.", 13, color = Pale)
    }
}

@Composable
fun NumField(label: String, value: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = { onChange(it.filter { c -> c.isDigit() || c == '.' }) },
        label = { T(label, 12) }, singleLine = true, modifier = modifier,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink)
    )
}

fun formatOhm(v: Double): String = when {
    v >= 1_000_000 -> "%.2f МОм".format(v / 1_000_000)
    v >= 1_000 -> "%.2f кОм".format(v / 1_000)
    else -> "%.0f Ом".format(v)
}

@Suppress("unused") private val keep = Color.White
