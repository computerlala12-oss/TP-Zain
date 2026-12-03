package com.example

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    configureAppCheck(this, intent)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    ensureWebViewCacheDirs(applicationContext)

    setContent {
      MyApplicationTheme {
        GameWebViewScreen(onExitApp = { finish() })
      }
    }
  }
}

private const val APP_CHECK_TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

@SuppressLint("ApplySharedPref")
fun configureAppCheck(context: Context, intent: Intent?) {
  try {
    if (FirebaseApp.getApps(context).isEmpty()) {
      FirebaseApp.initializeApp(context)
    }

    if (BuildConfig.DEBUG) {
      val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
      if (!debugToken.isNullOrEmpty()) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
          "$DEBUG_STORE_PREFIX$persistenceKey",
          Context.MODE_PRIVATE,
        )
        prefs.edit()
          .putString(DEBUG_SECRET_KEY, debugToken)
          .commit()
        Log.d(APP_CHECK_TAG, "App Check debug secret configured successfully.")
      } else {
        Log.w(APP_CHECK_TAG, "No debug token found in Intent extra.")
      }

      FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        DebugAppCheckProviderFactory.getInstance(),
      )
      Log.d(APP_CHECK_TAG, "DebugAppCheckProviderFactory installed.")
    } else {
      val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
      if (resId != 0) {
        val siteKey = context.getString(resId)
        if (siteKey.isNotBlank()) {
          FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            RecaptchaAppCheckProviderFactory.getInstance(siteKey),
          )
          Log.d(APP_CHECK_TAG, "RecaptchaAppCheckProviderFactory installed.")
        } else {
          Log.e(APP_CHECK_TAG, "recaptcha_site_key resource string is blank.")
        }
      } else {
        Log.e(APP_CHECK_TAG, "recaptcha_site_key string resource not found in package.")
      }
    }
  } catch (e: Exception) {
    Log.e(APP_CHECK_TAG, "Failed to initialize Firebase App Check", e)
  }
}

private fun ensureWebViewCacheDirs(context: Context) {
  runCatching {
    val cacheRoot = context.cacheDir ?: return
    val subDirs = listOf(
      "WebView/Default/HTTP Cache/Code Cache/wasm",
      "WebView/Default/HTTP Cache/Code Cache/js",
      "WebView/Default/HTTP Cache/Cache_Data",
    )
    for (rel in subDirs) {
      val dir = File(cacheRoot, rel)
      if (dir.exists() && !dir.isDirectory) {
        dir.delete()
      }
      if (!dir.exists()) {
        dir.mkdirs()
      }
    }
  }
}

private class AndroidGameBridge(private val context: Context) {
  private val prefs = context.getSharedPreferences("tp_3d_runner_prefs", Context.MODE_PRIVATE)

  @JavascriptInterface
  fun getItem(key: String): String? {
    return prefs.getString(key, null)
  }

  @JavascriptInterface
  fun setItem(key: String, value: String) {
    prefs.edit().putString(key, value).apply()
  }

  @JavascriptInterface
  fun removeItem(key: String) {
    prefs.edit().remove(key).apply()
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GameWebViewScreen(onExitApp: () -> Unit) {
  val lifecycleOwner = LocalLifecycleOwner.current
  val density = LocalDensity.current
  val safeInsets = WindowInsets.safeDrawing
  val topInsetDp = with(density) { safeInsets.getTop(this).toDp().value }
  val bottomInsetDp = with(density) { safeInsets.getBottom(this).toDp().value }
  val leftInsetDp = with(density) { safeInsets.getLeft(this, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp().value }
  val rightInsetDp = with(density) { safeInsets.getRight(this, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp().value }

  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var pageLoaded by remember { mutableStateOf(false) }
  var loadError by remember { mutableStateOf<String?>(null) }

  fun injectSafeInsets(webView: WebView?) {
    webView?.evaluateJavascript(
      "if (window.setSafeInsets) window.setSafeInsets($topInsetDp, $rightInsetDp, $bottomInsetDp, $leftInsetDp);",
      null,
    )
  }

  LaunchedEffect(pageLoaded, topInsetDp, bottomInsetDp, leftInsetDp, rightInsetDp) {
    if (pageLoaded) {
      injectSafeInsets(webViewRef)
    }
  }

  DisposableEffect(lifecycleOwner, webViewRef) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_PAUSE -> {
          webViewRef?.evaluateJavascript("if (window.onAndroidPause) window.onAndroidPause();", null)
          webViewRef?.onPause()
        }
        Lifecycle.Event.ON_RESUME -> {
          webViewRef?.onResume()
          webViewRef?.evaluateJavascript("if (window.onAndroidResume) window.onAndroidResume();", null)
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  BackHandler {
    val wv = webViewRef
    if (wv != null && pageLoaded) {
      wv.evaluateJavascript("if (window.handleAndroidBack) { window.handleAndroidBack(); } else { false; }") { result ->
        if (result == "false" || result == "null") {
          onExitApp()
        }
      }
    } else {
      onExitApp()
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(androidx.compose.ui.graphics.Color(0xFF070B19)),
  ) {
    AndroidView(
      modifier = Modifier
        .fillMaxSize()
        .testTag("game_webview"),
      factory = { ctx ->
        ensureWebViewCacheDirs(ctx.applicationContext)
        WebView(ctx).apply {
          setBackgroundColor(Color.parseColor("#070B19"))
          setLayerType(View.LAYER_TYPE_HARDWARE, null)
          overScrollMode = View.OVER_SCROLL_NEVER
          isVerticalScrollBarEnabled = false
          isHorizontalScrollBarEnabled = false
          isHapticFeedbackEnabled = true

          settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
          }

          addJavascriptInterface(AndroidGameBridge(ctx), "AndroidStorage")

          webChromeClient = WebChromeClient()
          webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
              super.onPageFinished(view, url)
              pageLoaded = true
              injectSafeInsets(view)
            }

            override fun onReceivedError(
              view: WebView?,
              request: WebResourceRequest?,
              error: WebResourceError?,
            ) {
              super.onReceivedError(view, request, error)
              if (request?.isForMainFrame == true) {
                loadError = error?.description?.toString() ?: "Failed to load game."
              }
            }
          }

          loadUrl("file:///android_asset/index.html")
          webViewRef = this
        }
      },
      onRelease = { webView ->
        webView.destroy()
      },
    )

    if (loadError != null) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .background(androidx.compose.ui.graphics.Color(0xFF070B19))
          .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text(
          text = stringResource(R.string.app_name),
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Bold,
          color = androidx.compose.ui.graphics.Color(0xFF00D4FF),
        )
        Text(
          text = loadError ?: "",
          style = MaterialTheme.typography.bodyMedium,
          color = androidx.compose.ui.graphics.Color.White,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
        )
        Button(
          onClick = {
            loadError = null
            webViewRef?.reload()
          },
          colors = ButtonDefaults.buttonColors(
            containerColor = androidx.compose.ui.graphics.Color(0xFFFF6B00),
          ),
          modifier = Modifier.testTag("retry_load_button"),
        ) {
          Text("Retry")
        }
      }
    }
  }
}
