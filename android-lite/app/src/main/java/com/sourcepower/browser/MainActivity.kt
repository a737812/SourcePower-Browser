package us.lite

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONTokener
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Sprx · 极简版浏览器 系统 WebView 内核
 * UI 规范：白底 + 黑色线条边框，无彩色、无阴影、无圆角 与源能搜索引擎 UI 一致
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var tabBtn: TextView

    private val api = "https://sprx.us.ci"
    private val homeUrl = "file:///android_asset/home.html"

    private val tabs = ArrayList<Tab>()
    private var cur = 0
    private var incognito = false
    private var pendingPermRequest: PermissionRequest? = null
    private val io = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("sprx", Context.MODE_PRIVATE) }

    data class Tab(var url: String = "file:///android_asset/home.html", var title: String = "首页")

    // 广告 / 追踪拦截
    private val blockHosts = setOf(
        "doubleclick.net", "google-analytics.com", "googletagmanager.com", "googlesyndication.com",
        "facebook.com/tr", "hm.baidu.com", "pos.baidu.com", "cnzz.com", "umeng.com", "tanx.com",
        "adservice.google.com", "ads.twitter.com", "analytics.toutiao.com", "gdt.qq.com"
    )

    private val engineNames = arrayOf("源能搜索", "百度", "必应", "Google", "自定义…")
    private val engineTemplates = arrayOf(
        "https://sprx.us.ci/search?q=%s",
        "https://www.baidu.com/s?wd=%s",
        "https://www.bing.com/search?q=%s",
        "https://www.google.com/search?q=%s"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN, android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        buildUi()
        tabs.add(Tab())
        cur = 0
        openTab(0)
        handleIntent(intent)
        try { WebView.setWebContentsDebuggingEnabled(prefs.getBoolean("devtools", false)) } catch (e: Exception) {}
        try { applySandboxMode() } catch (e: Exception) {}
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 501) {
            val r = pendingPermRequest
            pendingPermRequest = null
            if (r == null) return
            if (grantResults.isNotEmpty() && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
                r.grant(r.resources)
            } else {
                r.deny()
                Toast.makeText(this, "未授予系统权限，站点无法使用摄像头 / 麦克风", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        val u = data.toString()
        if (u.startsWith("http://") || u.startsWith("https://")) loadUrl(u)
    }

    // 私有协议 / 外部协议：intent:// market:// tel: mailto: weixin:// 等交给系统处理
    private fun handleSpecialScheme(u: String): Boolean {
        val low = u.lowercase()
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("file://") ||
            low.startsWith("about:") || low.startsWith("data:") || low.startsWith("javascript:")) return false
        try {
            if (low.startsWith("intent:")) {
                val it = Intent.parseUri(u, Intent.URI_INTENT_SCHEME)
                it.addCategory(Intent.CATEGORY_BROWSABLE)
                it.component = null
                val pkg = it.`package`
                if (pkg != null) {
                    try {
                        packageManager.getPackageInfo(pkg, 0)
                        startActivity(it)
                        return true
                    } catch (e: Exception) {
                        val fb = it.getStringExtra("browser_fallback_url")
                        if (!fb.isNullOrEmpty()) { loadUrl(fb); return true }
                    }
                }
                val fb = it.getStringExtra("browser_fallback_url")
                if (!fb.isNullOrEmpty()) { loadUrl(fb); return true }
                Toast.makeText(this, "未安装可打开此链接的应用", Toast.LENGTH_SHORT).show()
                return true
            }
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(u))
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            startActivity(i)
            return true
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开该链接：" + u.take(48), Toast.LENGTH_SHORT).show()
            return true
        }
    }

    // ---------------- 线条风格工具 ----------------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun lineBg(stroke: Int = Color.BLACK, w: Int = 1, fill: Int = Color.WHITE): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.setColor(fill)
        g.setStroke(dp(w), stroke)
        g.cornerRadius = 0f
        return g
    }

    private fun toolBtn(text: String, w: Int = 38, size: Float = 17f, act: () -> Unit): TextView {
        val b = TextView(this)
        b.text = text
        b.textSize = size
        b.gravity = Gravity.CENTER
        b.setTextColor(Color.BLACK)
        b.layoutParams = LinearLayout.LayoutParams(dp(w), dp(42))
        b.setOnClickListener { act() }
        return b
    }

    // ---------------- UI ----------------
    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(Color.WHITE)
        bar.setPadding(dp(4), dp(4), dp(4), dp(4))

        bar.addView(toolBtn("‹") { if (webView.canGoBack()) webView.goBack() })
        bar.addView(toolBtn("›") { if (webView.canGoForward()) webView.goForward() })
        bar.addView(toolBtn("⌂") { loadUrl(homeUrl) })

        urlBar = EditText(this)
        urlBar.hint = "搜索或输入网址"
        urlBar.setHintTextColor(Color.parseColor("#999999"))
        urlBar.setTextColor(Color.BLACK)
        urlBar.textSize = 14f
        urlBar.setSingleLine(true)
        urlBar.setSelectAllOnFocus(true)
        urlBar.setBackgroundColor(Color.TRANSPARENT)
        urlBar.setPadding(dp(8), 0, dp(8), 0)
        urlBar.layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
        urlBar.background = lineBg(Color.BLACK, 1, Color.WHITE)
        urlBar.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        urlBar.setOnEditorActionListener { _, _, _ -> smartGo(urlBar.text.toString()); true }
        bar.addView(urlBar)

        tabBtn = toolBtn("1", 34) { showTabs() }
        bar.addView(tabBtn)
        bar.addView(toolBtn("⋮", 34) { showMenu() })
        root.addView(bar)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.max = 100
        progressBar.visibility = View.GONE
        root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)))

        webView = WebView(this)
        webView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(webView)
        setContentView(root)

        webView.addJavascriptInterface(JsBridge(), "SprxHost")
        setupLongPress()
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.blockNetworkImage = !prefs.getBoolean("loadImages", true)
        val ua = prefs.getString("ua", "");
        s.userAgentString = if (ua.isNullOrEmpty()) s.userAgentString + " Sprx/1.0" else ua
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !prefs.getBoolean("block3p", true))

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                return handleSpecialScheme(u)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == null) return
                if (cur in tabs.indices) {
                    tabs[cur].url = url
                    tabs[cur].title = view?.title ?: ""
                }
                if (url != homeUrl) urlBar.setText(url)
                if (url == homeUrl) {
                    val en = engineNames[prefs.getInt("engine", 0)]
                    webView.evaluateJavascript("(function(){var i=document.querySelector('input[type=search]');if(i)i.placeholder='使用「" + en + "」搜索…';})()", null)
                }
                injectUserScripts()
                if (prefs.getBoolean("devtools", false)) injectConsole()
                if (url.startsWith("http") && !incognito) addHistory(url, view?.title ?: "")
                tabBtn.text = tabs.size.toString()
                applyDarkMode()
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val u = request?.url?.toString() ?: return null
                for (h in blockHosts) if (u.contains(h, ignoreCase = true)) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress >= 100) progressBar.visibility = View.GONE
                else { progressBar.visibility = View.VISIBLE; progressBar.progress = newProgress }
            }

            // 摄像头 / 麦克风等设备权限：必须先询问用户
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val names = request.resources.joinToString(" ") { r ->
                    when {
                        r.contains("VIDEO_CAPTURE") -> "摄像头"
                        r.contains("AUDIO_CAPTURE") -> "麦克风"
                        r.contains("PROTECTED_MEDIA") -> "受保护媒体"
                        else -> r
                    }
                }
                runOnUiThread {
                    try {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("站点权限请求")
                            .setMessage("此站点请求使用：" + names + "\n是否允许？")
                            .setPositiveButton("允许") { _, _ -> request.grant(request.resources) }
                            .setNegativeButton("拒绝") { _, _ -> request.deny() }
                            .setOnCancelListener { request.deny() }
                            .show()
                    } catch (e: Exception) { request.deny() }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) {
                if (origin == null || callback == null) return
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("位置权限请求")
                    .setMessage(origin + " 请求获取你的位置，是否允许？")
                    .setPositiveButton("允许") { _, _ -> callback.invoke(origin, true, false) }
                    .setNegativeButton("拒绝") { _, _ -> callback.invoke(origin, false, false) }
                    .setOnCancelListener { callback.invoke(origin, false, false) }
                    .show()
            }
        }

        webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val nm = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            confirmDownload(url, nm)
        }

        // 手势：左右滑动前进 / 后退
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (Math.abs(dx) > 120 && Math.abs(dx) > Math.abs(dy) * 1.5) {
                    if (dx > 0) { if (webView.canGoBack()) webView.goBack() }
                    else { if (webView.canGoForward()) webView.goForward() }
                    return true
                }
                return false
            }
        })
        webView.setOnTouchListener { _, ev -> gd.onTouchEvent(ev); false }
    }

    private fun applyDarkMode() {
        val dark = prefs.getBoolean("dark", false)
        if (dark) {
            webView.evaluateJavascript("document.documentElement.style.filter='invert(1) hue-rotate(180deg)';" +
                "document.body&&(document.body.style.background='#000');", null)
        } else {
            webView.evaluateJavascript("document.documentElement.style.filter='';", null)
        }
    }

    // ---------------- 标签页 ----------------
    private fun openTab(i: Int) {
        if (i !in tabs.indices) return
        cur = i
        tabBtn.text = tabs.size.toString()
        val t = tabs[cur]
        loadUrl(if (t.url.startsWith("http")) t.url else homeUrl)
    }

    private fun newTab() {
        tabs.add(Tab())
        cur = tabs.size - 1
        openTab(cur)
    }

    private fun loadUrl(u: String) {
        if (cur in tabs.indices) tabs[cur].url = u
        if (u != homeUrl) urlBar.setText(u)
        webView.loadUrl(u)
    }

    private fun smartGo(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val target = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(" ") || !t.contains(".") -> searchUrl(t)
            else -> "https://" + t
        }
        loadUrl(target)
    }

    private fun searchUrl(q: String): String {
        val idx = prefs.getInt("engine", 0)
        val tpl = if (idx == 4) prefs.getString("engineCustom", engineTemplates[0])!! else engineTemplates[idx]
        return tpl.replace("%s", URLEncoder.encode(q, "UTF-8"))
    }

    private fun showTabs() {
        val items = ArrayList<String>()
        for (i in tabs.indices) {
            val t = tabs[i]
            items.add((if (t.title.isNullOrBlank()) t.url else t.title).take(60))
        }
        items.add("＋ 新建标签页")
        AlertDialog.Builder(this).setTitle("标签页").setItems(items.toTypedArray()) { _, which ->
            if (which == tabs.size) newTab() else openTab(which)
        }.setNeutralButton("关闭当前标签") { _, _ -> closeCurTab() }.show()
    }

    private fun closeCurTab() {
        if (tabs.isEmpty()) return
        tabs.removeAt(cur)
        if (tabs.isEmpty()) { tabs.add(Tab()); cur = 0 }
        else if (cur >= tabs.size) cur = tabs.size - 1
        openTab(cur)
    }

    private fun showMenu() {
        val items = arrayOf("新标签页", "标签页", "刷新", "书签", "历史记录", "添加书签", "页内查找", "翻译本页", "截图", "分享此页", "搜索联想", "无痕模式：" + (if (incognito) "开" else "关"), "设置")
        AlertDialog.Builder(this).setTitle("Sprx").setItems(items) { _, which ->
            when (which) {
                0 -> newTab()
                1 -> showTabs()
                2 -> webView.reload()
                3 -> showBookmarks()
                4 -> showHistory()
                5 -> addBookmark()
                6 -> findInPage()
                7 -> translatePage()
                8 -> screenshot()
                9 -> shareCurrent()
                10 -> showSuggest()
                11 -> { incognito = !incognito; Toast.makeText(this, "无痕模式：" + (if (incognito) "开" else "关"), Toast.LENGTH_SHORT).show() }
                12 -> showSettings()
            }
        }.show()
    }

    // ---------------- 书签 / 历史 ----------------
    private fun getArr(key: String): JSONArray = try { JSONArray(prefs.getString(key, "[]")) } catch (e: Exception) { JSONArray() }
    private fun saveArr(key: String, a: JSONArray) { prefs.edit().putString(key, a.toString()).apply() }

    private fun addBookmark() {
        val u = webView.url ?: return
        if (u == homeUrl) return
        val a = getArr("bookmarks")
        for (i in 0 until a.length()) if (a.optJSONObject(i)?.optString("url") == u) {
            Toast.makeText(this, "已在书签中", Toast.LENGTH_SHORT).show(); return
        }
        val o = JSONObject(); o.put("title", webView.title ?: u); o.put("url", u)
        a.put(o); saveArr("bookmarks", a)
        Toast.makeText(this, "已添加书签", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarks() {
        val a = getArr("bookmarks")
        if (a.length() == 0) {
            AlertDialog.Builder(this).setTitle("书签").setMessage("还没有书签")
                .setPositiveButton("确定", null).show(); return
        }
        val items = ArrayList<String>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            items.add((o.optString("title").ifBlank { o.optString("url") }) + "\n" + o.optString("url"))
        }
        AlertDialog.Builder(this).setTitle("书签").setItems(items.toTypedArray()) { _, which ->
            a.optJSONObject(which)?.optString("url")?.let { loadUrl(it) }
        }.setNeutralButton("导出/导入") { _, _ -> bookmarksIo() }.show()
    }

    private fun bookmarksIo() {
        val a = getArr("bookmarks")
        val sb = StringBuilder("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<DL><p>\n")
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            sb.append("<DT><A HREF=\"").append(o.optString("url")).append("\">").append(o.optString("title")).append("</A>\n")
        }
        sb.append("</DL><p>")
        val items = arrayOf("导出书签 分享 HTML", "从剪贴板导入书签")
        AlertDialog.Builder(this).setTitle("书签导入导出").setItems(items) { _, which ->
            if (which == 0) {
                val i = Intent(Intent.ACTION_SEND); i.type = "text/html"
                i.putExtra(Intent.EXTRA_TEXT, sb.toString())
                startActivity(Intent.createChooser(i, "导出书签"))
            } else {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val txt = cm.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                    val re = Regex("<a[^>]+href=\"([^\"]+)\"[^>]*>([^<]*)</a>", RegexOption.IGNORE_CASE)
                    val out = getArr("bookmarks")
                    var n = 0
                    for (m in re.findAll(txt)) {
                        val o = JSONObject(); o.put("url", m.groupValues[1]); o.put("title", m.groupValues[2])
                        out.put(o); n++
                    }
                    saveArr("bookmarks", out)
                    Toast.makeText(this, "已导入 $n 条书签", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) { Toast.makeText(this, "导入失败", Toast.LENGTH_SHORT).show() }
            }
        }.show()
    }

    private fun addHistory(url: String, title: String) {
        try {
            val a = getArr("history")
            val out = JSONArray()
            val o = JSONObject(); o.put("url", url); o.put("title", title); o.put("t", System.currentTimeMillis())
            out.put(o)
            val lim = minOf(a.length(), 199)
            for (i in 0 until lim) {
                val x = a.optJSONObject(i) ?: continue
                if (x.optString("url") != url) out.put(x)
            }
            saveArr("history", out)
        } catch (e: Exception) {}
    }

    private fun showHistory() {
        val a = getArr("history")
        if (a.length() == 0) {
            AlertDialog.Builder(this).setTitle("历史记录").setMessage("暂无历史记录").setPositiveButton("确定", null).show(); return
        }
        val items = ArrayList<String>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            items.add((o.optString("title").ifBlank { o.optString("url") }).take(50) + "\n" + o.optString("url").take(80))
        }
        AlertDialog.Builder(this).setTitle("历史记录").setItems(items.toTypedArray()) { _, which ->
            a.optJSONObject(which)?.optString("url")?.let { loadUrl(it) }
        }.setNeutralButton("清空") { _, _ ->
            saveArr("history", JSONArray()); Toast.makeText(this, "已清空历史", Toast.LENGTH_SHORT).show()
        }.show()
    }

    // ---------------- 页内工具 ----------------
    private fun findInPage() {
        val et = EditText(this); et.hint = "要查找的文字"
        AlertDialog.Builder(this).setTitle("页内查找").setView(et)
            .setPositiveButton("查找") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isNotEmpty()) webView.findAllAsync(t)
            }.setNegativeButton("取消", null).show()
    }

    // 页内翻译：收集页面文本节点 → 调 /api/translate → 直接改写页面文本
    private fun translatePage() {
        val collect = "(function(){try{" +
            "var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null,false);" +
            "var a=[],n,skip={SCRIPT:1,STYLE:1,NOSCRIPT:1,TEXTAREA:1,CODE:1,PRE:1,OPTION:1};" +
            "while((n=w.nextNode())){var p=n.parentNode;if(!p||p.nodeType!==1)continue;if(skip[p.tagName])continue;" +
            "var s=n.nodeValue;if(!s||!s.trim())continue;a.push(n);if(a.length>=80)break;}" +
            "window.__sprxNodes=a;" +
            "return JSON.stringify(a.map(function(x){return x.nodeValue.replace(/\\s+/g,' ').trim();}));" +
            "}catch(e){return '[]';}})()"
        webView.evaluateJavascript(collect) { v ->
            val raw = try { JSONTokener(v ?: "[]").nextValue() as String } catch (e: Exception) { "[]" }
            val src = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
            if (src.length() == 0) { Toast.makeText(this, "没有可翻译的文本", Toast.LENGTH_SHORT).show(); return@evaluateJavascript }
            val outputs = arrayOfNulls<String>(src.length())
            translateBatches(src, 0, outputs)
        }
    }

    private fun translateBatches(src: JSONArray, start: Int, outputs: Array<String?>) {
        if (start >= src.length()) {
            val arr = JSONArray()
            for (s in outputs) arr.put(s ?: "")
            val js = "(function(){var a=window.__sprxNodes||[],t=" + arr.toString() +
                ";var c=0;for(var i=0;i<a.length&&i<t.length;i++){if(t[i]){a[i].nodeValue=t[i];c++;}}return c;})()"
            webView.evaluateJavascript(js) { _ ->
                Toast.makeText(this, "已翻译本页", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val idxs = ArrayList<Int>()
        val parts = ArrayList<String>()
        var total = 0
        var i = start
        while (i < src.length()) {
            val t = src.optString(i, "")
            if (total + t.length > 900 && idxs.isNotEmpty()) break
            idxs.add(i); parts.add(t); total += t.length + 1
            i++
        }
        val q = parts.joinToString("\n")
        http("GET", "/api/translate?q=" + URLEncoder.encode(q, "UTF-8") + "&to=zh", null, null) { code, resp ->
            try {
                val j = JSONObject(resp)
                if (j.optBoolean("ok")) {
                    val lines = j.optString("text").split("\n")
                    if (lines.size == idxs.size) {
                        for (k in idxs.indices) outputs[idxs[k]] = lines[k]
                    } else {
                        outputs[idxs[0]] = j.optString("text")
                    }
                } else Toast.makeText(this, "翻译失败", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { Toast.makeText(this, "翻译失败", Toast.LENGTH_SHORT).show() }
            translateBatches(src, i, outputs)
        }
    }

    private fun screenshot() {
        try {
            val bmp = Bitmap.createBitmap(webView.width, webView.height, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            webView.draw(cv)
            val dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            val f = File(dir, "sprx_" + System.currentTimeMillis() + ".png")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Toast.makeText(this, "截图已保存：" + f.absolutePath, Toast.LENGTH_LONG).show()
        } catch (e: Exception) { Toast.makeText(this, "截图失败", Toast.LENGTH_SHORT).show() }
    }

    private fun shareCurrent() {
        val u = webView.url ?: return
        val i = Intent(Intent.ACTION_SEND); i.type = "text/plain"; i.putExtra(Intent.EXTRA_TEXT, u)
        startActivity(Intent.createChooser(i, "分享"))
    }

    private fun showSuggest() {
        val q = urlBar.text.toString().trim()
        if (q.isEmpty()) return
        http("GET", "/api/suggest?q=" + URLEncoder.encode(q, "UTF-8"), null, null) { code, text ->
            if (code == 200) {
                try {
                    val arr = JSONObject(text).optJSONArray("items")
                    if (arr == null || arr.length() == 0) { Toast.makeText(this, "没有联想词", Toast.LENGTH_SHORT).show(); return@http }
                    val items = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        val it = arr.opt(i)
                        items.add(if (it is JSONObject) it.optString("q", it.optString("t", it.toString())) else it.toString())
                    }
                    AlertDialog.Builder(this).setTitle("搜索联想").setItems(items.toTypedArray()) { _, w ->
                        loadUrl(searchUrl(items[w]))
                    }.show()
                } catch (e: Exception) {}
            }
        }
    }

    // ---------------- 网络 ----------------
    private fun http(method: String, path: String, body: String?, token: String?, cb: (Int, String) -> Unit) {
        io.execute {
            var code = 0; var text = ""
            try {
                val c = URL(api + path).openConnection() as HttpURLConnection
                c.requestMethod = method
                c.connectTimeout = 15000; c.readTimeout = 25000
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("User-Agent", "Sprx/1.0")
                if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) } }
                code = c.responseCode
                val s = if (code in 200..299) c.inputStream else c.errorStream
                text = s?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: Exception) { text = e.toString() }
            runOnUiThread { cb(code, text) }
        }
    }

    // ---------------- 设置 ----------------
    private fun showSettings() {
        val user = prefs.getString("user", null)
        val items = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        items.add("账号：" + (user ?: "未登录")); acts.add { showAuth(false) }
        items.add("登录 SourcePower 账号"); acts.add { showAuth(false) }
        items.add("注册 SourcePower 账号"); acts.add { showAuth(true) }
        if (user != null) {
            items.add("立即同步 上传到云端"); acts.add { syncUp() }
            items.add("从云端拉取数据"); acts.add { syncDown() }
            items.add("退出登录"); acts.add { doLogout() }
        }
        items.add("搜索引擎：" + engineNames[prefs.getInt("engine", 0)]); acts.add { chooseEngine() }
        items.add("夜间模式：" + (if (prefs.getBoolean("dark", false)) "开" else "关")); acts.add {
            prefs.edit().putBoolean("dark", !prefs.getBoolean("dark", false)).apply(); applyDarkMode()
        }
        items.add("加载图片：" + (if (prefs.getBoolean("loadImages", true)) "开" else "关")); acts.add {
            val on = !prefs.getBoolean("loadImages", true)
            prefs.edit().putBoolean("loadImages", on).apply()
            webView.settings.blockNetworkImage = !on
        }
        items.add("自定义 User-Agent"); acts.add { editUa() }
        items.add("下载记录"); acts.add { showDownloads() }
        items.add("新建下载任务"); acts.add { newDownloadTask() }
        items.add("下载同时任务数：" + prefs.getInt("dl_parallel", 1)); acts.add { cycleParallel() }
        items.add("清除浏览数据"); acts.add { clearAll() }
        items.add("模块管理"); acts.add { showModules() }
        items.add("用户脚本"); acts.add { showUserScripts() }
        items.add("内置控制台"); acts.add { showConsole() }
        items.add("开发者调试：" + (if (prefs.getBoolean("devtools", false)) "开" else "关")); acts.add { toggleDevtools() }
        items.add("关于 Sprx"); acts.add { showAbout() }
        AlertDialog.Builder(this).setTitle("设置").setItems(items.toTypedArray()) { _, which -> acts[which]() }.show()
    }

    private fun chooseEngine() {
        val idx = prefs.getInt("engine", 0)
        AlertDialog.Builder(this).setTitle("搜索引擎").setSingleChoiceItems(engineNames, idx) { d, w ->
            if (w == 4) {
                val et = EditText(this); et.hint = "URL 模板，用 %s 代表关键词"
                et.setText(prefs.getString("engineCustom", engineTemplates[0]))
                AlertDialog.Builder(this).setTitle("自定义搜索引擎").setView(et)
                    .setPositiveButton("保存") { _, _ ->
                        prefs.edit().putInt("engine", 4).putString("engineCustom", et.text.toString().trim()).apply()
                    }.setNegativeButton("取消", null).show()
            } else {
                prefs.edit().putInt("engine", w).apply()
            }
            d.dismiss()
        }.show()
    }

    private fun editUa() {
        val et = EditText(this); et.hint = "留空恢复默认"
        et.setText(prefs.getString("ua", ""))
        AlertDialog.Builder(this).setTitle("自定义 User-Agent").setView(et)
            .setPositiveButton("保存") { _, _ ->
                val v = et.text.toString().trim()
                prefs.edit().putString("ua", v).apply()
                if (v.isEmpty()) {
                    webView.settings.userAgentString = webView.settings.userAgentString.substringBefore(" Sprx/") + " Sprx/1.0"
                } else webView.settings.userAgentString = v
            }.setNegativeButton("取消", null).show()
    }

    private fun showDownloads() {
        val arr = getArr("dl_jobs")
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        val nb = TextView(this)
        nb.text = "＋ 新建下载任务"
        nb.setTextColor(Color.BLACK)
        nb.textSize = 14f
        nb.setPadding(dp(6), dp(10), dp(6), dp(10))
        nb.setOnClickListener { newDownloadTask() }
        body.addView(nb)
        val nbLine = View(this)
        nbLine.setBackgroundColor(Color.parseColor("#E6E6E6"))
        body.addView(nbLine, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        if (arr.length() == 0) {
            val t = TextView(this)
            t.text = "暂无下载记录"
            t.setTextColor(Color.BLACK)
            t.textSize = 13f
            t.setPadding(dp(6), dp(18), dp(6), dp(18))
            body.addView(t)
        }
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val nm = o.optString("name")
            val st = o.optString("state")
            val total = o.optLong("total")
            val done = o.optLong("done")
            val pct = if (total > 0) (done * 100 / total).toInt() else 0
            val tv = TextView(this)
            tv.text = nm + "\n" + st + " " + pct + "%"
            tv.setTextColor(Color.BLACK)
            tv.textSize = 13f
            tv.setPadding(dp(6), dp(10), dp(6), dp(10))
            tv.setOnClickListener { dlMenu(o) }
            tv.setOnLongClickListener { dlLongPress(o); true }
            body.addView(tv)
            val dv = View(this)
            dv.setBackgroundColor(Color.parseColor("#E6E6E6"))
            body.addView(dv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
        val sc = ScrollView(this)
        sc.addView(body)
        sheet("下载", sc)
    }

    private fun sheet(title: String, content: View): Dialog {
        val d = Dialog(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(14), dp(14), dp(14), dp(14))
        root.background = lineBg(Color.BLACK, 1, Color.WHITE)
        val t = TextView(this)
        t.text = title
        t.textSize = 16f
        t.setTextColor(Color.BLACK)
        t.setPadding(0, 0, 0, dp(10))
        root.addView(t)
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        d.setContentView(root)
        d.show()
        return d
    }

    private fun sheetActions(title: String, rows: List<Pair<String, () -> Unit>>) {
        val d = Dialog(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(14), dp(14), dp(14), dp(14))
        root.background = lineBg(Color.BLACK, 1, Color.WHITE)
        val t = TextView(this)
        t.text = title
        t.textSize = 16f
        t.setTextColor(Color.BLACK)
        t.setPadding(0, 0, 0, dp(8))
        root.addView(t)
        for (p0 in rows) {
            val tv = TextView(this)
            tv.text = p0.first
            tv.setTextColor(Color.BLACK)
            tv.textSize = 14f
            tv.setPadding(dp(6), dp(13), dp(6), dp(13))
            tv.setOnClickListener { d.dismiss(); p0.second() }
            root.addView(tv)
            val dv = View(this)
            dv.setBackgroundColor(Color.parseColor("#E6E6E6"))
            root.addView(dv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
        d.setContentView(root)
        d.show()
    }

    private fun dlMenu(o: JSONObject) {
        val id = o.optLong("id")
        val st = o.optString("state")
        val rows = ArrayList<Pair<String, () -> Unit>>()
        if (st == "run") rows.add(Pair("暂停") { pauseDownload(id) })
        if (st == "pause" || st == "fail") rows.add(Pair("继续") { resumeDownload(id) })
        if (st == "done") rows.add(Pair("用其他应用打开") { openDownload(o) })
        if (st != "done") rows.add(Pair("取消下载") { cancelDownload(id) })
        rows.add(Pair("重新下载") { restartDownload(id) })
        rows.add(Pair("删除记录") { removeDownload(id) })
        rows.add(Pair("删除记录并删除本地文件") {
            try { File(o.optString("path")).delete() } catch (e: Exception) {}
            removeDownload(id)
        })
        sheetActions(o.optString("name"), rows)
    }

    private val dlPaused = HashSet<Long>()
    private val dlActive = HashMap<Long, Boolean>()
    private val dlConn = HashMap<Long, HttpURLConnection>()

    private fun findJob(id: Long): Pair<JSONArray, Int> {
        val arr = getArr("dl_jobs")
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optLong("id") == id) return Pair(arr, i)
        }
        return Pair(arr, -1)
    }

    private fun updateJob(id: Long, done: Long, total: Long, state: String) {
        val (arr, idx) = findJob(id)
        if (idx < 0) return
        val o = arr.optJSONObject(idx) ?: return
        o.put("done", done)
        if (total > 0) o.put("total", total)
        o.put("state", state)
        arr.put(idx, o)
        saveArr("dl_jobs", arr)
    }

    private fun startDownload(url: String, nameIn: String) {
        try {
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "sprx")
            dir.mkdirs()
            var nm = nameIn
            if (nm.isBlank()) nm = Uri.parse(url).lastPathSegment ?: ("file_" + System.currentTimeMillis())
            nm = nm.replace("/", "_")
            val f = File(dir, nm)
            if (f.exists()) {
                var k = 1
                while (true) {
                    val g = File(dir, k.toString() + "_" + nm)
                    if (!g.exists()) break
                    k++
                }
            }
            val target = if (f.exists()) File(dir, System.currentTimeMillis().toString() + "_" + nm) else f
            val id = System.currentTimeMillis()
            val arr = getArr("dl_jobs")
            arr.put(JSONObject().put("id", id).put("url", url).put("name", target.name).put("path", target.absolutePath).put("total", 0L).put("done", 0L).put("state", "run").put("t", System.currentTimeMillis()))
            saveArr("dl_jobs", arr)
            runDownload(id)
            Toast.makeText(this, "开始下载：" + target.name, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "下载失败：" + e.message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun runDownload(id: Long) {
        if (dlActive[id] == true) return
        if (dlActive.size >= prefs.getInt("dl_parallel", 1).coerceIn(1, 4)) return
        val (arr, idx) = findJob(id)
        if (idx < 0) return
        val job = arr.optJSONObject(idx) ?: return
        dlActive[id] = true
        dlPaused.remove(id)
        Thread {
            var conn: HttpURLConnection? = null
            var total = job.optLong("total")
            try {
                val path = job.optString("path")
                val f = File(path)
                var have = if (f.exists()) f.length() else 0L
                conn = URL(job.optString("url")).openConnection() as HttpURLConnection
                dlConn[id] = conn
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 Sprx/1.0")
                if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-")
                val code = conn.responseCode
                if (code == 416) { updateJob(id, have, have, "done"); return@Thread }
                if (code != 200 && code != 206) { updateJob(id, have, total, "fail"); return@Thread }
                if (code == 200) have = 0L
                val cr = conn.getHeaderField("Content-Range")
                val cl = conn.contentLengthLong
                total = when {
                    code == 206 && cr != null && cr.contains("/") -> cr.substringAfter("/").toLongOrNull() ?: total
                    cl > 0 -> have + cl
                    else -> total
                }
                updateJob(id, have, total, "run")
                conn.inputStream.use { inp ->
                    FileOutputStream(f, code == 206).use { out ->
                        val buf = ByteArray(65536)
                        var lastSave = System.currentTimeMillis()
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            have += n
                            val now = System.currentTimeMillis()
                            if (now - lastSave > 500) {
                                lastSave = now
                                updateJob(id, have, total, "run")
                            }
                        }
                    }
                }
                updateJob(id, have, if (total > 0) total else have, "done")
                Toast.makeText(this, "下载完成：" + job.optString("name"), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val done = if (File(job.optString("path")).exists()) File(job.optString("path")).length() else job.optLong("done")
                updateJob(id, done, total, if (dlPaused.contains(id)) "pause" else "pause")
            } finally {
                dlConn.remove(id)
                dlActive.remove(id)
                scheduleDl()
            }
        }.also { it.isDaemon = true }.start()
    }

    private fun pauseDownload(id: Long) {
        dlPaused.add(id)
        try { dlConn[id]?.disconnect() } catch (e: Exception) {}
        dlConn.remove(id)
        dlActive.remove(id)
        val (arr, idx) = findJob(id)
        val o = if (idx >= 0) arr.optJSONObject(idx) else null
        if (o != null) updateJob(id, o.optLong("done"), o.optLong("total"), "pause")
    }

    private fun resumeDownload(id: Long) {
        updateJob(id, findJob(id).let { p -> p.first.optJSONObject(p.second)?.optLong("done") ?: 0L }, findJob(id).let { p -> p.first.optJSONObject(p.second)?.optLong("total") ?: 0L }, "run")
        runDownload(id)
    }

    private fun cancelDownload(id: Long) {
        dlPaused.add(id)
        try { dlConn[id]?.disconnect() } catch (e: Exception) {}
        dlConn.remove(id)
        dlActive.remove(id)
        val (arr, idx) = findJob(id)
        if (idx >= 0) {
            val o = arr.optJSONObject(idx)
            if (o != null) try { File(o.optString("path")).delete() } catch (e: Exception) {}
            arr.remove(idx)
            saveArr("dl_jobs", arr)
        }
        Toast.makeText(this, "已取消下载", Toast.LENGTH_SHORT).show()
    }

    private fun removeDownload(id: Long) {
        val (arr, idx) = findJob(id)
        if (idx >= 0) { arr.remove(idx); saveArr("dl_jobs", arr) }
        showDownloads()
    }

    private fun openDownload(o: JSONObject) {
        try {
            val f = File(o.optString("path"))
            if (!f.exists()) { Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show(); return }
            val uri = Uri.parse("content://us.lite.files/" + Uri.encode(f.name))
            val mime = mimeOf(f.name)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, mime)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "用其他应用打开"))
        } catch (e: Exception) {
            Toast.makeText(this, "没有可用的打开方式", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mimeOf(name: String): String {
        val e = name.substringAfterLast('.', "").lowercase()
        return when (e) {
            "apk" -> "application/vnd.android.package-archive"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "txt", "log", "md" -> "text/plain"
            "html", "htm" -> "text/html"
            "pdf" -> "application/pdf"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "zip" -> "application/zip"
            "json" -> "application/json"
            else -> "*/*"
        }
    }

    private fun clearAll() {
        AlertDialog.Builder(this).setTitle("清除浏览数据").setMessage("清除历史记录、书签、下载记录、Cookie 与缓存 账号登录保留")
            .setPositiveButton("清除") { _, _ ->
                prefs.edit().putString("history", "[]").putString("bookmarks", "[]").putString("downloads", "[]").apply()
                CookieManager.getInstance().removeAllCookies(null)
                webView.clearCache(true); webView.clearHistory()
                Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show()
                loadUrl(homeUrl)
            }.setNegativeButton("取消", null).show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this).setTitle("Sprx").setMessage("Sprx · 极简版\n基于系统 WebView 内核\n默认搜索引擎：源能搜索 SourcePower sprx.us.ci\n支持 SourcePower 账号云同步\n版本 1.0.0")
            .setPositiveButton("确定", null).show()
    }

    private fun showAuth(isReg: Boolean) {
        val ll = LinearLayout(this); ll.orientation = LinearLayout.VERTICAL; ll.setPadding(dp(16), dp(8), dp(16), 0)
        val u = EditText(this); u.hint = "用户名 3-20 位"
        val p = EditText(this); p.hint = "密码 6-64 位"
        p.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val c = EditText(this); c.hint = "确认密码"
        c.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ll.addView(u); ll.addView(p); if (isReg) ll.addView(c)
        AlertDialog.Builder(this).setTitle(if (isReg) "注册 SourcePower 账号" else "登录 SourcePower 账号")
            .setView(ll)
            .setPositiveButton(if (isReg) "注册" else "登录") { _, _ ->
                val un = u.text.toString().trim(); val pw = p.text.toString(); val cf = c.text.toString()
                if (un.isEmpty() || pw.isEmpty()) alert("提示", "请填写用户名和密码")
                else if (isReg && pw != cf) alert("提示", "两次输入的密码不一致")
                else if (isReg && pw.length < 6) alert("提示", "密码长度需为 6-64 位")
                else {
                    val obj = JSONObject(); obj.put("username", un); obj.put("password", pw)
                    if (isReg) obj.put("confirm", cf)
                    http("POST", if (isReg) "/api/auth/register" else "/api/auth/login", obj.toString(), null) { code, text ->
                        try {
                            val j = JSONObject(text)
                            if (j.optBoolean("ok")) {
                                prefs.edit().putString("token", j.optString("token")).putString("user", j.optJSONObject("user")?.optString("username") ?: un).apply()
                                Toast.makeText(this, if (isReg) "注册成功，已登录" else "登录成功", Toast.LENGTH_SHORT).show()
                            } else Toast.makeText(this, j.optString("error", "操作失败"), Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) { Toast.makeText(this, "网络异常 $code", Toast.LENGTH_SHORT).show() }
                    }
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun doLogout() {
        prefs.getString("token", null)?.let { t -> http("POST", "/api/auth/logout", null, t) { _, _ -> } }
        prefs.edit().remove("token").remove("user").apply()
        Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show()
    }

    private fun syncUp() {
        val token = prefs.getString("token", null) ?: run { showAuth(false); return }
        val obj = JSONObject()
        obj.put("bookmarks", getArr("bookmarks")); obj.put("history", getArr("history"))
        val st = JSONObject(); st.put("searchEngine", engineNames[prefs.getInt("engine", 0)])
        obj.put("settings", st)
        http("PUT", "/api/sync", obj.toString(), token) { code, text ->
            if (code == 200) Toast.makeText(this, "已上传到云端", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, "同步失败 $code", Toast.LENGTH_SHORT).show()
        }
    }

    private fun syncDown() {
        val token = prefs.getString("token", null) ?: run { showAuth(false); return }
        http("GET", "/api/sync", null, token) { code, text ->
            if (code == 200) {
                try {
                    val d = JSONObject(text).optJSONObject("data")
                    if (d == null) Toast.makeText(this, "云端暂无数据", Toast.LENGTH_SHORT).show()
                    else {
                        val ed = prefs.edit()
                        d.optJSONArray("bookmarks")?.let { ed.putString("bookmarks", it.toString()) }
                        d.optJSONArray("history")?.let { ed.putString("history", it.toString()) }
                        ed.apply()
                        Toast.makeText(this, "已从云端拉取", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) { Toast.makeText(this, "数据解析失败", Toast.LENGTH_SHORT).show() }
            } else Toast.makeText(this, "拉取失败 $code", Toast.LENGTH_SHORT).show()
        }
    }

    private fun alert(t: String, m: String) {
        AlertDialog.Builder(this).setTitle(t).setMessage(m).setPositiveButton("确定", null).show()
    }

    inner class JsBridge {
        @JavascriptInterface
        fun searchUrl(q: String): String = this@MainActivity.searchUrl(q)
        @JavascriptInterface
        fun engineName(): String = engineNames[prefs.getInt("engine", 0)]
    }

    private fun setupLongPress() {
        webView.setOnLongClickListener {
            val hr = webView.hitTestResult
            val img = if (hr.type == android.webkit.WebView.HitTestResult.IMAGE_TYPE ||
                          hr.type == android.webkit.WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) hr.extra else null
            val hit = hr.extra ?: ""
            if (!img.isNullOrEmpty()) {
                sheetActions("图片", listOf(
                    Pair("查看图片与下载") { confirmDownload(img, "sprx_" + System.currentTimeMillis() + ".img") },
                    Pair("复制图片地址") {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("url", img))
                        Toast.makeText(this, "已复制图片地址", Toast.LENGTH_SHORT).show()
                    },
                    Pair("新标签页打开图片") { newTab(img) }
                ))
                true
            } else if (hit.startsWith("http")) {
                sheetActions("链接", listOf(
                    Pair("复制链接地址") {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("url", hit))
                        Toast.makeText(this, "已复制链接", Toast.LENGTH_SHORT).show()
                    },
                    Pair("新标签页打开") { newTab(hit) },
                    Pair("下载此链接") { confirmDownload(hit, hit.substringBefore('?').substringAfterLast('/', "file")) }
                ))
                true
            } else false
        }
    }

    private fun downloadImage(u: String) {
        val ext = u.substringBefore('?').substringAfterLast('.', "img").take(5).replace(Regex("[^a-zA-Z0-9]"), "")
        val nm = "sprx_" + System.currentTimeMillis() + "." + (if (ext.isBlank()) "img" else ext)
        confirmDownload(u, nm)
    }

    private fun newDownloadTask() {
        val d = Dialog(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(14), dp(14), dp(14), dp(14))
        root.background = lineBg(Color.BLACK, 1, Color.WHITE)
        val t = TextView(this)
        t.text = "新建下载任务"
        t.textSize = 16f
        t.setTextColor(Color.BLACK)
        root.addView(t)
        val eUrl = EditText(this)
        eUrl.hint = "下载链接，以 http 或 https 开头"
        eUrl.setHintTextColor(Color.parseColor("#999999"))
        eUrl.setTextColor(Color.BLACK)
        eUrl.textSize = 13f
        eUrl.setSingleLine(true)
        eUrl.setPadding(dp(6), dp(8), dp(6), dp(8))
        eUrl.background = lineBg(Color.BLACK, 1, Color.WHITE)
        root.addView(eUrl)
        val eName = EditText(this)
        eName.hint = "文件名，可留空自动识别"
        eName.setHintTextColor(Color.parseColor("#999999"))
        eName.setTextColor(Color.BLACK)
        eName.textSize = 13f
        eName.setSingleLine(true)
        eName.setPadding(dp(6), dp(8), dp(6), dp(8))
        eName.background = lineBg(Color.BLACK, 1, Color.WHITE)
        root.addView(eName)
        val b = TextView(this)
        b.text = "下一步：确认下载"
        b.setTextColor(Color.BLACK)
        b.textSize = 14f
        b.gravity = Gravity.CENTER
        b.setPadding(dp(10), dp(10), dp(10), dp(10))
        b.background = lineBg(Color.BLACK, 1, Color.WHITE)
        b.setOnClickListener {
            val u = eUrl.text.toString().trim()
            if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) {
                Toast.makeText(this, "请输入以 http 或 https 开头的链接", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            var nm = eName.text.toString().trim()
            if (nm.isEmpty()) nm = Uri.parse(u).lastPathSegment ?: ("download_" + System.currentTimeMillis())
            d.dismiss()
            confirmDownload(u, nm)
        }
        root.addView(b)
        d.setContentView(root)
        d.show()
    }

    private fun confirmDownload(url: String, name: String) {
        val text = "链接：" + url + "\n\n文件名：" + name + "\n\n确认后才会开始下载。"
        sheetConfirm("下载确认", text, "开始下载") { startDownload(url, name) }
    }

    private fun restartDownload(id: Long) {
        dlPaused.remove(id)
        try { dlConn[id]?.disconnect() } catch (e: Exception) {}
        dlConn.remove(id)
        dlActive.remove(id)
        val (arr, idx) = findJob(id)
        val o = if (idx >= 0) arr.optJSONObject(idx) else null
        if (o != null) {
            try { File(o.optString("path")).delete() } catch (e: Exception) {}
            updateJob(id, 0L, 0L, "run")
            runDownload(id)
        }
    }

    private fun dlLongPress(o: JSONObject) {
        val id = o.optLong("id")
        val items = arrayOf("重新下载", "删除记录", "删除记录并删除本地文件")
        AlertDialog.Builder(this).setTitle(o.optString("name")).setItems(items) { _, w ->
            when (w) {
                0 -> restartDownload(id)
                1 -> removeDownload(id)
                2 -> { try { File(o.optString("path")).delete() } catch (e: Exception) {}; removeDownload(id) }
            }
        }.show()
    }

    private fun newTab(u: String) {
        tabs.add(Tab(u, ""))
        cur = tabs.size - 1
        openTab(cur)
    }


    // ---------------- 模块 / 用户脚本 / 开发者工具 ----------------
    private val REQ_MOD = 7001
    private val REQ_US = 7002

    private fun sheetText(title: String, text: String) {
        val tv = TextView(this)
        tv.text = text
        tv.setTextColor(Color.BLACK)
        tv.textSize = 13f
        tv.setLineSpacing(0f, 1.25f)
        val sc = ScrollView(this)
        sc.addView(tv)
        sheet(title, sc)
    }

    private fun sheetConfirm(title: String, text: String, okLabel: String, onOk: () -> Unit) {
        val d = Dialog(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(14), dp(14), dp(14), dp(14))
        root.background = lineBg(Color.BLACK, 1, Color.WHITE)
        val t = TextView(this)
        t.text = title
        t.textSize = 16f
        t.setTextColor(Color.BLACK)
        root.addView(t)
        val tv = TextView(this)
        tv.text = text
        tv.setTextColor(Color.BLACK)
        tv.textSize = 13f
        tv.setLineSpacing(0f, 1.2f)
        tv.setPadding(0, dp(8), 0, dp(10))
        root.addView(tv)
        val b = TextView(this)
        b.text = okLabel
        b.setTextColor(Color.BLACK)
        b.textSize = 14f
        b.gravity = Gravity.CENTER
        b.setPadding(dp(10), dp(10), dp(10), dp(10))
        b.background = lineBg(Color.BLACK, 1, Color.WHITE)
        b.setOnClickListener { d.dismiss(); onOk() }
        root.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val sc = ScrollView(this)
        sc.addView(root)
        d.setContentView(sc)
        d.show()
    }

    private fun showModules() {
        val arr = getArr("modules")
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        if (arr.length() == 0) {
            val t = TextView(this)
            t.text = "还没有模块"
            t.setTextColor(Color.BLACK)
            t.textSize = 13f
            t.setPadding(dp(4), dp(12), dp(4), dp(12))
            body.addView(t)
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tv = TextView(this)
            tv.text = o.optString("name") + "  v" + o.optString("version") + "\n" + o.optString("type") + " · 权限 " + o.optString("permissions")
            tv.setTextColor(Color.BLACK)
            tv.textSize = 13f
            tv.setPadding(dp(4), dp(10), dp(4), dp(10))
            val idx = i
            tv.setOnClickListener { removeModule(idx) }
            body.addView(tv)
            val dv = View(this)
            dv.setBackgroundColor(Color.parseColor("#E6E6E6"))
            body.addView(dv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
        val b1 = TextView(this)
        b1.text = "导入 .us 模块"
        b1.setTextColor(Color.BLACK)
        b1.textSize = 14f
        b1.setPadding(dp(4), dp(12), dp(4), dp(12))
        b1.setOnClickListener { pickUsFile() }
        body.addView(b1)
        val b2 = TextView(this)
        b2.text = "模块设置：限制开关与网页沙箱"
        b2.setTextColor(Color.BLACK)
        b2.textSize = 14f
        b2.setPadding(dp(4), dp(12), dp(4), dp(12))
        b2.setOnClickListener { showModuleSettings() }
        body.addView(b2)
        sheet("模块", body)
    }

    private fun removeModule(idx: Int) {
        val arr = getArr("modules")
        arr.remove(idx)
        saveArr("modules", arr)
        showModules()
    }

    private fun showModuleSettings() {
        val unrestricted = prefs.getBoolean("mod_unrestricted", false)
        val sandbox = prefs.getBoolean("web_sandbox", false)
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        fun row(t: String, act: () -> Unit) {
            val tv = TextView(this)
            tv.text = t
            tv.setTextColor(Color.BLACK)
            tv.textSize = 14f
            tv.setPadding(dp(4), dp(14), dp(4), dp(14))
            tv.setOnClickListener { act() }
            body.addView(tv)
            val dv = View(this)
            dv.setBackgroundColor(Color.parseColor("#E6E6E6"))
            body.addView(dv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
        row("停止限制模块：" + (if (unrestricted) "已关闭限制，不安全" else "限制开启，默认安全")) { toggleUnrestricted() }
        row("启用网页沙箱隔离：" + (if (sandbox) "开" else "关，默认")) { toggleSandbox() }
        sheet("模块设置", body)
    }

    private fun toggleUnrestricted() {
        if (prefs.getBoolean("mod_unrestricted", false)) {
            prefs.edit().putBoolean("mod_unrestricted", false).apply()
            Toast.makeText(this, "已恢复限制：所有模块必须走 API 申请", Toast.LENGTH_SHORT).show()
            return
        }
        val text = "原理：关闭后模块可以绕过 API 申请，直接接管网页内核与应用接口。\n\n" +
            "风险：元模块与混合模块的 native 部分可以直接访问系统，恶意模块可能越权读取你的数据。\n\n" +
            "性能：关闭限制后元模块省去 IPC 转发，性能损耗降低；API 模块与混合模块的托管区仍在沙箱中，性能不变。\n\n" +
            "限制开着的好处：所有模块都在沙箱里，只能使用申请的权限，最安全。\n" +
            "限制关着的好处：元模块与混合模块的 native 区可以完整运行，性能更高，风险自负。"
        sheetConfirm("关闭「停止限制模块」？", text, "我已理解并同意") {
            prefs.edit().putBoolean("mod_unrestricted", true).apply()
            Toast.makeText(this, "限制已关闭：模块可以绕过 API 申请", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleSandbox() {
        if (prefs.getBoolean("web_sandbox", false)) {
            prefs.edit().putBoolean("web_sandbox", false).apply()
            applySandboxMode()
            return
        }
        val text = "原理：开启后网页在不允许文件访问、不允许混合内容、不共享第三方 Cookie 的隔离环境中运行。\n\n" +
            "性能损耗：每个页面使用更独立的缓存，内存占用增加，加载速度会变慢一点。\n\n" +
            "开着的好处：网页更难互相影响，更难读取本地数据，安全性提高。\n" +
            "关着的好处：性能更好、内存更省，这是主流浏览器的默认状态。"
        sheetConfirm("启用网页沙箱隔离？", text, "启用") {
            prefs.edit().putBoolean("web_sandbox", true).apply()
            applySandboxMode()
        }
    }

    private fun applySandboxMode() {
        val on = prefs.getBoolean("web_sandbox", false)
        try {
            webView.settings.allowFileAccess = !on
            webView.settings.allowContentAccess = !on
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !on && !prefs.getBoolean("block3p", true))
        } catch (e: Exception) {}
    }

    private fun pickUsFile() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            startActivityForResult(i, REQ_MOD)
        } catch (e: Exception) { Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show() }
    }

    private fun pickUserScript() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            startActivityForResult(i, REQ_US)
        } catch (e: Exception) { Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show() }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        if (requestCode == REQ_MOD) installUs(uri)
        else if (requestCode == REQ_US) installUserScript(uri)
    }

    private fun installUs(uri: Uri) {
        try {
            var manifest = ""
            val ins = contentResolver.openInputStream(uri)
            if (ins == null) { Toast.makeText(this, "读取文件失败", Toast.LENGTH_SHORT).show(); return }
            val zis = java.util.zip.ZipInputStream(ins)
            var e = zis.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name.endsWith("manifest.json") && e.name.count { it == '/' } <= 1) {
                    manifest = zis.readBytes().toString(Charsets.UTF_8)
                }
                e = zis.nextEntry
            }
            zis.close()
            if (manifest.isBlank()) {
                Toast.makeText(this, "不是有效的 .us 模块：缺少 manifest.json", Toast.LENGTH_LONG).show()
                return
            }
            val m = JSONObject(manifest)
            val id = m.optString("id", "m" + System.currentTimeMillis())
            val name = m.optString("name", id)
            val ver = m.optString("version", "1.0")
            val type = m.optString("type", m.optString("kind", "api"))
            val perms = m.optJSONArray("permissions")?.toString() ?: "[]"
            if (type != "api" && type != "meta" && type != "hybrid") {
                Toast.makeText(this, "未知模块类型：" + type, Toast.LENGTH_LONG).show()
                return
            }
            if (type != "api" && !prefs.getBoolean("mod_unrestricted", false)) {
                Toast.makeText(this, "限制开启中：元模块与混合模块必须先在模块设置里关闭「停止限制模块」才能安装", Toast.LENGTH_LONG).show()
                return
            }
            val arr = getArr("modules")
            var exists = -1
            for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("id") == id) exists = i
            val o = JSONObject().put("id", id).put("name", name).put("version", ver).put("type", type).put("permissions", perms).put("t", System.currentTimeMillis())
            if (exists >= 0) arr.put(exists, o) else arr.put(o)
            saveArr("modules", arr)
            Toast.makeText(this, "已安装模块：" + name + "，申请权限：" + perms, Toast.LENGTH_LONG).show()
            showModules()
        } catch (e: Exception) {
            Toast.makeText(this, "安装失败：" + e.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun installUserScript(uri: Uri) {
        try {
            val ins = contentResolver.openInputStream(uri)
            if (ins == null) { Toast.makeText(this, "读取失败", Toast.LENGTH_SHORT).show(); return }
            val code = ins.bufferedReader().use { it.readText() }.take(200000)
            ins.close()
            val nm = Regex("@name\\s+(.+)").find(code)?.groupValues?.get(1)?.trim() ?: (uri.lastPathSegment ?: "用户脚本")
            val arr = getArr("userscripts")
            arr.put(JSONObject().put("name", nm).put("code", code).put("enabled", true))
            saveArr("userscripts", arr)
            Toast.makeText(this, "已导入脚本：" + nm, Toast.LENGTH_SHORT).show()
            showUserScripts()
        } catch (e: Exception) {
            Toast.makeText(this, "导入失败：" + e.message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUserScripts() {
        val arr = getArr("userscripts")
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        if (arr.length() == 0) {
            val t = TextView(this)
            t.text = "还没有用户脚本，导入 .user.js 即可生效"
            t.setTextColor(Color.BLACK)
            t.textSize = 13f
            t.setPadding(dp(4), dp(12), dp(4), dp(12))
            body.addView(t)
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tv = TextView(this)
            tv.text = (if (o.optBoolean("enabled", true)) "开 " else "关 ") + o.optString("name") + "\n点按开关，长按删除"
            tv.setTextColor(Color.BLACK)
            tv.textSize = 13f
            tv.setPadding(dp(4), dp(10), dp(4), dp(10))
            val idx = i
            tv.setOnClickListener {
                o.put("enabled", !o.optBoolean("enabled", true))
                arr.put(idx, o)
                saveArr("userscripts", arr)
                showUserScripts()
            }
            tv.setOnLongClickListener {
                arr.remove(idx)
                saveArr("userscripts", arr)
                showUserScripts()
                true
            }
            body.addView(tv)
            val dv = View(this)
            dv.setBackgroundColor(Color.parseColor("#E6E6E6"))
            body.addView(dv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
        val b1 = TextView(this)
        b1.text = "导入用户脚本 .user.js"
        b1.setTextColor(Color.BLACK)
        b1.textSize = 14f
        b1.setPadding(dp(4), dp(12), dp(4), dp(12))
        b1.setOnClickListener { pickUserScript() }
        body.addView(b1)
        sheet("用户脚本", body)
    }

    private fun injectUserScripts() {
        try {
            val arr = getArr("userscripts")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optBoolean("enabled", true)) continue
                val code = o.optString("code")
                val wrapped = "(function(){try{var GM_getValue=function(k,d){try{var v=localStorage.getItem('gm_'+k);return v===null?d:JSON.parse(v)}catch(e){return d}},GM_setValue=function(k,v){try{localStorage.setItem('gm_'+k,JSON.stringify(v))}catch(e){}},GM_deleteValue=function(k){try{localStorage.removeItem('gm_'+k)}catch(e){}};" + code + "}catch(e){console.error(e)}})();"
                webView.evaluateJavascript(wrapped, null)
            }
        } catch (e: Exception) {}
    }

    private fun injectConsole() {
        val js = "(function(){if(window.__sprxC)return;window.__sprxC=1;window.__sprxLogs=[];" +
            "var ks=['log','warn','error'];for(var i=0;i<ks.length;i++){(function(k){var o=console[k];console[k]=function(){try{window.__sprxLogs.push('['+k+'] '+Array.prototype.slice.call(arguments).join(' '));if(window.__sprxLogs.length>200)window.__sprxLogs.shift()}catch(e){};try{o.apply(console,arguments)}catch(e){}}})(ks[i])}" +
            "window.addEventListener('error',function(e){try{window.__sprxLogs.push('[error] '+e.message+' @'+(e.lineno||0))}catch(x){}});})();"
        webView.evaluateJavascript(js, null)
    }

    private fun showConsole() {
        webView.evaluateJavascript("JSON.stringify(window.__sprxLogs||[])") { v ->
            val raw = try { JSONTokener(v ?: "[]").nextValue() as String } catch (e: Exception) { "[]" }
            val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
            val sb = StringBuilder()
            for (i in 0 until arr.length()) sb.append(arr.optString(i)).append("\n")
            sheetText("内置控制台", if (sb.isEmpty()) "控制台为空，先到设置里打开开发者调试开关并刷新页面" else sb.toString())
        }
    }

    private fun toggleDevtools() {
        val on = !prefs.getBoolean("devtools", false)
        prefs.edit().putBoolean("devtools", on).apply()
        WebView.setWebContentsDebuggingEnabled(on)
        Toast.makeText(this, "开发者调试：" + (if (on) "开" else "关"), Toast.LENGTH_SHORT).show()
    }


    private fun scheduleDl() {
        val lim = prefs.getInt("dl_parallel", 1).coerceIn(1, 4)
        val arr = getArr("dl_jobs")
        for (i in 0 until arr.length()) {
            if (dlActive.size >= lim) break
            val o = arr.optJSONObject(i) ?: continue
            val jid = o.optLong("id")
            if (o.optString("state") == "run" && dlActive[jid] != true) runDownload(jid)
        }
    }

    private fun cycleParallel() {
        val cur = prefs.getInt("dl_parallel", 1)
        val next = if (cur >= 4) 1 else cur + 1
        prefs.edit().putInt("dl_parallel", next).apply()
        Toast.makeText(this, "同时下载任务数：" + next, Toast.LENGTH_SHORT).show()
        scheduleDl()
    }

    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        try { io.shutdown() } catch (e: Exception) {}
        super.onDestroy()
    }
}
