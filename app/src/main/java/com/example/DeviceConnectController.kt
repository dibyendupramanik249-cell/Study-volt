package com.example

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Modular Phone <-> PC Device Hub:
 * - Scan to connect (QR pairing via SmartQrScannerDialog + manual IP/Port/PIN + local QR share)
 * - File transfer / received history (persisted real transfer log with All / Sent / Received filters)
 * - Send file to PC (zero-permission SAF picker -> HTTP multipart upload or embedded LAN download)
 * - Remote PC (multi-touch trackpad canvas, mouse clicks, scroll, media & keyboard controls)
 */
class DeviceConnectController(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val themeModeProvider: () -> String,
    private val isDarkProvider: () -> Boolean,
    private val dialogThemeProvider: () -> Int,
    private val showStyledDialog: (AlertDialog.Builder) -> AlertDialog,
    private val onLaunchQrScanner: ((String) -> Unit) -> Unit,
    private val onPickFilesForPc: () -> Unit,
    private val onReturnToMenu: () -> Unit,
    private val onOpenUrlFromPc: ((String, String?) -> Unit)? = null,
    private val onOpenPulseBeamHotspot: (() -> Unit)? = null,
    private val isPulseBeamActive: () -> Boolean = { false }
) {

    enum class TransferDirection { SENT, RECEIVED }
    enum class TransferStatus { SENT, RECEIVED, FAILED }

    data class PairedDevice(
        val name: String,
        val host: String,
        val port: Int,
        val pin: String,
        val lastConnectedMs: Long
    ) {
        val displayEndpoint: String get() = "$host:$port"
        val baseUrl: String get() = "http://$host:$port"
    }

    data class TransferEntry(
        val id: String,
        val fileName: String,
        val sizeBytes: Long,
        val mimeType: String,
        val direction: TransferDirection,
        val peerName: String,
        val timestampMs: Long,
        val status: String,
        val localUriOrPath: String,
        val transferStatus: TransferStatus = if (direction == TransferDirection.RECEIVED) {
            TransferStatus.RECEIVED
        } else {
            TransferStatus.SENT
        }
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("fileName", fileName)
            put("sizeBytes", sizeBytes)
            put("mimeType", mimeType)
            put("direction", direction.name)
            put("transferStatus", transferStatus.name)
            put("peerName", peerName)
            put("timestampMs", timestampMs)
            put("status", status)
            put("localUriOrPath", localUriOrPath)
        }

        companion object {
            fun fromJson(obj: JSONObject): TransferEntry? {
                val id = obj.optString("id").ifBlank { return null }
                val fileName = obj.optString("fileName").ifBlank { "File" }
                val dir = try {
                    TransferDirection.valueOf(obj.optString("direction", "SENT"))
                } catch (_: Exception) {
                    TransferDirection.SENT
                }
                val statusMsg = obj.optString("status", "Completed")
                val resolvedStatus = try {
                    val raw = obj.optString("transferStatus", "")
                    if (raw.isNotBlank()) {
                        TransferStatus.valueOf(raw)
                    } else if (
                        statusMsg.contains("fail", ignoreCase = true) ||
                        statusMsg.contains("error", ignoreCase = true)
                    ) {
                        TransferStatus.FAILED
                    } else if (dir == TransferDirection.RECEIVED) {
                        TransferStatus.RECEIVED
                    } else {
                        TransferStatus.SENT
                    }
                } catch (_: Exception) {
                    if (dir == TransferDirection.RECEIVED) TransferStatus.RECEIVED else TransferStatus.SENT
                }
                return TransferEntry(
                    id = id,
                    fileName = fileName,
                    sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                    mimeType = obj.optString("mimeType", "application/octet-stream"),
                    direction = dir,
                    peerName = obj.optString("peerName", "PC"),
                    timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                    status = statusMsg,
                    localUriOrPath = obj.optString("localUriOrPath", ""),
                    transferStatus = resolvedStatus
                )
            }
        }
    }

    data class StagedSharedFile(
        val id: String,
        val uri: Uri,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long
    )

    data class ActiveTransferProgress(
        val title: String,
        val fileName: String,
        val fileIndex: Int,
        val fileCount: Int,
        val bytesTransferred: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long,
        val isSending: Boolean
    )

    private class TransferBannerRefs(
        val card: LinearLayout,
        val titleTv: TextView,
        val countTv: TextView,
        val fileTv: TextView,
        val progressBar: ProgressBar,
        val statsLeftTv: TextView,
        val etaRightTv: TextView
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val serverExecutor = Executors.newCachedThreadPool()

    private val stagedOutgoingFiles = ConcurrentHashMap<String, StagedSharedFile>()
    private val remoteEventQueue = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var remoteEventSeq = 0L

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var serverPort: Int = 0
    @Volatile private var serverRunning = false
    @Volatile private var currentTransferProgress: ActiveTransferProgress? = null
    @Volatile private var lastSyncedClipboardText: String = ""
    private var clipboardListenerRegistered = false
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        val paired = getPairedDevice() ?: return@OnPrimaryClipChangedListener
        try {
            val cm = activity.getSystemService(ClipboardManager::class.java) ?: return@OnPrimaryClipChangedListener
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
            if (text.isBlank() || text == lastSyncedClipboardText) return@OnPrimaryClipChangedListener
            lastSyncedClipboardText = text
            scope.launch {
                withContext(Dispatchers.IO) {
                    val payload = JSONObject().apply {
                        put("text", text)
                        put("ts", System.currentTimeMillis())
                        put("source", "android")
                    }
                    postJsonToPcEndpoints(paired, listOf("/clipboard"), payload)
                }
            }
        } catch (_: Exception) {}
    }
    private val localSessionPin: String = prefs.getString(KEY_LOCAL_PIN, null)
        ?: (1000..9999).random().toString().also {
            prefs.edit().putString(KEY_LOCAL_PIN, it).apply()
        }

    private var activeHubDialog: AlertDialog? = null
    private var activeHubStatusLabel: TextView? = null
    private var activeHubSubLabel: TextView? = null
    private var activeHubHistoryValue: TextView? = null
    private var activeHubTransferBanner: TransferBannerRefs? = null
    private var activeHistoryDialog: AlertDialog? = null
    private var activeHistoryRefresh: (() -> Unit)? = null
    private var activeHistoryTransferBanner: TransferBannerRefs? = null
    private var activeRemoteStatusLabel: TextView? = null

    fun currentPalette(): ApplePalette =
        AppleDesignTokens.palette(activity, themeModeProvider(), isDarkProvider())

    fun getPairedDevice(): PairedDevice? {
        val host = prefs.getString(KEY_PAIRED_HOST, null)?.trim().orEmpty()
        val port = prefs.getInt(KEY_PAIRED_PORT, 0)
        if (host.isBlank() || port !in 1..65535) return null
        val name = prefs.getString(KEY_PAIRED_NAME, "Desktop PC")?.trim().orEmpty().ifBlank { "Desktop PC" }
        val pin = prefs.getString(KEY_PAIRED_PIN, "")?.trim().orEmpty()
        val ts = prefs.getLong(KEY_PAIRED_LAST_MS, 0L)
        return PairedDevice(name = name, host = host, port = port, pin = pin, lastConnectedMs = ts)
    }

    fun describeStatusShort(): String {
        if (onOpenPulseBeamHotspot != null) {
            return if (isPulseBeamActive()) "Hotspot On" else "PulseBeam"
        }
        val paired = getPairedDevice()
        if (paired != null) return paired.name
        val ip = detectLocalWifiIpv4()
        return if (serverRunning && ip != null) "LAN Ready" else "Not linked"
    }

    fun getTransferHistory(): List<TransferEntry> {
        val raw = prefs.getString(KEY_HISTORY_JSON, "[]") ?: "[]"
        val out = ArrayList<TransferEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                TransferEntry.fromJson(obj)?.let { out.add(it) }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun appendHistory(entry: TransferEntry) {
        val current = getTransferHistory().toMutableList()
        current.removeAll { it.id == entry.id }
        current.add(0, entry)
        val trimmed = current.take(MAX_HISTORY_ITEMS)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_HISTORY_JSON, arr.toString()).apply()
        activity.runOnUiThread {
            activeHubHistoryValue?.text = if (trimmed.isEmpty()) "None" else "${trimmed.size} items"
            activeHistoryRefresh?.invoke()
        }
    }

    private fun clearHistory() {
        prefs.edit().putString(KEY_HISTORY_JSON, "[]").apply()
        activeHubHistoryValue?.text = "None"
        activeHistoryRefresh?.invoke()
    }

    private fun savePairedDevice(name: String, host: String, port: Int, pin: String) {
        prefs.edit()
            .putString(KEY_PAIRED_NAME, name.ifBlank { host })
            .putString(KEY_PAIRED_HOST, host.trim())
            .putInt(KEY_PAIRED_PORT, port)
            .putString(KEY_PAIRED_PIN, pin.trim())
            .putLong(KEY_PAIRED_LAST_MS, System.currentTimeMillis())
            .apply()
        refreshHubStatusUi()
    }

    private fun disconnectPairedDevice() {
        prefs.edit()
            .remove(KEY_PAIRED_NAME)
            .remove(KEY_PAIRED_HOST)
            .remove(KEY_PAIRED_PORT)
            .remove(KEY_PAIRED_PIN)
            .remove(KEY_PAIRED_LAST_MS)
            .apply()
        refreshHubStatusUi()
    }

    private fun refreshHubStatusUi() {
        val paired = getPairedDevice()
        val ip = detectLocalWifiIpv4()
        val lanUrl = if (serverRunning && ip != null && serverPort > 0) "http://$ip:$serverPort" else null
        activeHubStatusLabel?.text = when {
            paired != null -> "Linked to ${paired.name}"
            lanUrl != null -> "PC Companion Link Active"
            else -> "Ready to Pair Device"
        }
        activeHubSubLabel?.text = when {
            paired != null && lanUrl != null -> "${paired.displayEndpoint}  ·  Phone link $lanUrl"
            paired != null -> "Endpoint ${paired.displayEndpoint}"
            lanUrl != null -> "Open $lanUrl on your PC or scan QR"
            else -> "Connect over Wi-Fi using QR scan or manual IP"
        }
        val count = getTransferHistory().size
        activeHubHistoryValue?.text = if (count == 0) "Empty" else "$count"
        refreshActiveTransferBanners()
    }

    private fun createStyledTransferBanner(pal: ApplePalette, standaloneDialog: Boolean = false): TransferBannerRefs {
        val dp = activity.resources.displayMetrics.density
        val card = if (standaloneDialog) {
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (14 * dp).toInt())
            }
        } else {
            AppleUi.createGroupedCard(activity, pal, 16f).apply {
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
            setTextColor(pal.accent)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val countTv = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true, tabular = true)
            setTextColor(pal.textSecondary)
        }
        headerRow.addView(titleTv)
        headerRow.addView(countTv)
        card.addView(headerRow)

        val fileTv = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.BODY, bold = true)
            setTextColor(pal.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
        }
        card.addView(fileTv)

        val progressBar = createRoundedHorizontalProgressBar(pal).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                AppleUi.dpx(activity, 8f)
            )
        }
        card.addView(progressBar)

        val statsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        val statsLeftTv = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
            setTextColor(pal.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        val etaRightTv = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true, tabular = true)
            setTextColor(pal.accent)
            gravity = Gravity.END
            maxLines = 1
        }
        statsRow.addView(statsLeftTv)
        statsRow.addView(etaRightTv)
        card.addView(statsRow)

        return TransferBannerRefs(
            card = card,
            titleTv = titleTv,
            countTv = countTv,
            fileTv = fileTv,
            progressBar = progressBar,
            statsLeftTv = statsLeftTv,
            etaRightTv = etaRightTv
        )
    }

    private fun createRoundedHorizontalProgressBar(pal: ApplePalette): ProgressBar {
        val radius = AppleUi.dp(activity, 4f)
        val trackDrawable = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pal.surfaceMuted)
        }
        val fillShape = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pal.accent)
        }
        val progressClip = android.graphics.drawable.ClipDrawable(
            fillShape,
            Gravity.START,
            android.graphics.drawable.ClipDrawable.HORIZONTAL
        )
        val layer = android.graphics.drawable.LayerDrawable(arrayOf(trackDrawable, progressClip)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        return ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressDrawable = layer
        }
    }

    private fun bindTransferBanner(refs: TransferBannerRefs, state: ActiveTransferProgress?) {
        if (state == null) {
            refs.card.visibility = View.GONE
            return
        }
        refs.card.visibility = View.VISIBLE
        refs.titleTv.text = state.title
        refs.countTv.text = if (state.fileCount > 1) "${state.fileIndex} / ${state.fileCount}" else ""
        refs.fileTv.text = state.fileName

        val pct = computeProgressPercent(state.bytesTransferred, state.totalBytes)
        if (pct >= 0) {
            refs.progressBar.isIndeterminate = false
            refs.progressBar.progress = pct
        } else {
            refs.progressBar.isIndeterminate = true
        }

        val leftParts = ArrayList<String>(2)
        val doneStr = formatSize(state.bytesTransferred)
        if (state.totalBytes > 0L) {
            leftParts.add("$doneStr / ${formatSize(state.totalBytes)}")
        } else if (state.bytesTransferred > 0L) {
            leftParts.add(doneStr)
        } else {
            leftParts.add("Preparing...")
        }
        if (state.speedBytesPerSec > 0L) {
            leftParts.add("${formatSize(state.speedBytesPerSec)}/s")
        }
        refs.statsLeftTv.text = leftParts.joinToString(" · ")

        val etaText = formatEstimatedRemaining(
            bytesTransferred = state.bytesTransferred,
            totalBytes = state.totalBytes,
            speedBytesPerSec = state.speedBytesPerSec
        )
        refs.etaRightTv.text = if (pct >= 0) "$pct% · $etaText" else etaText
    }

    private fun updateCurrentTransfer(state: ActiveTransferProgress?) {
        currentTransferProgress = state
        activity.runOnUiThread {
            refreshActiveTransferBanners()
        }
    }

    private fun refreshActiveTransferBanners() {
        val state = currentTransferProgress
        activeHubTransferBanner?.let { bindTransferBanner(it, state) }
        activeHistoryTransferBanner?.let { bindTransferBanner(it, state) }
    }

    fun showDeviceHub(fromMenu: Boolean = true) {
        if (onOpenPulseBeamHotspot != null) {
            onOpenPulseBeamHotspot.invoke()
            return
        }
        ensureLanServerStarted()
        val dp = activity.resources.displayMetrics.density
        val pal = currentPalette()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt())
        }

        // Connection status banner card
        val statusCard = AppleUi.createGroupedCard(activity, pal, 18f).apply {
            setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (14 * dp).toInt() }
        }

        val statusTop = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusTop.addView(
            AppleUi.createBadgeIcon(
                context = activity,
                glyph = AppleUi.symbolDrawable(activity, "device", pal.teal, 22f),
                bgColor = pal.teal,
                sizeDp = 42f,
                cornerRadiusDp = 21f,
                palette = pal
            ),
            LinearLayout.LayoutParams(AppleUi.dpx(activity, 42f), AppleUi.dpx(activity, 42f)).apply {
                marginEnd = AppleUi.dpx(activity, 14f)
            }
        )
        val statusTextCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statusTitle = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.HEADLINE, bold = true)
            setTextColor(pal.textPrimary)
        }
        val statusSub = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.FOOTNOTE)
            setTextColor(pal.textSecondary)
            setPadding(0, (2 * dp).toInt(), 0, 0)
        }
        activeHubStatusLabel = statusTitle
        activeHubSubLabel = statusSub
        statusTextCol.addView(statusTitle)
        statusTextCol.addView(statusSub)
        statusTop.addView(statusTextCol)
        statusCard.addView(statusTop)

        val statusActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }
        val phoneQrBtn = AppleUi.createActionButton(
            context = activity,
            palette = pal,
            label = "Phone QR Link",
            primary = false,
            cornerRadiusDp = 12f
        ) {
            showPhoneLanQrDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * dp).toInt()
            }
        }
        val pingOrPairBtn = AppleUi.createActionButton(
            context = activity,
            palette = pal,
            label = if (getPairedDevice() != null) "Test Link" else "Pair Manually",
            primary = true,
            cornerRadiusDp = 12f
        ) {
            val paired = getPairedDevice()
            if (paired != null) {
                testPairedConnection(paired)
            } else {
                showManualPairDialog()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (6 * dp).toInt()
            }
        }
        statusActions.addView(phoneQrBtn)
        statusActions.addView(pingOrPairBtn)
        statusCard.addView(statusActions)
        box.addView(statusCard)

        val hubTransferBanner = createStyledTransferBanner(pal, standaloneDialog = false)
        activeHubTransferBanner = hubTransferBanner
        bindTransferBanner(hubTransferBanner, currentTransferProgress)
        box.addView(hubTransferBanner.card)

        box.addView(AppleUi.createSectionHeader(activity, pal, "Device Features"))
        val featuresCard = AppleUi.createGroupedCard(activity, pal, 18f)

        if (onOpenPulseBeamHotspot != null) {
            // 0. Start Hotspot (PulseBeam — temp local-only Wi-Fi + E2EE portal & remote .cmd)
            val hotspotActive = isPulseBeamActive()
            featuresCard.addView(
                AppleUi.createDisclosureRow(
                    context = activity,
                    palette = pal,
                    title = if (hotspotActive) "PulseBeam Hotspot (Active)" else "Start Hotspot (PulseBeam)",
                    valueText = if (hotspotActive) "Open" else "Start",
                    subtitle = "Create temp Wi-Fi, open PC portal & download .cmd",
                    icon = AppleUi.symbolDrawable(activity, "share", pal.teal, 20f),
                    iconBg = pal.teal
                ) {
                    onOpenPulseBeamHotspot.invoke()
                }.apply { tag = "device_pulsebeam_hotspot_row" }
            )
            featuresCard.addView(AppleUi.createSeparator(activity, pal, 66f))
        }

        // 1. Scan to connect
        featuresCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = pal,
                title = "Scan to connect",
                subtitle = "Scan your PC's QR code or enter IP & PIN",
                icon = AppleUi.symbolDrawable(activity, "qr", pal.accent, 20f),
                iconBg = pal.accent
            ) {
                showScanToConnectSheet()
            }.apply { tag = "device_scan_to_connect_row" }
        )
        featuresCard.addView(AppleUi.createSeparator(activity, pal, 66f))

        // 2. File transfer / received history
        val histCount = getTransferHistory().size
        val historyRow = AppleUi.createDisclosureRow(
            context = activity,
            palette = pal,
            title = "File transfer / received history",
            valueText = if (histCount == 0) "Empty" else "$histCount",
            subtitle = "Files sent to PC and received from PC",
            icon = AppleUi.symbolDrawable(activity, "history", pal.indigo, 20f),
            iconBg = pal.indigo
        ) {
            showTransferHistoryDialog()
        }.apply { tag = "device_transfer_history_row" }
        // Capture valueText view (third view if subtitle+value present)
        for (i in 0 until historyRow.childCount) {
            val child = historyRow.getChildAt(i)
            if (child is TextView && (child.text == "Empty" || child.text.toString().toIntOrNull() != null)) {
                activeHubHistoryValue = child
            }
        }
        featuresCard.addView(historyRow)
        featuresCard.addView(AppleUi.createSeparator(activity, pal, 66f))

        // 3. Send file to PC
        featuresCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = pal,
                title = "Send file to PC",
                subtitle = "Pick documents, photos, or media to send",
                icon = AppleUi.symbolDrawable(activity, "send", pal.green, 20f),
                iconBg = pal.green
            ) {
                launchSendFileFlow()
            }.apply { tag = "device_send_file_row" }
        )
        featuresCard.addView(AppleUi.createSeparator(activity, pal, 66f))

        // 4. Remote PC
        featuresCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = pal,
                title = "Remote PC",
                subtitle = "Trackpad, mouse clicks, keyboard & media",
                icon = AppleUi.symbolDrawable(activity, "remote", pal.orange, 20f),
                iconBg = pal.orange
            ) {
                showRemotePcDialog()
            }.apply { tag = "device_remote_pc_row" }
        )
        box.addView(featuresCard)

        if (getPairedDevice() != null) {
            val disconnectCard = AppleUi.createGroupedCard(activity, pal, 16f).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (14 * dp).toInt() }
            }
            disconnectCard.addView(
                AppleUi.createDisclosureRow(
                    context = activity,
                    palette = pal,
                    title = "Disconnect Paired PC",
                    destructive = true,
                    showChevron = false,
                    icon = AppleUi.symbolDrawable(activity, "trash", pal.red, 20f),
                    iconBg = pal.red
                ) {
                    disconnectPairedDevice()
                    pingOrPairBtn.text = "Pair Manually"
                    Toast.makeText(activity, "Device unpaired", Toast.LENGTH_SHORT).show()
                }
            )
            box.addView(disconnectCard)
        }

        refreshHubStatusUi()

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(box)
        }
        val builder = AlertDialog.Builder(activity, dialogThemeProvider())
            .setTitle("Device")
            .setView(scroll)
            .setPositiveButton("Done", null)
        if (fromMenu) {
            builder.setNegativeButton("Back") { _, _ -> onReturnToMenu() }
            builder.setOnCancelListener { onReturnToMenu() }
        } else {
            builder.setNegativeButton("Close", null)
        }
        val dlg = showStyledDialog(builder)
        activeHubDialog = dlg
        dlg.setOnDismissListener {
            if (activeHubDialog === dlg) {
                activeHubDialog = null
                activeHubStatusLabel = null
                activeHubSubLabel = null
                activeHubHistoryValue = null
                activeHubTransferBanner = null
            }
        }
    }

    private fun showScanToConnectSheet() {
        ensureLanServerStarted()
        val dp = activity.resources.displayMetrics.density
        val pal = currentPalette()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt())
        }

        val infoText = TextView(activity).apply {
            text = "Scan a pairing QR code shown on your PC, enter your PC's local IP address, or open this phone's QR link in your PC browser."
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            setTextColor(pal.textSecondary)
            setPadding(0, 0, 0, (14 * dp).toInt())
        }
        box.addView(infoText)

        var sheetDlg: AlertDialog? = null
        val card = AppleUi.createGroupedCard(activity, pal, 16f)
        card.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = pal,
                title = "Scan PC QR Code",
                subtitle = "Accepts PC pairing QR codes only",
                icon = AppleUi.symbolDrawable(activity, "qr", pal.accent, 20f),
                iconBg = pal.accent
            ) {
                sheetDlg?.dismiss()
                onLaunchQrScanner { scannedText ->
                    handleScannedDevicePayload(scannedText)
                }
            }
        )
        card.addView(AppleUi.createSeparator(activity, pal, 66f))
        card.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = pal,
                title = "Enter IP & Port Manually",
                subtitle = "Pair by LAN address (e.g. 192.168.1.40:8765)",
                icon = AppleUi.symbolDrawable(activity, "device", pal.teal, 20f),
                iconBg = pal.teal
            ) {
                sheetDlg?.dismiss()
                showManualPairDialog()
            }
        )
        card.addView(AppleUi.createSeparator(activity, pal, 66f))
        card.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = pal,
                title = "Show Phone QR for PC Browser",
                subtitle = "No PC software needed — connect from Chrome/Edge",
                icon = AppleUi.symbolDrawable(activity, "send", pal.indigo, 20f),
                iconBg = pal.indigo
            ) {
                sheetDlg?.dismiss()
                showPhoneLanQrDialog()
            }
        )
        box.addView(card)

        sheetDlg = showStyledDialog(
            AlertDialog.Builder(activity, dialogThemeProvider())
                .setTitle("Scan to Connect")
                .setView(box)
                .setNegativeButton("Close", null)
        )
    }

    internal fun handleScannedDevicePayload(raw: String) {
        val parsed = parsePcPairingPayload(raw)
        if (parsed == null) {
            AppleMotion.hapticReject(activity.window.decorView)
            showStyledDialog(
                AlertDialog.Builder(activity, dialogThemeProvider())
                    .setTitle("PC QR Code Required")
                    .setMessage("Scan to connect only accepts a PC pairing QR code (with your PC's local IP, port, or pairing link). Other QR codes and websites are ignored here.")
                    .setPositiveButton("Scan Again") { _, _ ->
                        onLaunchQrScanner { scannedText ->
                            handleScannedDevicePayload(scannedText)
                        }
                    }
                    .setNeutralButton("Enter IP Manually") { _, _ ->
                        showManualPairDialog()
                    }
                    .setNegativeButton("Cancel", null)
            )
            return
        }

        verifyAndSavePairing(
            name = parsed.name,
            host = parsed.host,
            port = parsed.port,
            pin = parsed.pin
        )
    }

    private fun showManualPairDialog(prefillHost: String = "") {
        val pal = currentPalette()
        val dp = activity.resources.displayMetrics.density
        val existing = getPairedDevice()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        }

        fun makeField(hintText: String, value: String, inputType: Int): EditText {
            return EditText(activity).apply {
                hint = hintText
                setText(value)
                this.inputType = inputType
                setSingleLine(true)
                setTextColor(pal.textPrimary)
                setHintTextColor(pal.textTertiary)
                AppleType.apply(this, AppleType.Role.BODY)
                minimumHeight = AppleUi.dpx(activity, 48f)
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                background = AppleUi.roundedDrawable(activity, pal.surfaceMuted, 12f, pal.hairline, 0.85f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * dp).toInt() }
            }
        }

        val nameInput = makeField("PC Name (e.g. Work Laptop)", existing?.name ?: "Desktop PC", InputType.TYPE_CLASS_TEXT)
        val hostInput = makeField("PC IP Address (e.g. 192.168.1.40)", prefillHost.ifBlank { existing?.host ?: "" }, InputType.TYPE_CLASS_TEXT)
        val portInput = makeField("Port (e.g. 8765)", (existing?.port ?: 8765).toString(), InputType.TYPE_CLASS_NUMBER)
        val pinInput = makeField("Pairing PIN (optional)", existing?.pin ?: "", InputType.TYPE_CLASS_NUMBER)

        box.addView(nameInput)
        box.addView(hostInput)
        box.addView(portInput)
        box.addView(pinInput)

        showStyledDialog(
            AlertDialog.Builder(activity, dialogThemeProvider())
                .setTitle("Pair PC")
                .setView(box)
                .setPositiveButton("Connect") { _, _ ->
                    val host = hostInput.text.toString().trim()
                    val port = portInput.text.toString().trim().toIntOrNull() ?: 8765
                    val name = nameInput.text.toString().trim().ifBlank { host }
                    val pin = pinInput.text.toString().trim()
                    if (host.isBlank() || port !in 1..65535) {
                        Toast.makeText(activity, "Enter a valid IP/hostname and port", Toast.LENGTH_SHORT).show()
                    } else {
                        verifyAndSavePairing(name, host, port, pin)
                    }
                }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun verifyAndSavePairing(name: String, host: String, port: Int, pin: String) {
        savePairedDevice(name, host, port, pin)
        Toast.makeText(activity, "Connecting to $host:$port...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val result = withContext(Dispatchers.IO) { probeRemoteEndpoint(host, port, pin) }
            if (result.first) {
                Toast.makeText(activity, "Connected to $name (${result.second} ms)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    activity,
                    "Saved $name ($host:$port). PC service not reachable yet (${result.second}).",
                    Toast.LENGTH_LONG
                ).show()
            }
            refreshHubStatusUi()
        }
    }

    private fun testPairedConnection(paired: PairedDevice) {
        Toast.makeText(activity, "Pinging ${paired.displayEndpoint}...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                probeRemoteEndpoint(paired.host, paired.port, paired.pin)
            }
            if (res.first) {
                prefs.edit().putLong(KEY_PAIRED_LAST_MS, System.currentTimeMillis()).apply()
                Toast.makeText(activity, "${paired.name} online (${res.second} ms)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(activity, "${paired.name} unreachable: ${res.second}", Toast.LENGTH_LONG).show()
            }
            refreshHubStatusUi()
        }
    }

    private fun probeRemoteEndpoint(host: String, port: Int, pin: String): Pair<Boolean, String> {
        val start = System.currentTimeMillis()
        // First try HTTP /ping or /status, then fall back to raw TCP socket reachability
        for (path in listOf("/ping", "/status", "/")) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("http://$host:$port$path").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2000
                    readTimeout = 2000
                    requestMethod = "GET"
                    if (pin.isNotBlank()) setRequestProperty("X-Pulse-Pin", pin)
                    attachPhoneHandshakeHeaders(this)
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    return true to ms.toString()
                }
                if (code == 401) {
                    return false to "Invalid pairing PIN (HTTP 401)"
                }
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 1800)
                val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                true to ms.toString()
            }
        } catch (e: Exception) {
            false to (e.message ?: "Connection timed out")
        }
    }

    private fun showPhoneLanQrDialog() {
        ensureLanServerStarted()
        val pal = currentPalette()
        val dp = activity.resources.displayMetrics.density
        val ip = detectLocalWifiIpv4()
        val lanUrl = if (ip != null && serverPort > 0) "http://$ip:$serverPort" else null

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        }

        if (lanUrl != null) {
            val qrBitmap = generateQrBitmap(lanUrl, AppleUi.dpx(activity, 210f))
            if (qrBitmap != null) {
                val frame = FrameLayout(activity).apply {
                    background = AppleUi.roundedDrawable(activity, Color.WHITE, 18f, pal.hairline, 1f)
                    setPadding((12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (14 * dp).toInt() }
                }
                frame.addView(ImageView(activity).apply {
                    setImageBitmap(qrBitmap)
                    contentDescription = "QR code for $lanUrl"
                })
                box.addView(frame)
            }
            box.addView(TextView(activity).apply {
                text = lanUrl
                AppleType.apply(this, AppleType.Role.HEADLINE, bold = true)
                setTextColor(pal.accent)
                gravity = Gravity.CENTER
            })
            box.addView(TextView(activity).apply {
                text = "PIN: $localSessionPin  ·  Open this address in any browser on your PC (same Wi-Fi) to send/download files and receive Remote PC events."
                AppleType.apply(this, AppleType.Role.FOOTNOTE)
                setTextColor(pal.textSecondary)
                gravity = Gravity.CENTER
                setPadding(0, (8 * dp).toInt(), 0, 0)
            })
        } else {
            box.addView(TextView(activity).apply {
                text = "Connect to a Wi-Fi network so your phone has a local IPv4 address for PC pairing."
                AppleType.apply(this, AppleType.Role.BODY)
                setTextColor(pal.textSecondary)
                gravity = Gravity.CENTER
            })
        }

        val b = AlertDialog.Builder(activity, dialogThemeProvider())
            .setTitle("Phone Companion Link")
            .setView(box)
            .setNegativeButton("Close", null)
        if (lanUrl != null) {
            b.setPositiveButton("Copy URL") { _, _ ->
                try {
                    val cm = activity.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("Pulse Horizon Device URL", lanUrl))
                    Toast.makeText(activity, "Copied $lanUrl", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {}
            }
        }
        showStyledDialog(b)
    }

    private fun launchSendFileFlow() {
        ensureLanServerStarted()
        try {
            onPickFilesForPc()
        } catch (_: Exception) {
            Toast.makeText(activity, "No file picker available", Toast.LENGTH_SHORT).show()
        }
    }

    fun handlePickedFilesForPc(uris: List<Uri>) {
        if (uris.isEmpty()) return
        ensureLanServerStarted()
        val paired = getPairedDevice()
        val pal = currentPalette()
        val metas = uris.map { resolveUriMeta(it) }
        val totalBatchBytes = metas.sumOf { it.sizeBytes.coerceAtLeast(0L) }

        val bannerRefs = createStyledTransferBanner(pal, standaloneDialog = true)
        bindTransferBanner(
            bannerRefs,
            ActiveTransferProgress(
                title = if (paired != null) "Sending to ${paired.name}" else "Preparing Phone Link",
                fileName = metas.firstOrNull()?.name ?: "Selected files",
                fileIndex = 1,
                fileCount = uris.size,
                bytesTransferred = 0L,
                totalBytes = totalBatchBytes,
                speedBytesPerSec = 0L,
                isSending = true
            )
        )

        val cancelled = AtomicBoolean(false)
        val dlg = showStyledDialog(
            AlertDialog.Builder(activity, dialogThemeProvider())
                .setTitle("Send File to PC")
                .setView(bannerRefs.card)
                .setCancelable(false)
                .setNegativeButton("Cancel") { _, _ -> cancelled.set(true) }
        )

        scope.launch {
            var directSentCount = 0
            var stagedCount = 0
            var failedCount = 0
            var completedBatchBytes = 0L
            val transferStartMs = System.currentTimeMillis()
            var smoothedSpeed = 0L

            uris.forEachIndexed { idx, uri ->
                if (cancelled.get()) return@forEachIndexed
                val meta = metas[idx]
                val fileId = UUID.randomUUID().toString().take(8)
                stagedOutgoingFiles[fileId] = StagedSharedFile(
                    id = fileId,
                    uri = uri,
                    fileName = meta.name,
                    mimeType = meta.mimeType,
                    sizeBytes = meta.sizeBytes
                )

                val fileTotal = meta.sizeBytes.coerceAtLeast(0L)
                val initialState = ActiveTransferProgress(
                    title = if (paired != null) "Sending to ${paired.name}" else "Staging for Phone Link",
                    fileName = meta.name,
                    fileIndex = idx + 1,
                    fileCount = uris.size,
                    bytesTransferred = completedBatchBytes,
                    totalBytes = totalBatchBytes,
                    speedBytesPerSec = smoothedSpeed,
                    isSending = true
                )
                bindTransferBanner(bannerRefs, initialState)
                updateCurrentTransfer(initialState)

                var lastUiTickMs = 0L
                val uploadedToPaired = if (paired != null) {
                    withContext(Dispatchers.IO) {
                        uploadUriToPairedPc(
                            paired = paired,
                            uri = uri,
                            fileName = meta.name,
                            mimeType = meta.mimeType,
                            isCancelled = { cancelled.get() },
                            onProgress = { bytesInFile ->
                                val now = System.currentTimeMillis()
                                val cumulative = completedBatchBytes + bytesInFile.coerceAtMost(
                                    if (fileTotal > 0L) fileTotal else bytesInFile
                                )
                                val elapsedSec = ((now - transferStartMs).coerceAtLeast(200L)) / 1000.0
                                val instantSpeed = (cumulative / elapsedSec).toLong()
                                smoothedSpeed = smoothSpeedBps(smoothedSpeed, instantSpeed)

                                if (now - lastUiTickMs >= 90L || (fileTotal > 0L && bytesInFile >= fileTotal)) {
                                    lastUiTickMs = now
                                    val liveState = ActiveTransferProgress(
                                        title = "Sending to ${paired.name}",
                                        fileName = meta.name,
                                        fileIndex = idx + 1,
                                        fileCount = uris.size,
                                        bytesTransferred = cumulative,
                                        totalBytes = totalBatchBytes,
                                        speedBytesPerSec = smoothedSpeed,
                                        isSending = true
                                    )
                                    activity.runOnUiThread {
                                        if (!cancelled.get()) {
                                            bindTransferBanner(bannerRefs, liveState)
                                        }
                                    }
                                    updateCurrentTransfer(liveState)
                                }
                            }
                        )
                    }
                } else {
                    false
                }

                completedBatchBytes += fileTotal
                if (paired == null && totalBatchBytes > 0L) {
                    val stagedPctState = ActiveTransferProgress(
                        title = "Sharing on Phone Link",
                        fileName = meta.name,
                        fileIndex = idx + 1,
                        fileCount = uris.size,
                        bytesTransferred = completedBatchBytes,
                        totalBytes = totalBatchBytes,
                        speedBytesPerSec = smoothedSpeed,
                        isSending = true
                    )
                    bindTransferBanner(bannerRefs, stagedPctState)
                    updateCurrentTransfer(stagedPctState)
                }

                val entryStatus: TransferStatus
                val statusText: String
                when {
                    cancelled.get() -> {
                        entryStatus = TransferStatus.FAILED
                        statusText = "Cancelled"
                        failedCount++
                    }
                    paired != null && uploadedToPaired -> {
                        entryStatus = TransferStatus.SENT
                        statusText = "Sent to ${paired.name}"
                        directSentCount++
                    }
                    paired != null -> {
                        entryStatus = TransferStatus.FAILED
                        statusText = "Send to ${paired.name} failed · Staged on Phone Link"
                        failedCount++
                        stagedCount++
                    }
                    else -> {
                        entryStatus = TransferStatus.SENT
                        statusText = "Shared on Phone Link"
                        stagedCount++
                    }
                }

                appendHistory(
                    TransferEntry(
                        id = fileId,
                        fileName = meta.name,
                        sizeBytes = meta.sizeBytes,
                        mimeType = meta.mimeType,
                        direction = TransferDirection.SENT,
                        peerName = paired?.name ?: "PC Browser Link",
                        timestampMs = System.currentTimeMillis(),
                        status = statusText,
                        localUriOrPath = uri.toString(),
                        transferStatus = entryStatus
                    )
                )
            }

            updateCurrentTransfer(null)
            try { dlg.dismiss() } catch (_: Exception) {}

            if (cancelled.get()) {
                Toast.makeText(activity, "File transfer cancelled", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val ip = detectLocalWifiIpv4()
            val lanUrl = if (ip != null && serverPort > 0) "http://$ip:$serverPort" else null
            val msg = when {
                directSentCount > 0 && failedCount == 0 && stagedCount == 0 ->
                    "Sent $directSentCount file(s) to ${paired?.name}"
                lanUrl != null ->
                    "Shared $stagedCount file(s). Download from $lanUrl on your PC."
                else ->
                    "Saved $stagedCount file(s) to outgoing queue. Connect Wi-Fi to share with PC."
            }
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            if (directSentCount == 0 && lanUrl != null) {
                showPhoneLanQrDialog()
            }
        }
    }

    fun sendUrlToPc(rawUrl: String, pageTitle: String? = null) {
        val paired = getPairedDevice()
        if (paired == null) {
            Toast.makeText(activity, "Connect a PC in Device first", Toast.LENGTH_SHORT).show()
            showScanToConnectSheet()
            return
        }
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return
        val normalized = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("ftp://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }

        ensureLanServerStarted()
        remoteEventSeq++
        val payload = JSONObject().apply {
            put("type", "open_url")
            put("url", normalized)
            if (!pageTitle.isNullOrBlank()) put("title", pageTitle.trim())
            put("seq", remoteEventSeq)
            put("ts", System.currentTimeMillis())
        }
        remoteEventQueue.add(payload)
        while (remoteEventQueue.size > 64) {
            remoteEventQueue.removeAt(0)
        }

        Toast.makeText(activity, "Sending link to ${paired.name}...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                postJsonToPcEndpoints(paired, listOf("/open-url", "/remote"), payload)
            }
            val msg = if (ok) {
                "Sent URL to ${paired.name}"
            } else {
                "${paired.name} offline — link queued on Phone Link"
            }
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun postJsonToPcEndpoints(paired: PairedDevice, paths: List<String>, payload: JSONObject): Boolean {
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        for (path in paths) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("${paired.baseUrl}$path").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2000
                    readTimeout = 2500
                    doOutput = true
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    if (paired.pin.isNotBlank()) {
                        setRequestProperty("X-Pulse-Pin", paired.pin)
                    }
                    attachPhoneHandshakeHeaders(this)
                }
                conn.outputStream.use { it.write(bytes) }
                if (conn.responseCode in 200..299) {
                    return true
                }
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        return false
    }

    private fun uploadUriToPairedPc(
        paired: PairedDevice,
        uri: Uri,
        fileName: String,
        mimeType: String,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long) -> Unit)? = null
    ): Boolean {
        val boundary = "----PulseHorizon${System.currentTimeMillis()}"
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("${paired.baseUrl}/upload")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 3500
                readTimeout = 20000
                doOutput = true
                requestMethod = "POST"
                setChunkedStreamingMode(256 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                if (paired.pin.isNotBlank()) {
                    setRequestProperty("X-Pulse-Pin", paired.pin)
                }
                attachPhoneHandshakeHeaders(this)
            }
            val digest = MessageDigest.getInstance("SHA-256")
            conn.outputStream.use { out ->
                val header = "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"${fileName.replace("\"", "_")}\"\r\n" +
                    "Content-Type: $mimeType\r\n\r\n"
                out.write(header.toByteArray(Charsets.UTF_8))
                var bytesSent = 0L
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        if (isCancelled()) return false
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        bytesSent += n
                        onProgress?.invoke(bytesSent)
                    }
                } ?: return false
                out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                out.flush()
            }
            if (conn.responseCode !in 200..299) return false
            val localSha = digest.digest().joinToString("") { "%02x".format(it) }
            val respBody = try { conn.inputStream.bufferedReader().readText() } catch (_: Exception) { "" }
            val respSha = try { JSONObject(respBody).optString("sha256", "").trim().lowercase() } catch (_: Exception) { "" }
            respSha.isEmpty() || respSha == localSha
        } catch (_: Exception) {
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private class TransferHistoryAdapter(
        private val context: Context,
        private val palette: ApplePalette
    ) : android.widget.BaseAdapter() {

        private val items = ArrayList<TransferEntry>()
        private val dateFmt = SimpleDateFormat("MMM d · h:mm a", Locale.getDefault())
        private val dp = context.resources.displayMetrics.density

        fun submitList(newItems: List<TransferEntry>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): TransferEntry = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private class ViewHolder(
            val root: LinearLayout,
            val iconBadgeHolder: FrameLayout,
            val titleTv: TextView,
            val subTv: TextView,
            val statusBadgeTv: TextView,
            val timeTv: TextView
        )

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder: ViewHolder
            val rowView: View
            if (convertView == null) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = AppleUi.dpx(context, 68f)
                    setPadding(
                        AppleUi.dpx(context, 14f),
                        AppleUi.dpx(context, 12f),
                        AppleUi.dpx(context, 14f),
                        AppleUi.dpx(context, 12f)
                    )
                    background = AppleUi.rippleSurface(context, palette, Color.TRANSPARENT, 0f)
                }

                val badgeHolder = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        AppleUi.dpx(context, 40f),
                        AppleUi.dpx(context, 40f)
                    ).apply { marginEnd = AppleUi.dpx(context, 12f) }
                }
                row.addView(badgeHolder)

                val centerCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = AppleUi.dpx(context, 10f)
                    }
                }
                val titleTv = TextView(context).apply {
                    AppleType.apply(this, AppleType.Role.BODY, bold = true)
                    setTextColor(palette.textPrimary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
                val subTv = TextView(context).apply {
                    AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
                    setTextColor(palette.textSecondary)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, (3 * dp).toInt(), 0, 0)
                }
                centerCol.addView(titleTv)
                centerCol.addView(subTv)
                row.addView(centerCol)

                val rightCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }
                val statusBadgeTv = TextView(context).apply {
                    AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
                    setPadding((8 * dp).toInt(), (3 * dp).toInt(), (8 * dp).toInt(), (3 * dp).toInt())
                    gravity = Gravity.CENTER
                }
                val timeTv = TextView(context).apply {
                    AppleType.apply(this, AppleType.Role.CAPTION_2, tabular = true)
                    setTextColor(palette.textTertiary)
                    gravity = Gravity.END
                    setPadding(0, (5 * dp).toInt(), 0, 0)
                }
                rightCol.addView(statusBadgeTv)
                rightCol.addView(timeTv)
                row.addView(rightCol)

                holder = ViewHolder(row, badgeHolder, titleTv, subTv, statusBadgeTv, timeTv)
                row.tag = holder
                rowView = row
            } else {
                rowView = convertView
                holder = convertView.tag as ViewHolder
            }

            val entry = items[position]
            val st = entry.transferStatus
            val iconKind: String
            val statusColor: Int
            val statusLabel: String
            when (st) {
                TransferStatus.SENT -> {
                    iconKind = "status_sent"
                    statusColor = palette.green
                    statusLabel = "Sent"
                }
                TransferStatus.RECEIVED -> {
                    iconKind = "status_received"
                    statusColor = palette.accent
                    statusLabel = "Received"
                }
                TransferStatus.FAILED -> {
                    iconKind = "status_failed"
                    statusColor = palette.red
                    statusLabel = "Failed"
                }
            }

            holder.iconBadgeHolder.removeAllViews()
            holder.iconBadgeHolder.addView(
                AppleUi.createBadgeIcon(
                    context = context,
                    glyph = AppleUi.symbolDrawable(context, iconKind, statusColor, 20f),
                    bgColor = statusColor,
                    sizeDp = 40f,
                    cornerRadiusDp = 20f,
                    palette = palette
                )
            )

            holder.titleTv.text = entry.fileName
            val sizeLabel = formatReadableSize(entry.sizeBytes)
            val peerLine = if (entry.peerName.isNotBlank()) "${entry.peerName} · $sizeLabel" else sizeLabel
            holder.subTv.text = if (entry.status.isNotBlank()) "$peerLine\n${entry.status}" else peerLine

            val badgeFill = Color.argb(if (palette.isDark) 44 else 28, Color.red(statusColor), Color.green(statusColor), Color.blue(statusColor))
            holder.statusBadgeTv.text = statusLabel
            holder.statusBadgeTv.setTextColor(statusColor)
            holder.statusBadgeTv.background = AppleUi.roundedDrawable(context, badgeFill, 10f)

            holder.timeTv.text = dateFmt.format(Date(entry.timestampMs))
            rowView.contentDescription = "${entry.fileName}, $statusLabel, ${holder.timeTv.text}"
            return rowView
        }

        private fun formatReadableSize(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            return String.format(Locale.US, "%.2f GB", mb / 1024.0)
        }
    }

    private fun showTransferHistoryDialog() {
        val dp = activity.resources.displayMetrics.density
        val pal = currentPalette()
        var currentFilter: TransferStatus? = null

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
        }

        val filterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }

        val adapter = TransferHistoryAdapter(activity, pal)

        val emptyStateView = AppleUi.createGroupedCard(activity, pal, 16f).apply {
            setPadding((18 * dp).toInt(), (28 * dp).toInt(), (18 * dp).toInt(), (28 * dp).toInt())
            gravity = Gravity.CENTER
        }
        val emptyText = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            setTextColor(pal.textSecondary)
            gravity = Gravity.CENTER
        }
        emptyStateView.addView(emptyText)

        val listView = android.widget.ListView(activity).apply {
            this.adapter = adapter
            divider = android.graphics.drawable.ColorDrawable(pal.hairline)
            dividerHeight = AppleUi.dpx(activity, 0.75f).coerceAtLeast(1)
            isVerticalScrollBarEnabled = false
            clipToOutline = true
            background = AppleUi.groupedCardDrawable(activity, pal, 16f)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnItemClickListener { _, view, position, _ ->
                if (position in 0 until adapter.count) {
                    AppleMotion.hapticSelection(view)
                    openTransferEntry(adapter.getItem(position))
                }
            }
        }

        val listFrame = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (350 * dp).toInt()
            )
            addView(listView)
            addView(
                emptyStateView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
        }
        listView.emptyView = emptyStateView

        val filterButtons = ArrayList<Pair<TextView, TransferStatus?>>()
        fun styleFilterButtons() {
            filterButtons.forEach { (btn, statusFilter) ->
                val selected = statusFilter == currentFilter
                btn.background = AppleUi.rippleSurface(
                    activity,
                    pal,
                    if (selected) pal.accent else pal.surfaceSecondary,
                    14f,
                    if (selected) Color.TRANSPARENT else pal.hairline
                )
                btn.setTextColor(if (selected) pal.accentOnFill else pal.textPrimary)
            }
        }

        fun rebuildList() {
            val all = getTransferHistory()
            val items = if (currentFilter == null) all else all.filter { it.transferStatus == currentFilter }
            emptyText.text = when (currentFilter) {
                TransferStatus.SENT -> "No sent files yet.\nUse Send file to PC to share files."
                TransferStatus.RECEIVED -> "No received files yet.\nOpen your Phone QR Link on your PC to upload files."
                TransferStatus.FAILED -> "No failed transfers.\nAll file transfers succeeded."
                null -> "No file transfers yet.\nSend a file to your PC or upload from your PC's browser."
            }
            adapter.submitList(items)
        }

        val filters = listOf(
            "All" to null,
            "Sent" to TransferStatus.SENT,
            "Received" to TransferStatus.RECEIVED,
            "Failed" to TransferStatus.FAILED
        )
        filters.forEachIndexed { idx, (label, statusFilter) ->
            val btn = TextView(activity).apply {
                text = label
                AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
                gravity = Gravity.CENTER
                minimumHeight = AppleUi.dpx(activity, 40f)
                setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    currentFilter = statusFilter
                    styleFilterButtons()
                    rebuildList()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.85f)
            }
            filterButtons.add(btn to statusFilter)
            filterRow.addView(
                btn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < filters.lastIndex) marginEnd = (6 * dp).toInt()
                }
            )
        }
        styleFilterButtons()
        val historyTransferBanner = createStyledTransferBanner(pal, standaloneDialog = false)
        activeHistoryTransferBanner = historyTransferBanner
        bindTransferBanner(historyTransferBanner, currentTransferProgress)
        root.addView(historyTransferBanner.card)
        root.addView(filterRow)
        root.addView(listFrame)
        rebuildList()

        activeHistoryRefresh = { rebuildList() }
        val dlg = showStyledDialog(
            AlertDialog.Builder(activity, dialogThemeProvider())
                .setTitle("Transfer History")
                .setView(root)
                .setPositiveButton("Done", null)
                .setNeutralButton("Clear") { _, _ ->
                    clearHistory()
                    Toast.makeText(activity, "Transfer history cleared", Toast.LENGTH_SHORT).show()
                }
        )
        activeHistoryDialog = dlg
        dlg.setOnDismissListener {
            if (activeHistoryDialog === dlg) {
                activeHistoryDialog = null
                activeHistoryRefresh = null
                activeHistoryTransferBanner = null
            }
        }
    }

    private fun openTransferEntry(entry: TransferEntry) {
        val raw = entry.localUriOrPath
        if (raw.isBlank()) return
        try {
            val uri = if (raw.startsWith("content://") || raw.startsWith("file://")) {
                Uri.parse(raw)
            } else {
                val f = File(raw)
                if (!f.exists()) {
                    Toast.makeText(activity, "File no longer exists on disk", Toast.LENGTH_SHORT).show()
                    return
                }
                FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", f)
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, entry.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(intent, "Open ${entry.fileName}"))
        } catch (_: Exception) {
            Toast.makeText(activity, "No app found to open ${entry.fileName}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRemotePcDialog() {
        ensureLanServerStarted()
        val pal = currentPalette()
        val dp = activity.resources.displayMetrics.density
        val paired = getPairedDevice()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
        }

        val statusTv = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.FOOTNOTE)
            setTextColor(pal.textSecondary)
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (10 * dp).toInt())
            text = if (paired != null) {
                "Target: ${paired.name} (${paired.displayEndpoint})"
            } else {
                val ip = detectLocalWifiIpv4()
                if (ip != null && serverPort > 0) {
                    "No PC paired directly — queueing events on Phone Link http://$ip:$serverPort"
                } else {
                    "Pair a PC or connect Wi-Fi to send Remote PC commands"
                }
            }
        }
        activeRemoteStatusLabel = statusTv
        root.addView(statusTv)

        // Interactive Trackpad Surface (move, tap=left click, 2-finger tap=right click, right strip=scroll)
        val trackpad = TrackpadCanvasView(
            context = activity,
            palette = pal,
            onMove = { dx, dy ->
                sendRemotePayload(JSONObject().apply {
                    put("type", "mouse_move")
                    put("dx", dx.toDouble())
                    put("dy", dy.toDouble())
                })
            },
            onScroll = { dy ->
                sendRemotePayload(JSONObject().apply {
                    put("type", "scroll")
                    put("dy", dy.toDouble())
                })
            },
            onClickButton = { button ->
                sendRemotePayload(JSONObject().apply {
                    put("type", "click")
                    put("button", button)
                })
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (196 * dp).toInt()
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        root.addView(trackpad)

        // Mouse click row
        val clickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        listOf("Left Click" to "left", "Middle" to "middle", "Right Click" to "right").forEachIndexed { idx, (lbl, btnName) ->
            val b = AppleUi.createActionButton(activity, pal, lbl, cornerRadiusDp = 12f) {
                sendRemotePayload(JSONObject().apply {
                    put("type", "click")
                    put("button", btnName)
                })
            }
            clickRow.addView(
                b,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 2) marginEnd = (6 * dp).toInt()
                }
            )
        }
        root.addView(clickRow)

        // Keyboard text input row
        val keyInputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        val keyInput = EditText(activity).apply {
            hint = "Type text to send to PC"
            setTextColor(pal.textPrimary)
            setHintTextColor(pal.textTertiary)
            AppleType.apply(this, AppleType.Role.BODY)
            setSingleLine(true)
            minimumHeight = AppleUi.dpx(activity, 48f)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            background = AppleUi.roundedDrawable(activity, pal.surfaceMuted, 12f, pal.hairline, 0.85f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        val sendTextBtn = AppleUi.createActionButton(activity, pal, "Send", primary = true, cornerRadiusDp = 12f) {
            val txt = keyInput.text.toString()
            if (txt.isNotEmpty()) {
                sendRemotePayload(JSONObject().apply {
                    put("type", "text")
                    put("text", txt)
                })
                keyInput.setText("")
            }
        }
        keyInputRow.addView(keyInput)
        keyInputRow.addView(sendTextBtn)
        root.addView(keyInputRow)

        // Quick keys
        val quickKeysRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        listOf("Esc" to "Escape", "Tab" to "Tab", "Space" to "Space", "Bksp" to "Backspace", "Enter" to "Enter").forEachIndexed { idx, (lbl, code) ->
            val btn = TextView(activity).apply {
                text = lbl
                setTextColor(pal.textPrimary)
                AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
                gravity = Gravity.CENTER
                minimumHeight = AppleUi.dpx(activity, 44f)
                background = AppleUi.rippleSurface(activity, pal, pal.surfaceSecondary, 11f, pal.hairline)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    sendRemotePayload(JSONObject().apply {
                        put("type", "key")
                        put("key", code)
                    })
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
            }
            quickKeysRow.addView(
                btn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 4) marginEnd = (5 * dp).toInt()
                }
            )
        }
        root.addView(quickKeysRow)

        // Media & Volume controls
        val mediaRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        listOf(
            "Prev" to "media_prev",
            "Play/Pause" to "media_play_pause",
            "Next" to "media_next",
            "Vol -" to "vol_down",
            "Vol +" to "vol_up"
        ).forEachIndexed { idx, (lbl, cmd) ->
            val btn = TextView(activity).apply {
                text = lbl
                setTextColor(pal.accent)
                AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
                gravity = Gravity.CENTER
                minimumHeight = AppleUi.dpx(activity, 44f)
                background = AppleUi.rippleSurface(activity, pal, pal.accentSoft, 11f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    sendRemotePayload(JSONObject().apply {
                        put("type", "media")
                        put("command", cmd)
                    })
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
            }
            mediaRow.addView(
                btn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 4) marginEnd = (5 * dp).toInt()
                }
            )
        }
        root.addView(mediaRow)

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(root)
        }
        val dlg = showStyledDialog(
            AlertDialog.Builder(activity, dialogThemeProvider())
                .setTitle("Remote PC")
                .setView(scroll)
                .setPositiveButton("Done", null)
                .setNeutralButton("Pair / Setup") { _, _ -> showScanToConnectSheet() }
        )
        dlg.setOnDismissListener {
            activeRemoteStatusLabel = null
        }
    }

    private fun sendRemotePayload(payload: JSONObject) {
        remoteEventSeq++
        payload.put("seq", remoteEventSeq)
        payload.put("ts", System.currentTimeMillis())
        remoteEventQueue.add(payload)
        while (remoteEventQueue.size > 64) {
            remoteEventQueue.removeAt(0)
        }

        val paired = getPairedDevice() ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL("${paired.baseUrl}/remote").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 1500
                        readTimeout = 1500
                        doOutput = true
                        requestMethod = "POST"
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        if (paired.pin.isNotBlank()) {
                            setRequestProperty("X-Pulse-Pin", paired.pin)
                        }
                        attachPhoneHandshakeHeaders(this)
                    }
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    conn.responseCode in 200..299
                } catch (_: Exception) {
                    false
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
            }
            activeRemoteStatusLabel?.text = if (ok) {
                "Connected · Sent ${payload.optString("type")} to ${paired.name}"
            } else {
                "${paired.name} offline (${paired.displayEndpoint}) · Queued on Phone Link"
            }
        }
    }

    private fun attachPhoneHandshakeHeaders(conn: HttpURLConnection) {
        val ip = detectLocalWifiIpv4()
        if (!ip.isNullOrBlank()) conn.setRequestProperty("X-Pulse-Phone-Host", ip)
        if (serverPort > 0) conn.setRequestProperty("X-Pulse-Phone-Port", serverPort.toString())
        conn.setRequestProperty("X-Pulse-Phone-Name", android.os.Build.MODEL)
    }

    // ------------------------------------------------------------------
    // Embedded Local Wi-Fi Companion Server (Real LAN HTTP ServerSocket)
    // ------------------------------------------------------------------
    internal fun ensureLanServerStarted() {
        if (!clipboardListenerRegistered) {
            try {
                activity.runOnUiThread {
                    try {
                        val cm = activity.getSystemService(ClipboardManager::class.java)
                        cm?.addPrimaryClipChangedListener(clipboardListener)
                        clipboardListenerRegistered = true
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
        if (serverRunning && serverSocket != null) return
        serverRunning = true
        serverExecutor.execute {
            val candidates = (8484..8494).toList() + listOf(0)
            var bound: ServerSocket? = null
            for (p in candidates) {
                try {
                    bound = ServerSocket(p)
                    break
                } catch (_: Exception) {}
            }
            if (bound == null) {
                serverRunning = false
                return@execute
            }
            serverSocket = bound
            serverPort = bound.localPort
            activity.runOnUiThread { refreshHubStatusUi() }

            while (serverRunning && !bound.isClosed) {
                try {
                    val client = bound.accept()
                    serverExecutor.execute { handleHttpClient(client) }
                } catch (_: Exception) {
                    if (!serverRunning) break
                }
            }
        }
    }

    private fun handleHttpClient(socket: Socket) {
        try {
            socket.soTimeout = 15000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase() ?: "GET"
            val rawPath = parts.getOrNull(1) ?: "/"
            val pathOnly = rawPath.substringBefore('?')
            val query = rawPath.substringAfter('?', "")

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            when {
                method == "GET" && pathOnly == "/ping" -> {
                    writeJsonResponse(output, 200, JSONObject().apply {
                        put("ok", true)
                        put("device", android.os.Build.MODEL)
                        put("port", serverPort)
                    }.toString())
                }
                method == "GET" && pathOnly == "/files" -> {
                    val arr = JSONArray()
                    stagedOutgoingFiles.values.forEach { f ->
                        arr.put(JSONObject().apply {
                            put("id", f.id)
                            put("name", f.fileName)
                            put("size", f.sizeBytes)
                            put("mime", f.mimeType)
                        })
                    }
                    writeJsonResponse(output, 200, arr.toString())
                }
                method == "GET" && pathOnly.startsWith("/download/") -> {
                    val id = pathOnly.removePrefix("/download/").trim()
                    val staged = stagedOutgoingFiles[id]
                    if (staged == null) {
                        writeTextResponse(output, 404, "text/plain", "File not found")
                    } else {
                        serveStagedFile(output, staged)
                    }
                }
                method == "GET" && pathOnly == "/remote/events" -> {
                    val since = query.split("&").firstOrNull { it.startsWith("since=") }
                        ?.removePrefix("since=")?.toLongOrNull() ?: 0L
                    val arr = JSONArray()
                    remoteEventQueue.forEach { ev ->
                        if (ev.optLong("seq", 0L) > since) arr.put(ev)
                    }
                    writeJsonResponse(output, 200, JSONObject().apply {
                        put("seq", remoteEventSeq)
                        put("events", arr)
                    }.toString())
                }
                method == "POST" && pathOnly == "/upload" -> {
                    val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                    val contentType = headers["content-type"].orEmpty()
                    val expectedSha = headers["x-pulse-sha256"].orEmpty().trim().lowercase()
                    val saved = receiveUploadStream(input, contentType, contentLength, query, expectedSha)
                    if (saved != null) {
                        writeJsonResponse(output, 200, JSONObject().apply {
                            put("ok", true)
                            put("file", saved.first.fileName)
                            put("size", saved.first.sizeBytes)
                            put("sha256", saved.second)
                        }.toString())
                    } else {
                        writeJsonResponse(output, 422, """{"ok":false,"error":"Upload integrity or stream failed"}""")
                    }
                }
                method == "POST" && pathOnly == "/open-url" -> {
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    val raw = if (contentLength in 1..262144) readExactBytes(input, contentLength) else null
                    val bodyStr = raw?.toString(Charsets.UTF_8).orEmpty()
                    val json = try { JSONObject(bodyStr) } catch (_: Exception) { null }
                    val incomingUrl = json?.optString("url")?.trim().orEmpty()
                    val incomingTitle = json?.optString("title")?.trim()
                    if (incomingUrl.isNotBlank()) {
                        writeJsonResponse(output, 200, """{"ok":true}""")
                        activity.runOnUiThread { showIncomingUrlFromPcPrompt(incomingUrl, incomingTitle) }
                    } else {
                        writeJsonResponse(output, 400, """{"ok":false,"error":"Missing url"}""")
                    }
                }
                method == "GET" && pathOnly == "/clipboard" -> {
                    var currentText = ""
                    try {
                        val cm = activity.getSystemService(ClipboardManager::class.java)
                        currentText = cm?.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
                    } catch (_: Exception) {}
                    writeJsonResponse(output, 200, JSONObject().apply {
                        put("ok", true)
                        put("text", currentText)
                    }.toString())
                }
                method == "POST" && pathOnly == "/clipboard" -> {
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    val raw = if (contentLength in 1..524288) readExactBytes(input, contentLength) else null
                    val bodyStr = raw?.toString(Charsets.UTF_8).orEmpty()
                    val json = try { JSONObject(bodyStr) } catch (_: Exception) { null }
                    val incomingText = json?.optString("text").orEmpty()
                    if (incomingText.isNotBlank() && incomingText != lastSyncedClipboardText) {
                        lastSyncedClipboardText = incomingText
                        activity.runOnUiThread {
                            try {
                                val cm = activity.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("Pulse Sync", incomingText))
                            } catch (_: Exception) {}
                        }
                    }
                    writeJsonResponse(output, 200, """{"ok":true}""")
                }
                else -> {
                    writeTextResponse(output, 200, "text/html; charset=utf-8", buildCompanionWebHtml())
                }
            }
        } catch (_: Exception) {
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun receiveUploadStream(
        input: BufferedInputStream,
        contentType: String,
        contentLength: Long,
        query: String,
        expectedSha256: String = ""
    ): Pair<TransferEntry, String>? {
        if (contentLength <= 0L || contentLength > 250L * 1024L * 1024L) return null
        val destDir = File(
            activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activity.filesDir,
            "DeviceTransfers"
        ).apply { mkdirs() }

        val boundaryMarker = contentType.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("boundary=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.trim('"')

        var fileName = query.split("&")
            .firstOrNull { it.startsWith("name=") }
            ?.removePrefix("name=")
            ?.let { try { URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it } }
            ?: "pc_transfer_${System.currentTimeMillis()}"

        val startMs = System.currentTimeMillis()
        var lastTickMs = 0L
        var smoothedSpeed = 0L
        val rawBytes = readExactBytes(input, contentLength.toInt()) { bytesRead ->
            val now = System.currentTimeMillis()
            val elapsedSec = ((now - startMs).coerceAtLeast(150L)) / 1000.0
            smoothedSpeed = smoothSpeedBps(smoothedSpeed, (bytesRead / elapsedSec).toLong())
            if (now - lastTickMs >= 100L || bytesRead >= contentLength) {
                lastTickMs = now
                updateCurrentTransfer(
                    ActiveTransferProgress(
                        title = "Receiving from PC",
                        fileName = fileName,
                        fileIndex = 1,
                        fileCount = 1,
                        bytesTransferred = bytesRead,
                        totalBytes = contentLength,
                        speedBytesPerSec = smoothedSpeed,
                        isSending = false
                    )
                )
            }
        }
        if (rawBytes == null) {
            updateCurrentTransfer(null)
            return null
        }

        var payloadBytes = rawBytes

        if (!boundaryMarker.isNullOrBlank()) {
            val part = extractMultipartFile(rawBytes, boundaryMarker)
            if (part == null) {
                updateCurrentTransfer(null)
                return null
            }
            if (!part.first.isNullOrBlank()) fileName = part.first!!
            payloadBytes = part.second
        }

        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "received_file" }
        var outFile = File(destDir, safeName)
        if (outFile.exists()) {
            val base = outFile.nameWithoutExtension
            val ext = outFile.extension
            outFile = File(destDir, "${base}_${System.currentTimeMillis() % 10000}${if (ext.isNotEmpty()) ".$ext" else ""}")
        }
        val actualSha = MessageDigest.getInstance("SHA-256")
            .digest(payloadBytes)
            .joinToString("") { "%02x".format(it) }
        if (expectedSha256.isNotBlank() && actualSha != expectedSha256) {
            updateCurrentTransfer(null)
            return null
        }
        val partFile = File(destDir, "${outFile.name}.part")
        FileOutputStream(partFile).use { it.write(payloadBytes) }
        if (!partFile.renameTo(outFile)) {
            partFile.delete()
            updateCurrentTransfer(null)
            return null
        }
        updateCurrentTransfer(null)

        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(outFile.extension.lowercase())
            ?: "application/octet-stream"
        val entry = TransferEntry(
            id = UUID.randomUUID().toString().take(8),
            fileName = outFile.name,
            sizeBytes = outFile.length(),
            mimeType = mime,
            direction = TransferDirection.RECEIVED,
            peerName = "PC Browser",
            timestampMs = System.currentTimeMillis(),
            status = "Saved to DeviceTransfers",
            localUriOrPath = outFile.absolutePath,
            transferStatus = TransferStatus.RECEIVED
        )
        appendHistory(entry)
        activity.runOnUiThread {
            Toast.makeText(activity, "Received from PC: ${outFile.name}", Toast.LENGTH_SHORT).show()
        }
        return entry to actualSha
    }

    private fun extractMultipartFile(body: ByteArray, boundary: String): Pair<String?, ByteArray>? {
        val marker = "--$boundary".toByteArray(Charsets.ISO_8859_1)
        val start = indexOfBytes(body, marker, 0)
        if (start < 0) return null
        val headerStart = start + marker.size + 2 // skip \r\n
        val headerEndMarker = "\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        val headerEnd = indexOfBytes(body, headerEndMarker, headerStart)
        if (headerEnd < 0) return null
        val headerStr = String(body, headerStart, headerEnd - headerStart, Charsets.UTF_8)
        val filenameMatch = Regex("""filename="([^"]+)"""").find(headerStr)
        val parsedName = filenameMatch?.groupValues?.getOrNull(1)
        val dataStart = headerEnd + 4
        val nextBoundary = indexOfBytes(body, marker, dataStart)
        if (nextBoundary <= dataStart) return null
        var dataEnd = nextBoundary
        if (dataEnd >= 2 && body[dataEnd - 2] == '\r'.code.toByte() && body[dataEnd - 1] == '\n'.code.toByte()) {
            dataEnd -= 2
        }
        return parsedName to body.copyOfRange(dataStart, dataEnd)
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        outer@ for (i in fromIndex..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun serveStagedFile(output: BufferedOutputStream, staged: StagedSharedFile) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${staged.mimeType}\r\n")
            append("Content-Disposition: attachment; filename=\"${staged.fileName.replace("\"", "_")}\"\r\n")
            if (staged.sizeBytes > 0) append("Content-Length: ${staged.sizeBytes}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        val startMs = System.currentTimeMillis()
        var lastTickMs = 0L
        var sentBytes = 0L
        var smoothedSpeed = 0L
        try {
            activity.contentResolver.openInputStream(staged.uri)?.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                    sentBytes += n
                    val now = System.currentTimeMillis()
                    val elapsedSec = ((now - startMs).coerceAtLeast(150L)) / 1000.0
                    smoothedSpeed = smoothSpeedBps(smoothedSpeed, (sentBytes / elapsedSec).toLong())
                    if (now - lastTickMs >= 100L || (staged.sizeBytes > 0L && sentBytes >= staged.sizeBytes)) {
                        lastTickMs = now
                        updateCurrentTransfer(
                            ActiveTransferProgress(
                                title = "PC Downloading from Phone",
                                fileName = staged.fileName,
                                fileIndex = 1,
                                fileCount = 1,
                                bytesTransferred = sentBytes,
                                totalBytes = staged.sizeBytes,
                                speedBytesPerSec = smoothedSpeed,
                                isSending = true
                            )
                        )
                    }
                }
            }
            output.flush()
        } finally {
            updateCurrentTransfer(null)
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
        }
        return baos.toString("UTF-8")
    }

    private fun readExactBytes(input: InputStream, total: Int, onProgress: ((Long) -> Unit)? = null): ByteArray? {
        val buf = ByteArray(total)
        var off = 0
        while (off < total) {
            val chunk = minOf(32 * 1024, total - off)
            val n = input.read(buf, off, chunk)
            if (n <= 0) return null
            off += n
            onProgress?.invoke(off.toLong())
        }
        return buf
    }

    private fun writeJsonResponse(output: BufferedOutputStream, code: Int, json: String) {
        writeTextResponse(output, code, "application/json; charset=utf-8", json)
    }

    private fun writeTextResponse(output: BufferedOutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code OK\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun buildCompanionWebHtml(): String {
        val phoneModel = android.os.Build.MODEL
        return """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>Pulse Horizon · Device Link ($phoneModel)</title>
              <style>
                body{font-family:system-ui,-apple-system,sans-serif;background:#0b1220;color:#f1f5f9;margin:0;padding:24px;max-width:720px;margin-inline:auto}
                .card{background:#131d33;border:1px solid rgba(148,163,184,.2);border-radius:16px;padding:18px;margin-bottom:16px}
                h1{font-size:20px;margin:0 0 6px} h2{font-size:15px;margin:0 0 10px;color:#38bdf8}
                button{background:#0a84ff;color:#fff;border:none;border-radius:10px;padding:10px 16px;font-weight:600;cursor:pointer}
                .item{display:flex;justify-content:space-between;align-items:center;padding:8px 0;border-bottom:1px solid rgba(148,163,184,.14)}
                a{color:#38bdf8;text-decoration:none;font-weight:600}
                #events{font-family:ui-monospace,monospace;font-size:12px;color:#cbd5e1;max-height:140px;overflow:auto}
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Pulse Horizon · $phoneModel</h1>
                <div style="font-size:13px;color:#94a3b8">Local Wi-Fi Companion · PIN $localSessionPin</div>
              </div>
              <div class="card">
                <h2>Send File from PC to Phone</h2>
                <input id="f" type="file" />
                <button onclick="up()">Upload to Phone</button>
                <div id="upprogwrap" style="display:none;margin-top:12px">
                  <div style="height:8px;border-radius:99px;background:#1e293b;overflow:hidden">
                    <div id="upbar" style="height:100%;width:0%;background:#0a84ff;transition:width .12s linear"></div>
                  </div>
                  <div id="upmeta" style="display:flex;justify-content:space-between;margin-top:6px;font-size:12px;color:#94a3b8;font-variant-numeric:tabular-nums">
                    <span id="upspeed"></span>
                    <span id="upeta" style="color:#38bdf8;font-weight:600"></span>
                  </div>
                </div>
                <div id="upst" style="margin-top:8px;font-size:13px;color:#94a3b8"></div>
              </div>
              <div class="card">
                <h2>Files Shared from Phone</h2>
                <div id="files">Loading...</div>
              </div>
              <div class="card">
                <h2>Links Sent from Phone</h2>
                <div id="links" style="font-size:13px;color:#94a3b8">Waiting for links from phone...</div>
              </div>
              <div class="card">
                <h2>Live Remote PC Events</h2>
                <div id="events">Listening...</div>
              </div>
              <script>
                let seq = 0;
                function fmtBytes(b){
                  if(b<1024) return b+' B';
                  if(b<1048576) return (b/1024).toFixed(1)+' KB';
                  if(b<1073741824) return (b/1048576).toFixed(1)+' MB';
                  return (b/1073741824).toFixed(2)+' GB';
                }
                function fmtEta(remSec){
                  if(!isFinite(remSec)||remSec<0) return 'Calculating ETA...';
                  if(remSec<1) return '< 1s remaining';
                  remSec=Math.ceil(remSec);
                  if(remSec>=3600) return Math.floor(remSec/3600)+'h '+Math.floor((remSec%3600)/60)+'m remaining';
                  if(remSec>=60) return Math.floor(remSec/60)+'m '+(remSec%60)+'s remaining';
                  return remSec+'s remaining';
                }
                function up(){
                  const inp = document.getElementById('f');
                  if(!inp.files.length) return;
                  const file = inp.files[0];
                  const fd = new FormData(); fd.append('file', file);
                  const wrap = document.getElementById('upprogwrap');
                  const bar = document.getElementById('upbar');
                  const spdEl = document.getElementById('upspeed');
                  const etaEl = document.getElementById('upeta');
                  const st = document.getElementById('upst');
                  wrap.style.display='block';
                  bar.style.width='0%';
                  spdEl.textContent='0 B / '+fmtBytes(file.size);
                  etaEl.textContent='Calculating ETA...';
                  st.textContent='Uploading '+file.name+'...';
                  const t0 = Date.now();
                  const xhr = new XMLHttpRequest();
                  xhr.open('POST', '/upload', true);
                  xhr.upload.onprogress = function(ev){
                    if(!ev.lengthComputable) return;
                    const pct = Math.min(100, Math.round((ev.loaded/ev.total)*100));
                    bar.style.width = pct+'%';
                    const sec = Math.max(0.15, (Date.now()-t0)/1000);
                    const bps = ev.loaded/sec;
                    const rem = bps>0 ? (ev.total-ev.loaded)/bps : -1;
                    spdEl.textContent = fmtBytes(ev.loaded)+' / '+fmtBytes(ev.total)+' · '+fmtBytes(Math.round(bps))+'/s';
                    etaEl.textContent = pct+'% · '+(pct>=100 ? 'Finalizing...' : fmtEta(rem));
                  };
                  xhr.onload = function(){
                    try{
                      const j = JSON.parse(xhr.responseText||'{}');
                      bar.style.width='100%';
                      etaEl.textContent='100% · Complete';
                      st.textContent = j.ok ? 'Sent: '+j.file : 'Upload failed';
                    }catch(_){ st.textContent='Upload failed'; }
                  };
                  xhr.onerror = function(){ st.textContent='Upload failed'; etaEl.textContent='Error'; };
                  xhr.send(fd);
                }
                async function refreshFiles(){
                  const r = await fetch('/files'); const list = await r.json();
                  const el = document.getElementById('files');
                  el.innerHTML = list.length ? list.map(x=>'<div class="item"><span>'+x.name+'</span><a href="/download/'+x.id+'">Download</a></div>').join('') : '<div style="color:#94a3b8;font-size:13px">No files queued yet. Use "Send file to PC" on your phone.</div>';
                }
                async function pollEvents(){
                  try{
                    const r = await fetch('/remote/events?since='+seq); const j = await r.json();
                    seq = j.seq || seq;
                    if(j.events && j.events.length){
                      const ev = document.getElementById('events');
                      const links = document.getElementById('links');
                      j.events.forEach(e=>{
                        const d=document.createElement('div'); d.textContent=JSON.stringify(e); ev.prepend(d);
                        if(e.type==='open_url' && e.url){
                          const row=document.createElement('div'); row.className='item';
                          const a=document.createElement('a'); a.href=e.url; a.target='_blank'; a.rel='noopener';
                          a.textContent=e.title || e.url;
                          row.appendChild(a); links.prepend(row);
                        }
                      });
                    }
                  }catch(_){}
                }
                refreshFiles(); setInterval(refreshFiles, 3000); setInterval(pollEvents, 400);
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private data class UriMeta(val name: String, val mimeType: String, val sizeBytes: Long)

    private fun resolveUriMeta(uri: Uri): UriMeta {
        var name = "shared_file"
        var size = 0L
        try {
            activity.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (c.moveToFirst()) {
                    if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = c.getLong(sizeIdx)
                }
            }
        } catch (_: Exception) {}
        val mime = activity.contentResolver.getType(uri) ?: "application/octet-stream"
        return UriMeta(name = name, mimeType = mime, sizeBytes = size.coerceAtLeast(0L))
    }

    private fun detectLocalWifiIpv4(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: String? = null
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val ifName = nif.name.lowercase(Locale.US)
                if (ifName.startsWith("tun") || ifName.startsWith("ppp") || ifName.startsWith("rmnet") || ifName.startsWith("ccmni")) continue
                val isWifiOrHotspot = ifName.startsWith("wlan") || ifName.startsWith("ap") || ifName.startsWith("swlan") || ifName.startsWith("softap")
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address && addr.isSiteLocalAddress) {
                        if (isWifiOrHotspot) return addr.hostAddress
                        if (fallback == null) fallback = addr.hostAddress
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
        return try {
            val hints = mapOf(EncodeHintType.MARGIN to 1)
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun showIncomingUrlFromPcPrompt(url: String, title: String?) {
        val displayTitle = if (!title.isNullOrBlank()) "$title\n\n$url" else url
        showStyledDialog(
            AlertDialog.Builder(activity, dialogThemeProvider())
                .setTitle("Link from Windows PC")
                .setMessage(displayTitle)
                .setPositiveButton("Open") { _, _ ->
                    onOpenUrlFromPc?.invoke(url, title)
                }
                .setNeutralButton("Copy") { _, _ ->
                    try {
                        val cm = activity.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Pulse Link", url))
                        Toast.makeText(activity, "Copied link", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {}
                }
                .setNegativeButton("Dismiss", null)
        )
    }

    fun shutdown() {
        serverRunning = false
        if (clipboardListenerRegistered) {
            try {
                val cm = activity.getSystemService(ClipboardManager::class.java)
                cm?.removePrimaryClipChangedListener(clipboardListener)
            } catch (_: Exception) {}
            clipboardListenerRegistered = false
        }
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        try { serverExecutor.shutdownNow() } catch (_: Exception) {}
        try { scope.cancel() } catch (_: Exception) {}
    }

    private class TrackpadCanvasView(
        context: Context,
        private val palette: ApplePalette,
        private val onMove: (Float, Float) -> Unit,
        private val onScroll: (Float) -> Unit,
        private val onClickButton: (String) -> Unit
    ) : View(context) {

        private val dp = resources.displayMetrics.density
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.surfaceMuted
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.hairlineStrong
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * dp
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if (palette.isDark) 42 else 36, 148, 163, 184)
            style = Paint.Style.FILL
        }
        private val scrollTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accentSoft
            style = Paint.Style.FILL
        }
        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
            style = Paint.Style.STROKE
            strokeWidth = 2f * dp
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textTertiary
            textSize = 12f * dp
            textAlign = Paint.Align.CENTER
        }
        private val rect = RectF()
        private val scrollRect = RectF()

        private var downTime = 0L
        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var touchX = -1f
        private var touchY = -1f
        private var accumDx = 0f
        private var accumDy = 0f
        private var lastEmitAt = 0L
        private var twoFingerDown = false
        private var scrollZoneActive = false

        init {
            isClickable = true
            isFocusable = true
            contentDescription = "Remote PC Trackpad"
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = 1f * dp
            rect.set(pad, pad, width - pad, height - pad)
            val rad = 18f * dp
            canvas.drawRoundRect(rect, rad, rad, bgPaint)
            canvas.drawRoundRect(rect, rad, rad, borderPaint)

            // Subtle dot grid
            val step = 22f * dp
            var gx = step
            while (gx < width * 0.84f) {
                var gy = step
                while (gy < height - step * 0.5f) {
                    canvas.drawCircle(gx, gy, 1.3f * dp, dotPaint)
                    gy += step
                }
                gx += step
            }

            // Right-edge scroll strip indicator
            val stripW = 24f * dp
            scrollRect.set(width - stripW - 8f * dp, 14f * dp, width - 8f * dp, height - 14f * dp)
            canvas.drawRoundRect(scrollRect, 12f * dp, 12f * dp, scrollTrackPaint)

            canvas.drawText("TRACKPAD  ·  TAP = CLICK  ·  2-FINGER = RIGHT", width * 0.44f, height - 14f * dp, labelPaint)

            if (touchX >= 0f && touchY >= 0f) {
                canvas.drawCircle(touchX, touchY, 18f * dp, ripplePaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downTime = System.currentTimeMillis()
                    downX = event.x
                    downY = event.y
                    lastX = event.x
                    lastY = event.y
                    touchX = event.x
                    touchY = event.y
                    accumDx = 0f
                    accumDy = 0f
                    twoFingerDown = false
                    scrollZoneActive = event.x > width * 0.85f
                    AppleMotion.hapticSelection(this)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.pointerCount >= 2) {
                        twoFingerDown = true
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.x - lastX) / dp
                    val dy = (event.y - lastY) / dp
                    lastX = event.x
                    lastY = event.y
                    touchX = event.x
                    touchY = event.y
                    accumDx += dx
                    accumDy += dy
                    val now = System.currentTimeMillis()
                    if (now - lastEmitAt >= 32L && (abs(accumDx) >= 1f || abs(accumDy) >= 1f)) {
                        lastEmitAt = now
                        if (scrollZoneActive) {
                            onScroll(accumDy * 1.4f)
                        } else {
                            onMove(accumDx * 1.6f, accumDy * 1.6f)
                        }
                        accumDx = 0f
                        accumDy = 0f
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val elapsed = System.currentTimeMillis() - downTime
                    val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) / dp
                    if (elapsed < 220L && moved < 8.0) {
                        AppleMotion.hapticTick(this)
                        onClickButton(if (twoFingerDown) "right" else "left")
                    } else if (abs(accumDx) >= 1f || abs(accumDy) >= 1f) {
                        if (scrollZoneActive) onScroll(accumDy * 1.4f)
                        else onMove(accumDx * 1.6f, accumDy * 1.6f)
                    }
                    touchX = -1f
                    touchY = -1f
                    scrollZoneActive = false
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    touchX = -1f
                    touchY = -1f
                    scrollZoneActive = false
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    companion object {
        private const val KEY_PAIRED_NAME = "device_paired_name"
        private const val KEY_PAIRED_HOST = "device_paired_host"
        private const val KEY_PAIRED_PORT = "device_paired_port"
        private const val KEY_PAIRED_PIN = "device_paired_pin"
        private const val KEY_PAIRED_LAST_MS = "device_paired_last_ms"
        private const val KEY_LOCAL_PIN = "device_local_session_pin"
        private const val KEY_HISTORY_JSON = "device_transfer_history_v1"
        private const val MAX_HISTORY_ITEMS = 80

        private val PRIVATE_IPV4_REGEX = Regex(
            """^(10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|172\.(1[6-9]|2\d|3[0-1])\.\d{1,3}\.\d{1,3}|127\.0\.0\.1|169\.254\.\d{1,3}\.\d{1,3})$"""
        )

        fun isValidPcPairingQr(raw: String): Boolean = parsePcPairingPayload(raw) != null

        fun parsePcPairingPayload(raw: String): PairedDevice? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null

            var parsedName = ""
            var parsedHost = ""
            var parsedPort = 0
            var parsedPin = ""

            try {
                when {
                    trimmed.startsWith("{") -> {
                        val obj = JSONObject(trimmed)
                        val hasPort = obj.has("port")
                        val hasPin = obj.has("pin") || obj.has("code")
                        val typeVal = obj.optString("type", obj.optString("app", "")).lowercase(Locale.US)
                        val hostVal = obj.optString("host", obj.optString("ip", "")).trim()
                        val portVal = obj.optInt("port", if (hasPort) 0 else 8765)
                        if (hostVal.isNotBlank() && portVal in 1..65535 &&
                            (hasPort || hasPin || typeVal.contains("pulse") || typeVal.contains("pc") || isLanPcHost(hostVal))
                        ) {
                            parsedHost = hostVal
                            parsedPort = portVal
                            parsedPin = obj.optString("pin", obj.optString("code", "")).trim()
                            parsedName = obj.optString("name", obj.optString("device", hostVal)).trim()
                        }
                    }
                    trimmed.startsWith("pulse://", ignoreCase = true) ||
                        trimmed.startsWith("pulse-pc://", ignoreCase = true) -> {
                        val uri = Uri.parse(trimmed)
                        val hostVal = uri.getQueryParameter("host")?.trim()
                            ?: uri.host?.trim().orEmpty()
                        val portVal = uri.getQueryParameter("port")?.toIntOrNull()
                            ?: if (uri.port > 0) uri.port else 0
                        if (hostVal.isNotBlank() && portVal in 1..65535 &&
                            !hostVal.equals("pair", ignoreCase = true) &&
                            !hostVal.equals("connect", ignoreCase = true)
                        ) {
                            parsedHost = hostVal
                            parsedPort = portVal
                            parsedPin = uri.getQueryParameter("pin")?.trim().orEmpty()
                            parsedName = uri.getQueryParameter("name")?.trim() ?: hostVal
                        } else {
                            val qpHost = uri.getQueryParameter("host")?.trim().orEmpty()
                            val qpPort = uri.getQueryParameter("port")?.toIntOrNull() ?: 0
                            if (qpHost.isNotBlank() && qpPort in 1..65535) {
                                parsedHost = qpHost
                                parsedPort = qpPort
                                parsedPin = uri.getQueryParameter("pin")?.trim().orEmpty()
                                parsedName = uri.getQueryParameter("name")?.trim() ?: qpHost
                            }
                        }
                    }
                    trimmed.startsWith("http://", ignoreCase = true) ||
                        trimmed.startsWith("https://", ignoreCase = true) -> {
                        val uri = Uri.parse(trimmed)
                        val hostVal = uri.host?.trim().orEmpty()
                        val explicitPort = uri.port
                        val path = uri.path.orEmpty().trimEnd('/')
                        val hasPairingMeta = !uri.getQueryParameter("pin").isNullOrBlank() ||
                            !uri.getQueryParameter("device").isNullOrBlank() ||
                            path.equals("/pair", ignoreCase = true) ||
                            path.equals("/connect", ignoreCase = true)
                        if (isLanPcHost(hostVal) && explicitPort in 1..65535 &&
                            (path.isEmpty() || hasPairingMeta || path.equals("/ping", ignoreCase = true) || path.equals("/status", ignoreCase = true))
                        ) {
                            parsedHost = hostVal
                            parsedPort = explicitPort
                            parsedPin = uri.getQueryParameter("pin")?.trim().orEmpty()
                            parsedName = uri.getQueryParameter("name")?.trim()
                                ?: uri.getQueryParameter("device")?.trim()
                                ?: hostVal
                        }
                    }
                    trimmed.contains(":") && !trimmed.contains("/") && !trimmed.contains(" ") -> {
                        val parts = trimmed.split(":")
                        val hostVal = parts.getOrNull(0)?.trim().orEmpty()
                        val portVal = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                        if (parts.size in 2..3 && isLanPcHost(hostVal) && portVal in 1..65535) {
                            parsedHost = hostVal
                            parsedPort = portVal
                            parsedPin = parts.getOrNull(2)?.trim().orEmpty()
                            parsedName = hostVal
                        }
                    }
                }
            } catch (_: Exception) {
                return null
            }

            if (parsedHost.isBlank() || parsedPort !in 1..65535) return null
            return PairedDevice(
                name = parsedName.ifBlank { parsedHost },
                host = parsedHost,
                port = parsedPort,
                pin = parsedPin,
                lastConnectedMs = System.currentTimeMillis()
            )
        }

        private fun isLanPcHost(host: String): Boolean {
            if (host.isBlank()) return false
            val h = host.lowercase(Locale.US)
            if (PRIVATE_IPV4_REGEX.matches(h)) return true
            if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan")) return true
            return false
        }

        fun smoothSpeedBps(previousBps: Long, instantBps: Long): Long {
            if (instantBps <= 0L) return previousBps
            if (previousBps <= 0L) return instantBps
            return ((previousBps * 0.65) + (instantBps * 0.35)).toLong().coerceAtLeast(1L)
        }

        fun computeProgressPercent(bytesTransferred: Long, totalBytes: Long): Int {
            if (totalBytes <= 0L) return -1
            return ((bytesTransferred.coerceAtLeast(0L) * 100L) / totalBytes).toInt().coerceIn(0, 100)
        }

        fun formatEstimatedRemaining(
            bytesTransferred: Long,
            totalBytes: Long,
            speedBytesPerSec: Long
        ): String {
            if (totalBytes <= 0L) return "Calculating ETA..."
            if (bytesTransferred >= totalBytes) return "Finishing..."
            if (speedBytesPerSec <= 0L) return "Calculating ETA..."
            val remainingBytes = (totalBytes - bytesTransferred).coerceAtLeast(0L)
            val remSec = (remainingBytes / speedBytesPerSec).coerceAtLeast(0L)
            return when {
                remSec == 0L -> "< 1s remaining"
                remSec >= 3600L -> "${remSec / 3600L}h ${(remSec % 3600L) / 60L}m remaining"
                remSec >= 60L -> "${remSec / 60L}m ${remSec % 60L}s remaining"
                else -> "${remSec}s remaining"
            }
        }
    }
}
