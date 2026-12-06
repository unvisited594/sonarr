package app.sonar.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.sonar.net.Http
import app.sonar.services.YandexDeviceCode
import app.sonar.services.YandexMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Вход в сервис во встроенном браузере (как на ПК): ждём cookie с данными входа
 * или переход на адрес OAuth-редиректа и отдаём результат.
 */
data class WebLoginSpec(
    val title: String,
    val url: String,
    val cookieHost: String? = null,      // где смотреть cookie
    val cookieName: String? = null,      // cookie, появление которой = вход выполнен
    val wholeCookie: Boolean = false,    // отдать все cookie строкой
    val redirectPrefix: String? = null,  // OAuth: отдать токен из адреса редиректа
    val desktopAgent: Boolean = false,   // Google не пускает «встроенные браузеры» — притворяемся Chrome
)

/** Особый адрес: вместо страницы открыть вход в Яндекс по коду. */
const val YANDEX_CODE = "sonar:yandex-code"

fun yandexCodeSpec() = WebLoginSpec("Вход в Яндекс по коду", YANDEX_CODE)

/**
 * Пока открыт вход, окно не сжимается под клавиатуру. Иначе на странице Яндекса
 * меню «Прислать код другим способом» тут же закрывается: клавиатура прячется,
 * окно меняет размер, а скрипты Яндекса закрывают меню при любом изменении размера.
 */
@Composable
private fun KeepWindowSizeWhileOpen() {
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity) {
        val window = activity?.window
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        onDispose { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLogin(spec: WebLoginSpec, onResult: (String) -> Unit, onClose: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    BackHandler(onBack = onClose)
    KeepWindowSizeWhileOpen()
    val done = remember { booleanArrayOf(false) }   // переживает перерисовки экрана
    fun check(view: WebView?, url: String?) {
        if (done[0]) return
        val u = url ?: ""
        if (spec.redirectPrefix != null && u.startsWith(spec.redirectPrefix)) {
            Regex("""access_token=([^&]+)""").find(u)?.groupValues?.get(1)?.let { done[0] = true; onResult(it) }
            return
        }
        val host = spec.cookieHost ?: return
        val cookies = CookieManager.getInstance().getCookie("https://$host") ?: return
        val name = spec.cookieName ?: return
        val value = Regex("""(?:^|;\s*)${Regex.escape(name)}=([^;]+)""").find(cookies)?.groupValues?.get(1) ?: return
        done[0] = true
        onResult(if (spec.wholeCookie) cookies else value)
        view?.stopLoading()
    }
    Box(Modifier.fillMaxSize().background(SonarColors.bg).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = SonarColors.text) }
                Text(spec.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SonarColors.text)
            }
            extra?.invoke()
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
                CookieManager.getInstance().setAcceptCookie(true)
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    if (spec.desktopAgent) settings.userAgentString = Http.USER_AGENT
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = WebChromeClient()   // всплывающие меню и выпадающие списки страниц
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            check(view, request?.url?.toString())
                            return done[0]
                        }
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) = check(view, url)
                        override fun onPageFinished(view: WebView?, url: String?) = check(view, url)
                    }
                    loadUrl(spec.url)
                }
            })
        }
    }
}

/**
 * Вход в Яндекс по коду: Sonar показывает короткий код, человек вводит его на ya.ru/device
 * в любом браузере (или на компьютере), где все меню Яндекса работают как обычно.
 * Последний запасной путь — вставить готовый токен.
 */
@Composable
fun YandexCodeLogin(onResult: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    KeepWindowSizeWhileOpen()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var code by remember { mutableStateOf<YandexDeviceCode?>(null) }
    var status by remember { mutableStateOf("Получаю код…") }
    var attempt by remember { mutableStateOf(0) }
    var manual by remember { mutableStateOf("") }

    LaunchedEffect(attempt) {
        code = null
        status = "Получаю код…"
        val dc = runCatching { withContext(Dispatchers.IO) { YandexMusic.requestDeviceCode() } }
        val got = dc.getOrNull()
        if (got == null) {
            status = "Не получилось получить код: ${dc.exceptionOrNull()?.message}. Можно вставить токен вручную ниже."
            return@LaunchedEffect
        }
        code = got
        status = "Жду, пока вы введёте код…"
        val until = System.currentTimeMillis() + got.expiresIn * 1000L
        while (System.currentTimeMillis() < until) {
            delay(got.interval * 1000L)
            val r = runCatching { withContext(Dispatchers.IO) { YandexMusic.pollDeviceToken(got.deviceCode) } }
            val token = r.getOrNull()
            if (token != null) { onResult(token); return@LaunchedEffect }
            r.exceptionOrNull()?.let { status = "Ошибка: ${it.message}"; return@LaunchedEffect }
        }
        status = "Код устарел — нажмите «Новый код»."
    }

    Box(Modifier.fillMaxSize().background(SonarColors.bg).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = SonarColors.text) }
                Text("Вход в Яндекс по коду", fontSize = 20.sp, fontWeight = FontWeight.Black, color = SonarColors.text)
            }
            Text("1. Откройте страницу ya.ru/device — кнопкой ниже или на компьютере.\n" +
                "2. Войдите в Яндекс, если попросит, и введите этот код:", color = SonarColors.muted)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(SonarColors.surface).padding(22.dp),
                contentAlignment = Alignment.Center) {
                val c = code
                if (c == null) CircularProgressIndicator(color = SonarColors.accent)
                else SelectionContainer {
                    Text(c.userCode.uppercase(), fontSize = 40.sp, fontWeight = FontWeight.Black, color = SonarColors.text,
                        letterSpacing = 6.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = code != null, onClick = {
                    code?.let {
                        clipboard.setText(AnnotatedString(it.userCode))
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.verificationUrl)))
                    }
                }) { Text("Скопировать и открыть") }
                OutlinedButton(onClick = { attempt++ }) { Text("Новый код") }
            }
            Text(status, color = SonarColors.muted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            Text("Или вставьте токен Яндекс Музыки вручную:", color = SonarColors.muted, fontSize = 13.sp)
            OutlinedTextField(manual, { manual = it.trim() }, singleLine = true, label = { Text("Токен") },
                modifier = Modifier.fillMaxWidth())
            TextButton(enabled = manual.length > 20, onClick = { onResult(manual) }) { Text("Сохранить токен") }
        }
    }
}
