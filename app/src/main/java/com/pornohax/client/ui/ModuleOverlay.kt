package com.pornohax.client.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import com.pornohax.client.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.pornohax.client.hax.PornoHax
import com.pornohax.client.hax.cheat.module.CheatModule
import kotlin.math.abs

/** Botón flotante, atajos y panel de módulos dibujados encima del juego. */
class ModuleOverlay(private val context: Context) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    private var panel: View? = null
    private var owner: OverlayOwner? = null
    private val shortcuts = LinkedHashMap<CheatModule, TextView>()
    private val hud = LinkedHashMap<HudItem, TextView>()

    /** Mantiene el color de los atajos al día (p. ej. si activas algo por comando). */
    private val refresh = object : Runnable {
        override fun run() {
            shortcuts.forEach { (module, view) -> paint(view, module.state) }
            hud.forEach { (item, view) -> view.text = hudText(item) }
            main.postDelayed(this, 500)
        }
    }

    fun show() {
        if (bubble != null || !Settings.canDrawOverlays(context)) return
        val view = ImageView(context).apply {
            setImageResource(R.drawable.icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val size = (56 * resources.displayMetrics.density).toInt()
            minimumWidth = size
            minimumHeight = size
            maxWidth = size
            maxHeight = size
            adjustViewBounds = true
        }
        addFloating(view, 24, 200) { openPanel() }
        bubble = view
        main.post(refresh)
    }

    fun hide() {
        main.removeCallbacks(refresh)
        closePanel()
        bubble?.let { remove(it) }
        bubble = null
        shortcuts.values.forEach { remove(it) }
        shortcuts.clear()
        hud.values.forEach { remove(it) }
        hud.clear()
    }

    /** Activa o desactiva sin tumbar la app si el módulo falla (p. ej. sin servidor todavía). */
    private fun toggle(module: CheatModule) {
        runCatching { PornoHax.toggle(module) }
            .onFailure {
                Log.w("Overlay", "toggle ${module.name} failed", it)
                PornoHax.chat("§c${module.name} falló: ${it.message ?: it.javaClass.simpleName}")
            }
    }

    private fun setShortcut(module: CheatModule, enabled: Boolean) {
        if (!enabled) {
            shortcuts.remove(module)?.let { remove(it) }
        } else if (module !in shortcuts) {
            val view = floatingView(module.name)
            paint(view, module.state)
            addFloating(view, 200, 200 + shortcuts.size * 130) {
                toggle(module)
                paint(view, module.state)
            }
            shortcuts[module] = view
        }
    }

    private fun hudText(item: HudItem) = when (item) {
        HudItem.Watermark -> "PornoHax"
        HudItem.Modules -> PornoHax.modules.filter { it.state }.joinToString("\n") { it.name }.ifEmpty { " " }
        HudItem.Clock -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }

    private fun hudParams(x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x
        this.y = y
        alpha = 0.8f // Android 12+ bloquea toques a través de ventanas más opacas.
    }

    private fun setHud(item: HudItem, enabled: Boolean) {
        if (!enabled) {
            hud.remove(item)?.let { remove(it) }
        } else if (item !in hud) {
            val view = TextView(context).apply {
                textSize = 16f
                setTextColor(0xFFEADDFF.toInt())
                setShadowLayer(4f, 1f, 1f, 0xFF000000.toInt())
                text = hudText(item)
            }
            runCatching { wm.addView(view, hudParams(400, 40 + item.ordinal * 70)) }
                .onSuccess { hud[item] = view }
        }
    }

    /** Cierra el panel y deja arrastrar el HUD; un toque sobre un elemento lo fija. */
    private fun editHud() {
        if (hud.isEmpty()) return
        closePanel()
        hud.values.toList().forEach { view ->
            val old = view.layoutParams as WindowManager.LayoutParams
            remove(view)
            view.setBackgroundColor(0x885F578F.toInt())
            addFloating(view, old.x, old.y) {
                val now = view.layoutParams as WindowManager.LayoutParams
                view.setBackgroundColor(0)
                view.setOnTouchListener(null)
                runCatching { wm.updateViewLayout(view, hudParams(now.x, now.y)) }
            }
        }
    }

    private fun openPanel() {
        if (panel != null) return
        val newOwner = OverlayOwner()
        val view = ComposeView(ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault)).apply {
            setViewTreeLifecycleOwner(newOwner)
            setViewTreeSavedStateRegistryOwner(newOwner)
            setContent {
                PornoHaxTheme {
                    ClickGui(
                        modules = PornoHax.modules,
                        onToggle = ::toggle,
                        hasShortcut = { it in shortcuts },
                        onShortcut = ::setShortcut,
                        onClose = ::closePanel,
                        hasHud = { it in hud },
                        onHud = ::setHud,
                        onEditHud = ::editHud,
                    )
                }
            }
        }
        // Sin FLAG_NOT_FOCUSABLE para poder escribir en los campos de texto.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            0,
            PixelFormat.TRANSLUCENT,
        )
        runCatching { wm.addView(view, params) }
            .onSuccess {
                panel = view
                owner = newOwner
            }
            .onFailure { Log.e("Overlay", "panel failed", it) }
    }

    private fun closePanel() {
        panel?.let { remove(it) }
        panel = null
        owner?.destroy()
        owner = null
    }

    private fun remove(view: View) {
        runCatching { wm.removeView(view) }
    }

    private fun floatingView(label: String) = TextView(context).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        val d = resources.displayMetrics.density
        minWidth = (52 * d).toInt()
        minHeight = (52 * d).toInt()
        setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
    }

    private fun paint(view: TextView, active: Boolean) {
        view.setTextColor(if (active) 0xFF21005D.toInt() else 0xFFE6E1E5.toInt())
        view.background = GradientDrawable().apply {
            cornerRadius = 20 * view.resources.displayMetrics.density
            setColor(if (active) 0xFFCBC0FF.toInt() else 0xCC3A3650.toInt())
        }
    }

    /** Ventana pequeña que se puede arrastrar; un toque sin arrastre llama a [onTap]. */
    @SuppressLint("ClickableViewAccessibility")
    private fun addFloating(view: View, startX: Int, startY: Int, onTap: () -> Unit) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        var dragged = false
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    originX = params.x
                    originY = params.y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged) {
                        params.x = originX + dx.toInt()
                        params.y = originY + dy.toInt()
                        runCatching { wm.updateViewLayout(view, params) }
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) onTap()
            }
            true
        }
        runCatching { wm.addView(view, params) }
            .onFailure { Log.e("Overlay", "floating view failed", it) }
    }

    /** Compose necesita un ciclo de vida; un Service no lo tiene. */
    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        init {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}
