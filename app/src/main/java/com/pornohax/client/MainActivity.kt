package com.pornohax.client

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.widget.*
import com.pornohax.client.service.RelayService
import com.pornohax.client.relay.util.authorize
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var host: EditText
    private lateinit var port: EditText

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        host = EditText(this).apply { hint = "Servidor" }
        port = EditText(this).apply { setText("19132"); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setPadding(40, 40, 40, 40)
        }
        fun button(text: String, action: () -> Unit) =
            Button(this).apply { this.text = text; setOnClickListener { action() } }
        listOf(host, port,
            button("Iniciar sesión Microsoft") { login() },
            button("Conectar") {
                val ask = VpnService.prepare(this)
                if (ask != null) startActivityForResult(ask, 1) else connect()
            },
            button("Detener") { stopService(Intent(this, RelayService::class.java)) }
        ).forEach { box.addView(it) }
        setContentView(box)
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == 1 && result == RESULT_OK) connect()
    }

    private fun connect() {
        val h = host.text.toString().trim()
        if (h.isEmpty()) return
        startForegroundService(Intent(this, RelayService::class.java)
            .putExtra("host", h).putExtra("port", port.text.toString().toIntOrNull() ?: 19132))
    }

    private var loginDialog: android.app.Dialog? = null

    /** Login de Microsoft dentro de la app, como en PornoHax. */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun showLogin(url: String) {
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        val web = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            webViewClient = android.webkit.WebViewClient()
            loadUrl(url)
        }
        loginDialog = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
            setContentView(web)
            show()
        }
    }

    private fun login() = thread {
        runCatching {
            authorize(cache = true, file = File(filesDir, "account.json")) { code ->
                runOnUiThread { showLogin(code.directVerificationUri) }
            }
        }.onSuccess { runOnUiThread { loginDialog?.dismiss(); Toast.makeText(this, "Sesión guardada", Toast.LENGTH_LONG).show() } }
            .onFailure { e -> runOnUiThread { Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show() } }
    }
}
