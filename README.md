# Sprx · 源能浏览器

基于开源内核的浏览器套件，默认搜索引擎为 **源能搜索（sprx.us.ci）**。
图标与 UI 规范：白底 + 黑色方框 + 线条「SP」；界面为线条极简风格（白底、细线边框、无彩色）。

| 版本 | 内核 | 包名 |
|---|---|---|
| `android-lite/` Sprx 极简版（安卓） | 系统 WebView | com.sourcepower.browser |
| `android-zhuifeng/` Sprx 追风版（安卓） | GeckoView | com.sourcepower.browser.zhuifeng |
| `win-compat/` Sprx 兼容版（Windows） | Electron 22（Win7+，x86/x64） | — |
| `win-zhuifeng/` Sprx 追风版（Windows） | Electron 最新（x64/arm64） | — |

下载入口：官网 `/download` 页面（文件存放在 Gitee 作为快速下载入口）。

## 账号与云同步

接口在 `sprx.us.ci`（Worker `sprx`）：

- `POST /api/auth/register` `{username, password, confirm}`
- `POST /api/auth/login` `{username, password}`
- `POST /api/auth/logout`（Bearer token）
- `GET  /api/auth/me`（Bearer token）
- `GET  /api/sync` / `PUT /api/sync`（Bearer token；Cloudflare KV，额度用尽时自动切换萌盘 pan.moe 存储）

## 构建

- 安卓极简版：GitHub Actions `Android Lite APK`（`.github/workflows/android-lite.yml`）
