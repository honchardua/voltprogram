package com.volt8.app

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// =====================================================================
//  VOLT-OS — модуль M5Stick по Wi-Fi (сеть "VOLT-OS", адрес 192.168.4.1)
// =====================================================================
const val MODULE = "http://192.168.4.1"

// У сети модуля нет интернета, поэтому Android может слать запросы через мобильный.
// Здесь мы явно отправляем запрос именно через Wi-Fi.
suspend fun moduleGet(ctx: Context, path: String): String = withContext(Dispatchers.IO) {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    val wifi = cm?.allNetworks?.firstOrNull {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
    val url = URL(MODULE + path)
    val conn = (wifi?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
    conn.connectTimeout = 2500
    conn.readTimeout = 4000
    try { conn.inputStream.bufferedReader(Charsets.UTF_8).readText() } finally { conn.disconnect() }
}

@Composable
fun ModuleScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var imu by remember { mutableStateOf<JSONObject?>(null) }
    var live by remember { mutableStateOf(false) }
    var cmd by remember { mutableStateOf("") }
    val log = remember { mutableStateListOf<String>() }

    fun send(c: String) {
        scope.launch {
            val out = try { moduleGet(ctx, "/api/cmd?c=" + URLEncoder.encode(c, "UTF-8")) }
                      catch (e: Exception) { "нет связи с модулем" }
            log.add(0, "> $c\n$out")
            while (log.size > 30) log.removeAt(log.lastIndex)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            info = try { JSONObject(moduleGet(ctx, "/api/info")) } catch (_: Exception) { null }
            delay(2000)
        }
    }
    LaunchedEffect(live) {
        while (live) {
            imu = try { JSONObject(moduleGet(ctx, "/api/imu")) } catch (_: Exception) { null }
            delay(300)
        }
    }

    Page("VOLT-OS модуль", back) {
        val i = info
        if (i == null) {
            Lcd {
                T("Модуль не найден", 18, true)
                T("1. Включи M5Stick (кнопка сбоку).", 14)
                T("2. Подключи телефон к Wi-Fi «VOLT-OS», пароль volt8pass.", 14)
                T("3. Если телефон спросит «Сеть без интернета — оставаться?», нажми «Да».", 14)
                Btn("Открыть Wi-Fi") { ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
            }
            return@Page
        }
        Lcd {
            T("● ${i.optString("os")}", 18, true)
            T("Плата: ${i.optString("board")}", 14)
            T("Батарея: ${i.optInt("battery")}% (${i.optInt("mv")} мВ)", 14)
            T("Работает: ${i.optInt("uptime")} с · память: ${i.optInt("heap") / 1024} КБ", 14)
            T("Нажатий кнопки A: ${i.optInt("btn")}", 14)
            T("Светодиод: ${if (i.optBoolean("led")) "горит" else "выключен"}", 14)
        }
        Gap()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("LED", Modifier.weight(1f)) { send("led toggle") }
            Btn("Бип", Modifier.weight(1f)) { send("beep 1000 200") }
            Btn(if (live) "Стоп IMU" else "IMU", Modifier.weight(1f)) { live = !live }
        }
        if (live) {
            Gap(8)
            Lcd {
                val m = imu
                if (m == null) T("…") else {
                    T("Ускорение  x %.2f  y %.2f  z %.2f".format(m.optDouble("ax"), m.optDouble("ay"), m.optDouble("az")), 13)
                    T("Гироскоп   x %.0f  y %.0f  z %.0f".format(m.optDouble("gx"), m.optDouble("gy"), m.optDouble("gz")), 13)
                    T("Покрути M5Stick — цифры меняются", 12)
                }
            }
        }
        Gap()
        Lcd {
            T("ИК через модуль", 16, true)
            listOf("lg", "samsung").forEach { b ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Btn(if (b == "lg") "LG ⏻" else "SM ⏻", Modifier.weight(1f)) { send("ir $b power") }
                    Btn("Зв+", Modifier.weight(1f)) { send("ir $b vol+") }
                    Btn("Зв−", Modifier.weight(1f)) { send("ir $b vol-") }
                }
            }
        }
        Gap()
        Lcd {
            T("Терминал VOLT-OS", 16, true)
            OutlinedTextField(
                value = cmd, onValueChange = { cmd = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { T("help", 14, color = Ink.copy(alpha = 0.5f)) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Выполнить", enabled = cmd.isNotBlank()) { send(cmd); cmd = "" }
                Btn("help") { send("help") }
                Btn("ls") { send("ls") }
            }
            log.forEach { T(it, 13) }
        }
        Gap()
        T("Совет: в браузере телефона открой 192.168.4.1 — там тоже есть панель модуля.", 13, color = Pale)
    }
}

