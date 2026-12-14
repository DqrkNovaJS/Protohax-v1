package com.pornohax.client.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.pornohax.client.relay.address.PornoHaxAddress
import com.pornohax.client.relay.listener.*
import com.pornohax.client.relay.util.authorize
import com.pornohax.client.relay.util.captureGamePacket
import com.pornohax.client.ui.ModuleOverlay
import java.io.File
import kotlin.concurrent.thread

/** Relay sin módulos: solo login, códec, definiciones y Transfer. No altera la jugabilidad. */
class RelayService : Service() {
    private var relay: com.pornohax.client.relay.PornoHaxRelay? = null

    private val overlay by lazy { ModuleOverlay(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        // Servidor opcional: sin él, la VPN detecta sola a qué servidor te unes y el relay se redirige.
        val host = intent.getStringExtra("host")?.trim()?.takeIf { it.isNotEmpty() }
        val port = intent.getIntExtra("port", 19132)
        val initialRemote =
            if (host != null) PornoHaxAddress(host, port) else PornoHaxAddress("127.0.0.1", 19132)
        val gamePackage = intent.getStringExtra("package") ?: "com.mojang.minecraftpe"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("relay", "Relay", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, "relay").setContentTitle("Relay activo")
            .setSmallIcon(android.R.drawable.stat_sys_upload).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, note)
        overlay.show()

        thread {
            runCatching {
                val account = File(filesDir, "account.json").takeIf { it.exists() }?.let { authorize(file = it) }
                relay?.disconnect()
                val r = captureGamePacket(
                    localAddress = PornoHaxAddress("127.0.0.1", 19132),
                    remoteAddress = initialRemote
                ) {
                    listeners.add(AutoCodecPacketListener(this))
                    listeners.add(
                        if (account == null) OfflineLoginPacketListener(this)
                        else OnlineLoginPacketListener(this, account))
                    listeners.add(GamingPacketHandler(this))
                    listeners.add(TransferPacketListener(this, PornoHaxAddress("127.0.0.1", 19132)))
                    com.pornohax.client.hax.PornoHax.attach(this)
                }
                relay = r
                PornoHaxVpnService.serverDetected = { h, p -> r.retarget(PornoHaxAddress(h, p)) }
                PornoHaxVpnService.start(this, listOfNotNull(host), 19132, gamePackage)
            }.onFailure { android.util.Log.e("Relay", "start failed", it); stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        overlay.hide()
        PornoHaxVpnService.stop(this)
        PornoHaxVpnService.serverDetected = null
        val r = relay
        thread { r?.disconnect() }
        super.onDestroy()
    }
}
