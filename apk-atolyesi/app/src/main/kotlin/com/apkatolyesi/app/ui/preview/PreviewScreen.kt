package com.apkatolyesi.app.ui.preview

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.R
import com.apkatolyesi.app.ui.common.ActionIcon
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.MessageEffect
import com.apkatolyesi.app.ui.common.isWideScreen
import com.apkatolyesi.app.util.FileExport
import com.apkatolyesi.app.util.PreviewAssetServer
import com.apkatolyesi.app.util.findActivity
import com.apkatolyesi.core.model.Orientation

/** Projeyi, kurulacak uygulamadaki WebView ayarlarının aynısıyla çalıştırır. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewScreen(onBack: () -> Unit, viewModel: PreviewViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val project by viewModel.project.collectAsStateWithLifecycle()
    val console by viewModel.console.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showConsole by rememberSaveable { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val server = remember { PreviewAssetServer(viewModel.wwwDir) }
    val currentOnBack by rememberUpdatedState(onBack)
    val errorCount = console.count { it.level == ConsoleMessage.MessageLevel.ERROR }

    MessageEffect(viewModel.messages, snackbar)

    // Ekran yönü, tam ekran ve ekranı açık tutma ayarlarını önizleme süresince uygula.
    val config = project
    DisposableEffect(activity, config?.orientation, config?.fullscreen, config?.keepScreenOn) {
        val window = activity?.window
        val previousOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (activity != null && config != null) {
            activity.requestedOrientation = when (Orientation.fromJson(config.orientation)) {
                Orientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                Orientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                Orientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            }
        }
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (config?.fullscreen == true && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = previousOrientation
        }
    }

    // Arka plana geçince oyunu duraklat, öne gelince sürdür.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView) {
        val observer = LifecycleEventObserver { _, event ->
            val view = webView ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    view.evaluateJavascript("window.__apkPause&&window.__apkPause()", null)
                    view.onPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    view.onResume()
                    view.evaluateJavascript("window.__apkResume&&window.__apkResume()", null)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else currentOnBack()
    }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        webView?.let { capture(it, activity, viewModel, toGallery = granted) }
    }

    Scaffold(
        topBar = {
            BackTopBar(
                title = stringResource(R.string.preview_title),
                onBack = onBack,
                actions = {
                    IconButton(onClick = { loadError = null; webView?.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_reload))
                    }
                    ActionIcon(R.drawable.ic_camera, stringResource(R.string.preview_screenshot)) {
                        val view = webView ?: return@ActionIcon
                        if (FileExport.needsLegacyPermission() &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                        ) {
                            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            capture(view, activity, viewModel, toGallery = true)
                        }
                    }
                    IconButton(onClick = { showConsole = !showConsole }) {
                        BadgedBox(badge = { if (errorCount > 0) Badge { Text(errorCount.toString()) } }) {
                            Icon(painterResource(R.drawable.ic_terminal), contentDescription = stringResource(R.string.preview_console))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val wide = isWideScreen()
        val webContent: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                setDatabaseEnabledCompat(this)
                                mediaPlaybackRequiresUserGesture = false
                                setSupportZoom(false)
                                builtInZoomControls = false
                                displayZoomControls = false
                                textZoom = 100
                                allowFileAccess = false
                                allowContentAccess = false
                                cacheMode = WebSettings.LOAD_NO_CACHE
                                loadWithOverviewMode = true
                                useWideViewPort = true
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                                    server.handle(request)

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url
                                    if (url.host == PreviewAssetServer.HOST) return false
                                    try {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    } catch (e: ActivityNotFoundException) {
                                        viewModel.noBrowser()
                                    }
                                    return true
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) loadError = "${error.errorCode}: ${error.description}"
                                }

                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                                    if (request.isForMainFrame) loadError = "HTTP ${errorResponse.statusCode}"
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                                    viewModel.addConsole(consoleMessage)
                                    return true
                                }
                            }
                            keepScreenOn = viewModel.project.value?.keepScreenOn == true
                            loadUrl(PreviewAssetServer.START_URL)
                            webView = this
                        }
                    },
                    onRelease = { view ->
                        view.stopLoading()
                        view.destroy()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                loadError?.let { error ->
                    Column(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.preview_load_error), style = MaterialTheme.typography.titleMedium)
                        Text(error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
                        Button(onClick = { loadError = null; webView?.reload() }) { Text(stringResource(R.string.action_reload)) }
                    }
                }
            }
        }
        LaunchedEffect(config?.keepScreenOn) { webView?.keepScreenOn = config?.keepScreenOn == true }

        if (wide && showConsole) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                webContent(Modifier.weight(0.62f).fillMaxHeight())
                ConsolePanel(console, onClear = viewModel::clearConsole, modifier = Modifier.weight(0.38f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                webContent(Modifier.weight(1f).fillMaxWidth())
                if (showConsole) {
                    ConsolePanel(console, onClear = viewModel::clearConsole, modifier = Modifier.fillMaxWidth().weight(0.6f))
                }
            }
        }
    }
}

private fun capture(view: View, activity: android.app.Activity?, viewModel: PreviewViewModel, toGallery: Boolean) {
    val window = activity?.window
    if (window == null || view.width == 0 || view.height == 0) {
        viewModel.screenshotFailed()
        return
    }
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    val location = IntArray(2)
    view.getLocationInWindow(location)
    val rect = android.graphics.Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
    try {
        PixelCopy.request(window, rect, bitmap, { result ->
            if (result == PixelCopy.SUCCESS) viewModel.saveScreenshot(bitmap, toGallery) else viewModel.screenshotFailed()
        }, Handler(Looper.getMainLooper()))
    } catch (e: IllegalArgumentException) {
        viewModel.screenshotFailed()
    }
}

@Composable
private fun ConsolePanel(lines: List<ConsoleLine>, onClear: () -> Unit, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex) }
    Surface(modifier, tonalElevation = 3.dp) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.preview_console), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text(stringResource(R.string.action_clear)) }
            }
            HorizontalDivider()
            if (lines.isEmpty()) {
                Text(
                    stringResource(R.string.preview_console_empty),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(lines) { line ->
                    val color = when (line.level) {
                        ConsoleMessage.MessageLevel.ERROR -> MaterialTheme.colorScheme.error
                        ConsoleMessage.MessageLevel.WARNING -> Color(0xFFE65100)
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Text(
                        text = buildString {
                            append(line.message)
                            if (line.source.isNotEmpty()) append("  (").append(line.source).append(':').append(line.line).append(')')
                        },
                        color = color,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun setDatabaseEnabledCompat(settings: WebSettings) {
    settings.databaseEnabled = true
}
