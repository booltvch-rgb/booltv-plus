package com.bool.iptv

import android.graphics.Color
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Render the broadcaster's own page and player without modifying its ads, DRM, or authorization. */
@Composable
internal fun OfficialVodScreen(vm: AppVm, page: String) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var frame by remember { mutableStateOf<FrameLayout?>(null) }
    var custom by remember { mutableStateOf<View?>(null) }
    var callback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val owner = LocalLifecycleOwner.current
    fun closeFullscreen() {
        custom?.let { frame?.removeView(it) }
        custom = null
        browser?.visibility = View.VISIBLE
        callback?.onCustomViewHidden(); callback = null
    }
    BackHandler {
        if (custom != null) closeFullscreen() else vm.closeOfficialVod()
    }
    DisposableEffect(owner,page) {
        val observer = LifecycleEventObserver { _,event ->
            if (event == Lifecycle.Event.ON_RESUME) browser?.onResume()
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) browser?.onPause()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            closeFullscreen()
            browser?.let { it.stopLoading(); frame?.removeView(it); it.destroy() }
            browser = null; frame = null
        }
    }
    Column(Modifier.fillMaxSize().background(ComposeColor.Black).safeDrawingPadding()) {
        if (custom == null) Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Pill(tr("חזרה","Back")) { vm.closeOfficialVod() }
            Text(tr("הנגן הרשמי · בחרו פרק באתר במידת הצורך", "Official player · select the episode if needed"))
        }
        AndroidView(modifier=Modifier.weight(1f).fillMaxWidth(), factory={ ctx ->
            FrameLayout(ctx).apply {
                setBackgroundColor(Color.BLACK); frame=this
                val w=WebView(ctx); browser=w
                addView(w,FrameLayout.LayoutParams(-1,-1))
                w.settings.javaScriptEnabled=true
                w.settings.domStorageEnabled=true
                w.settings.allowFileAccess=false
                w.settings.allowContentAccess=false
                w.settings.mediaPlaybackRequiresUserGesture=true
                w.settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                w.webViewClient=object:WebViewClient(){
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame && !PlusCatalog.broadcasterPage(request.url.toString())
                }
                w.webChromeClient=object:WebChromeClient(){
                    override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                        if (custom!=null) { cb.onCustomViewHidden(); return }
                        custom=view; callback=cb; w.visibility=View.GONE
                        this@apply.addView(view,FrameLayout.LayoutParams(-1,-1))
                    }
                    override fun onHideCustomView() { closeFullscreen() }
                }
                w.isFocusable=true; w.isFocusableInTouchMode=true
                w.loadUrl(page); w.requestFocus()
            }
        })
    }
}
