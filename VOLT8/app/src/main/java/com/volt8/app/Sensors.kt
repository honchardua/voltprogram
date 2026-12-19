package com.volt8.app

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Читает датчик телефона. null — такого датчика нет.
@Composable
fun sensorValues(type: Int): FloatArray? {
    val ctx = LocalContext.current
    val sm = remember { ctx.getSystemService(SensorManager::class.java) }
    val sensor = remember { sm?.getDefaultSensor(type) }
    var values by remember { mutableStateOf(if (sensor == null) null else FloatArray(3)) }
    DisposableEffect(sensor) {
        if (sensor == null || sm == null) return@DisposableEffect onDispose {}
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { values = e.values.clone() }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(l) }
    }
    return values
}

// =====================================================================
//  Детектор магнитов
// =====================================================================
@Composable
fun MagnetScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val v = sensorValues(Sensor.TYPE_MAGNETIC_FIELD)
    Page("Детектор магнитов", back) {
        if (v == null) { Lcd { T("В телефоне нет магнитометра.") }; return@Page }
        val mag = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        val strong = mag > 150
        LaunchedEffect(strong) {
            val vib = ctx.getSystemService(Vibrator::class.java)
            while (strong) {
                try { vib?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
                delay(250)
            }
        }
        Lcd {
            T("%.0f мкТл".format(mag), 40, true)
            LinearProgressIndicator(
                progress = { (mag / 300f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(14.dp),
                color = if (strong) Coral else Ink, trackColor = Ink.copy(alpha = 0.15f)
            )
            T(
                when {
                    mag < 70 -> "Магнитов рядом нет (это поле Земли)"
                    mag < 150 -> "Рядом что-то железное…"
                    else -> "МАГНИТ!"
                }, 18, true, if (strong) Coral else Ink
            )
        }
        Gap()
        T("Поднеси верхний край телефона к магниту на холодильнике или к динамику. Магнитом телефон не повредишь, но к картам и часам лучше не прикладывать.", 13, color = Pale)
    }
}

// =====================================================================
//  Уровень
// =====================================================================
@Composable
fun LevelScreen(back: () -> Unit) {
    val v = sensorValues(Sensor.TYPE_ACCELEROMETER)
    Page("Уровень", back) {
        if (v == null) { Lcd { T("Нет акселерометра.") }; return@Page }
        val ax = Math.toDegrees(atan2(v[0].toDouble(), v[2].toDouble()))
        val ay = Math.toDegrees(atan2(v[1].toDouble(), v[2].toDouble()))
        val flat = abs(ax) < 1 && abs(ay) < 1
        Lcd {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                val r = size.minDimension / 2
                drawCircle(Ink.copy(alpha = 0.12f), r)
                drawCircle(Ink, r * 0.14f, style = Stroke(4f))
                val bx = (v[0] / 9.81f).coerceIn(-1f, 1f) * r * 0.85f
                val by = (-v[1] / 9.81f).coerceIn(-1f, 1f) * r * 0.85f
                drawCircle(if (flat) Ink else Coral, r * 0.11f, center = center + Offset(bx, by))
            }
            T(if (flat) "РОВНО!" else "Наклон: %.1f° / %.1f°".format(abs(ax), abs(ay)), 20, true)
        }
        Gap()
        T("Положи телефон экраном вверх на полку или стол.", 13, color = Pale)
    }
}

// =====================================================================
//  Люксметр
// =====================================================================
@Composable
fun LightScreen(back: () -> Unit) {
    val v = sensorValues(Sensor.TYPE_LIGHT)
    Page("Люксметр", back) {
        if (v == null) { Lcd { T("Нет датчика света.") }; return@Page }
        val lux = v[0]
        Lcd {
            T("%.0f лк".format(lux), 40, true)
            LinearProgressIndicator(
                progress = { (ln(lux + 1) / ln(20001f)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(14.dp), color = Ink, trackColor = Ink.copy(alpha = 0.15f)
            )
            T(
                when {
                    lux < 10 -> "Темно"
                    lux < 200 -> "Вечер, приглушённый свет"
                    lux < 500 -> "Обычная комната"
                    lux < 1000 -> "Хорошо для учёбы и чтения"
                    lux < 10000 -> "Пасмурно на улице"
                    else -> "Яркое солнце"
                }, 18, true
            )
        }
        Gap()
        T("Датчик обычно рядом с фронтальной камерой. Для домашки на столе нужно 300–500 лк.", 13, color = Pale)
    }
}

// =====================================================================
//  Морзе-фонарик
// =====================================================================
val MORSE = mapOf(
    'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.",
    'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.",
    'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-",
    'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--", 'Z' to "--..",
    '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
    '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
    'А' to ".-", 'Б' to "-...", 'В' to ".--", 'Г' to "--.", 'Д' to "-..", 'Е' to ".", 'Ё' to ".",
    'Ж' to "...-", 'З' to "--..", 'И' to "..", 'Й' to ".---", 'К' to "-.-", 'Л' to ".-..", 'М' to "--",
    'Н' to "-.", 'О' to "---", 'П' to ".--.", 'Р' to ".-.", 'С' to "...", 'Т' to "-", 'У' to "..-",
    'Ф' to "..-.", 'Х' to "....", 'Ц' to "-.-.", 'Ч' to "---.", 'Ш' to "----", 'Щ' to "--.-",
    'Ъ' to "--.--", 'Ы' to "-.--", 'Ь' to "-..-", 'Э' to "..-..", 'Ю' to "..--", 'Я' to ".-.-",
    'І' to "..", 'Ї' to ".---.", 'Є' to "..-..", 'Ґ' to "--.",
)

@Composable
fun MorseScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val cam = remember { ctx.getSystemService(CameraManager::class.java) }
    val camId = remember {
        try {
            cam?.cameraIdList?.firstOrNull {
                cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) { null }
    }
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("SOS") }
    var unit by remember { mutableFloatStateOf(200f) }
    var light by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }

    fun lamp(on: Boolean) {
        light = on
        try { if (camId != null) cam?.setTorchMode(camId, on) } catch (_: Exception) {}
    }
    DisposableEffect(Unit) { onDispose { job?.cancel(); try { if (camId != null) cam?.setTorchMode(camId, false) } catch (_: Exception) {} } }

    Page("Морзе-фонарик", back) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(14.dp))
                .background(if (light) Color.White else Ink)
        )
        Gap(8)
        T(shown.ifEmpty { if (camId == null) "Фонарика нет — мигает экран" else "Мигает фонарик и экран" }, 16, true, Color.White)
        Gap()
        Lcd {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink)
            )
            T("Скорость: точка = ${unit.toInt()} мс", 13)
            Slider(
                value = unit, onValueChange = { unit = it }, valueRange = 80f..500f,
                colors = SliderDefaults.colors(thumbColor = Coral, activeTrackColor = Coral)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Передать", enabled = job == null && text.isNotBlank()) {
                    val u = unit.toLong()
                    job = scope.launch {
                        try {
                            for (ch in text.uppercase()) {
                                if (ch == ' ') { shown = "(пробел)"; delay(u * 7); continue }
                                val code = MORSE[ch] ?: continue
                                shown = "$ch   $code"
                                for (s in code) {
                                    lamp(true); delay(if (s == '.') u else u * 3)
                                    lamp(false); delay(u)
                                }
                                delay(u * 2)
                            }
                        } finally { lamp(false); shown = ""; job = null }
                    }
                }
                Btn("Стоп", enabled = job != null) { job?.cancel() }
            }
        }
        Gap()
        T("Точка — короткая вспышка, тире — длинная. SOS = ··· ——— ···", 13, color = Pale)
    }
}

// =====================================================================
//  Генератор звука
// =====================================================================
class ToneGen {
    @Volatile var freq = 440.0
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        if (thread?.isAlive == true) return
        thread = Thread {
            val sr = 44100
            val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            val buf = ShortArray(1024)
            var ph = 0.0
            track.play()
            while (running) {
                val step = 2 * PI * freq / sr
                for (i in buf.indices) {
                    buf[i] = (sin(ph) * 9000).toInt().toShort()
                    ph += step
                    if (ph > 2 * PI) ph -= 2 * PI
                }
                track.write(buf, 0, buf.size)
            }
            track.stop()
            track.release()
        }.also { it.start() }
    }

    fun stop() { running = false }
}

@Composable
fun ToneScreen(back: () -> Unit) {
    val gen = remember { ToneGen() }
    var t by remember { mutableFloatStateOf(posOf(440.0)) }
    var playing by remember { mutableStateOf(false) }
    val f = 50.0 * 320.0.pow(t.toDouble())
    SideEffect { gen.freq = f }
    DisposableEffect(Unit) { onDispose { gen.stop() } }

    Page("Генератор звука", back) {
        Lcd {
            T("%.0f Гц".format(f), 40, true)
            Slider(
                value = t, onValueChange = { t = it },
                colors = SliderDefaults.colors(thumbColor = Coral, activeTrackColor = Coral)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (playing) "Стоп" else "Играть") {
                    if (playing) gen.stop() else gen.start()
                    playing = !playing
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(100.0, 440.0, 1000.0, 10000.0).forEach { hz ->
                    Btn(if (hz >= 1000) "${(hz / 1000).toInt()}к" else "${hz.toInt()}") { t = posOf(hz) }
                }
            }
        }
        Gap()
        T("440 Гц — нота «ля». Выше 15 000 Гц взрослые часто уже не слышат — проверь на семье! Громко к уху не подноси.", 13, color = Pale)
    }
}

fun posOf(hz: Double) = (ln(hz / 50.0) / ln(320.0)).toFloat()
