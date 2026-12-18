package us.plus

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
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sprx · 追风版 GeckoView 内核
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
        window.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN, android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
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

        bar.addView(toolBtn("‹") { navBack() })
        bar.addView(toolBtn("›") { navForward() })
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

        // 站点权限：必须弹窗询问用户 地理位置 / 通知 / DRM 等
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
            override fun onLocationChange(session: GeckoSession, url: String?, permissions: List<GeckoSession.PermissionDelegate.ContentPermission>, isTopLevel: Boolean) {
                recordUrl(session, url)
                if (isTopLevel && url != null && url.startsWith("http")) {
                    injectUserScriptsTo(session)
                    injectConsoleHook(session)
                }
                if (session === sessions.getOrNull(cur)) {
                    urlBar.setText(url ?: "")
                    urlBar.setSelection(urlBar.text.length)
                }
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (title != null && title.startsWith("SPRX_COL|")) {
                    handleTranslateCollected(session, title.substring(9))
                    return
                }
                if (title != null && title.startsWith("SPRX_LOG|")) {
                    session.loadUri("javascript:" + java.net.URLEncoder.encode("(function(){try{document.title=document.title.replace(/^SPRX_LOG.*$/,'');}catch(e){}})();", "UTF-8").replace("+", "%20"))
                    val raw = try { java.net.URLDecoder.decode(title.substring(9), "UTF-8") } catch (e: Exception) { "[]" }
                    val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
                    val sb = StringBuilder()
                    for (i in 0 until arr.length()) sb.append(arr.optString(i)).append("\n")
                    textPanel("内置控制台", if (sb.isEmpty()) "控制台为空，先打开开发者调试开关并刷新页面" else sb.toString())
                }
            }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                confirmDownload(response.uri)
            }

            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {
                val img = element.srcUri
                val link = element.linkUri
                if (!img.isNullOrEmpty()) {
                    val (box, body) = panel("图片")
                    val tv = TextView(this@MainActivity)
                    tv.text = img
                    tv.setTextColor(Color.BLACK)
                    tv.textSize = 12f
                    tv.setPadding(dp(2), dp(6), dp(2), dp(6))
                    body.addView(tv)
                    body.addView(rowText("查看图片并下载") { closePanel(); confirmDownload2(img, whoName(img)) })
                    body.addView(divider())
                    body.addView(rowText("新标签页打开图片") { closePanel(); newSession(img) })
                    openPanel(box)
                } else if (!link.isNullOrEmpty()) {
                    val (box, body) = panel("链接")
                    val tv = TextView(this@MainActivity)
                    tv.text = link
                    tv.setTextColor(Color.BLACK)
                    tv.textSize = 12f
                    tv.setPadding(dp(2), dp(6), dp(2), dp(6))
                    body.addView(tv)
                    body.addView(rowText("下载此链接") { closePanel(); confirmDownload2(link, whoName(link)) })
                    body.addView(divider())
                    body.addView(rowText("新标签页打开") { closePanel(); newSession(link) })
                    openPanel(box)
                }
            }
        }

        sessions.add(s)
        cur = sessions.size - 1
        attachCurrent()
        s.loadUri(url)
    }
    private val urlMap = HashMap<GeckoSession, String>()
    private fun curUrl(): String = urlMap[sessions[cur]] ?: urlBar.text.toString()

    private val histMap = HashMap<GeckoSession, ArrayList<String>>()
    private val posMap = HashMap<GeckoSession, Int>()

    private fun recordUrl(s: GeckoSession, url: String?) {
        if (url.isNullOrEmpty() || url == "about:blank") return
        urlMap[s] = url
        val h = histMap[s] ?: ArrayList<String>().also { histMap[s] = it }
        var p = posMap[s] ?: 0
        if (p >= h.size) p = h.size - 1
        if (h.isEmpty() || h[p] != url) {
            while (h.size > p + 1) h.removeAt(h.size - 1)
            h.add(url)
            posMap[s] = h.size - 1
        }
    }

    private fun navBack() {
        val s = sessions[cur]
        val h = histMap[s] ?: return
        val p = (posMap[s] ?: 0) - 1
        if (p < 0) return
        posMap[s] = p
        s.loadUri(h[p])
    }

    private fun navForward() {
        val s = sessions[cur]
        val h = histMap[s] ?: return
        val p = (posMap[s] ?: 0) + 1
        if (p >= h.size) return
        posMap[s] = p
        s.loadUri(h[p])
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


    // ---------- 深色 ----------
    private fun applyDark(s: GeckoSession) {
        val js = "(function(){if(document.getElementById('sprx-dark'))return;" +
            "var st=document.createElement('style');st.id='sprx-dark';" +
            "st.textContent='html{filter:invert(1) hue-rotate(180deg);background:#000}" +
            "img,video,canvas,svg{filter:invert(1) hue-rotate(180deg)}';" +
            "document.documentElement.appendChild(st);})();"
        s.loadUri("javascript:" + java.net.URLEncoder.encode(js, "UTF-8").replace("+", "%20"))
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
        list.addView(rowText("★ 书签") { showBookmarks() })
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
        list.addView(rowText("下载管理") { showDownloads() })
        list.addView(divider())
        list.addView(rowText("⌕ 页内查找") { showFind(); })
        list.addView(divider())
        list.addView(rowText("文 A 翻译此页") {
            translate(curUrl()); closePanel()
        })
        list.addView(divider())
        list.addView(rowText("内置控制台") { showConsole(); closePanel() })
        list.addView(divider())
        list.addView(rowText("开发者调试：" + (if (prefs.getBoolean("devtools", false)) "开" else "关")) { toggleDevtools() })
        list.addView(divider())
        list.addView(rowText("AI 概述") { aiSummary() })
        list.addView(divider())
        list.addView(rowText("账号与云同步") { showAccount() })
        list.addView(divider())
        list.addView(rowText("模块") { showModules() })
        list.addView(divider())
        list.addView(rowText("用户脚本") { showUserScripts() })
        list.addView(divider())
        list.addView(rowText("✎ 自定义 UA") { showUa(); })
        list.addView(divider())
        list.addView(rowText("⌫ 清除浏览数据") {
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
        body.addView(rowText("保存 新标签生效") {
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
        val url = curUrl()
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
        val s = sessions[cur]
        val js = "(function(){try{var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null,false);" +
            "var a=[],n,skip={SCRIPT:1,STYLE:1,NOSCRIPT:1,TEXTAREA:1,CODE:1,PRE:1,OPTION:1};" +
            "while((n=w.nextNode())){var p=n.parentNode;if(!p||p.nodeType!==1)continue;if(skip[p.tagName])continue;" +
            "var t=n.nodeValue;if(!t||!t.trim())continue;a.push(n);if(a.length>=40)break;}" +
            "window.__sprxNodes=a;" +
            "var out=a.map(function(x){return x.nodeValue.replace(/\\s+/g,' ').trim();});" +
            "document.title='SPRX_COL|'+encodeURIComponent(JSON.stringify(out));}catch(e){}})();"
        s.loadUri("javascript:" + java.net.URLEncoder.encode(js, "UTF-8").replace("+", "%20"))
        Toast.makeText(this, "正在翻译本页…", Toast.LENGTH_SHORT).show()
    }

    private fun handleTranslateCollected(session: GeckoSession, payload: String) {
        val raw = try { java.net.URLDecoder.decode(payload, "UTF-8") } catch (e: Exception) { return }
        val arr = try { JSONArray(raw) } catch (e: Exception) { return }
        if (arr.length() == 0) return
        session.loadUri("javascript:" + java.net.URLEncoder.encode("(function(){try{document.title=document.title.replace(/^SPRX_COL.*$/,'');}catch(e){}})();", "UTF-8").replace("+", "%20"))
        val outputs = arrayOfNulls<String>(arr.length())
        translateBatch(session, arr, 0, outputs)
    }

    private fun translateBatch(session: GeckoSession, src: JSONArray, start: Int, outputs: Array<String?>) {
        if (start >= src.length()) {
            val ar = JSONArray()
            for (x in outputs) ar.put(x ?: "")
            val js = "(function(){var a=window.__sprxNodes||[],t=" + ar.toString() + ";var c=0;for(var i=0;i<a.length&&i<t.length;i++){if(t[i]){a[i].nodeValue=t[i];c++;}}return c;})();"
            session.loadUri("javascript:" + java.net.URLEncoder.encode(js, "UTF-8").replace("+", "%20"))
            Toast.makeText(this, "已翻译本页", Toast.LENGTH_SHORT).show()
            return
        }
        val idxs = ArrayList<Int>()
        val parts = ArrayList<String>()
        var total = 0
        var i = start
        while (i < src.length()) {
            val t = src.optString(i, "")
            if (total + t.length > 400 && idxs.isNotEmpty()) break
            idxs.add(i)
            parts.add(t)
            total += t.length + 1
            i++
        }
        val q = parts.joinToString("\n")
        Thread {
            var txt = ""
            try {
                val conn = URL("https://sprx.us.ci/api/translate?q=" + java.net.URLEncoder.encode(q, "UTF-8") + "&to=zh").openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 15000
                val body = conn.inputStream.bufferedReader().readText()
                val j = JSONObject(body)
                if (j.optBoolean("ok")) txt = j.optString("text")
            } catch (e: Exception) {}
            runOnUiThread {
                if (txt.isNotEmpty()) {
                    val lines = txt.split("\n")
                    if (lines.size == idxs.size) {
                        for (k in idxs.indices) outputs[idxs[k]] = lines[k]
                    } else {
                        outputs[idxs[0]] = txt
                    }
                }
                translateBatch(session, src, i, outputs)
            }
        }.start()
    }


    // ---------- 模块 / 用户脚本 ----------
    private val REQ_MOD = 7001
    private val REQ_US = 7002

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        if (requestCode == REQ_MOD) installUs(data.data!!)
        else if (requestCode == REQ_US) installUserScript(data.data!!)
    }

    private fun showModules() {
        val (box, body) = panel("模块")
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arr = JSONArray(prefs.getString("modules", "[]"))
        if (arr.length() == 0) list.addView(rowText("还没有模块"))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val idx = i
            list.addView(rowText(o.optString("name") + " v" + o.optString("version") + "\n" + o.optString("type") + " · 权限 " + o.optString("permissions")) {
                arr.remove(idx)
                prefs.edit().putString("modules", arr.toString()).apply()
                showModules()
            })
            list.addView(divider())
        }
        list.addView(rowText("导入 .us 模块") {
            try {
                val i2 = Intent(Intent.ACTION_OPEN_DOCUMENT)
                i2.addCategory(Intent.CATEGORY_OPENABLE)
                i2.type = "*/*"
                startActivityForResult(i2, REQ_MOD)
            } catch (e: Exception) { Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show() }
            closePanel()
        })
        list.addView(divider())
        list.addView(rowText("模块设置") { showModuleSettings() })
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun showModuleSettings() {
        val (box, body) = panel("模块设置")
        val un = prefs.getBoolean("mod_unrestricted", false)
        val sb = prefs.getBoolean("web_sandbox", false)
        body.addView(rowText("停止限制模块：" + (if (un) "已关闭限制，不安全" else "限制开启，默认安全")) { confirmUnrestricted() })
        body.addView(divider())
        body.addView(rowText("启用网页沙箱隔离：" + (if (sb) "开" else "关，默认")) { toggleSandbox() })
        openPanel(box)
    }

    private fun confirmUnrestricted() {
        val (box, body) = panel("关闭「停止限制模块」？")
        val t = TextView(this)
        t.text = "原理：关闭后模块可以绕过 API 申请，直接接管网页内核与应用接口。\n\n风险：元模块与混合模块的 native 部分可以直接访问系统，恶意模块可能越权。\n\n性能：关闭限制后元模块省去 IPC 转发，性能损耗降低；API 模块与混合模块的托管区仍在沙箱中。\n\n开着的好处：所有模块都在沙箱里，只能使用申请的权限，最安全。\n关着的好处：元模块与混合模块的 native 区可以完整运行，性能更高，风险自负。"
        t.setTextColor(Color.BLACK)
        t.textSize = 13f
        t.setLineSpacing(0f, 1.2f)
        t.setPadding(dp(2), dp(8), dp(2), dp(8))
        body.addView(t)
        body.addView(rowText("我已理解并同意") {
            prefs.edit().putBoolean("mod_unrestricted", true).apply()
            Toast.makeText(this, "限制已关闭：模块可以绕过 API 申请", Toast.LENGTH_SHORT).show()
            closePanel()
        })
        body.addView(divider())
        body.addView(rowText("取消") { closePanel() })
        openPanel(box)
    }

    private fun toggleSandbox() {
        if (prefs.getBoolean("web_sandbox", false)) {
            prefs.edit().putBoolean("web_sandbox", false).apply()
            Toast.makeText(this, "已关闭网页沙箱隔离", Toast.LENGTH_SHORT).show()
            closePanel()
            return
        }
        val (box, body) = panel("启用网页沙箱隔离？")
        val t = TextView(this)
        t.text = "原理：开启后网页在不允许文件访问、不共享第三方 Cookie 的隔离环境中运行。\n\n性能损耗：每个页面使用更独立的缓存，内存占用增加，加载稍慢。\n\n开着的好处：网页更难互相影响，更难读取本地数据，安全性提高。\n关着的好处：性能更好，内存更省，这是主流浏览器的默认状态。"
        t.setTextColor(Color.BLACK)
        t.textSize = 13f
        t.setLineSpacing(0f, 1.2f)
        t.setPadding(dp(2), dp(8), dp(2), dp(8))
        body.addView(t)
        body.addView(rowText("启用") {
            prefs.edit().putBoolean("web_sandbox", true).apply()
            Toast.makeText(this, "已启用网页沙箱隔离", Toast.LENGTH_SHORT).show()
            closePanel()
        })
        body.addView(divider())
        body.addView(rowText("取消") { closePanel() })
        openPanel(box)
    }

    private fun installUs(uri: Uri) {
        try {
            var manifest = ""
            val ins = contentResolver.openInputStream(uri)
            if (ins == null) { Toast.makeText(this, "读取文件失败", Toast.LENGTH_SHORT).show(); return }
            val zis = java.util.zip.ZipInputStream(ins)
            var e = zis.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name != null && e.name.endsWith("manifest.json") && e.name.count { it == '/' } <= 1) {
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
                Toast.makeText(this, "限制开启中：元模块与混合模块必须先关闭「停止限制模块」才能安装", Toast.LENGTH_LONG).show()
                return
            }
            val arr = JSONArray(prefs.getString("modules", "[]"))
            var exists = -1
            for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("id") == id) exists = i
            val o = JSONObject().put("id", id).put("name", name).put("version", ver).put("type", type).put("permissions", perms).put("t", System.currentTimeMillis())
            if (exists >= 0) arr.put(exists, o) else arr.put(o)
            prefs.edit().putString("modules", arr.toString()).apply()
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
            val arr = JSONArray(prefs.getString("userscripts", "[]"))
            arr.put(JSONObject().put("name", nm).put("code", code).put("enabled", true))
            prefs.edit().putString("userscripts", arr.toString()).apply()
            Toast.makeText(this, "已导入脚本：" + nm, Toast.LENGTH_SHORT).show()
            showUserScripts()
        } catch (e: Exception) {
            Toast.makeText(this, "导入失败：" + e.message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUserScripts() {
        val (box, body) = panel("用户脚本")
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val arr = JSONArray(prefs.getString("userscripts", "[]"))
        if (arr.length() == 0) list.addView(rowText("还没有用户脚本，导入 .user.js 即可生效"))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val idx = i
            list.addView(rowText((if (o.optBoolean("enabled", true)) "开 " else "关 ") + o.optString("name") + "\n点按开关，长按删除") {
                o.put("enabled", !o.optBoolean("enabled", true))
                arr.put(idx, o)
                prefs.edit().putString("userscripts", arr.toString()).apply()
                showUserScripts()
            })
            list.addView(divider())
        }
        list.addView(rowText("导入用户脚本 .user.js") {
            try {
                val i2 = Intent(Intent.ACTION_OPEN_DOCUMENT)
                i2.addCategory(Intent.CATEGORY_OPENABLE)
                i2.type = "*/*"
                startActivityForResult(i2, REQ_US)
            } catch (e: Exception) { Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show() }
            closePanel()
        })
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun injectUserScriptsTo(s: GeckoSession) {
        try {
            val arr = JSONArray(prefs.getString("userscripts", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optBoolean("enabled", true)) continue
                val code = o.optString("code")
                val js = "(function(){setTimeout(function(){try{" +
                    "var GM_getValue=function(k,d){try{var v=localStorage.getItem('gm_'+k);return v===null?d:JSON.parse(v)}catch(e){return d}}," +
                    "GM_setValue=function(k,v){try{localStorage.setItem('gm_'+k,JSON.stringify(v))}catch(e){}}," +
                    "GM_deleteValue=function(k){try{localStorage.removeItem('gm_'+k)}catch(e){}};" +
                    code + "}catch(e){}},900)})();"
                s.loadUri("javascript:" + java.net.URLEncoder.encode(js, "UTF-8").replace("+", "%20"))
            }
        } catch (e: Exception) {}
    }


    // ---------- 自研下载器 ----------
    private val dlPaused = HashSet<Long>()
    private val dlActive = HashMap<Long, Boolean>()
    private val dlConn = HashMap<Long, HttpURLConnection>()

    private fun gArr(key: String): JSONArray = try { JSONArray(prefs.getString(key, "[]")) } catch (e: Exception) { JSONArray() }
    private fun gSave(key: String, a: JSONArray) { prefs.edit().putString(key, a.toString()).apply() }

    private fun confirmDownload(url: String) {
        val nm = whoName(url)
        val (box, body) = panel("下载确认")
        val t = TextView(this)
        t.text = "链接：\n" + url + "\n\n文件名：" + nm + "\n\n请核对链接是否可信，确认后才会开始下载，避免被劫持到盗版文件。"
        t.setTextColor(Color.BLACK)
        t.textSize = 13f
        t.setLineSpacing(0f, 1.2f)
        t.setPadding(dp(2), dp(8), dp(2), dp(8))
        body.addView(t)
        body.addView(rowText("开始下载") { startDownload(url, nm); closePanel() })
        body.addView(divider())
        body.addView(rowText("取消") { closePanel() })
        openPanel(box)
    }

    private fun whoName(url: String): String {
        val s1 = url.substringBefore('?').substringAfterLast('/', "")
        return if (s1.isBlank()) ("download_" + System.currentTimeMillis()) else s1
    }

    private fun newDownloadTask() {
        val (box, body) = panel("新建下载任务")
        val e1 = EditText(this)
        e1.hint = "下载链接，以 http 或 https 开头"
        e1.setHintTextColor(Color.parseColor("#999999"))
        e1.setTextColor(Color.BLACK)
        e1.textSize = 13f
        e1.setSingleLine(true)
        e1.background = lineBg(Color.BLACK)
        e1.setPadding(dp(6), dp(8), dp(6), dp(8))
        body.addView(e1)
        val e2 = EditText(this)
        e2.hint = "文件名，可留空自动识别"
        e2.setHintTextColor(Color.parseColor("#999999"))
        e2.setTextColor(Color.BLACK)
        e2.textSize = 13f
        e2.setSingleLine(true)
        e2.background = lineBg(Color.BLACK)
        e2.setPadding(dp(6), dp(8), dp(6), dp(8))
        body.addView(e2)
        body.addView(rowText("下一步：确认下载") {
            val u = e1.text.toString().trim()
            if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) {
                Toast.makeText(this, "请输入以 http 或 https 开头的链接", Toast.LENGTH_SHORT).show()
            } else {
                var nm = e2.text.toString().trim()
                if (nm.isEmpty()) nm = whoName(u)
                closePanel()
                confirmDownload2(u, nm)
            }
        })
        openPanel(box)
    }

    private fun confirmDownload2(url: String, nm: String) {
        val (box, body) = panel("下载确认")
        val t = TextView(this)
        t.text = "链接：\n" + url + "\n\n文件名：" + nm + "\n\n请核对链接是否可信，确认后才会开始下载。"
        t.setTextColor(Color.BLACK)
        t.textSize = 13f
        t.setLineSpacing(0f, 1.2f)
        t.setPadding(dp(2), dp(8), dp(2), dp(8))
        body.addView(t)
        body.addView(rowText("开始下载") { startDownload(url, nm); closePanel() })
        body.addView(divider())
        body.addView(rowText("取消") { closePanel() })
        openPanel(box)
    }

    private fun findJob(id: Long): Pair<JSONArray, Int> {
        val arr = gArr("dl_jobs")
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
        gSave("dl_jobs", arr)
    }

    private fun startDownload(url: String, nameIn: String) {
        try {
            val dir = File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "sprx")
            dir.mkdirs()
            var nm = nameIn
            if (nm.isBlank()) nm = whoName(url)
            nm = nm.replace("/", "_")
            var target = File(dir, nm)
            if (target.exists()) target = File(dir, System.currentTimeMillis().toString() + "_" + nm)
            val id = System.currentTimeMillis()
            val arr = gArr("dl_jobs")
            arr.put(JSONObject().put("id", id).put("url", url).put("name", target.name).put("path", target.absolutePath).put("total", 0L).put("done", 0L).put("state", "run").put("t", System.currentTimeMillis()))
            gSave("dl_jobs", arr)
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
            } catch (e: Exception) {
                val done = if (File(job.optString("path")).exists()) File(job.optString("path")).length() else job.optLong("done")
                updateJob(id, done, total, "pause")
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
        val p = findJob(id)
        val o = p.first.optJSONObject(p.second)
        updateJob(id, o?.optLong("done") ?: 0L, o?.optLong("total") ?: 0L, "run")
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
            gSave("dl_jobs", arr)
        }
        Toast.makeText(this, "已取消下载", Toast.LENGTH_SHORT).show()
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

    private fun removeDownload(id: Long) {
        val (arr, idx) = findJob(id)
        if (idx >= 0) { arr.remove(idx); gSave("dl_jobs", arr) }
        showDownloads()
    }

    private fun openDownload(o: JSONObject) {
        try {
            val f = File(o.optString("path"))
            if (!f.exists()) { Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show(); return }
            val uri = Uri.parse("content://us.plus.files/" + Uri.encode(f.name))
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, mimeOf(f.name))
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

    private fun showDownloads() {
        val (box, body) = panel("下载")
        val sc = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(rowText("＋ 新建下载任务") { newDownloadTask() })
        list.addView(divider())
        val arr = gArr("dl_jobs")
        if (arr.length() == 0) list.addView(rowText("暂无下载任务"))
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id")
            val nm = o.optString("name")
            val st = o.optString("state")
            val total = o.optLong("total")
            val done = o.optLong("done")
            val pct = if (total > 0) (done * 100 / total).toInt() else 0
            val rv = rowText(nm + "\n" + st + " " + pct + "%") { dlMenu(o) }
            rv.setOnLongClickListener { dlLongPress(o); true }
            list.addView(rv)
            list.addView(divider())
        }
        sc.addView(list)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun dlMenu(o: JSONObject) {
        val id = o.optLong("id")
        val st = o.optString("state")
        val (box, body) = panel(o.optString("name"))
        if (st == "run") { body.addView(rowText("暂停") { pauseDownload(id); closePanel() }); body.addView(divider()) }
        if (st == "pause" || st == "fail") { body.addView(rowText("继续") { resumeDownload(id); closePanel() }); body.addView(divider()) }
        if (st == "done") { body.addView(rowText("用其他应用打开") { openDownload(o); closePanel() }); body.addView(divider()) }
        if (st != "done") { body.addView(rowText("取消下载") { cancelDownload(id); closePanel() }); body.addView(divider()) }
        body.addView(rowText("重新下载") { restartDownload(id); closePanel() })
        body.addView(divider())
        body.addView(rowText("删除记录") { removeDownload(id); closePanel() })
        body.addView(divider())
        body.addView(rowText("删除记录并删除本地文件") {
            try { File(o.optString("path")).delete() } catch (e: Exception) {}
            removeDownload(id)
            closePanel()
        })
        openPanel(box)
    }

    private fun dlLongPress(o: JSONObject) {
        val id = o.optLong("id")
        val (box, body) = panel(o.optString("name"))
        body.addView(rowText("重新下载") { restartDownload(id); closePanel() })
        body.addView(divider())
        body.addView(rowText("删除记录") { removeDownload(id); closePanel() })
        body.addView(divider())
        body.addView(rowText("删除记录并删除本地文件") {
            try { File(o.optString("path")).delete() } catch (e: Exception) {}
            removeDownload(id)
            closePanel()
        })
        openPanel(box)
    }


    private fun apiCall(method: String, path: String, body: String?, token: String?, cb: (Int, String) -> Unit) {
        Thread {
            var code = 0
            var text = ""
            try {
                val c = URL("https://sprx.us.ci" + path).openConnection() as HttpURLConnection
                c.requestMethod = method
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.setRequestProperty("User-Agent", "Sprx/1.0 AndroidGecko")
                if (token != null) c.setRequestProperty("Authorization", "Bearer " + token)
                if (body != null) {
                    c.doOutput = true
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                code = c.responseCode
                val st = if (code in 200..299) c.inputStream else c.errorStream
                text = st?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: Exception) { text = e.toString() }
            runOnUiThread { cb(code, text) }
        }.start()
    }

    private fun textPanel(title: String, text: String) {
        val (box, body) = panel(title)
        val sc = ScrollView(this)
        val tv = TextView(this)
        tv.text = text
        tv.setTextColor(Color.BLACK)
        tv.textSize = 13f
        tv.setLineSpacing(0f, 1.25f)
        tv.setPadding(dp(2), dp(8), dp(2), dp(8))
        sc.addView(tv)
        body.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openPanel(box)
    }

    private fun aiSummary() {
        val q = if (curUrl().isNotEmpty()) curUrl() else urlBar.text.toString()
        if (q.isEmpty()) return
        Toast.makeText(this, "正在生成 AI 概述…", Toast.LENGTH_SHORT).show()
        apiCall("GET", "/api/ai?q=" + Uri.encode(q) + "&hl=zh", null, null) { code, text ->
            try {
                val j = JSONObject(text)
                val a = j.optString("answer", j.optString("text", ""))
                if (a.isEmpty()) Toast.makeText(this, "AI 暂无回答", Toast.LENGTH_SHORT).show()
                else textPanel("AI 概述", a)
            } catch (e: Exception) { Toast.makeText(this, "AI 请求失败 " + code, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showAccount() {
        val (box, body) = panel("账号与云同步")
        val tok = prefs.getString("token", "") ?: ""
        val user = prefs.getString("user", "") ?: ""
        if (tok.isEmpty()) {
            body.addView(rowText("登录 SourcePower 账号") { showAuth(false) })
            body.addView(divider())
            body.addView(rowText("注册 SourcePower 账号") { showAuth(true) })
        } else {
            body.addView(rowText("已登录：" + user))
            body.addView(divider())
            body.addView(rowText("上传同步到云端") { syncUp(); closePanel() })
            body.addView(divider())
            body.addView(rowText("从云端拉取数据") { syncDown(); closePanel() })
            body.addView(divider())
            body.addView(rowText("退出登录") {
                prefs.edit().remove("token").remove("user").apply()
                Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show()
                closePanel()
            })
        }
        openPanel(box)
    }

    private fun showAuth(isReg: Boolean) {
        val (box, body) = panel(if (isReg) "注册 SourcePower 账号" else "登录 SourcePower 账号")
        val e1 = EditText(this)
        e1.hint = "用户名 3 到 20 位"
        e1.setTextColor(Color.BLACK)
        e1.background = lineBg(Color.BLACK)
        e1.setPadding(dp(6), dp(8), dp(6), dp(8))
        body.addView(e1)
        val e2 = EditText(this)
        e2.hint = "密码 6 到 64 位"
        e2.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        e2.setTextColor(Color.BLACK)
        e2.background = lineBg(Color.BLACK)
        e2.setPadding(dp(6), dp(8), dp(6), dp(8))
        body.addView(e2)
        val e3 = EditText(this)
        e3.hint = "确认密码"
        e3.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        e3.setTextColor(Color.BLACK)
        e3.background = lineBg(Color.BLACK)
        e3.setPadding(dp(6), dp(8), dp(6), dp(8))
        if (isReg) body.addView(e3)
        body.addView(rowText(if (isReg) "注册并登录" else "登录") {
            val un = e1.text.toString().trim()
            val pw = e2.text.toString()
            val cf = e3.text.toString()
            if (un.isEmpty() || pw.isEmpty()) { Toast.makeText(this, "请填写用户名和密码", Toast.LENGTH_SHORT).show(); return@rowText }
            if (isReg && pw != cf) { Toast.makeText(this, "两次输入的密码不一致", Toast.LENGTH_SHORT).show(); return@rowText }
            if (isReg && pw.length < 6) { Toast.makeText(this, "密码长度需为 6 到 64 位", Toast.LENGTH_SHORT).show(); return@rowText }
            val obj = JSONObject().put("username", un).put("password", pw)
            if (isReg) obj.put("confirm", cf)
            apiCall("POST", if (isReg) "/api/auth/register" else "/api/auth/login", obj.toString(), null) { code, text ->
                try {
                    val j = JSONObject(text)
                    if (j.optBoolean("ok")) {
                        prefs.edit().putString("token", j.optString("token")).putString("user", j.optJSONObject("user")?.optString("username") ?: un).apply()
                        Toast.makeText(this, if (isReg) "注册成功，已登录" else "登录成功", Toast.LENGTH_SHORT).show()
                        closePanel()
                    } else Toast.makeText(this, j.optString("error", "操作失败"), Toast.LENGTH_SHORT).show()
                } catch (e: Exception) { Toast.makeText(this, "网络异常 " + code, Toast.LENGTH_LONG).show() }
            }
        })
        openPanel(box)
    }

    private fun syncUp() {
        val tok = prefs.getString("token", "") ?: ""
        if (tok.isEmpty()) { Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show(); return }
        val obj = JSONObject()
        obj.put("bookmarks", JSONArray(prefs.getString("bookmarks", "[]")))
        obj.put("history", JSONArray(prefs.getString("history", "[]")))
        obj.put("settings", JSONObject().put("dark", prefs.getBoolean("dark", false)).put("private", prefs.getBoolean("private", false)))
        apiCall("PUT", "/api/sync", obj.toString(), tok) { code, text ->
            if (code == 200) Toast.makeText(this, "已上传到云端", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, "同步失败 " + code, Toast.LENGTH_SHORT).show()
        }
    }

    private fun syncDown() {
        val tok = prefs.getString("token", "") ?: ""
        if (tok.isEmpty()) { Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show(); return }
        apiCall("GET", "/api/sync", null, tok) { code, text ->
            if (code == 200) {
                try {
                    val d = JSONObject(text).optJSONObject("data")
                    if (d == null) { Toast.makeText(this, "云端暂无数据", Toast.LENGTH_SHORT).show(); return@apiCall }
                    val ed = prefs.edit()
                    d.optJSONArray("bookmarks")?.let { ed.putString("bookmarks", it.toString()) }
                    d.optJSONArray("history")?.let { ed.putString("history", it.toString()) }
                    ed.apply()
                    Toast.makeText(this, "已从云端拉取", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) { Toast.makeText(this, "数据解析失败", Toast.LENGTH_SHORT).show() }
            } else Toast.makeText(this, "拉取失败 " + code, Toast.LENGTH_SHORT).show()
        }
    }


    private fun injectConsoleHook(s: GeckoSession) {
        if (!prefs.getBoolean("devtools", false)) return
        val js = "(function(){setTimeout(function(){try{if(window.__sprxC)return;window.__sprxC=1;window.__sprxLogs=[];" +
            "var ks=['log','warn','error'];for(var i=0;i<ks.length;i++){(function(k){var o=console[k];console[k]=function(){try{window.__sprxLogs.push('['+k+'] '+Array.prototype.slice.call(arguments).join(' '));if(window.__sprxLogs.length>150)window.__sprxLogs.shift()}catch(e){};try{o.apply(console,arguments)}catch(e){}}})(ks[i])}" +
            "window.addEventListener('error',function(e){try{window.__sprxLogs.push('[error] '+e.message+' @'+(e.lineno||0))}catch(x){}});}catch(e){}},900)})();"
        s.loadUri("javascript:" + java.net.URLEncoder.encode(js, "UTF-8").replace("+", "%20"))
    }

    private fun showConsole() {
        val s = sessions[cur]
        val js = "document.title='SPRX_LOG|'+encodeURIComponent(JSON.stringify(window.__sprxLogs||[]))"
        s.loadUri("javascript:" + java.net.URLEncoder.encode(js, "UTF-8").replace("+", "%20"))
    }

    private fun toggleDevtools() {
        val on = !prefs.getBoolean("devtools", false)
        prefs.edit().putBoolean("devtools", on).apply()
        Toast.makeText(this, "开发者调试：" + (if (on) "开" else "关") + "，刷新页面后生效", Toast.LENGTH_SHORT).show()
        closePanel()
    }

    private fun cycleParallel() {
        val cur = prefs.getInt("dl_parallel", 1)
        val next = if (cur >= 4) 1 else cur + 1
        prefs.edit().putInt("dl_parallel", next).apply()
        Toast.makeText(this, "同时下载任务数：" + next, Toast.LENGTH_SHORT).show()
        scheduleDl()
        showDownloads()
    }

    private fun scheduleDl() {
        val lim = prefs.getInt("dl_parallel", 1).coerceIn(1, 4)
        val arr = gArr("dl_jobs")
        for (i in 0 until arr.length()) {
            if (dlActive.size >= lim) break
            val o = arr.optJSONObject(i) ?: continue
            val jid = o.optLong("id")
            if (o.optString("state") == "run" && dlActive[jid] != true) runDownload(jid)
        }
    }

    override fun onBackPressed() {
        val h = histMap[sessions[cur]]
        val p = posMap[sessions[cur]] ?: 0
        if (h != null && p > 0) navBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        super.onDestroy()
        try { sessions.forEach { it.close() } } catch (e: Exception) {}
    }
}
