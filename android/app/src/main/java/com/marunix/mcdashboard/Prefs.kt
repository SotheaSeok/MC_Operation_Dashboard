package com.marunix.mcdashboard

import android.content.Context
import android.net.Uri

/** App settings: server address (default 192.168.1.39:3000) and optional machine code. */
object Prefs {
    const val DEFAULT_SERVER = "192.168.1.39:3000"
    private const val FILE = "settings"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun server(c: Context): String = sp(c).getString("server", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_SERVER
    fun machine(c: Context): String = sp(c).getString("machine", "") ?: ""

    fun save(c: Context, server: String, machine: String) {
        sp(c).edit()
            .putString("server", server.trim().ifBlank { DEFAULT_SERVER })
            .putString("machine", machine.filter { it.isDigit() })
            .apply()
    }

    /** "192.168.1.39:3000" or "http://host:3000/" -> "http://192.168.1.39:3000" */
    fun baseUrl(server: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
        return s
    }

    fun baseUrl(c: Context): String = baseUrl(server(c))

    fun dashboardUrl(c: Context): String {
        val b = Uri.parse(baseUrl(c) + "/mc-dashboard").buildUpon().appendQueryParameter("tv", "1")
        val mc = machine(c)
        if (mc.isNotEmpty()) b.appendQueryParameter("code", mc)
        return b.build().toString()
    }
}
