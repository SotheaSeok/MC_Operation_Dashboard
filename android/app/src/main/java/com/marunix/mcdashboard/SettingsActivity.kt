package com.marunix.mcdashboard

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class SettingsActivity : Activity() {

    private lateinit var server: EditText
    private lateinit var machine: EditText
    private lateinit var msg: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        title = "Settings"

        server = findViewById(R.id.server)
        machine = findViewById(R.id.machine)
        msg = findViewById(R.id.msg)

        server.setText(Prefs.server(this))
        machine.setText(Prefs.machine(this))
        findViewById<TextView>(R.id.version).text =
            "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

        findViewById<Button>(R.id.test).setOnClickListener { testServer() }
        findViewById<Button>(R.id.reset).setOnClickListener {
            server.setText(Prefs.DEFAULT_SERVER)
            machine.setText("")
            show("", Color.WHITE)
        }
        findViewById<Button>(R.id.cancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.save).setOnClickListener {
            val s = server.text.toString().trim()
            if (s.isEmpty()) { show("Enter the server address.", BAD); return@setOnClickListener }
            Prefs.save(this, s, machine.text.toString())
            finish()                                   // MainActivity reloads with the new address
        }
        findViewById<Button>(R.id.update).setOnClickListener {
            Prefs.save(this, server.text.toString(), machine.text.toString())
            Updater.check(this, manual = true)
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.onResume(this)
    }

    private fun testServer() {
        val base = Prefs.baseUrl(server.text.toString().ifBlank { Prefs.DEFAULT_SERVER })
        show("Testing $base ...", Color.WHITE)
        thread {
            val result = try {
                val c = URL("$base/mc-dashboard").openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                val code = c.responseCode
                c.disconnect()
                if (code in 200..399) "Connected - dashboard found." to GOOD else "Server answered HTTP $code" to BAD
            } catch (e: Exception) {
                "Not reachable: ${e.message ?: e.javaClass.simpleName}" to BAD
            }
            runOnUiThread { show(result.first, result.second) }
        }
    }

    private fun show(text: String, color: Int) {
        msg.text = text
        msg.setTextColor(color)
    }

    companion object {
        private val GOOD = Color.parseColor("#10B981")
        private val BAD = Color.parseColor("#FF8A8A")
    }
}
