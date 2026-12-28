package com.snap.downloader.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.snap.downloader.i18n.Strings

/**
 * In-app browser. The floating button appears when the loaded page actually contains a
 * playable video (a <video> element or an og:video style meta tag); the toolbar button is the
 * manual fallback for pages that hide their media behind scripts.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    strings: Strings,
    startUrl: String,
    onClose: () -> Unit,
    onDownload: (String) -> Unit
) {
    var currentUrl by remember { mutableStateOf(startUrl) }
    var addressBar by remember { mutableStateOf(startUrl) }
    var progress by remember { mutableStateOf(0) }
    var canDownload by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onClose()
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = strings.cancel)
            }
            OutlinedTextField(
                value = addressBar,
                onValueChange = { addressBar = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = RoundedCornerShape(14.dp)
            )
            IconButton(onClick = { webView?.reload() }) {
                Icon(Icons.Filled.Refresh, contentDescription = strings.refresh)
            }
            IconButton(onClick = { onDownload(currentUrl) }) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = strings.download)
            }
        }
        if (progress in 1..99) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                url?.let {
                                    currentUrl = it
                                    addressBar = it
                                }
                                canDownload = false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                url?.let {
                                    currentUrl = it
                                    addressBar = it
                                }
                                view?.let { detectMedia(it) { found -> canDownload = found } }
                            }
                        }
                        loadUrl(startUrl)
                        webView = this
                    }
                }
            )
            if (canDownload) {
                ExtendedFloatingActionButton(
                    onClick = { onDownload(currentUrl) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(20.dp),
                    icon = { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null) },
                    text = { Text(strings.download) }
                )
            }
        }
    }
}

private fun detectMedia(view: WebView, onResult: (Boolean) -> Unit) {
    val script = """
        (function() {
          var video = document.querySelector('video');
          var meta = document.querySelector('meta[property="og:video"],meta[property="og:video:url"],meta[property="og:video:secure_url"],meta[name="twitter:player:stream"]');
          var embed = document.querySelector('iframe[src*="youtube"],iframe[src*="vimeo"],iframe[src*="dailymotion"]');
          return (video || meta || embed) ? '1' : '0';
        })()
    """.trimIndent()
    runCatching {
        view.evaluateJavascript(script) { result -> onResult(result?.contains("1") == true) }
    }
}
