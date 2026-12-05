package com.music.bitchord.auth

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.sources.LosslessAutoVerify
import com.music.bitchord.data.sources.lossless.LosslessProvider
import kotlinx.coroutines.delay

/** How long the check may try without a person before it is shown. */
private const val SILENT_MS = 12_000L
private const val TAG = "BitChord"

/**
 * KO: runs the check [LosslessAutoVerify] has queued, wherever the app is: first
 * without a page ([SilentLosslessVerify]), then [LosslessVerifyDialog] when the
 * captcha needs a person.
 */
@Composable
fun LosslessAutoVerifyHost() {
    val pending by LosslessAutoVerify.pending.collectAsStateWithLifecycle()
    val provider = pending.firstOrNull() ?: return
    key(provider) {
        var needsPerson by remember { mutableStateOf(false) }
        val done = { LosslessAutoVerify.finished(provider) }
        if (needsPerson) {
            LosslessVerifyDialog(provider, done)
        } else {
            SilentLosslessVerify(provider, onDone = done, onNeedsPerson = { needsPerson = true })
        }
    }
}

/** A WebView that is there for the page to run in, never to be seen or touched. */
private class UnseenWebView(context: Context) : WebView(context) {
    init {
        alpha = 0f
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    // Touches go to the app underneath.
    override fun dispatchTouchEvent(event: MotionEvent) = false
}

/**
 * [provider]'s check without a page: the broker may grant a session outright, or its
 * challenge may pass by itself in an unseen, screen-sized WebView. [onNeedsPerson]
 * after [SILENT_MS]; [onDone] once it passed, failed, or the app went to the background
 * (it is asked again the next time the app opens).
 */
@Composable
private fun SilentLosslessVerify(provider: LosslessProvider, onDone: () -> Unit, onNeedsPerson: () -> Unit) {
    val context = LocalContext.current
    val root = LocalView.current.rootView as? ViewGroup
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf<String?>(null) }
    var exchanging by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        TrackLog.d(TAG, "Auto verify ${provider.label}: stopped, app in the background")
        onDone()
    }

    LaunchedEffect(provider) {
        runCatching { provider.session.verificationUrl() }
            .onSuccess {
                if (it.isNotEmpty()) {
                    url = it
                } else {
                    TrackLog.d(TAG, "Auto verify ${provider.label}: granted outright")
                    Toast.makeText(context, context.getString(R.string.lossless_verified_toast, provider.label), Toast.LENGTH_SHORT).show()
                    onDone()
                }
            }
            .onFailure {
                TrackLog.d(TAG, "Auto verify ${provider.label}: bootstrap failed")
                toastVerifyFailed(context, provider, it.message)
                onDone()
            }
    }

    val current = url ?: return
    if (root == null) {
        LaunchedEffect(Unit) { onNeedsPerson() }
        return
    }
    DisposableEffect(current) {
        val view = UnseenWebView(context).loadVerification(current) { grant ->
            TrackLog.d(TAG, "Auto verify ${provider.label}: passed without a person")
            exchanging = true
            scope.exchangeGrant(context, provider, grant, onDone)
        }
        root.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        onDispose {
            root.removeView(view)
            view.destroy()
        }
    }
    LaunchedEffect(current) {
        delay(SILENT_MS)
        if (!exchanging) {
            TrackLog.d(TAG, "Auto verify ${provider.label}: needs a person")
            onNeedsPerson()
        }
    }
}
