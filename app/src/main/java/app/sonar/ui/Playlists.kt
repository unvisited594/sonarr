package app.sonar.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sonar.data.Store
import app.sonar.model.Playlist
import app.sonar.model.Track
import app.sonar.player.Hub

/** Обложка плейлиста: свой цвет из названия, как на ПК. */
@Composable
fun PlaylistCover(p: Playlist, size: Dp, radius: Dp) {
    val h = (p.id.hashCode() and 0xFFFFFF).toLong()
    val a = Color(0xFF000000 or h)
    Box(Modifier.size(size).clip(RoundedCornerShape(radius)).background(Brush.linearGradient(listOf(a, SonarColors.accent))),
        contentAlignment = Alignment.Center) {
        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(size / 2.4f))
    }
}

/** Диалог с полем названия: создать или переименовать плейлист. */
@Composable
fun NameDialog(title: String, initial: String, ok: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Название") }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onOk(name); onDismiss() }) { Text(ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** «В плейлист…» из меню трека: выбрать плейлист или создать новый. */
@Composable
fun AddToPlaylistDialog(track: Track, onDismiss: () -> Unit) {
    val playlists by Store.playlists.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    if (creating) {
        NameDialog("Новый плейлист", "", "Создать", onOk = { name ->
            val id = Store.createPlaylist(name)
            Store.addToPlaylist(id, track)
        }, onDismiss = { creating = false; onDismiss() })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("В плейлист") },
        text = {
            Column {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { creating = true }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = SonarColors.accent)
                    Spacer(Modifier.width(12.dp))
                    Text("Новый плейлист", color = SonarColors.accent, fontWeight = FontWeight.SemiBold)
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(playlists, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            if (Store.addToPlaylist(p.id, track)) onDismiss() else note = "Этот трек уже есть в «${p.title}»"
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            PlaylistCover(p, 40.dp, 8.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(p.title, color = SonarColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${p.tracks.size} треков", color = SonarColors.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
                note?.let { Text(it, color = SonarColors.muted, fontSize = 13.sp) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

/** Вкладка «Плейлисты» в медиатеке. */
@Composable
fun PlaylistsList(onOpen: (String) -> Unit) {
    val playlists by Store.playlists.collectAsState()
    var creating by remember { mutableStateOf(false) }
    if (creating) NameDialog("Новый плейлист", "", "Создать", onOk = { onOpen(Store.createPlaylist(it)) }, onDismiss = { creating = false })
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(12.dp)).clickable { creating = true }
            .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(SonarColors.surface), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = SonarColors.accent, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text("Новый плейлист", color = SonarColors.text, fontWeight = FontWeight.SemiBold)
        }
        if (playlists.isEmpty()) {
            Text("Плейлистов пока нет. Создайте свой или добавьте трек через ⋮ → «В плейлист…».\n" +
                "Плейлисты с компьютера появятся после синхронизации (Настройки → Компьютер).",
                color = SonarColors.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
        }
        for (p in playlists) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(12.dp)).clickable { onOpen(p.id) }
                .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PlaylistCover(p, 56.dp, 12.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, color = SonarColors.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.tracks.size} треков", color = SonarColors.muted, fontSize = 13.sp)
                }
            }
        }
    }
}

/** Открытый плейлист: шапка, «Играть», переименовать/удалить, треки (убрать — через ⋮). */
@Composable
fun PlaylistScreen(id: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val playlists by Store.playlists.collectAsState()
    val p = playlists.firstOrNull { it.id == id }
    val state by Hub.state.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (p == null) { LaunchedEffect(id) { onBack() }; return }   // плейлист удалили (например, синхронизацией)
    if (renaming) NameDialog("Переименовать", p.title, "Сохранить", onOk = { Store.renamePlaylist(id, it) }, onDismiss = { renaming = false })
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Удалить «${p.title}»?") },
        text = { Text("Треки останутся в сервисах, удалится только плейлист.") },
        confirmButton = { TextButton(onClick = { deleting = false; Store.deletePlaylist(id); onBack() }) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Отмена") } },
    )
    LazyColumn(Modifier.fillMaxSize().background(SonarColors.bg), contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Row(Modifier.padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = SonarColors.text) }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Ещё", tint = SonarColors.text) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Переименовать") }, onClick = { menu = false; renaming = true })
                        DropdownMenuItem(text = { Text("Удалить плейлист") }, onClick = { menu = false; deleting = true })
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PlaylistCover(p, 110.dp, 20.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, fontSize = 24.sp, fontWeight = FontWeight.Black, color = SonarColors.text, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Text("${p.tracks.size} треков", color = SonarColors.muted)
                }
                if (p.tracks.isNotEmpty()) Box(Modifier.size(56.dp).clip(CircleShape).background(SonarColors.accent)
                    .clickable { Hub.playQueue(p.tracks, 0) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Играть", tint = SonarColors.onAccent, modifier = Modifier.size(32.dp))
                }
            }
        }
        if (p.tracks.isEmpty()) item {
            Text("Пусто. Найдите трек в поиске и нажмите ⋮ → «В плейлист…».", color = SonarColors.muted,
                modifier = Modifier.padding(20.dp))
        }
        itemsIndexed(p.tracks, key = { i, t -> "$i:${t.key}" }) { i, t ->
            TrackRow(t, index = i, playing = state.current?.norm == t.norm,
                extraMenu = listOf("Убрать из плейлиста" to { Store.removeFromPlaylist(id, i) })) { Hub.playQueue(p.tracks, i) }
        }
    }
}
