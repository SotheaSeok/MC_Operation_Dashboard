# MC Operation Dashboard — Windows & Android apps

App wrappers for the per-machine panel served by the Update-Server at `/mc-dashboard`
(`public/html/MC_Dashboard.html`).

| | Windows | Android |
|---|---|---|
| Shows | `http://<server>/mc-dashboard?tv=1[&code=<machine>]` full screen | same, immersive full screen |
| Screen stays on | `powerSaveBlocker('prevent-display-sleep')` | `FLAG_KEEP_SCREEN_ON` |
| Settings | **F2** / right-click menu / error screen | **Back** button → menu / error screen |
| Default server | `192.168.1.39:3000` | `192.168.1.39:3000` |
| Version | `windows/package.json`, +1 on every `Build.bat` | `1.0.<CI run number>`, +1 on every CI build |
| Update | checks `/mc-app/latest.json` at start and every 30 min | same |

Phone / tablet, portrait / landscape layouts come from the page's CSS, so browsers get them too.

## Build

**Windows** — on the server PC (needs Node.js):

```
Build.bat            build Windows installer (version +1), publish it and the newest signed APK
Build.bat win        Windows only
Build.bat android    only copy the newest signed APK from GitHub Releases to the update folder
```

**Android** — every push to `main` builds a signed APK with GitHub Actions and publishes a
GitHub Release `v1.0.<run>`. Secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`
(optional `KEY_ALIAS`, `KEY_PASSWORD`; without `KEY_ALIAS` the first key in the keystore is used).

## Update folder

`Build.bat` copies builds to `D:\Master Server\Update-Server\public\mc-app` (served as
`http://<server>/mc-app/`). Put another path in `publish-dir.txt` to change it.

```
mc-app/
  latest.json        {"android":{version,versionCode,file,sha256,...},"windows":{version,file,sha256,...}}
  index.html         download page for first install: http://<server>/mc-app/
  android/MC_Operation_Dashboard-1.0.N.apk
  windows/MC_Operation_Dashboard-Setup-1.0.N.exe
```

Apps compare their version with `latest.json`, ask, download, and install:
Windows runs the installer silently and restarts; Android opens the system installer
(first time: allow "Install unknown apps" for MC Dashboard).
