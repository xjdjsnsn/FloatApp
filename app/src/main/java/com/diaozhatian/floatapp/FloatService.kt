package com.diaozhatian.floatapp

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatService : Service() {

    companion object {
        const val URL = "http://43.248.185.111:9465/"
        const val BASE_URL = "http://43.248.185.111:9465/"
        const val ENABLE_WS_WATCHDOG = true

        // 房间号：存在 SharedPreferences 里，App 重启、悬浮窗都共用同一个
        private const val PREFS_NAME = "float_app_prefs"
        private const val KEY_ROOM = "room_no"
        // 悬浮窗里面的内容设置：大小 10%-100%，透明度 30%-100%，重启也记住
        private const val KEY_CONTENT_SCALE = "content_scale"
        private const val KEY_CONTENT_ALPHA = "content_alpha"

        fun getContentScale(context: Context): Int {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_CONTENT_SCALE, 100).coerceIn(10, 100)
        }

        fun saveContentScale(context: Context, scale: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_CONTENT_SCALE, scale.coerceIn(10, 100)).apply()
        }

        fun getContentAlpha(context: Context): Int {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_CONTENT_ALPHA, 100).coerceIn(30, 100)
        }

        fun saveContentAlpha(context: Context, alpha: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_CONTENT_ALPHA, alpha.coerceIn(30, 100)).apply()
        }

        fun getRoom(context: Context): String {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ROOM, "")?.trim().orEmpty()
        }

        fun saveRoom(context: Context, room: String) {
            val clean = room.trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_ROOM, clean).apply()
        }

        // 有房间号就带 ?room=xxx 打开，没填就打开首页让用户在网页里输
        fun roomUrl(context: Context): String {
            val room = getRoom(context)
            return if (room.isEmpty()) BASE_URL
            else BASE_URL + "?room=" + Uri.encode(room)
        }

        // 兜底：如果网站不支持 ?room= 参数、还是在网页里要输，
        // 页面加载完自动把保存的房间号填进输入框并点进入/加入
        fun roomAutofillJs(context: Context): String? {
            val room = getRoom(context).replace("'", "").replace("\\", "")
            if (room.isEmpty()) return null
            return "(function(room){try{" +
                "var inputs=document.querySelectorAll('input');" +
                "for(var i=0;i<inputs.length;i++){" +
                "var el=inputs[i];" +
                "var hay=((el.id||'')+' '+(el.name||'')+' '+(el.placeholder||'')+' '+(el.type||'')).toLowerCase();" +
                "if(hay.indexOf('room')>=0||hay.indexOf('房间')>=0||el.type==='number'||(inputs.length===1&&(el.type==='text'||el.type==='')) ){" +
                "if(el.value===room) return;" +
                "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;" +
                "setter.call(el,room);" +
                "el.dispatchEvent(new Event('input',{bubbles:true}));" +
                "el.dispatchEvent(new Event('change',{bubbles:true}));" +
                "setTimeout(function(){var btns=document.querySelectorAll('button');" +
                "for(var j=0;j<btns.length;j++){var t=btns[j].innerText||btns[j].textContent||'';" +
                "if(/进入|加入|开始|连接|确定|join|enter|start|connect/i.test(t)){btns[j].click();break;}}},300);" +
                "break;}} }catch(e){} })('$room');"
        }
        @Volatile var isAppForeground = false
        var instance: FloatService? = null

        private const val CHANNEL_ID = "float_service"
        private const val NOTIFY_ID = 1001
        private const val LONG_PRESS_MS = 450L
        private const val BALL_SIZE_DP = 56
        private const val MIN_PANEL_W_DP = 220
        private const val MIN_PANEL_H_DP = 260
        private const val CORNER_TL = 0
        private const val CORNER_TR = 1
        private const val CORNER_BL = 2
        private const val CORNER_BR = 3
    }

    private lateinit var wm: WindowManager
    private var ballView: View? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var lastBallX = 0
    private var lastBallY = 300
    private var snapAnimator: ValueAnimator? = null

    private var lastClickTime = 0L
    private var pendingClick: Runnable? = null

    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var webView: WebView? = null
    private var progressBar: ProgressBar? = null
    private var retryCount = 0
    private var webViewNeedsReload = false
    private var webContainer: FrameLayout? = null

    private var isMaximized = false
    private var savedPanelBounds: Rect? = null
    private var panelAnimator: ValueAnimator? = null

    private var menuMask: View? = null
    private var menuView: View? = null

    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundSafe()
        if (!isAppForeground) showBall()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        snapAnimator?.cancel(); panelAnimator?.cancel()
        handler.removeCallbacksAndMessages(null)
        pendingClick = null
        hideMenu()
        ballView?.let { runCatching { wm.removeView(it) } }
        panelView?.let { runCatching { wm.removeView(it) } }
        webView?.apply { stopLoading(); destroy() }
        webView = null; ballView = null; panelView = null; progressBar = null
    }

    fun onAppForeground() {
        panelView?.let { if (it.parent != null) runCatching { wm.removeView(it) } }
        ballView?.let { runCatching { wm.removeView(it) } }
        ballView = null
        hideMenu()
        webView?.let {
            if (it.url != "about:blank") it.loadUrl("about:blank")
        }
        webViewNeedsReload = true
    }

    fun onAppBackground() {
        if (ballView == null && panelView?.parent == null && !isAppForeground) {
            showBall()
        }
    }

    private fun startForegroundSafe() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFY_ID, n)
        }
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "悬浮窗服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("悬浮窗运行中")
            .setContentText("单击展开 / 双击刷新 / 长按菜单")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
    }

    private fun showBall() {
        if (ballView != null || isAppForeground) return
        val dm = resources.displayMetrics
        val safeX = lastBallX.coerceIn(0, (dm.widthPixels - dp(BALL_SIZE_DP)).coerceAtLeast(0))
        val safeY = lastBallY.coerceIn(0, (dm.heightPixels - dp(BALL_SIZE_DP)).coerceAtLeast(0))

        val view = LayoutInflater.from(this).inflate(R.layout.float_ball, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = safeX; y = safeY
        }
        view.setOnTouchListener(BallTouchListener(view, params))
        wm.addView(view, params)
        ballView = view
        ballParams = params
    }

    private fun expand() {
        if (isAppForeground) return
        snapAnimator?.cancel()
        ballView?.let { runCatching { wm.removeView(it) } }
        ballView = null

        val dm = resources.displayMetrics
        val top = statusBarHeight()
        val bottom = dm.heightPixels - navBarHeight()
        val availH = (bottom - top).coerceAtLeast(dp(MIN_PANEL_H_DP))

        if (panelParams == null) {
            val w = (dm.widthPixels * 0.85).toInt()
            val h = (availH * 0.75).toInt().coerceAtLeast(dp(MIN_PANEL_H_DP))
            panelParams = WindowManager.LayoutParams(
                w, h, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (dm.widthPixels - w) / 2
                y = top + (availH - h) / 2
            }
        }
        if (panelView == null) panelView = createPanel(panelParams!!)
        if (panelView?.parent == null) {
            wm.addView(panelView, panelParams)
            if (webViewNeedsReload) {
                webView?.loadUrl(roomUrl(this))
                webViewNeedsReload = false
            }
        }
    }

    // 只调悬浮窗里面的网页内容，不动外面窗口本身的大小和位置
    // 大小：文字缩放 + 页面整体 zoom，10%-100%；透明度：WebView 整体 alpha，30%-100%
    private fun applyContentSettings() {
        val wv = webView ?: return
        val scale = getContentScale(this)
        val alpha = getContentAlpha(this)
        wv.settings.textZoom = scale
        wv.alpha = alpha / 100f
        // 半透明时把里面那层白底也去掉，不然透过去还是白的；不透明时恢复白底
        if (alpha < 100) {
            wv.setBackgroundColor(Color.TRANSPARENT)
            webContainer?.setBackgroundColor(Color.TRANSPARENT)
        } else {
            wv.setBackgroundColor(Color.WHITE)
            webContainer?.setBackgroundColor(Color.WHITE)
        }
        // 页面整体缩放：换页、刷新后也要重新下发，所以 onPageFinished 里也会调一次
        wv.evaluateJavascript(
            "(function(s){try{document.documentElement.style.zoom=s;document.body.style.zoom=s;}catch(e){}})('${scale / 100f}');",
            null
        )
    }

    private fun createPanel(params: WindowManager.LayoutParams): View {
        val view = LayoutInflater.from(this).inflate(R.layout.float_panel, null)
        val titleBar = view.findViewById<View>(R.id.title_bar)
        webContainer = view.findViewById<FrameLayout>(R.id.web_container)
        val webContainerView = webContainer!!
        progressBar = view.findViewById(R.id.progress)

        if (webView == null) {
            val startUrl = roomUrl(this)
            webView = WebView(applicationContext).apply {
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
                    // 内容本身也能缩放：双指捏合放大/缩小网页
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView?, url: String?) {
                        super.onPageFinished(v, url)
                        retryCount = 0
                        if (ENABLE_WS_WATCHDOG && url?.startsWith("http") == true) {
                            v?.evaluateJavascript(MainActivity.WS_WATCHDOG_JS, null)
                        }
                        roomAutofillJs(this@FloatService)?.let { v?.evaluateJavascript(it, null) }
                        // 换页后内容大小/透明度要重新下发，不然就回到默认
                        applyContentSettings()
                    }

                    override fun onReceivedError(
                        v: WebView?, request: WebResourceRequest?, error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame != true) return
                        if (retryCount >= 3) return
                        retryCount++
                        v?.postDelayed({ v.reload() }, 1500)
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(v: WebView?, newProgress: Int) {
                        val pb = progressBar ?: return
                        if (newProgress >= 100) {
                            pb.progress = 100
                            pb.visibility = View.GONE
                        } else {
                            pb.visibility = View.VISIBLE
                            pb.progress = newProgress
                        }
                    }
                }

                loadUrl(startUrl)
                webViewNeedsReload = false
            }
        }
        (webView!!.parent as? FrameLayout)?.removeView(webView)
        webContainerView.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        view.findViewById<View>(R.id.btn_collapse).setOnClickListener { collapse() }
        view.findViewById<View>(R.id.btn_close).setOnClickListener { stopSelf() }
        titleBar.setOnTouchListener(PanelDragListener(view, params))

        setupResize(view, view.findViewById(R.id.handle_tl), params, CORNER_TL)
        setupResize(view, view.findViewById(R.id.handle_tr), params, CORNER_TR)
        setupResize(view, view.findViewById(R.id.handle_bl), params, CORNER_BL)
        setupResize(view, view.findViewById(R.id.handle_br), params, CORNER_BR)

        // 内容调节条：标题栏齿轮点开/收起，拖动滑条实时生效并记住
        val adjustBar = view.findViewById<View>(R.id.adjust_bar)
        val seekScale = view.findViewById<SeekBar>(R.id.seek_scale)
        val txtScale = view.findViewById<TextView>(R.id.txt_scale)
        val seekAlpha = view.findViewById<SeekBar>(R.id.seek_alpha)
        val txtAlpha = view.findViewById<TextView>(R.id.txt_alpha)
        seekScale.progress = getContentScale(this) - 10
        txtScale.text = "${getContentScale(this)}%"
        seekAlpha.progress = getContentAlpha(this) - 30
        txtAlpha.text = "${getContentAlpha(this)}%"
        view.findViewById<View>(R.id.btn_adjust).setOnClickListener {
            adjustBar.visibility = if (adjustBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        seekScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val scale = (p + 10).coerceIn(10, 100)
                saveContentScale(this@FloatService, scale)
                txtScale.text = "$scale%"
                applyContentSettings()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        seekAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val alpha = (p + 30).coerceIn(30, 100)
                saveContentAlpha(this@FloatService, alpha)
                txtAlpha.text = "$alpha%"
                applyContentSettings()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        view.findViewById<View>(R.id.btn_reset_content).setOnClickListener {
            saveContentScale(this, 100); saveContentAlpha(this, 100)
            seekScale.progress = 90; txtScale.text = "100%"
            seekAlpha.progress = 70; txtAlpha.text = "100%"
            applyContentSettings()
            Toast.makeText(this, "已恢复默认：大小100%，不透明", Toast.LENGTH_SHORT).show()
        }
        applyContentSettings()

        return view
    }

    private fun collapse() {
        panelAnimator?.cancel()
        isMaximized = false
        savedPanelBounds = null
        panelView?.let { runCatching { wm.removeView(it) } }
        showBall()
    }

    private fun toggleMaximize(panel: View, params: WindowManager.LayoutParams) {
        val dm = resources.displayMetrics
        val top = statusBarHeight()
        val bottom = dm.heightPixels - navBarHeight()
        val from = Rect(params.x, params.y, params.x + params.width, params.y + params.height)
        val to = if (!isMaximized) {
            savedPanelBounds = from
            Rect(0, top, dm.widthPixels, bottom)
        } else savedPanelBounds ?: return
        isMaximized = !isMaximized

        panelAnimator?.cancel()
        panelAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            addUpdateListener {
                val f = it.animatedValue as Float
                params.x = lerp(from.left, to.left, f)
                params.y = lerp(from.top, to.top, f)
                params.width = lerp(from.width(), to.width(), f)
                params.height = lerp(from.height(), to.height(), f)
                runCatching { wm.updateViewLayout(panel, params) }
            }
            start()
        }
    }

    // 长按菜单里一键改窗口大小：小 60% / 中 85% / 大 95% / 全屏
    private fun setPanelSize(wRatio: Float, hRatio: Float) {
        val panel = panelView ?: return
        val params = panelParams ?: return
        val dm = resources.displayMetrics
        val top = statusBarHeight()
        val bottom = dm.heightPixels - navBarHeight()
        val availH = (bottom - top).coerceAtLeast(dp(MIN_PANEL_H_DP))
        if (wRatio >= 1f && hRatio >= 1f) {
            if (!isMaximized) savedPanelBounds = Rect(params.x, params.y, params.x + params.width, params.y + params.height)
            isMaximized = true
            params.x = 0; params.y = top
            params.width = dm.widthPixels; params.height = availH
        } else {
            isMaximized = false
            params.width = (dm.widthPixels * wRatio).toInt().coerceAtLeast(dp(MIN_PANEL_W_DP))
            params.height = (availH * hRatio).toInt().coerceAtLeast(dp(MIN_PANEL_H_DP))
            params.x = (dm.widthPixels - params.width) / 2
            params.y = top + (availH - params.height) / 2
        }
        runCatching { wm.updateViewLayout(panel, params) }
    }

    private fun showMenu() {
        if (menuView != null) return
        val mask = View(this).apply {
            setBackgroundColor(0x33000000)
            isClickable = true
            setOnClickListener { hideMenu() }
        }
        wm.addView(mask, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ))
        menuMask = mask

        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        menu.addView(menuItem("刷新网页") { hideMenu(); webView?.loadUrl(roomUrl(this)) })
        menu.addView(menuItem("窗口：小") { hideMenu(); setPanelSize(0.6f, 0.55f) })
        menu.addView(menuItem("窗口：中") { hideMenu(); setPanelSize(0.85f, 0.75f) })
        menu.addView(menuItem("窗口：大") { hideMenu(); setPanelSize(0.95f, 0.9f) })
        menu.addView(menuItem("窗口：全屏") { hideMenu(); setPanelSize(1f, 1f) })
        menu.addView(menuItem("关闭悬浮窗") { hideMenu(); stopSelf() })

        wm.addView(menu, WindowManager.LayoutParams(
            dp(180), WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER })
        menuView = menu
    }

    private fun hideMenu() {
        menuMask?.let { runCatching { wm.removeView(it) } }
        menuView?.let { runCatching { wm.removeView(it) } }
        menuMask = null; menuView = null
    }

    private fun menuItem(text: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(0xFF333333.toInt())
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { onClick() }
        }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lerp(a: Int, b: Int, f: Float) = (a + (b - a) * f).toInt()

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    private fun navBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun clampBallY(y: Int): Int {
        val dm = resources.displayMetrics
        return y.coerceIn(0, (dm.heightPixels - dp(BALL_SIZE_DP)).coerceAtLeast(0))
    }

    private fun snapToEdge(view: View, params: WindowManager.LayoutParams) {
        val dm = resources.displayMetrics
        val ballW = view.width.takeIf { it > 0 } ?: dp(BALL_SIZE_DP)
        val toLeft = params.x + ballW / 2 < dm.widthPixels / 2
        val fullX = if (toLeft) 0 else (dm.widthPixels - ballW).coerceAtLeast(0)
        val hiddenX = if (toLeft) -ballW / 2 else dm.widthPixels - ballW / 2
        lastBallX = fullX; lastBallY = params.y

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, hiddenX).apply {
            duration = 220
            addUpdateListener {
                params.x = it.animatedValue as Int
                runCatching { wm.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun onBallDoubleClick() {
        if (isAppForeground) return
        webView?.loadUrl(roomUrl(this))
        Toast.makeText(this, "已刷新", Toast.LENGTH_SHORT).show()
    }

    private inner class BallTouchListener(
        private val view: View,
        private val params: WindowManager.LayoutParams
    ) : View.OnTouchListener {
        private var downRawX = 0f; private var downRawY = 0f
        private var originX = 0; private var originY = 0
        private var dragging = false; private var longPressed = false
        private val slop = ViewConfiguration.get(this@FloatService).scaledTouchSlop
        private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
        private val longPressRunnable = Runnable { longPressed = true; showMenu() }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downRawX = e.rawX; downRawY = e.rawY
                    originX = params.x; originY = params.y
                    dragging = false; longPressed = false
                    view.alpha = 0.7f
                    handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downRawX).toInt()
                    val dy = (e.rawY - downRawY).toInt()
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        handler.removeCallbacks(longPressRunnable)
                        pendingClick?.let { handler.removeCallbacks(it) }
                        pendingClick = null; lastClickTime = 0
                    }
                    if (dragging) {
                        params.x = originX + dx
                        params.y = clampBallY(originY + dy)
                        runCatching { wm.updateViewLayout(view, params) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    view.alpha = 1f
                    if (dragging) snapToEdge(view, params)
                    else if (!longPressed && e.actionMasked == MotionEvent.ACTION_UP) handleTap()
                    return true
                }
            }
            return false
        }

        private fun handleTap() {
            val now = SystemClock.uptimeMillis()
            if (now - lastClickTime <= doubleTapTimeout) {
                pendingClick?.let { handler.removeCallbacks(it) }
                pendingClick = null; lastClickTime = 0
                onBallDoubleClick()
            } else {
                lastClickTime = now
                pendingClick = Runnable {
                    pendingClick = null; lastClickTime = 0
                    expand()
                }
                handler.postDelayed(pendingClick!!, doubleTapTimeout)
            }
        }
    }

    private inner class PanelDragListener(
        private val panel: View,
        private val params: WindowManager.LayoutParams
    ) : View.OnTouchListener {
        private var downRawX = 0f; private var downRawY = 0f
        private var originX = 0; private var originY = 0

        private val gestureDetector = GestureDetector(
            this@FloatService,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    toggleMaximize(panel, params); return true
                }
            }
        )

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            gestureDetector.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX; downRawY = e.rawY
                    originX = params.x; originY = params.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dm = resources.displayMetrics
                    val top = statusBarHeight()
                    val bottom = dm.heightPixels - navBarHeight()
                    val maxX = (dm.widthPixels - params.width).coerceAtLeast(0)
                    val maxY = (bottom - params.height).coerceAtLeast(top)
                    params.x = (originX + (e.rawX - downRawX).toInt()).coerceIn(0, maxX)
                    params.y = (originY + (e.rawY - downRawY).toInt()).coerceIn(top, maxY)
                    runCatching { wm.updateViewLayout(panel, params) }
                }
            }
            return true
        }
    }

    private fun setupResize(
        panel: View, handle: View,
        params: WindowManager.LayoutParams, corner: Int
    ) {
        handle.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f; var downY = 0f
            var sX = 0; var sY = 0; var sW = 0; var sH = 0

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isMaximized = false
                        downX = e.rawX; downY = e.rawY
                        sX = params.x; sY = params.y
                        sW = params.width; sH = params.height
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - downX).toInt()
                        val dy = (e.rawY - downY).toInt()
                        val dm = resources.displayMetrics
                        val top = statusBarHeight()
                        val bottom = dm.heightPixels - navBarHeight()
                        val minW = dp(MIN_PANEL_W_DP); val minH = dp(MIN_PANEL_H_DP)
                        val right = sX + sW; val bottomEdge = sY + sH
                        var x = sX; var y = sY; var w = sW; var h = sH

                        when (corner) {
                            CORNER_TL -> {
                                x = (sX + dx).coerceIn(0, right - minW)
                                y = (sY + dy).coerceIn(top, bottomEdge - minH)
                                w = right - x; h = bottomEdge - y
                            }
                            CORNER_TR -> {
                                y = (sY + dy).coerceIn(top, bottomEdge - minH)
                                w = (sW + dx).coerceIn(minW, dm.widthPixels - sX)
                                h = bottomEdge - y
                            }
                            CORNER_BL -> {
                                x = (sX + dx).coerceIn(0, right - minW)
                                w = right - x
                                h = (sH + dy).coerceIn(minH, bottom - sY)
                            }
                            CORNER_BR -> {
                                w = (sW + dx).coerceIn(minW, dm.widthPixels - sX)
                                h = (sH + dy).coerceIn(minH, bottom - sY)
                            }
                        }
                        params.x = x; params.y = y; params.width = w; params.height = h
                        runCatching { wm.updateViewLayout(panel, params) }
                        return true
                    }
                }
                return false
            }
        })
    }
}
