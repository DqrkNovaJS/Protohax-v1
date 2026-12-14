package com.pornohax.client

import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pornohax.client.relay.util.authorize
import com.pornohax.client.service.PornoHaxVpnService
import com.pornohax.client.service.RelayService
import com.pornohax.client.ui.PornoHaxApp
import com.pornohax.client.ui.PornoHaxTheme
import com.pornohax.client.ui.UiHost
import java.io.File
import kotlin.concurrent.thread

private var crashHandlerSet = false

class MainActivity : ComponentActivity(), UiHost {

    override var hasAccount: Boolean by mutableStateOf(false)
    override var connected: Boolean by mutableStateOf(false)

    private var connectStartedAt = 0L
    private var pending: String? = null
    private var loginDialog: Dialog? = null

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val p = pending
            pending = null
            if (result.resultCode == RESULT_OK && p != null) startRelay(p)
        }

    private val overlayPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val p = pending ?: return@registerForActivityResult
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Sin el permiso no aparecerá el botón flotante", Toast.LENGTH_LONG).show()
            }
            askVpn(p)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        catchCrashes()
        showLastCrash()
        hasAccount = accountFile().exists()
        connected = PornoHaxVpnService.isRunning
        setContent { PornoHaxTheme { PornoHaxApp(this) } }
    }

    override fun onResume() {
        super.onResume()
        hasAccount = accountFile().exists()
        if (PornoHaxVpnService.isRunning) connected = true
        else if (connected && System.currentTimeMillis() - connectStartedAt > 10_000) connected = false
    }

    /** Guarda el error de cualquier cierre inesperado para poder copiarlo al volver a abrir. */
    private fun catchCrashes() {
        if (crashHandlerSet) return
        crashHandlerSet = true
        val file = File(applicationContext.filesDir, "crash.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText(error.stackTraceToString().take(8000)) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun showLastCrash() {
        val file = File(filesDir, "crash.txt")
        if (!file.exists()) return
        val text = file.readText()
        file.delete()
        android.app.AlertDialog.Builder(this)
            .setTitle("Último error")
            .setMessage(text)
            .setPositiveButton("Copiar") { _, _ ->
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("error", text))
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun accountFile() = File(filesDir, "account.json")

    // ── Conexión ──

    override fun connect(pkg: String) {
        if (!Settings.canDrawOverlays(this)) {
            pending = pkg
            overlayPermission.launch(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        } else {
            askVpn(pkg)
        }
    }

    private fun askVpn(pkg: String) {
        val ask = VpnService.prepare(this)
        if (ask != null) {
            pending = pkg
            vpnPermission.launch(ask)
        } else {
            pending = null
            startRelay(pkg)
        }
    }

    private fun startRelay(pkg: String) {
        // Sin servidor: la VPN detecta automáticamente a cuál te unes.
        startForegroundService(
            Intent(this, RelayService::class.java).putExtra("package", pkg)
        )
        connectStartedAt = System.currentTimeMillis()
        connected = true
    }

    override fun disconnect() {
        stopService(Intent(this, RelayService::class.java))
        connected = false
    }

    // ── Cuenta Microsoft ──

    override fun logout() {
        accountFile().delete()
        hasAccount = false
    }

    override fun login() {
        thread {
            runCatching {
                authorize(cache = true, file = accountFile()) { code ->
                    runOnUiThread { showLogin(code.directVerificationUri) }
                }
            }.onSuccess {
                runOnUiThread {
                    loginDialog?.dismiss()
                    hasAccount = true
                    Toast.makeText(this, "Sesión guardada", Toast.LENGTH_LONG).show()
                }
            }.onFailure { e ->
                runOnUiThread {
                    loginDialog?.dismiss()
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Login de Microsoft dentro de la app. */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun showLogin(url: String) {
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        val web = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            webViewClient = android.webkit.WebViewClient()
            loadUrl(url)
        }
        loginDialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
            setContentView(web)
            show()
        }
    }
}
