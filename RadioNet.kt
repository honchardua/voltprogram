package com.volt8.app

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Station(val name: String, val url: String, val tags: String, val country: String)

// Всемирный бесплатный каталог станций radio-browser.info
object RadioDir {
    private val hosts = listOf("de2.api.radio-browser.info", "de1.api.radio-browser.info", "nl1.api.radio-browser.info")

    suspend fun fetch(query: String): List<Station> = withContext(Dispatchers.IO) {
        val path = if (query.isBlank())
            "/json/stations/search?limit=50&hidebroken=true&order=clickcount&reverse=true&countrycode=UA"
        else
            "/json/stations/search?limit=50&hidebroken=true&order=clickcount&reverse=true&name=" + URLEncoder.encode(query, "UTF-8")
        for (h in hosts) {
            try {
                val conn = (URL("https://$h$path").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000; readTimeout = 7000
                    setRequestProperty("User-Agent", "VOLT8/0.1")
                }
                val txt = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val arr = JSONArray(txt)
                val seen = HashSet<String>()
                val out = ArrayList<Station>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val url = o.optString("url_resolved").ifBlank { o.optString("url") }
                    val name = o.optString("name").trim()
                    if (url.isBlank() || name.isBlank() || !seen.add(name.lowercase())) continue
                    out.add(Station(name, url, o.optString("tags"), o.optString("countrycode")))
                }
                return@withContext out
            } catch (_: Exception) { /* пробуем следующий сервер */ }
        }
        emptyList()
    }
}

object RadioPlayer {
    private var mp: MediaPlayer? = null
    val playing = mutableStateOf("")   // имя играющей станции
    val status = mutableStateOf("")

    fun play(st: Station) {
        stop()
        status.value = "Подключаюсь к ${st.name}…"
        try {
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                setOnPreparedListener { it.start(); playing.value = st.name; status.value = "Играет: ${st.name}" }
                setOnErrorListener { _, _, _ -> status.value = "Не удалось включить ${st.name}"; playing.value = ""; true }
                setDataSource(st.url)
                prepareAsync()
            }
        } catch (e: Exception) { status.value = "Ошибка: ${e.message}" }
    }

    fun stop() {
        try { mp?.stop(); mp?.release() } catch (_: Exception) {}
        mp = null
        playing.value = ""
    }
}

@Composable
fun RadioNetScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    val list = remember { mutableStateListOf<Station>() }

    fun search(q: String) {
        loading = true
        scope.launch {
            val res = RadioDir.fetch(q)
            list.clear(); list.addAll(res); loading = false
        }
    }
    LaunchedEffect(Unit) { search("") }
    DisposableEffect(Unit) { onDispose { } }  // плеер не останавливаем: пусть играет в других экранах

    Page("Радио", back) {
        Lcd {
            T("Поиск станции", 16, true)
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { T("название или пусто = Украина", 13, color = Ink.copy(alpha = 0.5f)) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Искать") { search(query) }
                Btn("Украина") { query = ""; search("") }
            }
        }
        Gap()
        if (RadioPlayer.playing.value.isNotEmpty() || RadioPlayer.status.value.isNotEmpty()) {
            Lcd {
                T(RadioPlayer.status.value.ifEmpty { "Играет: ${RadioPlayer.playing.value}" }, 15, true, Coral)
                if (RadioPlayer.playing.value.isNotEmpty()) Btn("⏹ Стоп", Modifier.fillMaxWidth()) { RadioPlayer.stop() }
            }
            Gap()
        }
        if (loading) { Lcd { T("Ищу станции…", 15, true) }; return@Page }
        if (list.isEmpty()) { Lcd { T("Ничего не нашлось. Проверь интернет или измени запрос.", 14) }; return@Page }
        T("Найдено станций: ${list.size}", 13, color = Pale)
        Gap(8)
        list.forEach { st ->
            Lcd {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(st.name, 15, true)
                        if (st.tags.isNotBlank()) T(st.tags.take(40), 12)
                    }
                    if (RadioPlayer.playing.value == st.name)
                        Btn("⏹") { RadioPlayer.stop() }
                    else
                        Btn("▶") { RadioPlayer.play(st) }
                }
            }
            Gap(8)
        }
    }
}
