package app.sonar.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sonar.data.Store
import app.sonar.services.Pc
import app.sonar.services.PcState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ссылка sonar://pc?u=… со страницы пульта: запомнить компьютер. true — ссылка подошла. */
fun linkPcFromIntent(intent: Intent?): Boolean {
    val data: Uri = intent?.data ?: return false
    if (data.scheme != "sonar" || data.host != "pc") return false
    val link = Pc.normalize(data.getQueryParameter("u") ?: return false) ?: return false
    Store.updateSettings { it.copy(pcLink = link) }
    Pc.notify("Компьютер подключён — синхронизирую…")
    return true
}

/** Синхронизация в фоне с сообщением в полоске сверху. */
suspend fun syncWithPc(silent: Boolean = false) {
    if (!Pc.linked) return
    val r = runCatching { withContext(Dispatchers.IO) { Pc.sync() } }
    val text = r.getOrNull() ?: "Не удалось связаться с компьютером: ${r.exceptionOrNull()?.message}. Sonar на ПК открыт, телефон в той же Wi-Fi сети?"
    if (!silent || r.getOrNull()?.startsWith("Синхронизировано") == true) Pc.notify(text)
}

/** Настройки → «Компьютер»: как подключить, синхронизация. */
@Composable
fun PcCard() {
    val settings by Store.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var link by remember(settings.pcLink) { mutableStateOf(settings.pcLink) }
    var busy by remember { mutableStateOf(false) }
    Card {
        Text("Компьютер", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = SonarColors.text)
        Text("Лайки и плейлисты общие с Sonar на ПК, а музыкой на компьютере можно управлять с главной.\n" +
            "На ПК: Настройки → Данные → «Пульт с телефона» — включите и наведите камеру телефона на QR-код, " +
            "затем на открывшейся странице нажмите «Подключить приложение Sonar». Или вставьте ссылку из-под QR-кода сюда.",
            color = SonarColors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        OutlinedTextField(link, { link = it }, singleLine = true, label = { Text("Ссылка пульта (http://…/?k=…)") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(enabled = !busy && link.isNotBlank(), onClick = {
                val ok = Pc.normalize(link)
                if (ok == null) { Pc.notify("Это не ссылка пульта: нужна вида http://192.168…:8765/?k=…"); return@Button }
                Store.updateSettings { it.copy(pcLink = ok) }
                busy = true
                scope.launch { syncWithPc(); busy = false }
            }) { Text(if (busy) "Синхронизирую…" else "Синхронизировать") }
            if (settings.pcLink.isNotBlank()) OutlinedButton(onClick = { Store.updateSettings { it.copy(pcLink = "") }; link = "" }) {
                Text("Отключить")
            }
        }
        if (settings.lastSync > 0) {
            val t = SimpleDateFormat("d MMM, HH:mm", Locale("ru")).format(Date(settings.lastSync))
            Text("Последняя синхронизация: $t. Синхронизируется и сама при запуске.", color = SonarColors.muted, fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Главная: что играет на компьютере и кнопки, пока компьютер на связи. */
@Composable
fun PcRemoteCard() {
    val settings by Store.settings.collectAsState()
    if (settings.pcLink.isBlank()) return
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<PcState?>(null) }
    var offline by remember { mutableStateOf(false) }
    LaunchedEffect(settings.pcLink) {
        while (true) {
            val s = withContext(Dispatchers.IO) { Pc.state() }
            st = s; offline = s == null
            delay(if (s == null) 6000 else 2000)
        }
    }
    fun send(action: String) = scope.launch {
        runCatching { withContext(Dispatchers.IO) { Pc.cmd(action) } }
        delay(250)
        st = withContext(Dispatchers.IO) { Pc.state() } ?: st
    }
    val s = st
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .background(SonarColors.panel).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Computer, contentDescription = null, tint = SonarColors.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("На компьютере", color = SonarColors.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        when {
            offline -> Text("Компьютер не отвечает: Sonar на ПК закрыт или телефон в другой сети.", color = SonarColors.muted, fontSize = 13.sp)
            s == null -> Text("Подключаюсь…", color = SonarColors.muted, fontSize = 13.sp)
            s.title == null -> Text("Сейчас ничего не играет", color = SonarColors.muted, fontSize = 13.sp)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(s.cover, 48.dp, 10.dp, seed = s.title)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title, color = SonarColors.text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${s.artist ?: ""} · громкость ${s.volume}%", color = SonarColors.muted, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { send("prev") }) { Icon(Icons.Filled.SkipPrevious, "Назад", tint = SonarColors.text) }
                IconButton(onClick = { send("toggle") }) {
                    Icon(if (s.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Пауза", tint = SonarColors.accent)
                }
                IconButton(onClick = { send("next") }) { Icon(Icons.Filled.SkipNext, "Дальше", tint = SonarColors.text) }
            }
        }
        if (s?.title != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = { send("vol_down") }) { Icon(Icons.AutoMirrored.Filled.VolumeDown, "Тише", tint = SonarColors.muted) }
            IconButton(onClick = { send("vol_up") }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Громче", tint = SonarColors.muted) }
        }
    }
}
