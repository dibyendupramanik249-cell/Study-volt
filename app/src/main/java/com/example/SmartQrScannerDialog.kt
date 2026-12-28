package com.example

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/**
 * PULSE HORIZON - Smart QR Scanner.
 */
class SmartQrScannerDialog(
    context: Context,
    private val onQrSelected: (String) -> Unit,
    private val isSuperGlass: Boolean = false,
    private val titleText: String = "Scan Code",
    private val defaultHintText: String = "Point at a QR code or barcode",
    private val qrValidator: ((String) -> Boolean)? = null,
    private val invalidQrHintText: String = "Only PC pairing QR codes are accepted here"
) : Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {

    private var lastInvalidHintAtMs = 0L

    private lateinit var scannerView: DecoratedBarcodeView
    private lateinit var barcodeView: BarcodeView
    private lateinit var overlayView: QrOverlayView
    private lateinit var hintTextView: TextView
    private lateinit var torchButton: TextView

    private var isFrozen = false
    private var isClosing = false
    private var isTorchOn = false

    private val live = LinkedHashMap<String, PointF>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = context.resources.displayMetrics.density
        fun px(v: Float): Int = AppleUi.dpx(context, v)
        val ap = AppleDesignTokens.palette(
            context,
            if (isSuperGlass) GlassUiHelper.THEME_SUPER_GLASS else "dark",
            true
        )

        val root = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
        }

        scannerView = DecoratedBarcodeView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        barcodeView = scannerView.barcodeView
        root.addView(scannerView)

        overlayView = QrOverlayView(context, { text ->
            select(text)
        }, {
            resumeScanning()
        }).apply {
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(overlayView)

        // Top HUD bar with 48dp controls and safe window inset support
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(16f), px(20f), px(16f), px(12f))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        torchButton = TextView(context).apply {
            text = "Flash"
            setTextColor(Color.WHITE)
            AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
            gravity = Gravity.CENTER
            minimumWidth = px(68f)
            minimumHeight = px(48f)
            setPadding(px(14f), 0, px(14f), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle camera flash"
            background = if (isSuperGlass) {
                GlassUiHelper.createCrystalPillDrawable(dp, 24f)
            } else {
                AppleUi.roundedDrawable(context, Color.argb(170, 22, 26, 36), 24f, Color.argb(72, 255, 255, 255), 0.85f)
            }
            setOnClickListener {
                AppleMotion.hapticTick(this)
                toggleTorch()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.84f)
        }
        topBar.addView(torchButton)

        topBar.addView(TextView(context).apply {
            text = titleText
            setTextColor(Color.WHITE)
            AppleType.apply(this, AppleType.Role.HEADLINE)
            gravity = Gravity.CENTER
            setShadowLayer(4f * dp, 0f, 1f * dp, Color.argb(140, 0, 0, 0))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        val closeBtn = AppleUi.createCircleIconButton(
            context = context,
            palette = ap,
            icon = AppleUi.closeIconDrawable(context, Color.WHITE, 18f),
            contentDescription = "Close scanner",
            sizeDp = 48f,
            filled = true
        ) {
            closeDialog()
        }.apply {
            background = if (isSuperGlass) {
                GlassUiHelper.createCrystalPillDrawable(dp, 24f)
            } else {
                AppleUi.roundedDrawable(context, Color.argb(170, 22, 26, 36), 24f, Color.argb(72, 255, 255, 255), 0.85f)
            }
        }
        topBar.addView(closeBtn)
        root.addView(topBar)

        // Bottom frosted status pill
        hintTextView = TextView(context).apply {
            text = defaultHintText
            setTextColor(Color.WHITE)
            AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
            gravity = Gravity.CENTER
            minimumHeight = px(44f)
            setPadding(px(18f), px(10f), px(18f), px(10f))
            background = if (isSuperGlass) {
                GlassUiHelper.createCrystalPillDrawable(dp, 22f)
            } else {
                AppleUi.roundedDrawable(context, Color.argb(190, 14, 18, 28), 22f, Color.argb(72, 255, 255, 255), 0.85f)
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = px(38f)
                marginStart = px(20f)
                marginEnd = px(20f)
            }
        }
        root.addView(hintTextView)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(px(16f) + bars.left, px(16f) + bars.top, px(16f) + bars.right, px(12f))
            (hintTextView.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = px(32f) + bars.bottom
                hintTextView.layoutParams = lp
            }
            insets
        }

        setContentView(root)
        if (!AppleMotion.isReducedMotion(context)) {
            root.alpha = 0f
            AppleMotion.springAlpha(root, 1f, AppleMotion.SpringSpec.SNAPPY)
        }
        startScanning()
    }

    private fun startScanning() {
        try {
            barcodeView.decodeContinuous(object : BarcodeCallback {
                override fun barcodeResult(result: BarcodeResult) {
                    if (isFrozen || isClosing) return
                    val text = try { result.text } catch (_: Exception) { null } ?: return
                    if (text.isBlank()) return

                    val validator = qrValidator
                    if (validator != null && !validator.invoke(text)) {
                        val now = System.currentTimeMillis()
                        if (now - lastInvalidHintAtMs > 1200L) {
                            lastInvalidHintAtMs = now
                            hintTextView.post {
                                if (!isClosing) {
                                    hintTextView.text = invalidQrHintText
                                    hintTextView.setTextColor(Color.parseColor("#FF9F0A"))
                                    AppleMotion.hapticReject(hintTextView)
                                }
                            }
                        }
                        return
                    }

                    val centre = centreOf(result) ?: PointF(overlayView.width / 2f, overlayView.height / 2f)
                    synchronized(live) { live[text] = centre }
                    publish()
                }

                override fun possibleResultPoints(points: List<ResultPoint>?) {}
            })
            barcodeView.resume()
        } catch (_: Exception) {
            toast("Could not start the camera")
        }
    }

    private fun centreOf(result: BarcodeResult): PointF? {
        return try {
            val pts = result.transformedResultPoints ?: return null
            if (pts.isEmpty()) return null
            if (pts.size == 1) return PointF(pts[0].x, pts[0].y)
            if (pts.size == 2) {
                return PointF((pts[0].x + pts[1].x) / 2f, (pts[0].y + pts[1].y) / 2f)
            }

            val a = pts[0]
            val b = pts[1]
            val c = pts[2]

            fun angleAt(v: ResultPoint, p: ResultPoint, q: ResultPoint): Float {
                val v1x = p.x - v.x
                val v1y = p.y - v.y
                val v2x = q.x - v.x
                val v2y = q.y - v.y
                val n1 = kotlin.math.hypot(v1x, v1y)
                val n2 = kotlin.math.hypot(v2x, v2y)
                if (n1 < 1f || n2 < 1f) return 180f
                val cos = ((v1x * v2x + v1y * v2y) / (n1 * n2)).coerceIn(-1f, 1f)
                return Math.toDegrees(kotlin.math.acos(cos).toDouble()).toFloat()
            }

            val da = kotlin.math.abs(angleAt(a, b, c) - 90f)
            val db = kotlin.math.abs(angleAt(b, a, c) - 90f)
            val dc = kotlin.math.abs(angleAt(c, a, b) - 90f)

            val p: ResultPoint
            val q: ResultPoint
            if (da <= db && da <= dc) { p = b; q = c }
            else if (db <= dc) { p = a; q = c }
            else { p = a; q = b }

            PointF((p.x + q.x) / 2f, (p.y + q.y) / 2f)
        } catch (_: Exception) {
            null
        }
    }

    private fun publish() {
        val snapshot: List<Pair<String, PointF>>
        synchronized(live) { snapshot = live.entries.map { it.key to it.value } }
        if (snapshot.isEmpty()) return

        overlayView.post {
            if (isFrozen || isClosing) return@post
            overlayView.setCodes(snapshot)
            if (snapshot.size > 1) {
                freezeForSelection()
            } else {
                hintTextView.text = "Tap the detected code to open"
                hintTextView.setTextColor(Color.parseColor("#38BDF8"))
            }
        }
    }

    private fun freezeForSelection() {
        if (isFrozen) return
        isFrozen = true
        overlayView.isFrozen = true
        try { barcodeView.pause() } catch (_: Exception) {}
        try {
            hintTextView.text = "Tap a badge to select, or tap outside to rescan"
            hintTextView.setTextColor(Color.parseColor("#38BDF8"))
        } catch (_: Exception) {}
    }

    private fun resumeScanning() {
        if (!isFrozen) return
        isFrozen = false
        overlayView.isFrozen = false
        overlayView.clearCodes()
        synchronized(live) { live.clear() }
        try {
            hintTextView.text = defaultHintText
            hintTextView.setTextColor(Color.WHITE)
        } catch (_: Exception) {}
        try { barcodeView.resume() } catch (_: Exception) {}
    }

    private fun select(text: String) {
        if (isClosing) return
        isClosing = true
        vibrate()
        try { barcodeView.pause() } catch (_: Exception) {}
        try { dismiss() } catch (_: Exception) {}
        try { onQrSelected(text) } catch (_: Exception) {}
    }

    private fun closeDialog() {
        if (isClosing) return
        isClosing = true
        try { barcodeView.pause() } catch (_: Exception) {}
        try { dismiss() } catch (_: Exception) {}
    }

    private fun toggleTorch() {
        try {
            val dp = context.resources.displayMetrics.density
            if (isTorchOn) {
                scannerView.setTorchOff()
                torchButton.text = "Flash"
                torchButton.setTextColor(Color.WHITE)
                torchButton.background = if (isSuperGlass) {
                    GlassUiHelper.createCrystalPillDrawable(dp, 24f)
                } else {
                    AppleUi.roundedDrawable(context, Color.argb(170, 22, 26, 36), 24f, Color.argb(72, 255, 255, 255), 0.85f)
                }
            } else {
                scannerView.setTorchOn()
                torchButton.text = "Flash On"
                torchButton.setTextColor(Color.parseColor("#0A1220"))
                torchButton.background = AppleUi.roundedDrawable(context, Color.parseColor("#FFD60A"), 24f)
            }
            isTorchOn = !isTorchOn
        } catch (_: Exception) {}
    }

    private fun vibrate() {
        try {
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(45)
            }
        } catch (_: Exception) {}
    }

    private fun toast(msg: String) {
        try { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() } catch (_: Exception) {}
    }

    override fun onStart() {
        super.onStart()
        if (isClosing) return
        try { barcodeView.resume() } catch (_: Exception) {}
    }

    override fun onStop() {
        try { barcodeView.pause() } catch (_: Exception) {}
        super.onStop()
    }

    private class QrOverlayView(
        context: Context,
        private val onSelect: (String) -> Unit,
        private val onResumeRequest: () -> Unit
    ) : View(context) {

        var isFrozen = false

        private var codes = listOf<Pair<String, PointF>>()
        private val arrowTargets = mutableListOf<Pair<RectF, String>>()
        private val dp = resources.displayMetrics.density

        private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0A84FF")
            style = Paint.Style.FILL
            setShadowLayer(6f * dp, 0f, 2f * dp, Color.argb(110, 0, 0, 0))
        }
        private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * dp
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val idlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            alpha = 185
        }
        private val cornerPath = Path()

        fun clearCodes() {
            codes = emptyList()
            postInvalidate()
        }

        fun setCodes(list: List<Pair<String, PointF>>) {
            codes = list
            postInvalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            arrowTargets.clear()

            if (codes.isEmpty()) {
                val s = minOf(width.toFloat(), height.toFloat()) * 0.58f
                val l = (width - s) / 2f
                val t = (height - s) / 2f
                val r = RectF(l, t, l + s, t + s)
                val arm = s * 0.16f
                val rad = 16f * dp

                // Rounded Apple-style viewfinder corner arcs
                cornerPath.reset()
                // Top-left
                cornerPath.moveTo(r.left, r.top + arm)
                cornerPath.lineTo(r.left, r.top + rad)
                cornerPath.quadTo(r.left, r.top, r.left + rad, r.top)
                cornerPath.lineTo(r.left + arm, r.top)
                // Top-right
                cornerPath.moveTo(r.right - arm, r.top)
                cornerPath.lineTo(r.right - rad, r.top)
                cornerPath.quadTo(r.right, r.top, r.right, r.top + rad)
                cornerPath.lineTo(r.right, r.top + arm)
                // Bottom-left
                cornerPath.moveTo(r.left, r.bottom - arm)
                cornerPath.lineTo(r.left, r.bottom - rad)
                cornerPath.quadTo(r.left, r.bottom, r.left + rad, r.bottom)
                cornerPath.lineTo(r.left + arm, r.bottom)
                // Bottom-right
                cornerPath.moveTo(r.right - arm, r.bottom)
                cornerPath.lineTo(r.right - rad, r.bottom)
                cornerPath.quadTo(r.right, r.bottom, r.right, r.bottom - rad)
                cornerPath.lineTo(r.right, r.bottom - arm)

                canvas.drawPath(cornerPath, idlePaint)
                return
            }

            for ((text, centre) in codes) {
                val d = 26f * dp
                val badge = RectF(centre.x - d, centre.y - d, centre.x + d, centre.y + d)
                canvas.drawCircle(centre.x, centre.y, d, badgePaint)
                canvas.drawCircle(centre.x, centre.y, d, badgeStrokePaint)
                drawArrow(canvas, centre.x, centre.y, d * 0.58f)
                arrowTargets.add(Pair(badge, text))
            }
        }

        private fun drawArrow(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            val left = cx - size * 0.52f
            val right = cx + size * 0.52f
            canvas.drawLine(left, cy, right, cy, arrowPaint)
            canvas.drawLine(right, cy, right - size * 0.48f, cy - size * 0.48f, arrowPaint)
            canvas.drawLine(right, cy, right - size * 0.48f, cy + size * 0.48f, arrowPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_UP) return true
            val tx = event.x
            val ty = event.y
            val pad = 30f * dp

            for ((rect, text) in arrowTargets) {
                val padded = RectF(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad)
                if (padded.contains(tx, ty)) {
                    onSelect(text)
                    return true
                }
            }

            for ((text, centre) in codes) {
                val dx = tx - centre.x
                val dy = ty - centre.y
                if (dx * dx + dy * dy <= (pad * 2.4f) * (pad * 2.4f)) {
                    onSelect(text)
                    return true
                }
            }

            if (codes.size == 1) {
                onSelect(codes[0].first)
                return true
            }

            if (isFrozen) {
                onResumeRequest()
                return true
            }
            return true
        }
    }
}
