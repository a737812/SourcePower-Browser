package com.sourcepower.sprx.gecko

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sprx · 追风版（GeckoView 内核）
 * 线条极简 UI：白底、黑色 1px 边框、无阴影、无彩色块。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var runtime: GeckoRuntime
    private lateinit var geckoView: GeckoView
    private lateinit var urlBar: EditText
    private lateinit var tabBtn: TextView
    private lateinit var progressLine: View
    private lateinit var root: LinearLayout
    private lateinit var contentWrap: FrameLayout

    private val sessions = ArrayList<GeckoSession>()
    private var cur = 0

    private val homeUrl = "https://sprx.us.ci/"
    private val prefs by lazy { getSharedPreferences("sprx", Context.MODE_PRIVATE) }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun lineBg(stroke: Int, fill: Int = Color.WHITE): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1), stroke)
            cornerRadius = 0f
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runtime = GeckoRuntime.create(this)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        // ---------- 顶栏 ----------
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setBackgroundColor(Color.WHITE)
        }

        bar.addView(toolBtn("‹") { if (sessions[cur].canGoBack()) sessions[cur].goBack() })
        bar.addView(toolBtn("›") { if (sessions[cur].canGoForward()) sessions[cur].goForward() })
        bar.addView(toolBtn("⌂") { sessions[cur].loadUri(homeUrl) })

        urlBar = EditText(this).apply {
            hint = "搜索或输入网址"
            setHintTextColor(Color.parseColor("#9A9A9A"))
            setTextColor(Color.BLACK)
            textSize = 14f
            isSingleLine = true
            setSelectAllOnFocus(true)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(10), 0, dp(10), 0)
            background = lineBg(Color.BLACK)
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            }
            setOnEditorActionListener { _, _, _ -> smartGo(text.toString()); true }
        }
        bar.addView(urlBar)

        tabBtn = TextView(this).apply {
            text = "1"
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(Color.BLACK)
            background = lineBg(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(38))
            setOnClickListener { showTabs() }
        }
        bar.addView(tabBtn)
        bar.addView(toolBtn("⋮") { showMenu() })

        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        progressLine = View(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(progressLine, LinearLayout.LayoutParams(0, dp(1)))

        contentWrap = FrameLayout(this)
        root.addView(contentWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        geckoView = GeckoView(this)
        contentWrap.addView(geckoView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        setContentView(root)

        newSession(homeUrl)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val u = i?.data?.toString() ?: return
        sessions[cur].loadUri(u)
    }

    private fun toolBtn(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(38)).apply { rightMargin = dp(4) }
            setOnClickListener { onClick() }
        }

    // ---------- 会话 / 标签 ----------
    private fun newSession(url: String) {
        val sb = GeckoSessionSettings.Builder()
            .usePrivateMode(prefs.getBoolean("private", false))
        val ua = prefs.getString("ua", "") ?: ""
        if (ua.isNotBlank()) sb.userAgentOverride(ua)
        val s = GeckoSession(sb.build())
        s.open(runtime)

        // 站点权限：必须弹窗询问用户（地理位置 / 通知 / DRM 等）
        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int>? {
                val name = when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> "地理位置"
                    GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> "桌面通知"
                    else -> "站点权限"
                }
                val res = GeckoResult<Int>()
                runOnUiThread {
                    try {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("站点权限请求")
                            .setMessage("此站点请求：" + name + "\n是否允许？")
                            .setPositiveButton("允许") { _, _ -> res.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW) }
                            .setNegativeButton("拒绝") { _, _ -> res.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY) }
                            .setOnCancelListener { res.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY) }
                            .show()
                    } catch (e: Exception) {
                        res.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                    }
                }
                return res
            }
        }

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?) {
                if (session === sessions.getOrNull(cur)) {
                    urlBar.setText(url ?: "")
                    urlBar.setSelection(urlBar.text.length)
                }
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgress(session: GeckoSession, progress: Int) {
                if (session === sessions.getOrNull(cur)) {
                    val w = contentWrap.width
                    val lp = progressLine.layoutParams
                    lp.width = if (progress >= 100) 0 else (w * progress / 100)
                    progressLine.layoutParams = lp
          ddCategory(Intent.CATEGORY_BROWSABLE)
                    startActivity(it)
                } catch (e: Exception) {
                    try {
                        val it2 = Intent.parseUri(u, Intent.URI_INTENT_SCHEME)
                        val fb = it2.getStringExtra("browser_fallback_url")
                        if (!fb.isNullOrEmpty()) session.loadUri(fb)
                        else Toast.makeText(this@MainActivity, "无法打开该链接", Toast.LENGTH_SHORT).show()
                    } catch (e2: Exception) {
                        Toast.makeText(this@MainActivity, "无法打开该链接", Toast.LENGTH_SHORT).show()
                    }
                }
                return GeckoResult.fromValue(GeckoSession.NavigationDelegate.AllowOrDeny.DENY)
            }

            override fun onLocationChange(session: GeckoSession, url: String?) {
                if (session === sessions.getOrNull(cur)) {
                    urlBar.setText(url ?: "")
                    urlBar.setSelection(urlBar.text.length)
                }
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgress(session: GeckoSession, progress: Int) {
                if (session === sessions.getOrNull(cur)) {
                    val w = contentWrap.width
                    val lp = progressLine.layoutParams
                    lp.width = if (progress >= 100) 0 else (w * progress / 100)
                    progressLine.layoutParams = lp
                }
            }
            override fun onPageStart(session: GeckoSession, url: String?) {
                if (prefs.getBoolean("dark", false)) applyDark(session)
            }
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {}
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                download(response.uri)
            }
        }

        sessions.add(s)
        cur = sessions.size - 1
        attachCurrent()
        s.loadUri(url)
    }

    private fun attachCurrent() {
        geckoView.setSession(sessions[cur])
        tabBtn.text = sessions.size.toString()
        updateDark()
    }

    private fun uaOverride(): String {
        val custom = prefs.getString("ua", "") ?: ""
        return if (custom.isBlank()) GeckoSessionSettings.USER_AGENT_MODE_MOBILE.let { "" } else custom
    }

    private fun smartGo(raw: String) {
        val s = raw.trim()
        if (s.isEmpty()) return
        val isUrl = s.contains(" ") == false && (
            s.startsWith("http://") || s.startsWith("https://") ||
                Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(/.*)?$").matches(s)
            )
        val target = when {
            s.startsWith("http://") || s.startsWith("https://") -> s
            isUrl -> "https://$s"
            else -> "https://sprx.us.ci/search?q=" + Uri.encode(s)
        }
        sessions[cur].loadUri(target)
    }

    private fun download(url: String) {
        try {
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url))
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            val id = dm.enqueue(req)
            val arr = JSONArray(prefs.getString("downloads", "[]"))
            arr.put(JSONObject().put("url", url).put("id", id).put("t", System.currentTimeMillis()))
            prefs.edit().putString("downloads", arr.toString()).apply()
            Toast.makeText(this, "开始下载", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "下载失败", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- 深色 ----------
    private fun applyDark(s: GeckoSession) {
        s.evaluateJS(
            "(function(){if(document.getElementById('sprx-dark'))return;" +
                "var st=document.createElement('style');st.id='sprx-dark';" +
                "st.textContent='html{filter:invert(1) hue-rotate(180deg);background:#000}" +
                "img,video,canvas,svg{filter:invert(1) hue-rotate(180deg)}';" +
                "document.documentElement.appendChild(st);})();"
        )
    }

    private fun updateDark() {
        if (prefs.getBoolean("dark", false)) applyDark(sessions[cur])
    }

    // ---------- 面板 ----------
    private fun panel(title: String): Pair<LinearLayout, LinearLayout> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(toolBtn("✕") { closePanel() })
        box.addView(head)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return box to body
    }

    private fun openPanel(view: View) {
        closePanel()
        val scrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#66000000"))
            setOnClickListener { closePanel() }
        }
        contentWrap.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        contentWrap.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun closePanel() {
        while (contentWrap.childCount > 1) contentWrap.removeViewAt(contentWrap.childCount - 1)
    }

    private fun rowText(text: String, onClick: (() -> Unit)? = null): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.BLACK)
            setPadding(dp(2), dp(14), dp(2), dp(14))
            setBackgroundColor(Color.WHITE)
            if (onClick != null) setOnClickListener { onClick() }
        }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#E6E6E6"))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun showTabs() {
        val (box, body) = panel("标签页 ${sessions.size}")
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sessions.forEachIndexed { i, s ->
            list.addView(rowText((if (i == cur) "● " else "○ ") + "标签 ${i + 1}") {
                cur = i; attachCurrent(); closePanel()
            })
            list.addView(divider())
        }
        list.addView(rowText("＋ 新建标签") {
            newSession(homeUrl); closePanel()
        })
        list.addView(rowText("✕ 关闭当前标签") {
            if (sessions.size > 1) {
                sessions[cur].close()
                sessions.removeAt(cur)
                cur = (cur - 1).coerceAtLeast(0)
                attachCurrent()
            }
            closePanel()
        })
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun showMenu() {
        val (box, body) = panel("菜单")
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        list.addView(rowText("↻ 刷新") { sessions[cur].reload(); closePanel() })
        list.addView(divider())
        list.addView(rowText("★ 添加到书签") {
            addBookmark(); closePanel()
        })
        list.addView(divider())
        list.addView(rowText("★ 书签") { showBookmarksid; })
        list.addView(divider())
        list.addView(rowText("◷ 历史记录") { showHistory() })
        list.addView(divider())
        list.addView(rowText("◐ 夜间模式：" + if (prefs.getBoolean("dark", false)) "开" else "关") {
            val v = !prefs.getBoolean("dark", false)
            prefs.edit().putBoolean("dark", v).apply()
            if (v) applyDark(sessions[cur])
            else sessions[cur].reload()
            closePanel()
        })
        list.addView(divider())
        list.addView(rowText("⛶ 无痕模式：" + if (prefs.getBoolean("private", false)) "开" else "关") {
            prefs.edit().putBoolean("private", !prefs.getBoolean("private", false)).apply()
            Toast.makeText(this, "新标签生效", Toast.LENGTH_SHORT).show()
            closePanel()
        })
        list.addView(divider())
        list.addView(rowText("⌕ 页内查找") { showFind(); })
        list.addView(divider())
        list.addView(rowText("文 A 翻译此页") {
            translate(sessions[cur].uri ?: urlBar.text.toString()); closePanel()
        })
        list.addView(divider())
        list.addView(rowText("✎ 自定义 UA") { showUa(); })
        list.addView(divider())
        list.addView(rowText("⌫ 清除浏览数据") {
            runtime.storageController.clearData()
            prefs.edit().remove("history").apply()
            Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show()
            closePanel()
        })
        list.addView(divider())
        list.addView(rowText("ℹ 关于 Sprx 追风版 · GeckoView 162"))
        list.addView(divider())
        list.addView(rowText("◇ 官网 www.sprx.us.ci") {
            sessions[cur].loadUri("https://www.sprx.us.ci/"); closePanel()
        })
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun showFind() {
        val (box, body) = panel("页内查找")
        val input = EditText(this).apply {
            hint = "输入关键词"
            setHintTextColor(Color.parseColor("#9A9A9A"))
            isSingleLine = true
            background = lineBg(Color.BLACK)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        body.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(rowText("查找下一个") {
            val q = input.text.toString().trim()
            if (q.isNotEmpty()) {
                sessions[cur].finder.find(q, 0)
                Toast.makeText(this, "已查找：$q", Toast.LENGTH_SHORT).show()
            }
        })
        openPanel(box)
    }

    private fun showUa() {
        val (box, body) = panel("自定义 User-Agent")
        val input = EditText(this).apply {
            hint = "留空 = 默认手机 UA"
            setHintTextColor(Color.parseColor("#9A9A9A"))
            setText(prefs.getString("ua", "") ?: "")
            background = lineBg(Color.BLACK)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        body.addView(input)
        body.addView(rowText("保存（新标签生效）") {
            prefs.edit().putString("ua", input.text.toString().trim()).apply()
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            closePanel()
        })
        body.addView(rowText("恢复默认") {
            prefs.edit().remove("ua").apply(); closePanel()
        })
        openPanel(box)
    }

    private fun addBookmark() {
        val url = sessions[cur].uri ?: urlBar.text.toString()
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        arr.put(JSONObject().put("url", url).put("t", System.currentTimeMillis()))
        prefs.edit().putString("bookmarks", arr.toString()).apply()
        Toast.makeText(this, "已加入书签", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarks() {
        val (box, body) = panel("书签")
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (arr.length() == 0) list.addView(rowText("还没有书签"))
        for (i in arr.length() - 1 downTo 0) {
            val u = arr.getJSONObject(i).optString("url")
            list.addView(rowText(u) { sessions[cur].loadUri(u); closePanel() })
            list.addView(divider())
        }
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun showHistory() {
        val (box, body) = panel("历史记录")
        val arr = JSONArray(prefs.getString("history", "[]"))
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (arr.length() == 0) list.addView(rowText("暂无历史"))
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.getJSONObject(i)
            list.addView(rowText(o.optString("title").ifBlank { o.optString("url") }) {
                sessions[cur].loadUri(o.optString("url")); closePanel()
            })
            list.addView(divider())
        }
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun translate(url: String) {
        if (url.isBlank()) return
        Thread {
            try {
                val target = "https://sprx.us.ci/api/translate?u=" + Uri.encode(url) + "&to=zh"
                val conn = URL(target).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val body = conn.inputStream.bufferedReader().readText()
                runOnUiThread {
                    Toast.makeText(this, if (body.contains("\"translated\"")) "翻译完成，可在官网查看" else "翻译服务繁忙", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "翻译失败", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    override fun onBackPressed() {
        if (sessions[cur].canGoBack()) sessions[cur].goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        super.onDestroy()
        try { sessions.forEach { it.close() } } catch (e: Exception) {}
    }
}
