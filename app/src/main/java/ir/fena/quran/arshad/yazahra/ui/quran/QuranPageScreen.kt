package ir.fena.quran.arshad.yazahra.ui.quran

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import ir.fena.quran.arshad.yazahra.allSurahs
import ir.fena.quran.arshad.yazahra.data.DatabaseHelper
import ir.fena.quran.arshad.yazahra.data.FontHelper
import ir.fena.quran.arshad.yazahra.data.ReadingHistoryManager
import ir.fena.quran.arshad.yazahra.data.ThemeManager
import ir.fena.quran.arshad.yazahra.data.model.Verse
import ir.fena.quran.arshad.yazahra.data.model.groupVerses
import ir.fena.quran.arshad.yazahra.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** بررسی اتصال اینترنت */
private fun isInternetAvailable(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val capabilities = cm.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/** "rgb(r,g,b)" ارسالی از تم */
private fun cssColor(s: String): Color {
    val n = Regex("\\d+").findAll(s).map { it.value.toInt() }.toList()
    return Color(n[0], n[1], n[2])
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun QuranPageScreen(
    pageId: Int,
    surahId: Int = 0,
    ayahNumber: Int = 0,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    fun showError(msg: String) {
        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
    }

    // ---------- SharedPreferences ----------
    val prefs = remember { context.getSharedPreferences("quran_settings", Context.MODE_PRIVATE) }

    var currentPage by remember { mutableIntStateOf(pageId) }
    var verses by remember { mutableStateOf<List<Verse>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    val db = remember { DatabaseHelper.getInstance(context) }
    val tableName = db.quranTableName

    var totalPages by remember { mutableIntStateOf(604) }
    var barsVisible by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pendingAutoPlay by remember { mutableStateOf(false) }
    var isFirstLoad by remember { mutableStateOf(true) }
    var fontsReady by remember { mutableStateOf(false) }

    var repeatCount by remember { mutableIntStateOf(prefs.getInt("repeat_count", 0)) }
    var repeatRemaining by remember { mutableIntStateOf(0) }

    var selectedQari by remember { mutableStateOf(prefs.getString("selected_qari", "sh") ?: "sh") }
    val qariList = listOf("sh" to "شاطری", "af" to "عفاسی", "pa" to "پرهیزگار", "mi" to "منشاوی")

    var translationVisible by remember { mutableStateOf(prefs.getBoolean("translation_visible", true)) }

    var playbackSpeed by remember { mutableFloatStateOf(prefs.getFloat("playback_speed", 1.0f)) }

    var quranFontFamily by remember { mutableStateOf(prefs.getString("quran_font", "Taha") ?: "Taha") }
    var translationFontFamily by remember { mutableStateOf(prefs.getString("translation_font", "NoorLotus") ?: "NoorLotus") }
    var tafsirFontFamily by remember { mutableStateOf(prefs.getString("tafsir_font", "NoorLotus") ?: "NoorLotus") }
    var quranFontSize by remember { mutableIntStateOf(prefs.getInt("quran_font_size", 26)) }
    var translationFontSize by remember { mutableIntStateOf(prefs.getInt("translation_font_size", 16)) }
    var tafsirFontSize by remember { mutableIntStateOf(prefs.getInt("tafsir_font_size", 16)) }

    var themeFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedThemeIndex by remember { mutableIntStateOf(prefs.getInt("selected_theme_index", 8)) }

    var currentAyahIndex by remember { mutableIntStateOf(0) }

    var playJob by remember { mutableStateOf<Job?>(null) }
    val prefetcher = remember { AyahPrefetcher(context.filesDir, coroutineScope) }
    // رنگ نوارها از تم فعال: زمینه، تأکید، روشن، متن
    var barColors by remember {
        mutableStateOf(listOf(Color(0xFF0E241D), Color(0xFFC9A227), Color(0xFFFFE08A), Color(0xFFF6ECD2)))
    }

    // کپی فونت‌ها
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { FontHelper.copyFontsToFiles(context) }
        fontsReady = true
    }

    // ذخیره تنظیمات
    LaunchedEffect(repeatCount) { prefs.edit().putInt("repeat_count", repeatCount).apply() }
    LaunchedEffect(selectedQari) { prefs.edit().putString("selected_qari", selectedQari).apply() }
    LaunchedEffect(translationVisible) { prefs.edit().putBoolean("translation_visible", translationVisible).apply() }
    LaunchedEffect(playbackSpeed) { prefs.edit().putFloat("playback_speed", playbackSpeed).apply() }
    LaunchedEffect(quranFontFamily) { prefs.edit().putString("quran_font", quranFontFamily).apply() }
    LaunchedEffect(translationFontFamily) { prefs.edit().putString("translation_font", translationFontFamily).apply() }
    LaunchedEffect(tafsirFontFamily) { prefs.edit().putString("tafsir_font", tafsirFontFamily).apply() }
    LaunchedEffect(quranFontSize) { prefs.edit().putInt("quran_font_size", quranFontSize).apply() }
    LaunchedEffect(translationFontSize) { prefs.edit().putInt("translation_font_size", translationFontSize).apply() }
    LaunchedEffect(tafsirFontSize) { prefs.edit().putInt("tafsir_font_size", tafsirFontSize).apply() }
    LaunchedEffect(selectedThemeIndex) { prefs.edit().putInt("selected_theme_index", selectedThemeIndex).apply() }
    LaunchedEffect(currentPage) { prefs.edit().putInt("last_page", currentPage).apply() }
    LaunchedEffect(currentAyahIndex) { prefs.edit().putInt("last_ayah", currentAyahIndex).apply() }

    // دریافت تعداد کل صفحات
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val cursor = db.readableDatabase.rawQuery("SELECT MAX(PageID) FROM $tableName", null)
            if (cursor.moveToFirst()) totalPages = cursor.getInt(0)
            cursor.close()
        }
    }

    // بارگذاری آیات
    LaunchedEffect(currentPage) {
        isLoading = true
        barsVisible = false
        try {
            verses = withContext(Dispatchers.IO) {
                val cursor = db.readableDatabase.rawQuery(
                    "SELECT * FROM $tableName WHERE PageID = ? ORDER BY ParentID, CategoryID",
                    arrayOf(currentPage.toString())
                )
                val list = mutableListOf<Verse>()
                while (cursor.moveToNext()) {
                    list.add(
                        Verse(
                            parentId = cursor.getInt(cursor.getColumnIndexOrThrow("ParentID")),
                            categoryId = cursor.getInt(cursor.getColumnIndexOrThrow("CategoryID")),
                            pageId = cursor.getInt(cursor.getColumnIndexOrThrow("PageID")),
                            juz = cursor.getInt(cursor.getColumnIndexOrThrow("Juz")),
                            title = cursor.getString(cursor.getColumnIndexOrThrow("Title")),
                            comment = cursor.getString(cursor.getColumnIndexOrThrow("Comment")),
                            tafsir = cursor.getString(cursor.getColumnIndexOrThrow("Tafsir")),
                            pavaragi = cursor.getString(cursor.getColumnIndexOrThrow("Pavaragi")),
                            favorite = cursor.getInt(cursor.getColumnIndexOrThrow("favorite")) == 1
                        )
                    )
                }
                cursor.close()
                list
            }
        } catch (e: Exception) { showError("خطای دیتابیس: ${e.message}") }
        isLoading = false
    }

    // گروه‌بندی آیات با الگوریتم اصلاح‌شده (از قبل در QuranModels)
    val groups = remember(verses) { if (verses.isNotEmpty()) groupVerses(verses) else emptyList() }
    val surahName = allSurahs.find { it.number == verses.firstOrNull()?.parentId }?.persianName ?: ""
    val juz = verses.firstOrNull()?.juz ?: 0
    val totalAyahs = allSurahs.find { it.number == verses.firstOrNull()?.parentId }?.ayahCount ?: 0
    val allVerses = groups.flatMap { it.memberVerses }

    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }

    fun stopAudio() {
        playJob?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        isPlaying = false
    }

    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
            prefetcher.close()
        }
    }

    val themeFilesLoaded = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        themeFiles = withContext(Dispatchers.IO) { ThemeManager.getThemeList(context) }
        themeFilesLoaded.value = true
    }

    val currentHtml = remember(selectedThemeIndex, themeFiles, themeFilesLoaded.value) {
        val raw = if (themeFiles.isNotEmpty()) {
            try { ThemeManager.loadThemeContent(context, themeFiles[selectedThemeIndex]) } catch (_: Exception) { "" }
        } else ""
        val actualFontsPath = context.filesDir.absolutePath + "/fonts/"
        raw.replace(
            "file:///data/data/ir.fena.quran.arshad.yazahra/files/fonts/",
            "file://$actualFontsPath"
        )
    }

    LaunchedEffect(barsVisible) {
        if (barsVisible) {
            delay(5000)
            barsVisible = false
        }
    }

    // ✅ اصلاح اصلی: در ساخت JSON تفسیر را تریم می‌کنیم
    val groupsJson = remember(groups, translationVisible, currentPage) {
        try {
            JSONArray().apply {
                groups.forEach { g ->
                    put(JSONObject().apply {
                        val headTafsir = g.headVerse.tafsir.trim()
                        put("tafsir", if (headTafsir.isNotEmpty() && !headTafsir.startsWith("#")) headTafsir else "")
                        put("verses", JSONArray().apply {
                            g.memberVerses.forEach { v ->
                                val surah = allSurahs.find { it.number == v.parentId }
                                put(JSONObject().apply {
                                    put("surahId", v.parentId)
                                    put("categoryId", v.categoryId)
                                    put("title", v.title)
                                    put("translation", if (translationVisible) v.comment.trim() else "")
                                    put("ayahNumber", v.categoryId)
                                    put("ayahCount", surah?.ayahCount ?: 0)
                                    put("surahName", surah?.persianName ?: "")
                                    put("pageId", v.pageId)
                                    put("favorite", v.favorite)
                                })
                            }
                        })
                    })
                }
            }.toString()
        } catch (e: Exception) { "[]" }
    }

    fun injectData() {
        webView?.evaluateJavascript(
            "if(typeof renderQuran === 'function') renderQuran(" +
                    "$groupsJson, $translationVisible, " +
                    "'$quranFontFamily', '$translationFontFamily', '$tafsirFontFamily', " +
                    "$quranFontSize, $translationFontSize, $tafsirFontSize);",
            null
        )
    }

    // پخش آیه
    fun playAyah(index: Int, includeBismillah: Boolean = true) {
        if (index < 0 || index >= allVerses.size) return
        stopAudio()
        playJob = coroutineScope.launch {
            try {
                val ayah = allVerses[index]
                val qari = selectedQari
                val bismillah = includeBismillah && ayah.categoryId == 1 && ayah.parentId != 1 && ayah.parentId != 9
                val s = if (bismillah) 1 else ayah.parentId
                val a = if (bismillah) 1 else ayah.categoryId

                // آیه جاری + ۱۰ آیه بعد
                prefetcher.setPosition(qari, ayah.parentId, ayah.categoryId)
                webView?.evaluateJavascript("highlightAyah(${ayah.parentId}, ${ayah.categoryId})", null)

                if (!prefetcher.isReady(qari, s, a) && !isInternetAvailable(context)) {
                    showError("اتصال اینترنت برقرار نیست. برای پخش آنلاین به اینترنت نیاز دارید.")
                    return@launch
                }
                val file = prefetcher.await(qari, s, a)
                if (file == null) { showError("دانلود صوت ناموفق بود"); return@launch }

                val mp = MediaPlayer()
                try {
                    mp.setDataSource(file.absolutePath)
                    mp.prepare()
                } catch (e: Exception) {
                    mp.release()
                    file.delete() // فایل خراب دوباره دانلود می‌شود
                    throw e
                }
                val params = mp.playbackParams
                params.speed = playbackSpeed
                mp.playbackParams = params
                mp.setOnCompletionListener {
                    isPlaying = false; it.release(); mediaPlayer = null
                    if (bismillah) {
                        playAyah(index, includeBismillah = false)
                    } else if (repeatRemaining > 0) {
                        repeatRemaining--
                        playAyah(index, includeBismillah = true)
                    } else if (index + 1 < allVerses.size) {
                        currentAyahIndex = index + 1
                        repeatRemaining = repeatCount
                        playAyah(currentAyahIndex, includeBismillah = true)
                    } else {
                        currentPage = if (currentPage < totalPages) currentPage + 1 else 1
                        currentAyahIndex = 0
                        pendingAutoPlay = true
                    }
                }
                mp.start()
                mediaPlayer = mp; isPlaying = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { showError("پخش خطا: ${e.message}") }
        }
    }

    LaunchedEffect(playbackSpeed) {
        mediaPlayer?.let { mp ->
            val params = mp.playbackParams ?: PlaybackParams()
            params.speed = playbackSpeed
            mp.playbackParams = params
        }
    }

    // پخش خودکار بعد از بارگذاری صفحه
    LaunchedEffect(verses) {
        if (verses.isNotEmpty()) {
            if (surahId != 0 && ayahNumber != 0) {
                val targetIndex = allVerses.indexOfFirst { it.parentId == surahId && it.categoryId == ayahNumber }
                if (targetIndex != -1) currentAyahIndex = targetIndex else currentAyahIndex = 0
                pendingAutoPlay = true
            }
            if (pendingAutoPlay) {
                pendingAutoPlay = false
                delay(300)
                repeatRemaining = repeatCount
                playAyah(currentAyahIndex, includeBismillah = true)
            }
        }
    }

    LaunchedEffect(currentHtml) {
        if (!isFirstLoad) {
            webView?.loadDataWithBaseURL("file://${context.filesDir}/", currentHtml, "text/html", "UTF-8", null)
        }
        isFirstLoad = false
    }

    LaunchedEffect(groupsJson, translationVisible, quranFontFamily, translationFontFamily,
        tafsirFontFamily, quranFontSize, translationFontSize, tafsirFontSize) {
        injectData()
    }

    val fontSizeOptions = remember { (10..110 step 2).toList() }

    fun addHistoryEntry() {
        val currentVerse = allVerses.getOrNull(currentAyahIndex)
        if (currentVerse != null) {
            ReadingHistoryManager.addHistoryEntry(
                context = context,
                surahId = currentVerse.parentId,
                surahName = allSurahs.find { it.number == currentVerse.parentId }?.persianName ?: "",
                ayahNumber = currentVerse.categoryId,
                pageId = currentPage
            )
        }
    }

    fun exitScreen() {
        stopAudio()
        addHistoryEntry()
        onBack()
    }

    BackHandler { exitScreen() }

    val (solid, accent, bright, ink) = barColors
    val base = if (solid.luminance() > 0.5f) lightColorScheme() else darkColorScheme()
    val playerScheme = base.copy(
        primary = bright, secondary = accent, onPrimary = solid, background = solid,
        surface = solid, onSurface = ink, onSurfaceVariant = ink, surfaceContainer = solid
    )
    val rim = BorderStroke(1.2.dp, Brush.linearGradient(listOf(accent, bright, accent.copy(alpha = 0.25f), accent)))
    val pulse by rememberInfiniteTransition(label = "play").animateFloat(
        initialValue = 1f,
        targetValue = if (isPlaying) 1.09f else 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse"
    )

    MaterialTheme(colorScheme = playerScheme) {
    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, modifier = Modifier.fillMaxSize()) { padding ->
        if (isLoading || !fontsReady) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                            barsVisible = true
                        }
                    }
                }
        ) {
            // نوار بالا (شناور روی متن)
                AnimatedVisibility(
                    visible = barsVisible,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(1f),
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it }
                ) {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = solid.copy(alpha = 0.95f),
                        contentColor = ink,
                        border = rim,
                        shadowElevation = 14.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { exitScreen() }) {
                                Text("\uF060", fontFamily = FontAwesome, fontSize = 20.sp)
                                Spacer(Modifier.width(4.dp))
                                Text("بازگشت")
                            }
                            Spacer(Modifier.weight(1f))
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("صفحه $currentPage | جزء $juz", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "سوره $surahName (آیه ${currentAyahIndex + 1} از $totalAyahs)",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (themeFiles.isNotEmpty()) {
                                var expanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { expanded = true }) {
                                        Text("\uF1FC", fontFamily = FontAwesome, fontSize = 18.sp)
                                        Spacer(Modifier.width(4.dp))
                                        Text(themeFiles[selectedThemeIndex].removeSuffix(".html"))
                                    }
                                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                        themeFiles.forEachIndexed { index, file ->
                                            DropdownMenuItem(
                                                text = { Text(file.removeSuffix(".html")) },
                                                onClick = { selectedThemeIndex = index; expanded = false }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = true
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    webView = view
                                    injectData()
                                    if (pendingAutoPlay) {
                                        pendingAutoPlay = false
                                        coroutineScope.launch {
                                            delay(100)
                                            repeatRemaining = repeatCount
                                            playAyah(currentAyahIndex, includeBismillah = true)
                                        }
                                    }
                                }
                                override fun onReceivedError(
                                    view: WebView?,
                                    errorCode: Int,
                                    description: String?,
                                    failingUrl: String?
                                ) {
                                    super.onReceivedError(view, errorCode, description, failingUrl)
                                    showError("خطای بارگذاری تم: $description")
                                }
                            }
                            addJavascriptInterface(object {
                                @JavascriptInterface fun showTafsir(tafsirText: String) {
                                    coroutineScope.launch { stopAudio() }
                                }
                                @JavascriptInterface fun onTheme(solid: String, accent: String, bright: String, text: String) {
                                    coroutineScope.launch { barColors = listOf(solid, accent, bright, text).map { cssColor(it) } }
                                }
                                @JavascriptInterface fun playFromAyah(surahId: Int, categoryId: Int) {
                                    val idx = allVerses.indexOfFirst { it.parentId == surahId && it.categoryId == categoryId }
                                    if (idx != -1) {
                                        coroutineScope.launch {
                                            currentAyahIndex = idx
                                            repeatRemaining = repeatCount
                                            playAyah(idx, includeBismillah = true)
                                        }
                                    }
                                }
                                @JavascriptInterface fun toggleFavorite(surahId: Int, categoryId: Int) {
                                    coroutineScope.launch {
                                        val newState = withContext(Dispatchers.IO) { db.toggleFavorite(surahId, categoryId) }
                                        webView?.evaluateJavascript("setHeartState($surahId, $categoryId, $newState)", null)
                                    }
                                }
                            }, "Android")
                            loadDataWithBaseURL("file://${ctx.filesDir}/", currentHtml, "text/html", "UTF-8", null)
                        }
                    },
                    modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                )

                AnimatedVisibility(
                    visible = barsVisible,
                    modifier = Modifier.align(Alignment.BottomCenter).zIndex(1f),
                    enter = fadeIn() + slideInVertically { it },
                    exit = fadeOut() + slideOutVertically { it }
                ) {
                    Surface(
                        shape = RoundedCornerShape(32.dp),
                        color = solid.copy(alpha = 0.95f),
                        contentColor = ink,
                        border = rim,
                        shadowElevation = 18.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column(Modifier.padding(vertical = 10.dp)) {
                            // پیشرفت آیات صفحه
                            Box(
                                Modifier.fillMaxWidth().padding(horizontal = 28.dp).height(4.dp)
                                    .clip(CircleShape).background(accent.copy(alpha = 0.2f))
                            ) {
                                Box(
                                    Modifier.fillMaxHeight()
                                        .fillMaxWidth(if (allVerses.isEmpty()) 0f else ((currentAyahIndex + 1f) / allVerses.size).coerceIn(0f, 1f))
                                        .background(Brush.horizontalGradient(listOf(accent, bright)))
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                IconButton(onClick = {
                                    if (currentAyahIndex > 0) { currentAyahIndex--; repeatRemaining = repeatCount; playAyah(currentAyahIndex, includeBismillah = true) }
                                }) { Text("\uF049", fontFamily = FontAwesome, fontSize = 28.sp) }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(68.dp)
                                        .scale(pulse)
                                        .shadow(16.dp, CircleShape, ambientColor = accent, spotColor = accent)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(bright, accent)))
                                        .clickable {
                                            if (isPlaying) { mediaPlayer?.pause(); isPlaying = false }
                                            else if (mediaPlayer != null) { mediaPlayer?.start(); isPlaying = true }
                                            else { repeatRemaining = repeatCount; playAyah(currentAyahIndex, includeBismillah = true) }
                                        }
                                ) { Text(if (isPlaying) "\uF04C" else "\uF04B", fontFamily = FontAwesome, fontSize = 28.sp, color = solid) }
                                IconButton(onClick = {
                                    if (currentAyahIndex < allVerses.size - 1) { currentAyahIndex++; repeatRemaining = repeatCount; playAyah(currentAyahIndex, includeBismillah = true) }
                                }) { Text("\uF050", fontFamily = FontAwesome, fontSize = 28.sp) }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                                var speedExpanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { speedExpanded = true }) { Text("${playbackSpeed}x") }
                                    DropdownMenu(expanded = speedExpanded, onDismissRequest = { speedExpanded = false }) {
                                        listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { s ->
                                            DropdownMenuItem(text = { Text("${s}x") }, onClick = { playbackSpeed = s; speedExpanded = false })
                                        }
                                    }
                                }
                                IconButton(onClick = { repeatCount = (repeatCount + 1) % 8 }) {
                                    Text(if (repeatCount == 0) "\uF021" else repeatCount.toString(),
                                        fontFamily = if (repeatCount == 0) FontAwesome else NoorLotus,
                                        fontSize = 22.sp,
                                        color = if (repeatCount > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
                                }
                                var qariExpanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { qariExpanded = true }) {
                                        Text(qariList.find { it.first == selectedQari }?.second ?: selectedQari)
                                    }
                                    DropdownMenu(expanded = qariExpanded, onDismissRequest = { qariExpanded = false }) {
                                        qariList.forEach { (code, name) ->
                                            DropdownMenuItem(text = { Text(name) }, onClick = { selectedQari = code; qariExpanded = false })
                                        }
                                    }
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                                IconButton(onClick = { translationVisible = !translationVisible }) {
                                    Text(if (translationVisible) "\uF06E" else "\uF070", fontFamily = FontAwesome, fontSize = 20.sp)
                                }
                                var quranFontExpanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { quranFontExpanded = true }) { Text("ق:$quranFontFamily", style = MaterialTheme.typography.labelSmall) }
                                    DropdownMenu(expanded = quranFontExpanded, onDismissRequest = { quranFontExpanded = false }) {
                                        listOf("NoorZar", "Scheherazade", "Amiri", "Taha").forEach { font ->
                                            DropdownMenuItem(text = { Text(font) }, onClick = { quranFontFamily = font; quranFontExpanded = false })
                                        }
                                    }
                                }
                                var translationFontExpanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { translationFontExpanded = true }) { Text("ت:$translationFontFamily", style = MaterialTheme.typography.labelSmall) }
                                    DropdownMenu(expanded = translationFontExpanded, onDismissRequest = { translationFontExpanded = false }) {
                                        listOf("NoorLotus", "NoorZar", "Taha").forEach { font ->
                                            DropdownMenuItem(text = { Text(font) }, onClick = { translationFontFamily = font; translationFontExpanded = false })
                                        }
                                    }
                                }
                                var quranSizeExpanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { quranSizeExpanded = true }) { Text("${quranFontSize}px", style = MaterialTheme.typography.labelSmall) }
                                    DropdownMenu(expanded = quranSizeExpanded, onDismissRequest = { quranSizeExpanded = false }) {
                                        fontSizeOptions.forEach { size ->
                                            DropdownMenuItem(text = { Text("$size") }, onClick = { quranFontSize = size; quranSizeExpanded = false })
                                        }
                                    }
                                }
                                var translationSizeExpanded by remember { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { translationSizeExpanded = true }) { Text("${translationFontSize}px", style = MaterialTheme.typography.labelSmall) }
                                    DropdownMenu(expanded = translationSizeExpanded, onDismissRequest = { translationSizeExpanded = false }) {
                                        fontSizeOptions.forEach { size ->
                                            DropdownMenuItem(text = { Text("$size") }, onClick = { translationFontSize = size; translationSizeExpanded = false })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        }
    }
    }
}
