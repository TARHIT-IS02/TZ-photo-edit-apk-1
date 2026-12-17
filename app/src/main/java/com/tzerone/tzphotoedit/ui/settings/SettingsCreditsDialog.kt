package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.ui.SettingsDialogController.CreditVectorKind
import com.tzerone.tzphotoedit.ui.SettingsDialogController.CreditVectorView
import com.tzerone.tzphotoedit.engine.GridGuideMath
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SettingsBackupCodec
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun SettingsDialogController.showNativeCreditDialogImpl(context: Context) {
    (context as? Activity)?.let { act ->
        if (act.isFinishing || act.isDestroyed) return
    }
    val d = ThemeManager.isDark(context)
    val dm = context.resources.displayMetrics
    fun dp(v: Int): Int = (v * dm.density).roundToInt()
    fun dpF(v: Float): Float = v * dm.density

    val accent = ThemeManager.accentPrimary(d)
    val accentBlue = ThemeManager.accentBlue(d)
    val inkColor = ThemeManager.textPrimary(d)
    val bodyTextColor = ThemeManager.textSecondary(d)
    val iconBoxBg = ThemeManager.panelSecondaryBg(d)
    val iconBoxBorder = ThemeManager.borderColor(d)
    val socialBg = ThemeManager.cardElevatedBg(d)
    val socialBorder = ThemeManager.borderColor(d)
    val socialDefaultTint = ThemeManager.iconInactive(d)

    val popupW = ThemeManager.standardPopupWidth(context)
    val popupH = ThemeManager.standardPopupDialogHeight(context)
    val cornerRad = dp(14).toFloat()

    val rootCard = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            setColor(ThemeManager.cardBg(d))
            cornerRadius = cornerRad
            if (d) setStroke(dp(1), ThemeManager.dividerColor(true))
        }
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                }
            }
        }
    }

    val dlg = Dialog(context, R.style.TzFloatingDialog).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(rootCard, ViewGroup.LayoutParams(popupW, popupH))
        setCanceledOnTouchOutside(true)
    }

    val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isFillViewport = true
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    }

    val contentCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(22), dp(20), dp(16))
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
    }

    // Main app icon (matching top header app icon)
    val logoIcon = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
            bottomMargin = dp(12)
        }
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor("#1966C2"))
        }
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageResource(R.mipmap.ic_launcher)
        contentDescription = context.getString(R.string.app_name)
    }
    contentCol.addView(logoIcon)

    // Title
    contentCol.addView(TextView(context).apply {
        text = "TZ Photo Edit"
        textSize = 24f
        letterSpacing = 0.03f
        gravity = Gravity.CENTER
        setTextColor(inkColor)
        typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, 800, false)
        } else {
            Typeface.DEFAULT_BOLD
        }
    })

    // Accent bar helper matching Settings theme
    fun createAccentBar(topDp: Int, bottomDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(4)).apply {
            topMargin = dp(topDp)
            bottomMargin = dp(bottomDp)
        }
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accent, accentBlue)
        ).apply {
            cornerRadius = dpF(4f)
        }
    }
    contentCol.addView(createAccentBar(topDp = 10, bottomDp = 15))

    // Info cards helper
    fun makeBoldPhrase(fullText: String, boldPart: String): CharSequence {
        val sb = SpannableStringBuilder(fullText)
        val start = fullText.indexOf(boldPart)
        if (start >= 0) {
            val end = start + boldPart.length
            sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(inkColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    fun makeInfoRow(iconKind: CreditVectorKind, textSeq: CharSequence, bottomDp: Int): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(bottomDp)
            }

            addView(FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(12)
                }
                background = GradientDrawable().apply {
                    setColor(iconBoxBg)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), iconBoxBorder)
                }
                addView(CreditVectorView(context, iconKind, accent).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                })
            })

            addView(TextView(context).apply {
                text = textSeq
                textSize = 13f
                setLineSpacing(0f, 1.28f)
                setTextColor(bodyTextColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
    }

    contentCol.addView(
        makeInfoRow(
            CreditVectorKind.SMARTPHONE,
            makeBoldPhrase("TZ Photo Edit is a photo editing APK.", "TZ Photo Edit"),
            bottomDp = 9
        )
    )
    contentCol.addView(
        makeInfoRow(
            CreditVectorKind.PERSON,
            makeBoldPhrase("Developed by Tzerone - Tarhit", "Tzerone - Tarhit"),
            bottomDp = 14
        )
    )

    // About section
    val aboutCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), 0, dp(4), 0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(14)
        }
    }
    aboutCol.addView(TextView(context).apply {
        text = "About TZ Photo Edit"
        textSize = 13.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accent)
        setPadding(0, 0, 0, dp(5))
    })
    aboutCol.addView(TextView(context).apply {
        text = "TZ Photo Edit is a Android photo editing and design app for adding stylish text, 3D text, stickers, and shapes to your photos. It’s a simple, standalone toolkit for crafting logos, posters, and social media graphics right from your phone."
        textSize = 12.5f
        setLineSpacing(0f, 1.38f)
        setTextColor(bodyTextColor)
    })
    contentCol.addView(aboutCol)

    // Separator bar
    contentCol.addView(createAccentBar(topDp = 0, bottomDp = 14))

    // Social media buttons row
    val socialRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(12)
        }
    }

    data class SocialSpec(
        val kind: CreditVectorKind,
        val label: String,
        val url: String,
        val brandColor: Int,
        val isInstagramGradient: Boolean = false
    )
    val socials = listOf(
        SocialSpec(CreditVectorKind.FACEBOOK, "Facebook", "https://www.facebook.com/share/1JNygDgz3Z/", Color.parseColor("#1877F2")),
        SocialSpec(CreditVectorKind.INSTAGRAM, "Instagram", "https://www.instagram.com/tzerone01", Color.parseColor("#DD2A7B"), isInstagramGradient = true),
        SocialSpec(CreditVectorKind.YOUTUBE, "YouTube", "https://youtube.com/@tzerone01", Color.parseColor("#FF0000")),
        SocialSpec(CreditVectorKind.TELEGRAM, "Telegram", "https://t.me/tzeron01", Color.parseColor("#26A5E4"))
    )

    socials.forEachIndexed { idx, spec ->
        val iconView = CreditVectorView(
            context = context,
            kind = spec.kind,
            baseColor = socialDefaultTint,
            highlightColor = spec.brandColor,
            useInstagramGradientOnHighlight = spec.isInstagramGradient
        ).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }

        val circleBtn = FrameLayout(context).apply {
            contentDescription = spec.label
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(socialBg)
                setStroke(dp(1), socialBorder)
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                if (idx < socials.lastIndex) marginEnd = dp(10)
            }
            addView(iconView)
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        iconView.setHighlighted(true)
                        iconView.animate().cancel()
                        iconView.animate().scaleX(1.12f).scaleY(1.12f).setDuration(150L).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        iconView.setHighlighted(false)
                        iconView.animate().cancel()
                        iconView.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                    }
                }
                false
            }
            setOnHoverListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_HOVER_ENTER -> {
                        iconView.setHighlighted(true)
                        iconView.animate().cancel()
                        iconView.animate().scaleX(1.12f).scaleY(1.12f).setDuration(150L).start()
                    }
                    MotionEvent.ACTION_HOVER_EXIT -> {
                        iconView.setHighlighted(false)
                        iconView.animate().cancel()
                        iconView.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                    }
                }
                false
            }
            setOnClickListener {
                val opened = runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(spec.url)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    true
                }.getOrDefault(false)
                if (!opened) {
                    Toast.makeText(context, spec.url, Toast.LENGTH_SHORT).show()
                }
            }
        }
        socialRow.addView(circleBtn)
    }
    contentCol.addView(socialRow)

    // Copyright footer
    contentCol.addView(TextView(context).apply {
        text = "© TZ Photo Edit - Tzerone"
        textSize = 11.5f
        letterSpacing = 0.02f
        gravity = Gravity.CENTER
        alpha = 0.85f
        setTextColor(bodyTextColor)
    })

    scroll.addView(contentCol)
    rootCard.addView(scroll)

    // Simple Close (X) button with no extra highlight state or visual highlight
    val closeIconView = CreditVectorView(context, CreditVectorKind.CLOSE_X, bodyTextColor).apply {
        layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
    }
    val btnClose = FrameLayout(context).apply {
        contentDescription = "Close"
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        background = null
        foreground = null
        stateListAnimator = null
        layoutParams = FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(12)
            marginEnd = dp(12)
        }
        addView(closeIconView)
        setOnClickListener { dlg.dismiss() }
    }
    rootCard.addView(btnClose)

    dlg.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        decorView.setPadding(0, 0, 0, 0)
        decorView.minimumHeight = 0
        setWindowAnimations(R.style.TzDialogWindowAnim)
        addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0f)
        setGravity(Gravity.CENTER)
        setLayout(popupW, popupH)
    }
    dlg.setOnShowListener {
        dlg.window?.apply {
            setGravity(Gravity.CENTER)
            decorView.setPadding(0, 0, 0, 0)
            decorView.minimumHeight = 0
            findViewById<View>(android.R.id.content)?.minimumHeight = 0
            setLayout(popupW, popupH)
        }
    }
    dlg.show()
}

internal fun SettingsDialogController.parseSvgPathDataImpl(data: String): Path {
    val path = Path()
    val tokens = ArrayList<String>()
    var i = 0
    val n = data.length
    while (i < n) {
        val ch = data[i]
        if (ch.isWhitespace() || ch == ',') {
            i++
            continue
        }
        if (ch.isLetter()) {
            tokens.add(ch.toString())
            i++
            continue
        }
        val start = i
        if (ch == '-' || ch == '+') i++
        var sawDot = false
        while (i < n) {
            val c = data[i]
            if (c in '0'..'9') {
                i++
            } else if (c == '.' && !sawDot) {
                sawDot = true
                i++
            } else {
                break
            }
        }
        tokens.add(data.substring(start, i))
    }

    var idx = 0
    fun hasNum(): Boolean = idx < tokens.size && tokens[idx][0].let { !it.isLetter() }
    fun nextF(): Float = tokens[idx++].toFloat()

    var curX = 0f
    var curY = 0f
    var subX = 0f
    var subY = 0f
    var lastCtrlX = 0f
    var lastCtrlY = 0f
    var lastCmd = '\u0000'
    var cmd = '\u0000'

    while (idx < tokens.size) {
        val tk = tokens[idx]
        if (tk.length == 1 && tk[0].isLetter()) {
            cmd = tk[0]
            idx++
        } else if (cmd == '\u0000') {
            break
        }

        when (cmd) {
            'M', 'm' -> {
                var first = true
                while (hasNum()) {
                    var nx = nextF()
                    var ny = nextF()
                    if (cmd == 'm') {
                        nx += curX
                        ny += curY
                    }
                    if (first) {
                        path.moveTo(nx, ny)
                        subX = nx
                        subY = ny
                        first = false
                    } else {
                        path.lineTo(nx, ny)
                    }
                    curX = nx
                    curY = ny
                    lastCtrlX = curX
                    lastCtrlY = curY
                }
                lastCmd = cmd
            }
            'L', 'l' -> {
                while (hasNum()) {
                    var nx = nextF()
                    var ny = nextF()
                    if (cmd == 'l') {
                        nx += curX
                        ny += curY
                    }
                    path.lineTo(nx, ny)
                    curX = nx
                    curY = ny
                    lastCtrlX = curX
                    lastCtrlY = curY
                }
                lastCmd = cmd
            }
            'H', 'h' -> {
                while (hasNum()) {
                    var nx = nextF()
                    if (cmd == 'h') nx += curX
                    path.lineTo(nx, curY)
                    curX = nx
                    lastCtrlX = curX
                    lastCtrlY = curY
                }
                lastCmd = cmd
            }
            'V', 'v' -> {
                while (hasNum()) {
                    var ny = nextF()
                    if (cmd == 'v') ny += curY
                    path.lineTo(curX, ny)
                    curY = ny
                    lastCtrlX = curX
                    lastCtrlY = curY
                }
                lastCmd = cmd
            }
            'C', 'c' -> {
                while (hasNum()) {
                    var x1 = nextF()
                    var y1 = nextF()
                    var x2 = nextF()
                    var y2 = nextF()
                    var x = nextF()
                    var y = nextF()
                    if (cmd == 'c') {
                        x1 += curX; y1 += curY
                        x2 += curX; y2 += curY
                        x += curX; y += curY
                    }
                    path.cubicTo(x1, y1, x2, y2, x, y)
                    lastCtrlX = x2
                    lastCtrlY = y2
                    curX = x
                    curY = y
                }
                lastCmd = cmd
            }
            'S', 's' -> {
                while (hasNum()) {
                    val hasPrevCubic = lastCmd in charArrayOf('C', 'c', 'S', 's')
                    val x1 = if (hasPrevCubic) 2f * curX - lastCtrlX else curX
                    val y1 = if (hasPrevCubic) 2f * curY - lastCtrlY else curY
                    var x2 = nextF()
                    var y2 = nextF()
                    var x = nextF()
                    var y = nextF()
                    if (cmd == 's') {
                        x2 += curX; y2 += curY
                        x += curX; y += curY
                    }
                    path.cubicTo(x1, y1, x2, y2, x, y)
                    lastCtrlX = x2
                    lastCtrlY = y2
                    curX = x
                    curY = y
                    lastCmd = cmd
                }
                lastCmd = cmd
            }
            'A', 'a' -> {
                while (hasNum()) {
                    val rxIn = nextF()
                    val ryIn = nextF()
                    val xAxisRot = nextF()
                    val largeArc = nextF() != 0f
                    val sweep = nextF() != 0f
                    var x = nextF()
                    var y = nextF()
                    if (cmd == 'a') {
                        x += curX
                        y += curY
                    }
                    appendSvgArc(path, curX, curY, x, y, rxIn, ryIn, xAxisRot, largeArc, sweep)
                    curX = x
                    curY = y
                    lastCtrlX = curX
                    lastCtrlY = curY
                }
                lastCmd = cmd
            }
            'Z', 'z' -> {
                path.close()
                curX = subX
                curY = subY
                lastCtrlX = curX
                lastCtrlY = curY
                lastCmd = cmd
            }
        }
    }
    return path
}

internal fun SettingsDialogController.appendSvgArcImpl(
        path: Path,
        x0: Float,
        y0: Float,
        x: Float,
        y: Float,
        rxIn: Float,
        ryIn: Float,
        phiDeg: Float,
        largeArc: Boolean,
        sweep: Boolean
    ) {
    if (x0 == x && y0 == y) return
    if (rxIn == 0f || ryIn == 0f) {
        path.lineTo(x, y)
        return
    }
    var rx = kotlin.math.abs(rxIn.toDouble())
    var ry = kotlin.math.abs(ryIn.toDouble())
    val phi = Math.toRadians(phiDeg.toDouble())
    val cosPhi = cos(phi)
    val sinPhi = sin(phi)
    val dx2 = (x0 - x) * 0.5
    val dy2 = (y0 - y) * 0.5
    val x1p = cosPhi * dx2 + sinPhi * dy2
    val y1p = -sinPhi * dx2 + cosPhi * dy2

    var rxSq = rx * rx
    var rySq = ry * ry
    val x1pSq = x1p * x1p
    val y1pSq = y1p * y1p
    val lambda = x1pSq / rxSq + y1pSq / rySq
    if (lambda > 1.0) {
        val s = sqrt(lambda)
        rx *= s
        ry *= s
        rxSq = rx * rx
        rySq = ry * ry
    }

    val num = max(0.0, rxSq * rySq - rxSq * y1pSq - rySq * x1pSq)
    val den = rxSq * y1pSq + rySq * x1pSq
    val k = if (den > 0.0) sqrt(num / den) else 0.0
    val sign = if (largeArc == sweep) -1.0 else 1.0
    val cxp = sign * k * (rx * y1p) / ry
    val cyp = sign * k * -(ry * x1p) / rx
    val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x) * 0.5
    val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y) * 0.5

    fun angleBetween(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val denom = hypot(ux, uy) * hypot(vx, vy)
        if (denom == 0.0) return 0.0
        val c = ((ux * vx + uy * vy) / denom).coerceIn(-1.0, 1.0)
        val ang = acos(c)
        return if (ux * vy - uy * vx < 0.0) -ang else ang
    }

    val theta1 = angleBetween(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    var dTheta = angleBetween((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if (!sweep && dTheta > 0.0) dTheta -= 2.0 * PI
    if (sweep && dTheta < 0.0) dTheta += 2.0 * PI

    if (phiDeg == 0f) {
        path.arcTo(
            RectF((cx - rx).toFloat(), (cy - ry).toFloat(), (cx + rx).toFloat(), (cy + ry).toFloat()),
            Math.toDegrees(theta1).toFloat(),
            Math.toDegrees(dTheta).toFloat(),
            false
        )
        return
    }

    val segments = max(1, kotlin.math.ceil(kotlin.math.abs(dTheta) / (PI * 0.5)).toInt())
    val delta = dTheta / segments
    val t = (4.0 / 3.0) * kotlin.math.tan(delta * 0.25)
    var th = theta1
    for (seg in 0 until segments) {
        val thNext = th + delta
        val cos1 = cos(th); val sin1 = sin(th)
        val cos2 = cos(thNext); val sin2 = sin(thNext)
        val p1x = rx * (cos1 - t * sin1)
        val p1y = ry * (sin1 + t * cos1)
        val p2x = rx * (cos2 + t * sin2)
        val p2y = ry * (sin2 - t * cos2)
        val p3x = rx * cos2
        val p3y = ry * sin2
        path.cubicTo(
            (cx + cosPhi * p1x - sinPhi * p1y).toFloat(),
            (cy + sinPhi * p1x + cosPhi * p1y).toFloat(),
            (cx + cosPhi * p2x - sinPhi * p2y).toFloat(),
            (cy + sinPhi * p2x + cosPhi * p2y).toFloat(),
            (cx + cosPhi * p3x - sinPhi * p3y).toFloat(),
            (cy + sinPhi * p3x + cosPhi * p3y).toFloat()
        )
        th = thNext
    }
}
