package com.diaozhatian.floatapp

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import android.webkit.WebView
import android.webkit.WebViewClient
import android.os.Handler
import android.os.Looper
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var roomInput: EditText
    private lateinit var statusPill: TextView
    private lateinit var permissionHint: TextView
    private lateinit var startBtn: Button
    private lateinit var alphaSeek: SeekBar
    private lateinit var alphaValue: TextView
    private lateinit var scaleSeek: SeekBar
    private lateinit var scaleValue: TextView
    private lateinit var previewWeb: WebView
    private lateinit var effectivePill: TextView
    private var roomEffective = false
    private val handler = Handler(Looper.getMainLooper())

    private val overlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshState()
        if (Settings.canDrawOverlays(this)) startFloatService()
        else Toast.makeText(this, "未授予悬浮窗权限", Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(color: String, radiusDp: Int, strokeColor: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(color))
            if (strokeColor != null) setStroke(dp(1), Color.parseColor(strokeColor))
        }
    }

    private fun label(text: String, size: Float, color: String, bold: Boolean = false): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.parseColor(color))
            if (bold) setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 高级配色设置页：暖米白底、深墨绿、金色点缀、白卡片
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F3EFE6"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        scroll.addView(root)

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        titleRow.addView(label("吊炸天", 29f, "#18201C", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        titleRow.addView(label("FLOAT", 11f, "#B08D57", bold = true).apply {
        })
        root.addView(titleRow)
        root.addView(label("悬浮地图", 13f, "#7A837C").apply {
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(4); bottomMargin = dp(16)
            }
        })


        // 效果预览：占界面约三分之一，装的是网站本身，生效后才能开启悬浮窗
        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#FFFEFA", 20, "#E8DFC9")
            setPadding(dp(14), dp(14), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        root.addView(previewCard)
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        previewRow.addView(label("效果预览", 16f, "#18201C", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        effectivePill = label("未生效", 13f, "#8A6D35").apply {
            background = roundedBg("#F1E7D2", 24, "#E3D3AC")
            setPadding(dp(11), dp(4), dp(11), dp(4))
        }
        previewRow.addView(effectivePill)
        previewCard.addView(previewRow)
        val previewSize = (resources.displayMetrics.widthPixels * 0.58).toInt()
        previewWeb = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#EEF2EC"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url == null || url == "about:blank") return
                    // App 点“进入房间”同步点网站的“提交”，多试几次确保连上
                    for (delay in longArrayOf(0, 1000, 2500, 5000)) {
                        handler.postDelayed({
                            FloatService.roomAutofillJs(this@MainActivity)?.let { js ->
                                view?.evaluateJavascript(js, null)
                            }
                        }, delay)
                    }
                    // 预览只显示地图方块，下面“请输入房间号”那段去掉；
                    // 点 App“进入房间”已经同步自动填号点网站“提交”
                    // 预览只显示方块地图，反复隔离确保下面房间号那段不出现
                    listOf(800L, 1800L, 3200L, 5500L).forEach { delay ->
                        handler.postDelayed({
                            view?.evaluateJavascript(FloatService.isolateMapJs(100, 100), null)
                        }, delay)
                    }
                    checkEffective(0)
                }
            }
            layoutParams = LinearLayout.LayoutParams(previewSize, previewSize).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10)
            }
        }
        previewCard.addView(previewWeb)
        previewCard.addView(label("显示“已生效”后才能开启悬浮窗", 13f, "#7A837C").apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#FFFEFA", 20, "#E8DFC9")
            setPadding(dp(16), dp(18), dp(16), dp(10))
        }
        root.addView(card)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusPill = label("已停止", 13f, "#8A6D35").apply {
            background = roundedBg("#F1E7D2", 24, "#E3D3AC")
            setPadding(dp(12), dp(5), dp(12), dp(5))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(12)
            }
        }
        statusRow.addView(statusPill)
        statusRow.addView(label("悬浮窗服务", 19f, "#18201C", bold = true))
        card.addView(statusRow)

        val permRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(20)
            }
        }
        val permTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        permTexts.addView(label("显示在其他应用上层", 16f, "#18201C"))
        permissionHint = label("需要授予悬浮窗权限", 13f, "#A06A4F").apply {
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        }
        permTexts.addView(permissionHint)
        permRow.addView(permTexts)
        permRow.addView(label("设置", 15f, "#123B33", bold = true).apply {
            setPadding(dp(8), dp(2), dp(4), dp(8))
            setOnClickListener {
                overlayLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
        })
        card.addView(permRow)

        // 方块透明度 20%-100%
        val alphaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(22)
            }
        }
        alphaRow.addView(label("方块透明度", 16f, "#18201C").apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        alphaValue = label("${FloatService.getContentAlpha(this)}%", 15f, "#123B33", bold = true)
        alphaRow.addView(alphaValue)
        card.addView(alphaRow)
        alphaSeek = SeekBar(this).apply {
            this.max = 80
            this.progress = FloatService.getContentAlpha(this@MainActivity) - 20
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val alpha = (p + 20).coerceIn(20, 100)
                    FloatService.saveContentAlpha(this@MainActivity, alpha)
                    alphaValue.text = "$alpha%"
                    FloatService.instance?.applyContentSettings()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        card.addView(alphaSeek)

        // 方块大小 10%-100%，整个画面等比例放大缩小
        val scaleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
        }
        scaleRow.addView(label("方块大小", 16f, "#18201C").apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        scaleValue = label("${FloatService.getContentScale(this)}%", 15f, "#123B33", bold = true)
        scaleRow.addView(scaleValue)
        card.addView(scaleRow)
        scaleSeek = SeekBar(this).apply {
            this.max = 90
            this.progress = FloatService.getContentScale(this@MainActivity) - 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val scale = (p + 10).coerceIn(10, 100)
                    FloatService.saveContentScale(this@MainActivity, scale)
                    scaleValue.text = "$scale%"
                    updatePreviewSize(scale)
                    FloatService.instance?.applyContentSettings()
                    FloatService.instance?.updateCornerButtonPosition()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        card.addView(scaleSeek)
        card.addView(label("也可以拉方块右下角调大小，整个画面等比例缩放", 13f, "#7A837C").apply {
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(2); bottomMargin = dp(12)
            }
        })

        val roomCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#FFFEFA", 20, "#E8DFC9")
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
        }
        root.addView(roomCard)
        roomCard.addView(label("房间号", 16f, "#18201C").apply {
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        })
        val roomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        roomInput = EditText(this).apply {
            hint = "输入房间号"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(FloatService.getRoom(this@MainActivity))
            background = roundedBg("#FFFDF8", 12, "#DDD5C6")
            setTextColor(Color.parseColor("#18201C"))
            setHintTextColor(Color.parseColor("#9AA39C"))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        roomRow.addView(roomInput)
        roomRow.addView(Button(this).apply {
            text = "进入房间"
            background = roundedBg("#EEF2EC", 12, "#C9D4CC")
            setTextColor(Color.parseColor("#123B33"))
            setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            setOnClickListener {
                val room = roomInput.text.toString().trim()
                if (room.isEmpty()) {
                    Toast.makeText(this@MainActivity, "先输入房间号", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                FloatService.saveRoom(this@MainActivity, room)
                Toast.makeText(this@MainActivity, "已进入房间 $room", Toast.LENGTH_SHORT).show()
                if (FloatService.instance != null) {
                    FloatService.instance?.reloadRoom()
                    moveTaskToBack(true)
                } else if (roomInput.text.toString().trim().isEmpty()) {
                    Toast.makeText(this@MainActivity, "先输入房间号，再开启悬浮窗", Toast.LENGTH_SHORT).show()
                    roomInput.requestFocus()
                } else {
                    requestOverlayAndStart()
                }
            }
        })
        roomCard.addView(roomRow)

        startBtn = Button(this).apply {
            text = "开启悬浮窗"
            background = roundedBg("#123B33", 28)
            setTextColor(Color.parseColor("#F3EAD8"))
            textSize = 16f
            setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setPadding(dp(28), dp(14), dp(28), dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(16)
            }
            setOnClickListener {
                if (FloatService.instance != null) {
                    stopService(Intent(this@MainActivity, FloatService::class.java))
                    Toast.makeText(this@MainActivity, "悬浮窗已关闭", Toast.LENGTH_SHORT).show()
                    refreshState()
                } else if (roomInput.text.toString().trim().isEmpty()) {
                    Toast.makeText(this@MainActivity, "先输入房间号，再开启悬浮窗", Toast.LENGTH_SHORT).show()
                    roomInput.requestFocus()
                } else {
                    requestOverlayAndStart()
                }
            }
        }
        roomCard.addView(startBtn)

        setContentView(scroll)
    }

    private fun refreshState() {
        if (!::statusPill.isInitialized) return
        val running = FloatService.instance != null
        statusPill.text = if (running) "运行中" else "已停止"
        startBtn.text = if (running) "关闭悬浮窗" else "开启悬浮窗"
        startBtn.isEnabled = running || roomEffective
        startBtn.background = roundedBg(if (running || roomEffective) "#123B33" else "#B9C0BA", 28)
        if (Settings.canDrawOverlays(this)) {
            permissionHint.text = "已授予悬浮窗权限"
            permissionHint.setTextColor(Color.parseColor("#4E7A67"))
        } else {
            permissionHint.text = "需要授予悬浮窗权限"
            permissionHint.setTextColor(Color.parseColor("#A06A4F"))
        }
        alphaSeek.progress = FloatService.getContentAlpha(this) - 20
        alphaValue.text = "${FloatService.getContentAlpha(this)}%"
        scaleSeek.progress = FloatService.getContentScale(this) - 10
        scaleValue.text = "${FloatService.getContentScale(this)}%"
    }

    override fun onResume() {
        super.onResume()
        FloatService.isAppForeground = true
        FloatService.instance?.onAppForeground()
        if (!roomEffective && FloatService.getRoom(this).isNotEmpty() &&
            (previewWeb.url == null || previewWeb.url == "about:blank")) {
            loadPreview()
        }
        refreshState()
    }

    override fun onPause() {
        super.onPause()
        FloatService.isAppForeground = false
        FloatService.instance?.onAppBackground()
    }


    // 接入网站后的预览画面也能调节大小：跟方块大小滑条同步，等比例缩放
    private fun updatePreviewSize(scale: Int) {
        if (!::previewWeb.isInitialized) return
        val size = (resources.displayMetrics.widthPixels *
            (0.15f + 0.43f * scale / 100f)).toInt()
        previewWeb.layoutParams = LinearLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(10)
        }
    }

    private fun loadPreview() {
        roomEffective = false
        effectivePill.text = "生效中"
        refreshState()
        previewWeb.loadUrl(FloatService.roomUrl(this))
    }

    private fun checkEffective(tries: Int) {
        if (tries > 20) {
            if (!roomEffective) {
                effectivePill.text = "未生效"
                refreshState()
            }
            return
        }
        previewWeb.evaluateJavascript(
            "(function(){var els=document.querySelectorAll('canvas,img,svg,[id*=map],[class*=map]');" +
                "for(var i=0;i<els.length;i++){var r=els[i].getBoundingClientRect();" +
                "if(r.width>80&&r.height>80)return 'yes';}return 'no';})()"
        ) { result ->
            if (result != null && result.contains("yes")) {
                roomEffective = true
                effectivePill.text = "已生效"
                refreshState()
            } else {
                handler.postDelayed({ checkEffective(tries + 1) }, 800)
            }
        }
    }

    private fun requestOverlayAndStart() {
        if (Settings.canDrawOverlays(this)) startFloatService()
        else overlayLauncher.launch(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun startFloatService() {
        val room = roomInput.text.toString().trim()
        if (room.isEmpty()) {
            Toast.makeText(this, "先输入房间号，再开启悬浮窗", Toast.LENGTH_SHORT).show()
            roomInput.requestFocus()
            return
        }
        if (!roomEffective) {
            Toast.makeText(this, "等效果预览显示已生效后，再开启悬浮窗", Toast.LENGTH_SHORT).show()
            return
        }
        FloatService.saveRoom(this, room)
        ContextCompat.startForegroundService(this, Intent(this, FloatService::class.java))
        previewWeb.loadUrl("about:blank")
        Toast.makeText(this, "悬浮窗已开启，可返回桌面查看", Toast.LENGTH_SHORT).show()
        refreshState()
        moveTaskToBack(true)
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
