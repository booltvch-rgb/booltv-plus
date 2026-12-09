package com.bool.iptv

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.ImageLoaderFactory

class BoolApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }

    override fun newImageLoader(): ImageLoader {
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        // טלוויזיות רבות מגיעות עם מעט זיכרון: מטמון תמונות קטן יותר וצבעים חסכוניים
        val small = am.isLowRamDevice || am.memoryClass <= 256
        return ImageLoader.Builder(this)
            .okHttpClient(Net.client)
            .respectCacheHeaders(false)
            .crossfade(!small)
            .allowRgb565(small)
            .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(if (small) 0.12 else 0.2).build() }
            .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(150L * 1024 * 1024).build() }
            .build()
    }
}

class MainActivity : ComponentActivity() {
    private val vm: AppVm by viewModels()
    private var vmReady = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        AppVm.isTv = Diagnostics.isTv(this)
        I18n.init(this)
        I18n.set(Prefs(this).load().appLang)
        val issue = Diagnostics.lastIssue(this)
        Diagnostics.clear()
        if (issue == null) start(autoplay = true)
        else setContent {
            // הדוח מוצג לפני שהאפליקציה והנגן עולים, כדי שתקלה שחוזרת בעלייה לא תעלים אותו
            BoolTheme { CrashReport(issue) { autoplay -> start(autoplay) } }
        }
    }

    private fun start(autoplay: Boolean) {
        AppVm.autoplay = autoplay
        vmReady = true
        vm.exactAlarmUi = {
            if (android.os.Build.VERSION.SDK_INT >= 31) runCatching {
                startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:$packageName")))
            }
        }
        vm.onAppStart()
        Diagnostics.markRunning(true)
        setContent { BoolTheme { App(vm, onExit = ::finish) } }
    }

    override fun onStart() {
        super.onStart()
        if (vmReady) { vm.onAppStart(); Diagnostics.markRunning(true) }
    }

    override fun onStop() {
        if (vmReady) vm.onAppStop()
        Diagnostics.markRunning(false)
        super.onStop()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CrashReport(text: String, onContinue: (autoplay: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val reportFocus = remember { FocusRequester() }
    val reportLabel = tr("שליחת פרטי התקלה", "Send the details")
    Box(
        Modifier.fillMaxSize().background(Color(0xEE060A12)).safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth().fillMaxHeight()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                tr("האפליקציה נסגרה בפעם הקודמת בגלל תקלה", "The app closed last time because of a problem"),
                fontSize = 21.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                tr("שלחו את פרטי התקלה כדי שאפשר יהיה לתקן אותה.", "Send the details so the problem can be fixed."),
                fontSize = 14.sp, lineHeight = 18.sp, color = Muted,
            )
            Box(Modifier.weight(1f).fillMaxWidth().background(Surface1, RoundedCornerShape(8.dp))) {
                Text(
                    text, fontSize = 12.sp, lineHeight = 16.sp, color = Soft,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Pill(reportLabel, primary = true, modifier = Modifier.focusRequester(reportFocus)) {
                    val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "booltv plus crash")
                        .putExtra(Intent.EXTRA_TEXT, text)
                    runCatching { ctx.startActivity(Intent.createChooser(intent, reportLabel)) }
                }
                Pill(tr("המשך בלי ניגון אוטומטי", "Continue without autoplay")) { onContinue(false) }
                Pill(tr("המשך", "Continue")) { onContinue(true) }
            }
        }
    }
    LaunchedEffect(Unit) { reportFocus.requestFocus() }
}
