package com.diaozhatian.floatapp

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var roomInput: EditText
    private var retryCount = 0

    private val overlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) startFloatService()
        else Toast.makeText(this, "未授予悬浮窗权限", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 苹果透明风主界面：iOS 系统浅灰底，控件都是半透明磨砂白 + 大圆角
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F2F2F7"))
            setPadding(12, 8, 12, 8)
        }

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 4)
            progressDrawable = ContextCompat.getDrawable(this@MainActivity, R.drawable.progress_bar)
        }
        root.addView(progress)

        // 房间号输入条：第一次输完点“进入房间”就记住，下次打开直接进这个房间
        val roomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_glass)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = 10
            }
        }
        roomInput = EditText(this).apply {
            hint = "输入房间号"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(FloatService.getRoom(this@MainActivity))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_glass_input)
            setTextColor(Color.parseColor("#111111"))
            setHintTextColor(Color.parseColor("#8E8E93"))
            setPadding(16, 12, 16, 12)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = 10
            }
        }
        roomBar.addView(roomInput)
        val enterBtn = Button(this).apply {
            text = "进入房间"
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_glass_button)
            setTextColor(Color.parseColor("#007AFF"))
            setPadding(20, 12, 20, 12)
            setOnClickListener {
                val room = roomInput.text.toString().trim()
                if (room.isEmpty()) {
                    Toast.makeText(this@MainActivity, "先输入房间号", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                FloatService.saveRoom(this@MainActivity, room)
                webView.loadUrl(FloatService.roomUrl(this@MainActivity))
                Toast.makeText(this@MainActivity, "已记住房间号 $room", Toast.LENGTH_SHORT).show()
            }
        }
        roomBar.addView(enterBtn)
        root.addView(roomBar)

        // 方块透明度就在打开 App 的主界面里调：拖滑条实时生效并自动保存，
        // 悬浮窗开着的话方块马上跟着变，下次打开直接就是这个透明度
        val alphaBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_glass)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = 10
            }
        }
        val alphaLabel = TextView(this).apply {
            text = "方块透明度"
            setTextColor(Color.parseColor("#333333"))
            textSize = 14f
        }
        alphaBar.addView(alphaLabel)
        val alphaValue = TextView(this).apply {
            text = "${FloatService.getContentAlpha(this@MainActivity)}%"
            setTextColor(Color.parseColor("#333333"))
            textSize = 14f
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        }
        val alphaSeek = SeekBar(this).apply {
            this.max = 70
            this.progress = FloatService.getContentAlpha(this@MainActivity) - 30
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = 10
                marginEnd = 10
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val alpha = (p + 30).coerceIn(30, 100)
                    FloatService.saveContentAlpha(this@MainActivity, alpha)
                    alphaValue.text = "$alpha%"
                    FloatService.instance?.applyContentSettings()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        alphaBar.addView(alphaSeek)
        alphaBar.addView(alphaValue)
        root.addView(alphaBar)

        val frame = FrameLayout(this)

        webView = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setKeepScreenOn(true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    retryCount = 0
                    if (FloatService.ENABLE_WS_WATCHDOG && url?.startsWith("http") == true) {
                        view?.evaluateJavascript(WS_WATCHDOG_JS, null)
                    }
                    FloatService.roomAutofillJs(this@MainActivity)?.let { view?.evaluateJavascript(it, null) }
                }

                override fun onReceivedError(
                    view: WebView?, request: WebResourceRequest?, error: WebResourceError?
                ) {
                    if (request?.isForMainFrame != true) return
                    if (retryCount >= 3) {
                        Toast.makeText(this@MainActivity, "多次加载失败，请检查网络", Toast.LENGTH_LONG).show()
                        return
                    }
                    retryCount++
                    view?.postDelayed({ view.reload() }, 1500)
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(v: WebView?, newProgress: Int) {
                    if (newProgress >= 100) progress.visibility = View.GONE
                    else {
                        progress.visibility = View.VISIBLE
                        progress.progress = newProgress
                    }
                }
            }
        }
        frame.addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val btn = Button(this).apply {
            text = "开启悬浮窗"
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_glass_pill)
            setTextColor(Color.WHITE)
            setPadding(28, 16, 28, 16)
            elevation = 8f
            setOnClickListener { requestOverlayAndStart() }
        }
        val lp = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            marginEnd = 24
            bottomMargin = 64
        }
        frame.addView(btn, lp)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        FloatService.isAppForeground = true
        FloatService.instance?.onAppForeground()
        val u = webView.url
        if (u == null || u == "about:blank") {
            webView.loadUrl(FloatService.roomUrl(this))
        }
    }

    override fun onPause() {
        super.onPause()
        webView.loadUrl("about:blank")
        FloatService.isAppForeground = false
        FloatService.instance?.onAppBackground()
    }

    private fun requestOverlayAndStart() {
        if (Settings.canDrawOverlays(this)) startFloatService()
        else overlayLauncher.launch(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun startFloatService() {
        ContextCompat.startForegroundService(this, Intent(this, FloatService::class.java))
        Toast.makeText(this, "悬浮窗已开启，可返回桌面查看", Toast.LENGTH_SHORT).show()
        moveTaskToBack(true)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val WS_WATCHDOG_JS = """
            (function() {
                if (window.__wsWatchdog) return;
                window.__wsWatchdog = true;
                var NativeWS = window.WebSocket;
                var lastOpen = 0;
                var reloading = false;
                window.WebSocket = function(url, protocols) {
                    var ws = protocols ? new NativeWS(url, protocols) : new NativeWS(url);
                    ws.addEventListener('open', function() { lastOpen = Date.now(); });
                    ws.addEventListener('close', function() {
                        if (reloading) return;
                        setTimeout(function() {
                            if (reloading) return;
                            if (Date.now() - lastOpen < 2000) return;
                            reloading = true;
                            location.reload();
                        }, 1500);
                    });
                    return ws;
                };
                window.WebSocket.prototype = NativeWS.prototype;
                window.WebSocket.CONNECTING = 0;
                window.WebSocket.OPEN = 1;
                window.WebSocket.CLOSING = 2;
                window.WebSocket.CLOSED = 3;
            })();
        """
    }
}
