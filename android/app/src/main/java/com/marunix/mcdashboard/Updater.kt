package com.marunix.mcdashboard

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Self update from the Update-Server.
 *   GET http://<server>/mc-app/latest.json
 *   { "android": { "version": "1.0.12", "versionCode": 12, "file": "android/MC_Operation_Dashboard-1.0.12.apk", "sha256": "...", "notes": "" }, "windows": {...} }
 * A higher versionCode than the installed one -> ask -> download -> system installer.
 */
object Updater {
    private const val SNOOZE_MS = 6 * 60 * 60 * 1000L

    private data class Release(val version: String, val code: Long, val url: String, val sha256: String, val notes: String)

    @Volatile private var checking = false
    private var busy = false            // prompt or download in progress
    private var snoozeUntil = 0L
    private var waitingForPermission: Release? = null

    fun apkFile(c: Context) = File(File(c.cacheDir, "update"), "update.apk")

    fun check(act: Activity, manual: Boolean) {
        if (checking || busy) return
        if (!manual && System.currentTimeMillis() < snoozeUntil) return
        checking = true
        val base = Prefs.baseUrl(act)
        thread {
            val result: Any = try {
                val c = URL("$base/mc-app/latest.json").openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.useCaches = false
                if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
                val text = c.inputStream.bufferedReader().use { it.readText() }.trimStart('﻿')
                c.disconnect()
                val a = JSONObject(text).optJSONObject("android") ?: throw Exception("No Android version on the server yet")
                val file = a.optString("file")
                if (file.isEmpty()) throw Exception("No Android version on the server yet")
                Release(
                    version = a.optString("version"),
                    code = a.optLong("versionCode"),
                    url = URL(URL("$base/mc-app/"), file).toString(),
                    sha256 = a.optString("sha256").lowercase(),
                    notes = a.optString("notes")
                )
            } catch (e: Exception) {
                e
            }
            act.runOnUiThread {
                checking = false
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                when {
                    result is Exception ->
                        if (manual) toast(act, "Update check failed: ${result.message}")
                    (result as Release).code <= BuildConfig.VERSION_CODE ->
                        if (manual) toast(act, "You have the latest version (${BuildConfig.VERSION_NAME})")
                    else -> prompt(act, result as Release)
                }
                Unit
            }
        }
    }

    /** Called from onResume: continue an update that was waiting for "Install unknown apps". */
    fun onResume(act: Activity) {
        val r = waitingForPermission ?: return
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) return
        waitingForPermission = null
        download(act, r)
    }

    private fun prompt(act: Activity, r: Release) {
        busy = true
        AlertDialog.Builder(act, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Update available")
            .setMessage("A new version ${r.version} is available.\nInstalled: ${BuildConfig.VERSION_NAME}" +
                    (if (r.notes.isNotBlank()) "\n\n${r.notes}" else ""))
            .setCancelable(false)
            .setPositiveButton("Update") { _, _ -> busy = false; start(act, r) }
            .setNegativeButton("Later") { _, _ -> busy = false; snoozeUntil = System.currentTimeMillis() + SNOOZE_MS }
            .show()
    }

    private fun start(act: Activity, r: Release) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(act, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Allow updates")
                .setMessage("To install updates, allow \"Install unknown apps\" for MC Dashboard on the next screen, then come back.")
                .setPositiveButton("Open settings") { _, _ ->
                    waitingForPermission = r
                    try {
                        act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                    } catch (e: Exception) {
                        waitingForPermission = null
                        toast(act, "Cannot open settings: ${e.message}")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        download(act, r)
    }

    private fun download(act: Activity, r: Release) {
        if (busy) return
        busy = true
        val d = act.resources.displayMetrics.density
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val label = TextView(act).apply { text = "Downloading ${r.version} ..."; setPadding(0, 0, 0, (8 * d).toInt()) }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (16 * d).toInt(), (24 * d).toInt(), (8 * d).toInt())
            addView(label); addView(bar)
        }
        val dlg = AlertDialog.Builder(act, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Updating")
            .setView(box)
            .setCancelable(false)
            .show()

        val out = apkFile(act)
        thread {
            val error: String? = try {
                out.parentFile?.mkdirs()
                if (out.exists()) out.delete()
                val c = URL(r.url).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 30000
                c.useCaches = false
                if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
                val total = c.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                var got = 0L
                var lastPct = -1
                c.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            md.update(buf, 0, n)
                            got += n
                            if (total > 0) {
                                val pct = (got * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    act.runOnUiThread { bar.isIndeterminate = false; bar.progress = pct; label.text = "Downloading ${r.version} ...  $pct%" }
                                }
                            }
                        }
                    }
                }
                c.disconnect()
                if (total > 0 && got != total) throw Exception("Download incomplete")
                val hash = md.digest().joinToString("") { "%02x".format(it) }
                if (r.sha256.isNotEmpty() && hash != r.sha256) throw Exception("File check failed (SHA-256 mismatch)")
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            act.runOnUiThread {
                busy = false
                try { dlg.dismiss() } catch (_: Exception) {}
                if (error != null) {
                    toast(act, "Update failed: $error")
                } else {
                    install(act)
                }
            }
        }
    }

    private fun install(act: Activity) {
        val uri = Uri.parse("content://${act.packageName}.apk/update.apk")
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            act.startActivity(i)
        } catch (e: Exception) {
            toast(act, "Cannot start the installer: ${e.message}")
        }
    }

    private fun toast(c: Context, text: String) = Toast.makeText(c, text, Toast.LENGTH_LONG).show()
}
