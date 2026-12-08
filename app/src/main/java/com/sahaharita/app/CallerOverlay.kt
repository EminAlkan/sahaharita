package com.sahaharita.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs

/**
 * Arama gelince diğer uygulamaların (ve arama ekranının) üstünde açılan müşteri kartı.
 * "Diğer uygulamaların üzerinde göster" izni gerekir. Kart sürüklenebilir; X ile kapanır,
 * 3 dakika sonra kendiliğinden kapanır.
 */
object CallerOverlay {
    private const val NAVY = 0xFF0F1F4D.toInt()
    private const val BLUE = 0xFF2554E8.toInt()
    private const val AUTO_HIDE_MS = 3 * 60 * 1000L

    private var view: View? = null
    private val handler = Handler(Looper.getMainLooper())

    fun canShow(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    private fun dp(context: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun text(context: Context, s: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 2) =
        TextView(context).apply {
            text = s
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
        }

    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context, o: JSONObject, number: String, preview: Boolean = false, outgoing: Boolean = false) {
        if (!canShow(context)) return
        handler.post {
            hide(context)
            val app = context.applicationContext
            val wm = app.getSystemService(WindowManager::class.java) ?: return@post
            val uid = o.optString("u")

            val card = LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(app, 18).toFloat()
                }
                elevation = dp(app, 12).toFloat()
                clipToOutline = true
            }

            // Üst şerit
            val head = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(NAVY)
                setPadding(dp(app, 16), dp(app, 10), dp(app, 6), dp(app, 10))
            }
            head.addView(
                text(app, when { preview -> "GeoDash · Önizleme"; outgoing -> "GeoDash · Aranan müşteri  ·  $number"; else -> "GeoDash · Arayan müşteri  ·  $number" }, 12f, 0xCCFFFFFF.toInt(), lines = 1),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            val close = TextView(app).apply {
                text = "✕"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                gravity = Gravity.CENTER
                contentDescription = "Kapat"
                setOnClickListener { hide(app) }
            }
            head.addView(close, LinearLayout.LayoutParams(dp(app, 44), dp(app, 36)))
            card.addView(head)

            // Gövde
            val body = LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(app, 16), dp(app, 12), dp(app, 16), dp(app, 14))
            }
            body.addView(text(app, o.optString("t").ifBlank { "Kayıtlı müşteri" }, 19f, 0xFF0F172A.toInt(), bold = true))
            val meta = listOf(
                o.optString("i").takeIf { it.isNotBlank() && it != "-" }?.let { "#$it" },
                o.optString("s").takeIf { it.isNotBlank() }
            ).filterNotNull().joinToString("  ·  ")
            if (meta.isNotBlank()) body.addView(text(app, meta, 14f, BLUE, bold = true, lines = 1))
            o.optString("l").takeIf { it.isNotBlank() }?.let {
                body.addView(text(app, "📍 $it", 14f, 0xFF52607A.toInt()))
            }
            o.optString("f").takeIf { it.isNotBlank() }?.let {
                body.addView(text(app, "🗓 Takip: $it", 14f, 0xFF6D28D9.toInt(), bold = true, lines = 1))
            }
            o.optString("o").takeIf { it.isNotBlank() }?.let {
                body.addView(text(app, "📝 $it", 14f, 0xFF0F172A.toInt(), lines = 3))
            }
            val open = Button(app).apply {
                text = "Kaydı aç"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                background = GradientDrawable().apply { setColor(BLUE); cornerRadius = dp(app, 12).toFloat() }
                setOnClickListener {
                    hide(app)
                    app.startActivity(
                        Intent(app, MainActivity::class.java)
                            .putExtra(Reminders.EXTRA_UID, uid)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
            }
            body.addView(open, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(app, 46)).apply {
                topMargin = dp(app, 12)
            })
            card.addView(body)

            val wrapper = LinearLayout(app).apply {
                setPadding(dp(app, 12), dp(app, 4), dp(app, 12), dp(app, 12))
                addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            @Suppress("DEPRECATION")
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP
                y = dp(app, 90)
            }

            // Kartı yukarı/aşağı sürükleyebilme
            var startY = 0f
            var startPos = 0
            head.setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { startY = e.rawY; startPos = lp.y; false }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (e.rawY - startY).toInt()
                        if (abs(dy) > 4) {
                            lp.y = (startPos + dy).coerceAtLeast(0)
                            try { wm.updateViewLayout(wrapper, lp) } catch (_: Exception) {}
                        }
                        true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(wrapper, lp)
                view = wrapper
                handler.postDelayed({ hide(app) }, AUTO_HIDE_MS)
            } catch (_: Exception) {
                view = null
            }
        }
    }

    fun hide(context: Context) {
        handler.removeCallbacksAndMessages(null)
        val v = view ?: return
        view = null
        try {
            context.applicationContext.getSystemService(WindowManager::class.java)?.removeView(v)
        } catch (_: Exception) {}
    }
}
