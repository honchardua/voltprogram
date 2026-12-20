package com.volt8.app

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

// =====================================================================
//  Змейка
// =====================================================================
data class P(val x: Int, val y: Int)

class SnakeGame(val w: Int = 16, val h: Int = 22) {
    var body by mutableStateOf(listOf<P>())
    var food by mutableStateOf(P(0, 0))
    var score by mutableIntStateOf(0)
    var dead by mutableStateOf(false)
    private var dir = P(1, 0)
    private var next = P(1, 0)

    init { reset() }

    fun reset() {
        body = listOf(P(5, 10), P(4, 10), P(3, 10))
        dir = P(1, 0); next = dir
        score = 0; dead = false
        food = spot()
    }

    private fun spot(): P {
        while (true) {
            val p = P(Random.nextInt(w), Random.nextInt(h))
            if (p !in body) return p
        }
    }

    fun turn(d: P) { if (d.x != -dir.x || d.y != -dir.y) next = d }

    fun step() {
        if (dead) return
        dir = next
        val head = body.first()
        val n = P(head.x + dir.x, head.y + dir.y)
        if (n.x !in 0 until w || n.y !in 0 until h || n in body) { dead = true; return }
        val grow = n == food
        body = listOf(n) + if (grow) body else body.dropLast(1)
        if (grow) { score++; food = spot() }
    }
}

@Composable
fun SnakeScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("volt8", Context.MODE_PRIVATE) }
    val g = remember { SnakeGame() }
    var best by remember { mutableIntStateOf(prefs.getInt("snake_best", 0)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay((170 - g.score * 3).coerceAtLeast(70).toLong())
            g.step()
            if (g.score > best) { best = g.score; prefs.edit().putInt("snake_best", best).apply() }
        }
    }
    Page("Змейка", back) {
        T("Счёт: ${g.score}    Рекорд: $best", 16, true, androidx.compose.ui.graphics.Color.White)
        Gap(8)
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(g.w / g.h.toFloat())
                .clip(RoundedCornerShape(14.dp)).background(Mint)
                .pointerInput(Unit) {
                    detectDragGestures { ch, d ->
                        ch.consume()
                        if (abs(d.x) > abs(d.y)) {
                            if (abs(d.x) > 6) g.turn(if (d.x > 0) P(1, 0) else P(-1, 0))
                        } else if (abs(d.y) > 6) g.turn(if (d.y > 0) P(0, 1) else P(0, -1))
                    }
                }
        ) {
            val c = size.width / g.w
            g.body.forEach { drawRect(Ink, Offset(it.x * c + 1, it.y * c + 1), Size(c - 2, c - 2)) }
            drawRect(Coral, Offset(g.food.x * c + 3, g.food.y * c + 3), Size(c - 6, c - 6))
        }
        Gap(8)
        if (g.dead) {
            Lcd {
                T("Конец! Счёт: ${g.score}", 18, true)
                Btn("Заново") { g.reset() }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Btn("◀") { g.turn(P(-1, 0)) }
                Spacer(Modifier.width(8.dp))
                Btn("▲") { g.turn(P(0, -1)) }
                Spacer(Modifier.width(8.dp))
                Btn("▼") { g.turn(P(0, 1)) }
                Spacer(Modifier.width(8.dp))
                Btn("▶") { g.turn(P(1, 0)) }
            }
            T("Можно управлять свайпами по полю.", 13, color = Pale)
        }
    }
}

// =====================================================================
//  Об устройстве
// =====================================================================
@Composable
fun InfoScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val rows = remember {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val pm = ctx.packageManager
        fun yes(b: Boolean) = if (b) "есть" else "нет"
        listOf(
            "Модель" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Android" to Build.VERSION.RELEASE,
            "Батарея" to "${ctx.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0}%",
            "NFC" to yes(NfcAdapter.getDefaultAdapter(ctx) != null),
            "ИК-порт" to yes((ctx.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager)?.hasIrEmitter() == true),
            "Bluetooth LE" to yes(pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)),
            "Фонарик" to yes(pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)),
            "Магнитометр" to yes(sm?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null),
            "Датчик света" to yes(sm?.getDefaultSensor(Sensor.TYPE_LIGHT) != null),
            "Гироскоп" to yes(sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null),
        )
    }
    Page("Об устройстве", back) {
        Lcd {
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth()) {
                    T(k, 15)
                    Spacer(Modifier.weight(1f))
                    T(v, 15, true)
                }
            }
        }
        Gap()
        Lcd {
            T("VOLT-8 v0.1", 16, true)
            T("Наш собственный карманный мультитул. Чего нет в телефоне (радио 433 МГц, GPIO), добавим позже модулем на ESP32.", 13)
        }
    }
}
