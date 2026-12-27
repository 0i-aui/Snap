package com.example

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.ui.PulseMediaApp
import com.example.ui.viewmodel.PulseMediaViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: PulseMediaViewModel by viewModels()
    private var isInPipMode by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)

        setContent {
            PulseMediaApp(
                viewModel = viewModel,
                isInPipMode = isInPipMode,
                onEnterPip = ::triggerPipMode,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.checkClipboardForUrl()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (viewModel.activeVideo.value != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            triggerPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }

    private fun triggerPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        val inspectUrl = intent?.getStringExtra(EXTRA_INSPECT_URL)
        if (!inspectUrl.isNullOrBlank()) {
            viewModel.handleIncomingShareText(inspectUrl)
            intent.removeExtra(EXTRA_INSPECT_URL)
        }
    }

    companion object {
        const val EXTRA_INSPECT_URL = "com.example.EXTRA_INSPECT_URL"
    }
}
