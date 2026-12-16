# SourcePower Browser · 源能浏览器

基于开源内核的浏览器套件，默认搜索引擎为 **源能搜索（sprx.us.ci）**。

| 版本 | 内核 | 状态 |
|---|---|---|
| `android-lite/` 安卓 · 极简版 | 系统 WebView | 构建中 |
| `android-zhuifeng/` 安卓 · 追风版 | GeckoView | 计划中 |
| `win-compat/` Windows · 兼容版 | Electron 22（Win7+，x86/x64） | 计划中 |
| `win-zhuifeng/` Windows · 追风版 | Electron 最新（x64/arm64） | 计划中 |

## 账号与云同步

接口在 `sprx.us.ci`（Worker `sprx`）：

- `POST /api/auth/register` `{username, password, confirm}`
- `POST /api/auth/login` `{username, password}`
- `POST /api/auth/logout`（Bearer token）
- `GET  /api/auth/me`（Bearer token）
- `GET  /api/sync` / `PUT /api/sync`（Bearer token，KV 存储 JSON：bookmarks / history / settings / engines）

## 构建

- 安卓极简版：GitHub Actions `Android Lite APK`（`.github/workflows/android-lite.yml`）
- 产出 artifact：`SourcePower-Lite-debug-<run>`
