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
import android.webkit.JavascriptInterface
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
        // 只看方块：默认开，只显示网页里那个正方形地图，房间号输入、白底等其他东西都藏起来
        private const val KEY_ONLY_MAP = "only_map"
        // 方块窗口本身的大小和位置：拉右下角调大小、拖方块移动，松手自动保存，下次打开还是这样
        private const val KEY_PANEL_SIZE = "panel_size_px"
        private const val KEY_PANEL_X = "panel_x"
        private const val KEY_PANEL_Y = "panel_y"

        fun getPanelSize(context: Context): Int {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_PANEL_SIZE, 0)
        }

        fun savePanelBounds(context: Context, size: Int, x: Int, y: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_PANEL_SIZE, size).putInt(KEY_PANEL_X, x).putInt(KEY_PANEL_Y, y).apply()
        }

        fun getPanelX(context: Context): Int {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_PANEL_X, -1)
        }

        fun getPanelY(context: Context): Int {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_PANEL_Y, -1)
        }

        fun getOnlyMap(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ONLY_MAP, true)
        }

        fun saveOnlyMap(context: Context, only: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ONLY_MAP, only).apply()
        }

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
                .getInt(KEY_CONTENT_ALPHA, 100).coerceIn(20, 100)
        }

        fun saveContentAlpha(context: Context, alpha: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_CONTENT_ALPHA, alpha.coerceIn(20, 100)).apply()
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
                "if(el.value!==room){" +
                "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;" +
                "setter.call(el,room);" +
                "el.dispatchEvent(new Event('input',{bubbles:true}));" +
                "el.dispatchEvent(new Event('change',{bubbles:true}));}" +
                "setTimeout(function(){var btns=document.querySelectorAll('button');" +
                "for(var j=0;j<btns.length;j++){var t=btns[j].innerText||btns[j].textContent||'';" +
                "if(/进入|加入|开始|连接|确定|提交|join|enter|start|connect|submit/i.test(t)){btns[j].click();return;}}" +
                "var subs=document.querySelectorAll('input[type=submit],input[type=button]');" +
                "for(var k=0;k<subs.length;k++){subs[k].click();return;}" +
                "if(el.form){if(el.form.requestSubmit)el.form.requestSubmit();else el.form.submit();}},300);" +
                "break;}} }catch(e){} })('$room');"
        }
    fun isolateMapJs(scale: Int, alpha: Int): String {
        return "(function(scale,alpha){try{" +
            "function findMap(){var best=null,bestArea=0;" +
            "var cands=document.querySelectorAll('canvas,img,svg,[id*=map],[class*=map]');" +
            "for(var i=0;i<cands.length;i++){var el=cands[i];var r=el.getBoundingClientRect();" +
            "if(r.width<120||r.height<120)continue;" +
            "var ratio=r.width/r.height;if(ratio<0.7||ratio>1.4)continue;" +
            "var area=r.width*r.height;if(area>bestArea){bestArea=area;best=el;}}" +
            "if(best)return best;" +
            "var cs=document.querySelectorAll('canvas');" +
            "for(var j=0;j<cs.length;j++){var r2=cs[j].getBoundingClientRect();" +
            "if(r2.width*r2.height>bestArea){bestArea=r2.width*r2.height;best=cs[j];}}" +
            "return best;}" +
            "function apply(el){if(!el)return false;" +
            "window.__mapEl=el;" +
            "var p=el;while(p&&p!==document.body){var sibs=p.parentNode?p.parentNode.children:[];" +
            "for(var k=0;k<sibs.length;k++){if(sibs[k]!==p)sibs[k].style.display='none';}p.style.background='transparent';p=p.parentNode;}" +
            "document.documentElement.style.background='transparent';" +
            "document.body.style.background='transparent';document.body.style.margin='0';" +
            "document.body.style.overflow='hidden';" +
            "el.style.position='fixed';el.style.left='50%';el.style.top='50%';" +
            // 地图按固定1000px画布等比例缩放到窗口大小，整图对齐预览图，
            // 缩小窗口时整图一起缩小，不会只剩一小块被裁掉
            "var fit=Math.min(window.innerWidth,window.innerHeight)/1000*(scale/100);" +
            "el.style.transform='translate(-50%,-50%) scale('+fit+')';" +
            "el.style.transformOrigin='center center';el.style.margin='0';el.style.zIndex='9999';" +
            "el.style.width='1000px';el.style.height='1000px';" +
            "el.style.maxWidth='none';el.style.maxHeight='none';el.style.opacity=(alpha/100);" +
            "var btn=document.getElementById('__float_adjust_btn');" +
            "if(btn)btn.style.display='none';return true;}" +
            "var ok=false;var tries=0;" +
            "function tick(){var el=window.__mapEl||findMap();if(el){ok=apply(el);}" +
            "tries++;if(!ok&&tries<12)setTimeout(tick,800);}" +
            "tick();return ok;}catch(e){}})(" + scale + "," + alpha + ");"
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

    private var cornerButtonView: View? = null
    private var moveButtonView: View? = null
    private var moveButtonParams: WindowManager.LayoutParams? = null
    private var cornerButtonParams: WindowManager.LayoutParams? = null
    private var menuMask: View? = null
    private var menuView: View? = null
    private var adjustBarView: View? = null

    // 网页里方块右下角那个小按钮点一下，就调起原生调节条
    private inner class AdjustBridge {
        @JavascriptInterface
        fun toggleAdjust() {
            handler.post {
                val bar = adjustBarView ?: return@post
                bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundSafe()
        // 不要悬浮球：一点“开启悬浮窗”就直接只显示那个正方形
        if (!isAppForeground) expand()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        snapAnimator?.cancel(); panelAnimator?.cancel()
        handler.removeCallbacksAndMessages(null)
        pendingClick = null
        hideMenu()
        ballView?.let { runCatching { wm.removeView(it) } }
        cornerButtonView?.let { runCatching { wm.removeView(it) } }
        moveButtonView?.let { runCatching { wm.removeView(it) } }
        panelView?.let { runCatching { wm.removeView(it) } }
        webView?.apply { stopLoading(); destroy() }
        webView = null; ballView = null; panelView = null; progressBar = null
    }

    fun onAppForeground() {
        cornerButtonView?.let { if (it.parent != null) runCatching { wm.removeView(it) } }
        panelView?.let { if (it.parent != null) runCatching { wm.removeView(it) } }
        ballView?.let { runCatching { wm.removeView(it) } }
        ballView = null
        hideMenu()
        // 不卸载网页：WebView 和房间连接一直保持，再打开 App 不卡顿、不重连
    }

    fun onAppBackground() {
        if (panelView?.parent == null && !isAppForeground) {
            expand()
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
            .setContentText("只显示地图方块，点方块右下角调大小和透明度")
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
            // 窗口大小固定不变，拉角只调方块本身的比例，不动窗口，
            // 不然网页会按新窗口重排、地图被放大裁掉，只剩一部分
            val w = squarePx()
            val h = squarePx()
            val savedX = getPanelX(this); val savedY = getPanelY(this)
            panelParams = WindowManager.LayoutParams(
                w, h, overlayType(),
                // 方块本身不能直接拖、不吃触摸，移动和缩放只靠右下角小键
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = if (savedX != -1) savedX.coerceIn(0, (screenW() - w).coerceAtLeast(0))
                    else (screenW() - w) / 2
                y = if (savedY != -1) savedY.coerceIn(0, (screenH() - h).coerceAtLeast(0))
                    else top + (availH - h) / 2
            }
        }
        if (panelView == null) panelView = createPanel(panelParams!!)
        if (panelView?.parent == null) {
            wm.addView(panelView, panelParams)
        }
        clampPanelToScreen()
        showCornerButton()
    }

    // 方块右下角里面一个很小的隐藏按钮：只有它吃触摸，方块其他地方全部穿透，
    // 不影响底下屏幕滑动。长按住它拖动拉角调大小；长按不动一会儿进入移动，
    // 再拖动就是移动整个方块。松手自动保存，平时它只是一个很淡的小点。
    private fun showCornerButton() {
        val params = panelParams ?: return
        if (cornerButtonView == null) {
            val btn = android.widget.ImageView(this).apply {
                setImageResource(android.R.drawable.ic_menu_crop)
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                // 小键位置固定在小地图右下角，平时隐藏，点一下显现，3秒没操作自动隐藏
                alpha = 0f
                val pad = dp(5)
                setPadding(pad, pad, pad, pad)
                contentDescription = "长按拖动拉角调大小"
            }
            cornerButtonView = btn
            cornerButtonParams = WindowManager.LayoutParams(
                dp(36), dp(36), overlayType(),
                // 小键必须吃触摸：点一下显现，长按拖动/缩放
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            bindCornerButton(btn)
        }
        if (moveButtonView == null) {
            // 拖动键：圆形，和右下角方形的大小键形状不一样，两个都小一点
            val mb = android.widget.TextView(this).apply {
                text = "✥"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(android.graphics.Color.WHITE)
                background = roundedBgLocal("#66000000", 99)
                alpha = 0f
                contentDescription = "拖动小地图"
            }
            moveButtonView = mb
            moveButtonParams = WindowManager.LayoutParams(
                dp(28), dp(28), overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            bindMoveButton(mb)
        }
        // 大小键改小一点、方形
        cornerButtonParams?.width = dp(28); cornerButtonParams?.height = dp(28)
        updateCornerButtonPosition()
        if (cornerButtonView?.parent == null) {
            runCatching { wm.addView(cornerButtonView, cornerButtonParams) }
        }
        if (moveButtonView?.parent == null) {
            runCatching { wm.addView(moveButtonView, moveButtonParams) }
        }
    }

    private fun roundedBgLocal(color: String, radiusDp: Int): android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.parseColor(color))
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    // 拖动键：直接拖移动小地图，点一下两个键一起显现，3秒没操作一起隐藏
    private fun bindMoveButton(btn: View) {
        var downRawX = 0f; var downRawY = 0f; var startX = 0; var startY = 0
        var revealOnly = false
        val hideBoth = Runnable {
            btn.alpha = 0f; cornerButtonView?.alpha = 0f
        }
        fun showBoth() {
            btn.alpha = 0.85f; cornerButtonView?.alpha = 0.45f
            btn.removeCallbacks(hideBoth); btn.postDelayed(hideBoth, 3000)
        }
        btn.setOnTouchListener { _, event ->
            val params = panelParams ?: return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX; downRawY = event.rawY
                    startX = params.x; startY = params.y
                    revealOnly = btn.alpha == 0f
                    showBoth()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!revealOnly) {
                        params.x = (startX + (event.rawX - downRawX).toInt())
                            .coerceIn(0, (screenW() - params.width).coerceAtLeast(0))
                        params.y = (startY + (event.rawY - downRawY).toInt())
                            .coerceIn(0, (screenH() - params.height).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(panelView, params) }
                        updateCornerButtonPosition()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    savePanelBounds(this@FloatService, params.width, params.x, params.y)
                    showBoth()
                }
            }
            true
        }
    }

    // 按方块本身把位置夹回当前屏幕内：横屏/竖屏切换后方块也不会跑到屏幕外够不着
    // 窗口本身就是方块大小：以前窗口占屏85%x75%、方块在正中间，
    // 系统把大窗口夹在屏幕内，方块只能在中间一小块活动，横竖屏都一样
    private fun squarePx(): Int =
        (minOf(screenW(), screenH()) * getContentScale(this) / 100).coerceAtLeast(dp(60))

    private fun clampPanelToScreen() {
        val params = panelParams ?: return
        val squarePx = squarePx()
        params.width = squarePx
        params.height = squarePx
        params.x = params.x.coerceIn(0, (screenW() - squarePx).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screenH() - squarePx).coerceAtLeast(0))
        if (panelView?.parent != null) {
            runCatching { wm.updateViewLayout(panelView, params) }
        }
        updateCornerButtonPosition()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 手机横过来打游戏时，方块重新夹回横屏范围内，左上角也能随便移动
        clampPanelToScreen()
    }

    fun reloadRoom() {
        webView?.loadUrl(roomUrl(this))
    }

    fun updateCornerButtonPosition() {
        val params = panelParams ?: return
        val bp = cornerButtonParams ?: return
        // 方块在窗口正中间，大小是窗口短边的 content_scale%，按钮贴在方块右下角里面
        bp.x = params.x + params.width - dp(28)
        bp.y = params.y + params.height - dp(28)
        if (cornerButtonView?.parent != null) {
            runCatching { wm.updateViewLayout(cornerButtonView, bp) }
        }
        moveButtonParams?.let { mp ->
            mp.x = params.x + params.width - dp(28) - dp(30)
            mp.y = params.y + params.height - dp(28)
            if (moveButtonView?.parent != null) {
                runCatching { wm.updateViewLayout(moveButtonView, mp) }
            }
        }
    }

    private fun bindCornerButton(btn: View) {
        var downRawX = 0f; var downRawY = 0f
        var startSize = 0; var startX = 0; var startY = 0
        var mode = 0 // 0=还没长按 1=拉角调大小 2=移动方块
        var moved = false
        val hint = { null as TextView? }
        fun showHint(text: String) {
            val h = hint() ?: return
            h.text = text
            h.visibility = View.VISIBLE
            h.postDelayed({ h.visibility = View.GONE }, 900)
        }
        // 小键集成：长按后拖动整个地图，长按向下拉等比例放大、向上推缩小
        val enterResize = Runnable {
            if (mode == 0) {
                mode = 1
                btn.alpha = 0.45f
                showHint("直接拖移动，长按拉角放大缩小")
            }
        }
        val enterMove = Runnable { }
        val hideButton = Runnable {
            if (mode == 0) { btn.alpha = 0f; moveButtonView?.alpha = 0f }
        }
        fun showButtonFor3s() {
            btn.alpha = 0.45f; moveButtonView?.alpha = 0.85f
            btn.removeCallbacks(hideButton)
            btn.postDelayed(hideButton, 3000)
        }
        var revealOnlyTouch = false
        btn.setOnTouchListener { _, event ->
            val params = panelParams ?: return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX; downRawY = event.rawY
                    startSize = getContentScale(this@FloatService); startX = params.x; startY = params.y
                    mode = 0; moved = false
                    revealOnlyTouch = btn.alpha == 0f
                    showButtonFor3s()
                    if (!revealOnlyTouch) {
                        btn.postDelayed(enterResize, 200)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > 12f || abs(dy) > 12f) moved = true
                    if (mode == 0 && moved && !revealOnlyTouch) {
                        // 大小键直接拖就是拉大拉小，移动用旁边圆形拖动键
                        mode = 1
                        btn.removeCallbacks(enterResize)
                        btn.alpha = 0.45f
                    }
                    if (mode == 1 && moved) {
                        // 长按后任意方向拉都灵活缩放：斜拉最跟手，灵敏度提高，
                        // 拖动中只改窗口大小不跑JS，松手再刷新画面，不卡顿
                        val vminPx = minOf(screenW(), screenH()).coerceAtLeast(1)
                        val deltaScale = (((dx + dy) / 2f) * 160f / vminPx).toInt()
                        val newScale = (startSize + deltaScale).coerceIn(10, 100)
                        saveContentScale(this@FloatService, newScale)
                        val sq = squarePx()
                        params.width = sq; params.height = sq
                        params.x = params.x.coerceIn(0, (screenW() - sq).coerceAtLeast(0))
                        params.y = params.y.coerceIn(0, (screenH() - sq).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(panelView, params) }
                        updateCornerButtonPosition()
                    } else if (mode == 2) {
                        // 按方块本身的位置限制：方块能滑到手机全屏任意位置，
                        // 外面的窗口可以伸出屏幕外，不再把方块卡在中间一小块范围
                        params.x = (startX + dx.toInt())
                            .coerceIn(0, (screenW() - params.width).coerceAtLeast(0))
                        params.y = (startY + dy.toInt())
                            .coerceIn(0, (screenH() - params.height).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(panelView, params) }
                        updateCornerButtonPosition()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    btn.removeCallbacks(enterResize)
                    btn.removeCallbacks(enterMove)
                    if (mode == 0 && !revealOnlyTouch && event.actionMasked == MotionEvent.ACTION_UP) {
                        showHint("直接拖移动，长按拉角放大缩小")
                    } else if (mode != 0) {
                        savePanelBounds(this@FloatService, params.width, params.x, params.y)
                        applyContentSettings()
                    }
                    // 3秒没有操作自动不显现
                    showButtonFor3s()
                    mode = 0
                }
            }
            true
        }
    }

    // 只调悬浮窗里面的那个正方形地图，不动外面窗口本身
    // 方块大小 10%-100%：100% 时方块占满悬浮窗，50% 时只有一半大，方块里面的内容
    // 也跟着一起缩放（transform scale + zoom），不是只缩外框、里面内容不变；
    // 方块透明度 20%-100%：透明度也是下在方块本身上的，里面的内容跟着一起变透明，
    // 方块外面的底和它父级的底都改成透明，不然半透明时周围还是白的。
    // 找方块的方法：先找最大的正方形 canvas（地图一般是 canvas 画的），没有就找
    // id/class 带 map 的元素，再没有就找最大的正方形 img/svg。地图是 WebSocket 连上、
    // 晚一点才画出来的，所以这段 JS 会每 800ms 重试一次、持续约 10 秒；找不到就显示整页。
    // 主界面调透明度时也会调这个，让悬浮方块马上跟着变
    fun applyContentSettings() {
        val wv = webView ?: return
        val scale = getContentScale(this)
        val alpha = getContentAlpha(this)
        val onlyMap = getOnlyMap(this)
        // 面板和容器：只看方块时底全透明，不然方块周围还是白的；看整页时恢复白底
        // v1.6：panel_root 就是悬浮窗根布局本身，不再有内层白底 LinearLayout
        val panelRoot = panelView
        if (onlyMap) {
            wv.alpha = 1f
            wv.setBackgroundColor(Color.TRANSPARENT)
            webContainer?.setBackgroundColor(Color.TRANSPARENT)
            panelRoot?.setBackgroundColor(Color.TRANSPARENT)
            wv.settings.textZoom = 100
            // 窗口就是方块大小，方块占满窗口，整图等比例缩放不裁掉
            panelParams?.let { pp ->
                val sq = squarePx()
                if (pp.width != sq || pp.height != sq) {
                    pp.width = sq; pp.height = sq
                    pp.x = pp.x.coerceIn(0, (screenW() - sq).coerceAtLeast(0))
                    pp.y = pp.y.coerceIn(0, (screenH() - sq).coerceAtLeast(0))
                    if (panelView?.parent != null) {
                        runCatching { wm.updateViewLayout(panelView, pp) }
                    }
                    updateCornerButtonPosition()
                }
            }
            wv.evaluateJavascript(isolateMapJs(100, alpha), null)
        } else {
            wv.alpha = alpha / 100f
            panelRoot?.setBackgroundResource(R.drawable.bg_panel)
            if (alpha < 100) {
                wv.setBackgroundColor(Color.TRANSPARENT)
                webContainer?.setBackgroundColor(Color.TRANSPARENT)
            } else {
                wv.setBackgroundColor(Color.WHITE)
                webContainer?.setBackgroundColor(Color.WHITE)
            }
            wv.settings.textZoom = scale
            wv.evaluateJavascript(
                "(function(s){try{document.documentElement.style.zoom=s;document.body.style.zoom=s;}catch(e){}})('${scale / 100f}');",
                null
            )
        }
    }

    private fun createPanel(params: WindowManager.LayoutParams): View {
        val view = LayoutInflater.from(this).inflate(R.layout.float_panel, null)
        webContainer = view.findViewById<FrameLayout>(R.id.web_container)
        val webContainerView = webContainer!!
        progressBar = null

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
                // 方块右下角那个网页里的小按钮点一下，就调起原生调节条
                addJavascriptInterface(AdjustBridge(), "FloatApp")

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView?, url: String?) {
                        super.onPageFinished(v, url)
                        retryCount = 0
                        if (ENABLE_WS_WATCHDOG && url?.startsWith("http") == true) {
                            v?.evaluateJavascript(MainActivity.WS_WATCHDOG_JS, null)
                        }
                        // 自动填房间号并点进入，多试几次，网站慢一点也能连上房间
                        for (delay in longArrayOf(0, 1000, 2500, 5000)) {
                            handler.postDelayed({
                                roomAutofillJs(this@FloatService)?.let { js ->
                                    v?.evaluateJavascript(js, null)
                                }
                                applyContentSettings()
                            }, delay)
                        }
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

        applyContentSettings()

        return view
    }


    // 没有悬浮球了：收起就是直接关掉悬浮窗，想再开回主界面点“开启悬浮窗”
    private fun collapse() {
        panelAnimator?.cancel()
        isMaximized = false
        savedPanelBounds = null
        cornerButtonView?.let { runCatching { wm.removeView(it) } }
        moveButtonView?.let { runCatching { wm.removeView(it) } }
        panelView?.let { runCatching { wm.removeView(it) } }
        stopSelf()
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

    // 横屏时 Service 的 displayMetrics 可能还是竖屏宽高，导致方块只能在中间小块移动；
    // 按当前方向取真实宽高：横屏宽=长边、高=短边
    private fun screenW(): Int {
        val dm = resources.displayMetrics
        return if (resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            maxOf(dm.widthPixels, dm.heightPixels) else minOf(dm.widthPixels, dm.heightPixels)
    }
    private fun screenH(): Int {
        val dm = resources.displayMetrics
        return if (resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            minOf(dm.widthPixels, dm.heightPixels) else maxOf(dm.widthPixels, dm.heightPixels)
    }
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
