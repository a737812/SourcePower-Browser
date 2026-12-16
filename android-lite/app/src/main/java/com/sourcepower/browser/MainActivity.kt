package com.sourcepower.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var tabBtn: TextView

    private val api = "https://sprx.us.ci"
    private val homeUrl = "file:///android_asset/home.html"
    private val searchUrl = "https://sprx.us.ci/search?q="

    private val tabs = ArrayList<Tab>()
    private var cur = 0
    private val io = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("sp_browser", Context.MODE_PRIVATE) }

    data class Tab(var url: String = "file:///android_asset/home.html", var title: String = "首页")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        tabs.add(Tab())
        cur = 0
        openTab(0, false)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data
        if (data != null) {
            val u = data.toString()
            if (u.startsWith("http://") || u.startsWith("https://")) loadUrl(u)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)

        // 顶部工具栏
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(Color.WHITE)
        bar.setPadding(dp(4), dp(4), dp(4), dp(4))

        fun toolBtn(text: String, w: Int = 36, act: () -> Unit): TextView {
            val b = TextView(this)
            b.text = text
            b.textSize = 18f
            b.gravity = Gravity.CENTER
            b.setTextColor(Color.BLACK)
            b.layoutParams = LinearLayout.LayoutParams(dp(w), dp(40))
            b.setOnClickListener { act() }
            return b
        }

        bar.addView(toolBtn("◀") { if (webView.canGoBack()) webView.goBack() })
        bar.addView(toolBtn("▶") { if (webView.canGoForward()) webView.goForward() })
        bar.addView(toolBtn("⌂") { loadUrl(homeUrl) })

        urlBar = EditText(this)
        urlBar.hint = "搜索或输入网址"
        urlBar.textSize = 14f
        urlBar.setSingleLine(true)
        urlBar.setSelectAllOnFocus(true)
        urlBar.setBackgroundColor(Color.TRANSPARENT)
        urlBar.layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        urlBar.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        urlBar.setOnEditorActionListener { _, _, _ -> smartGo(urlBar.text.toString()); true }
        bar.addView(urlBar)

        tabBtn = toolBtn("1", 30) { showTabs() }
        bar.addView(tabBtn)
        bar.addView(toolBtn("⋮", 30) { showMenu() })

        root.addView(bar)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.max = 100
        progressBar.visibility = View.GONE
        root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        webView = WebView(this)
        webView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(webView)
        setContentView(root)

        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.userAgentString = s.userAgentString + " SourcePowerBrowser/1.0-Lite"
        CookieManager.getInstance().setAcceptCookie(true)

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url != null) {
                    if (cur in tabs.indices) {
                        tabs[cur].url = url
                        tabs[cur].title = view?.title ?: ""
                    }
                    if (url != homeUrl) urlBar.setText(url)
                    if (url.startsWith("http")) addHistory(url, view?.title ?: "")
                    tabBtn.text = tabs.size.toString()
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress >= 100) {
                    progressBar.visibility = View.GONE
                } else {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                }
            }
        }
        webView.setDownloadListener { url, _, _, _, _ ->
            try {
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                val req = android.app.DownloadManager.Request(Uri.parse(url))
                req.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                dm.enqueue(req)
                Toast.makeText(this, "开始下载", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "下载失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openTab(i: Int, load: Boolean = true) {
        if (i !in tabs.indices) return
        cur = i
        tabBtn.text = tabs.size.toString()
        if (load) {
            val t = tabs[cur]
            if (t.url.startsWith("http")) loadUrl(t.url) else loadUrl(homeUrl)
        } else {
            loadUrl(tabs[cur].url)
        }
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
            t == "about:blank" -> t
            t.contains(" ") || !t.contains(".") -> searchUrl + URLEncoder.encode(t, "UTF-8")
            else -> "https://" + t
        }
        loadUrl(target)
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
        if (tabs.isEmpty()) {
            tabs.add(Tab())
            cur = 0
        } else if (cur >= tabs.size) cur = tabs.size - 1
        openTab(cur)
    }

    private fun showMenu() {
        val items = arrayOf("新标签页", "刷新", "书签", "历史记录", "添加书签", "设置", "分享此页")
        AlertDialog.Builder(this).setTitle("菜单").setItems(items) { _, which ->
            when (which) {
                0 -> newTab()
                1 -> webView.reload()
                2 -> showBookmarks()
                3 -> showHistory()
                4 -> addBookmark()
                5 -> showSettings()
                6 -> shareCurrent()
            }
        }.show()
    }

    private fun shareCurrent() {
        val u = webView.url ?: return
        try {
            val i = Intent(Intent.ACTION_SEND)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, u)
            startActivity(Intent.createChooser(i, "分享"))
        } catch (e: Exception) {}
    }

    // ---------- 书签 / 历史 ----------
    private fun getBookmarks(): JSONArray {
        return try { JSONArray(prefs.getString("bookmarks", "[]")) } catch (e: Exception) { JSONArray() }
    }

    private fun saveBookmarks(a: JSONArray) {
        prefs.edit().putString("bookmarks", a.toString()).apply()
    }

    private fun addBookmark() {
        val u = webView.url ?: return
        if (u == homeUrl) return
        val title = webView.title ?: u
        val a = getBookmarks()
        for (i in 0 until a.length()) {
            if (a.optJSONObject(i)?.optString("url") == u) {
                Toast.makeText(this, "已在书签中", Toast.LENGTH_SHORT).show()
                return
            }
        }
        val o = JSONObject(); o.put("title", title); o.put("url", u)
        a.put(o)
        saveBookmarks(a)
        Toast.makeText(this, "已添加书签", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarks() {
        val a = getBookmarks()
        if (a.length() == 0) {
            AlertDialog.Builder(this).setTitle("书签").setMessage("还没有书签。可在菜单里添加当前页面。")
                .setPositiveButton("确定", null).show()
            return
        }
        val items = ArrayList<String>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            items.add((o.optString("title").ifBlank { o.optString("url") }) + "\n" + o.optString("url"))
        }
        AlertDialog.Builder(this).setTitle("书签").setItems(items.toTypedArray()) { _, which ->
            val o = a.optJSONObject(which) ?: return@setItems
            loadUrl(o.optString("url"))
        }.setNeutralButton("添加当前页") { _, _ -> addBookmark() }.show()
    }

    private fun getHistory(): JSONArray {
        return try { JSONArray(prefs.getString("history", "[]")) } catch (e: Exception) { JSONArray() }
    }

    private fun addHistory(url: String, title: String) {
        try {
            val a = getHistory()
            val o = JSONObject()
            o.put("url", url); o.put("title", title); o.put("t", System.currentTimeMillis())
            val out = JSONArray()
            out.put(o)
            val limit = minOf(a.length(), 199)
            for (i in 0 until limit) {
                val x = a.optJSONObject(i) ?: continue
                if (x.optString("url") != url) out.put(x)
            }
            prefs.edit().putString("history", out.toString()).apply()
        } catch (e: Exception) {}
    }

    private fun showHistory() {
        val a = getHistory()
        if (a.length() == 0) {
            AlertDialog.Builder(this).setTitle("历史记录").setMessage("暂无历史记录")
                .setPositiveButton("确定", null).show()
            return
        }
        val items = ArrayList<String>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            items.add((o.optString("title").ifBlank { o.optString("url") }).take(50) + "\n" + o.optString("url").take(80))
        }
        AlertDialog.Builder(this).setTitle("历史记录").setItems(items.toTypedArray()) { _, which ->
            val o = a.optJSONObject(which) ?: return@setItems
            loadUrl(o.optString("url"))
        }.setNeutralButton("清空历史") { _, _ ->
            prefs.edit().putString("history", "[]").apply()
            Toast.makeText(this, "已清空历史", Toast.LENGTH_SHORT).show()
        }.show()
    }

    // ---------- HTTP ----------
    private fun http(method: String, path: String, body: String?, token: String?, cb: (Int, String) -> Unit) {
        io.execute {
            var code = 0
            var text = ""
            try {
                val c = URL(api + path).openConnection() as HttpURLConnection
                c.requestMethod = method
                c.connectTimeout = 15000
                c.readTimeout = 25000
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("User-Agent", "SourcePowerBrowser/1.0-Lite")
                if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                code = c.responseCode
                val s = if (code in 200..299) c.inputStream else c.errorStream
                text = s?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: Exception) {
                text = e.toString()
            }
            runOnUiThread { cb(code, text) }
        }
    }

    // ---------- 设置 / 账号 ----------
    private fun showSettings() {
        val user = prefs.getString("user", null)
        val items = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        items.add("账号：" + (user ?: "未登录")); acts.add { showAuth(false) }
        items.add("登录 SourcePower 账号"); acts.add { showAuth(false) }
        items.add("注册 SourcePower 账号"); acts.add { showAuth(true) }
        if (user != null) {
            items.add("立即同步（上传到云端）"); acts.add { syncUp() }
            items.add("从云端拉取数据"); acts.add { syncDown() }
            items.add("退出登录"); acts.add { doLogout() }
        }
        items.add("书签"); acts.add { showBookmarks() }
        items.add("历史记录"); acts.add { showHistory() }
        items.add("清除浏览数据"); acts.add { clearBrowsingData() }
        items.add("关于源能浏览器"); acts.add { showAbout() }
        AlertDialog.Builder(this).setTitle("设置").setItems(items.toTypedArray()) { _, which ->
            acts[which]()
        }.show()
    }

    private fun showAuth(isReg: Boolean) {
        val ll = LinearLayout(this)
        ll.orientation = LinearLayout.VERTICAL
        val pad = dp(18)
        ll.setPadding(pad, dp(8), pad, 0)
        val u = EditText(this); u.hint = "用户名（3-20 位字母/数字/下划线/中文）"
        val p = EditText(this); p.hint = "密码（6-64 位）"
        p.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val c = EditText(this); c.hint = "确认密码"
        c.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ll.addView(u); ll.addView(p)
        if (isReg) ll.addView(c)

        AlertDialog.Builder(this)
            .setTitle(if (isReg) "注册 SourcePower 账号" else "登录 SourcePower 账号")
            .setView(ll)
            .setPositiveButton(if (isReg) "注册" else "登录") { _, _ ->
                val un = u.text.toString().trim()
                val pw = p.text.toString()
                val cf = c.text.toString()
                if (un.isEmpty() || pw.isEmpty()) {
                    alert("提示", "请填写用户名和密码")
                } else if (isReg && pw != cf) {
                    alert("提示", "两次输入的密码不一致")
                } else if (isReg && pw.length < 6) {
                    alert("提示", "密码长度需为 6-64 位")
                } else {
                    val obj = JSONObject()
                    obj.put("username", un); obj.put("password", pw)
                    if (isReg) obj.put("confirm", cf)
                    http("POST", if (isReg) "/api/auth/register" else "/api/auth/login", obj.toString(), null) { code, text ->
                        try {
                            val j = JSONObject(text)
                            if (j.optBoolean("ok")) {
                                val uo = j.optJSONObject("user")
                                prefs.edit()
                                    .putString("token", j.optString("token"))
                                    .putString("user", uo?.optString("username") ?: un)
                                    .apply()
                                Toast.makeText(this, if (isReg) "注册成功，已登录" else "登录成功", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(this, j.optString("error", "操作失败"), Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            Toast.makeText(this, "网络异常（$code）", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doLogout() {
        val token = prefs.getString("token", null)
        if (token != null) http("POST", "/api/auth/logout", null, token) { _, _ -> }
        prefs.edit().remove("token").remove("user").apply()
        Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show()
    }

    private fun syncUp() {
        val token = prefs.getString("token", null)
        if (token == null) { showAuth(false); return }
        val obj = JSONObject()
        obj.put("bookmarks", getBookmarks())
        obj.put("history", getHistory())
        val st = JSONObject()
        st.put("searchEngine", "sourcepower")
        st.put("homeUrl", searchUrl)
        obj.put("settings", st)
        http("PUT", "/api/sync", obj.toString(), token) { code, text ->
            if (code == 200) Toast.makeText(this, "已上传到云端", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, "同步失败（$code）", Toast.LENGTH_SHORT).show()
        }
    }

    private fun syncDown() {
        val token = prefs.getString("token", null)
        if (token == null) { showAuth(false); return }
        http("GET", "/api/sync", null, token) { code, text ->
            if (code == 200) {
                try {
                    val j = JSONObject(text)
                    val d = j.optJSONObject("data")
                    if (d == null) {
                        Toast.makeText(this, "云端暂无数据", Toast.LENGTH_SHORT).show()
                    } else {
                        val b = d.optJSONArray("bookmarks")
                        val h = d.optJSONArray("history")
                        val ed = prefs.edit()
                        if (b != null) ed.putString("bookmarks", b.toString())
                        if (h != null) ed.putString("history", h.toString())
                        ed.apply()
                        Toast.makeText(this, "已从云端拉取", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "数据解析失败", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "拉取失败（$code）", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun clearBrowsingData() {
        AlertDialog.Builder(this).setTitle("清除浏览数据")
            .setMessage("将清除历史记录、书签、Cookie 与缓存。账号登录状态保留。")
            .setPositiveButton("清除") { _, _ ->
                prefs.edit().putString("history", "[]").putString("bookmarks", "[]").apply()
                CookieManager.getInstance().removeAllCookies(null)
                webView.clearCache(true)
                webView.clearHistory()
                Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show()
                loadUrl(homeUrl)
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showAbout() {
        alert("源能浏览器 · 极简版", "基于系统 WebView 内核。\n默认搜索引擎：源能搜索 SourcePower（sprx.us.ci）。\n支持 SourcePower 账号与云端同步。\n\n版本 1.0.0")
    }

    private fun alert(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("确定", null).show()
    }

    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        try { io.shutdown() } catch (e: Exception) {}
        super.onDestroy()
    }
}
