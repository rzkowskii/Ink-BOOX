package com.neonboox.ink.docs

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Isolated WebView block for user-activated interactive HTML/SVG artifacts.
 * - Never used as the primary handwriting surface.
 * - File access, content access, universal access, and JS bridges are disabled.
 * - Blocks navigation and provides a static source fallback before activation.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArtifactSandboxView(
    htmlContent: String,
    staticFallbackSummary: String,
    modifier: Modifier = Modifier,
) {
    var activated by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF222222))
            .padding(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (activated) "Interactive Artifact (Sandboxed)" else "Artifact Preview (Static)",
                color = Color(0xFF111111)
            )
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { activated = !activated }) {
                Text(if (activated) "Close Interactive" else "Run Sandboxed")
            }
        }
        Spacer(Modifier.height(8.dp))
        if (!activated) {
            Text(text = staticFallbackSummary, color = Color(0xFF333333))
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.domStorageEnabled = false
                        settings.databaseEnabled = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                // Block external navigation from sandboxed artifacts
                                return true
                            }
                        }
                        loadDataWithBaseURL("https://sandbox.invalid/", htmlContent, "text/html", "UTF-8", null)
                    }
                }
            )
        }
    }
}
