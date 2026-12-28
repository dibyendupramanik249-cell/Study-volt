package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import com.example.DownloadFileClassifier.DownloadProgressItem
import com.example.DownloadFileClassifier.DownloadStatus
import com.example.DownloadFileClassifier.FileCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground download service supporting background execution across all file types,
 * HTTP Range pause/resume, magic-byte file identification, and real-time progress notifications.
 */
class UniversalDownloadService : Service() {

    companion object {
        const val CHANNEL_PROGRESS = "pulse_downloads_progress"
        const val CHANNEL_COMPLETE = "pulse_downloads_complete"

        const val SUMMARY_NOTIF_ID = 6100
        const val GROUP_KEY = "com.pulsehorizon.browser.DOWNLOADS_GROUP"

        const val ACTION_START = "com.pulsehorizon.browser.dl.START"
        const val ACTION_PAUSE = "com.pulsehorizon.browser.dl.PAUSE"
        const val ACTION_RESUME = "com.pulsehorizon.browser.dl.RESUME"
        const val ACTION_CANCEL = "com.pulsehorizon.browser.dl.CANCEL"
        const val ACTION_RETRY = "com.pulsehorizon.browser.dl.RETRY"
        const val ACTION_OPEN_DOWNLOADS = "com.pulsehorizon.browser.dl.OPEN_DOWNLOADS"

        const val EXTRA_DOWNLOAD_ID = "download_id"

        private data class EnqueueRequest(
            val id: Long,
            val url: String,
            val userAgent: String,
            val contentDisposition: String,
            val mimeType: String,
            val refererUrl: String,
            val cookiesHeader: String,
            val allowDomFallback: Boolean
        )

        private class WorkerControl(
            @Volatile var pauseRequested: Boolean = false,
            @Volatile var cancelRequested: Boolean = false,
            @Volatile var activeConn: HttpURLConnection? = null
        )

        data class PersistedHistoryItem(
            val fileName: String,
            val mimeType: String,
            val uriString: String,
            val filePath: String,
            val sizeBytes: Long,
            val timestampMs: Long,
            val dmId: Long = -1L
        )

        private const val PREF_STORE = "pulse_download_store"
        private const val KEY_HISTORY_JSON = "history_json"
        private const val KEY_QUEUE_JSON = "queue_json"
        private const val HISTORY_FILE_NAME = "download_history.json"
        private const val QUEUE_FILE_NAME = "dl_queue.json"

        private val idGen = AtomicLong(System.currentTimeMillis() and 0xFFFFFL)
        private val itemsMap = ConcurrentHashMap<Long, DownloadProgressItem>()
        private val requestsMap = ConcurrentHashMap<Long, EnqueueRequest>()
        private val activeWorkers = ConcurrentHashMap<Long, WorkerControl>()
        private val downloadExecutor = Executors.newFixedThreadPool(3)
        internal val historyFileLock = Any()

        private val _downloadsFlow = MutableStateFlow<List<DownloadProgressItem>>(emptyList())
        val downloadsFlow: StateFlow<List<DownloadProgressItem>> = _downloadsFlow.asStateFlow()

        @Volatile
        private var instance: UniversalDownloadService? = null

        @Volatile
        private var appContextRef: Context? = null

        @Volatile
        private var queueRestored: Boolean = false

        fun hasActiveDownloads(): Boolean {
            return itemsMap.values.any {
                it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
            }
        }

        private fun atomicWriteText(file: File, content: String) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                FileOutputStream(tmp).use { fos ->
                    fos.write(content.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    try { fos.fd.sync() } catch (_: Exception) {}
                }
                if (!tmp.renameTo(file)) {
                    file.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
                try { file.writeText(content, Charsets.UTF_8) } catch (_: Exception) {}
            }
        }

        private fun buildSortedSnapshot(): List<DownloadProgressItem> {
            return itemsMap.values.sortedWith(
                compareBy<DownloadProgressItem> {
                    when (it.status) {
                        DownloadStatus.DOWNLOADING -> 0
                        DownloadStatus.QUEUED -> 1
                        DownloadStatus.PAUSED -> 2
                        DownloadStatus.FAILED -> 3
                        DownloadStatus.COMPLETED -> 4
                        DownloadStatus.CANCELLED -> 5
                    }
                }.thenByDescending { it.updatedAtMs }
            )
        }

        fun loadPersistedHistory(context: Context): MutableList<PersistedHistoryItem> {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            synchronized(historyFileLock) {
                val file = File(appCtx.filesDir, HISTORY_FILE_NAME)
                val prefs = appCtx.getSharedPreferences(PREF_STORE, Context.MODE_PRIVATE)
                val fileRaw = runCatching {
                    if (file.exists()) file.readText(Charsets.UTF_8) else ""
                }.getOrDefault("")
                val prefRaw = runCatching {
                    prefs.getString(KEY_HISTORY_JSON, "").orEmpty()
                }.getOrDefault("")

                var parsedArr: JSONArray? = null
                var loadedFromFile = false
                if (fileRaw.isNotBlank()) {
                    parsedArr = runCatching { JSONArray(fileRaw) }.getOrNull()
                    loadedFromFile = parsedArr != null
                }
                if (parsedArr == null && prefRaw.isNotBlank()) {
                    parsedArr = runCatching { JSONArray(prefRaw) }.getOrNull()
                }

                if (parsedArr != null) {
                    val canonical = parsedArr.toString()
                    if (!loadedFromFile) {
                        atomicWriteText(file, canonical)
                    } else if (prefRaw.isBlank()) {
                        runCatching { prefs.edit().putString(KEY_HISTORY_JSON, canonical).commit() }
                    }
                }

                val out = mutableListOf<PersistedHistoryItem>()
                if (parsedArr == null) return out
                for (i in 0 until parsedArr.length()) {
                    val o = parsedArr.optJSONObject(i) ?: continue
                    val name = o.optString("fileName").trim()
                    if (name.isEmpty()) continue
                    out.add(
                        PersistedHistoryItem(
                            fileName = name,
                            mimeType = o.optString("mimeType"),
                            uriString = o.optString("uriString"),
                            filePath = o.optString("filePath"),
                            sizeBytes = o.optLong("sizeBytes", -1L),
                            timestampMs = o.optLong("timestampMs", 0L),
                            dmId = o.optLong("dmId", -1L)
                        )
                    )
                }
                return out
            }
        }

        fun recordCompletedHistory(
            context: Context,
            fileName: String,
            mimeType: String,
            uri: Uri? = null,
            filePath: String? = null,
            sizeBytes: Long = -1L,
            dmId: Long = -1L
        ) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            synchronized(historyFileLock) {
                try {
                    val cleanName = fileName.trim().ifEmpty { "file" }
                    val list = loadPersistedHistory(appCtx)
                    if (dmId > 0L) {
                        list.removeAll { it.dmId == dmId }
                    }
                    val uriStr = uri?.toString().orEmpty()
                    val pathStr = filePath.orEmpty()
                    list.removeAll {
                        it.fileName.equals(cleanName, ignoreCase = true) &&
                            ((uriStr.isNotEmpty() && it.uriString == uriStr) ||
                                (pathStr.isNotEmpty() && it.filePath == pathStr))
                    }
                    list.add(
                        0,
                        PersistedHistoryItem(
                            fileName = cleanName,
                            mimeType = mimeType,
                            uriString = uriStr,
                            filePath = pathStr,
                            sizeBytes = sizeBytes,
                            timestampMs = System.currentTimeMillis(),
                            dmId = dmId
                        )
                    )
                    val capped = if (list.size > 500) list.subList(0, 500) else list
                    val arr = JSONArray()
                    for (item in capped) {
                        arr.put(
                            JSONObject().apply {
                                put("fileName", item.fileName)
                                put("mimeType", item.mimeType)
                                put("uriString", item.uriString)
                                put("filePath", item.filePath)
                                put("sizeBytes", item.sizeBytes)
                                put("timestampMs", item.timestampMs)
                                put("dmId", item.dmId)
                            }
                        )
                    }
                    val jsonStr = arr.toString()
                    atomicWriteText(File(appCtx.filesDir, HISTORY_FILE_NAME), jsonStr)
                    appCtx.getSharedPreferences(PREF_STORE, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_HISTORY_JSON, jsonStr)
                        .commit()
                } catch (_: Exception) {}
            }
        }

        private fun persistQueueSnapshot(context: Context?) {
            val appCtx = context?.applicationContext ?: return
            synchronized(historyFileLock) {
                try {
                    val arr = JSONArray()
                    for (item in itemsMap.values) {
                        if (item.status == DownloadStatus.COMPLETED || item.status == DownloadStatus.CANCELLED) {
                            continue
                        }
                        val req = requestsMap[item.id] ?: continue
                        arr.put(
                            JSONObject().apply {
                                put("id", item.id)
                                put("url", req.url)
                                put("userAgent", req.userAgent)
                                put("contentDisposition", req.contentDisposition)
                                put("reqMimeType", req.mimeType)
                                put("refererUrl", req.refererUrl)
                                put("cookiesHeader", req.cookiesHeader)
                                put("allowDomFallback", req.allowDomFallback)
                                put("fileName", item.fileName)
                                put("mimeType", item.mimeType)
                                put("status", item.status.name)
                                put("bytesDownloaded", item.bytesDownloaded)
                                put("totalBytes", item.totalBytes)
                                put("errorMessage", item.errorMessage)
                                put("createdAtMs", item.createdAtMs)
                                put("updatedAtMs", item.updatedAtMs)
                            }
                        )
                    }
                    val jsonStr = arr.toString()
                    atomicWriteText(File(appCtx.filesDir, QUEUE_FILE_NAME), jsonStr)
                    appCtx.getSharedPreferences(PREF_STORE, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_QUEUE_JSON, jsonStr)
                        .commit()
                } catch (_: Exception) {}
            }
        }

        fun ensureQueueRestored(context: Context) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            if (queueRestored) return
            synchronized(historyFileLock) {
                if (queueRestored) return
                queueRestored = true
                try {
                    val file = File(appCtx.filesDir, QUEUE_FILE_NAME)
                    val prefs = appCtx.getSharedPreferences(PREF_STORE, Context.MODE_PRIVATE)
                    val fileRaw = runCatching {
                        if (file.exists()) file.readText(Charsets.UTF_8) else ""
                    }.getOrDefault("")
                    val prefRaw = runCatching {
                        prefs.getString(KEY_QUEUE_JSON, "").orEmpty()
                    }.getOrDefault("")

                    var arr: JSONArray? = null
                    var loadedFromFile = false
                    if (fileRaw.isNotBlank()) {
                        arr = runCatching { JSONArray(fileRaw) }.getOrNull()
                        loadedFromFile = arr != null
                    }
                    if (arr == null && prefRaw.isNotBlank()) {
                        arr = runCatching { JSONArray(prefRaw) }.getOrNull()
                    }
                    if (arr != null) {
                        val canonical = arr.toString()
                        if (!loadedFromFile) {
                            atomicWriteText(file, canonical)
                        } else if (prefRaw.isBlank()) {
                            runCatching { prefs.edit().putString(KEY_QUEUE_JSON, canonical).commit() }
                        }
                    }

                    if (arr != null) {
                        var maxSeenId = idGen.get()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val id = o.optLong("id", -1L)
                            val url = o.optString("url")
                            if (id <= 0L || url.isBlank() || itemsMap.containsKey(id)) continue
                            if (id > maxSeenId) maxSeenId = id

                            val savedName = o.optString("fileName").ifBlank { "file" }
                            val savedMime = o.optString("mimeType").ifBlank { "application/octet-stream" }
                            val rawStatus = o.optString("status")
                            val restoredStatus = when (rawStatus) {
                                DownloadStatus.FAILED.name -> DownloadStatus.FAILED
                                else -> DownloadStatus.PAUSED
                            }
                            val part = partFileFor(appCtx, id)
                            val savedBytes = o.optLong("bytesDownloaded", 0L).coerceAtLeast(0L)
                            val bytesOnDisk = if (part.exists()) part.length() else savedBytes
                            val totalBytes = o.optLong("totalBytes", -1L)

                            requestsMap[id] = EnqueueRequest(
                                id = id,
                                url = url,
                                userAgent = o.optString("userAgent"),
                                contentDisposition = o.optString("contentDisposition"),
                                mimeType = o.optString("reqMimeType"),
                                refererUrl = o.optString("refererUrl"),
                                cookiesHeader = o.optString("cookiesHeader"),
                                allowDomFallback = o.optBoolean("allowDomFallback", true)
                            )
                            itemsMap[id] = DownloadProgressItem(
                                id = id,
                                url = url,
                                fileName = savedName,
                                mimeType = savedMime,
                                category = DownloadFileClassifier.categorize(savedMime, savedName),
                                status = restoredStatus,
                                bytesDownloaded = bytesOnDisk,
                                totalBytes = totalBytes,
                                speedBytesPerSec = 0L,
                                errorMessage = if (restoredStatus == DownloadStatus.FAILED) o.optString("errorMessage") else "",
                                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                                updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis())
                            )
                        }
                        while (true) {
                            val cur = idGen.get()
                            if (cur >= maxSeenId) break
                            if (idGen.compareAndSet(cur, maxSeenId)) break
                        }
                        _downloadsFlow.value = buildSortedSnapshot()
                    }
                } catch (_: Exception) {}
            }
        }

        fun resetForNewSession(context: Context) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            synchronized(historyFileLock) {
                queueRestored = true
                try { File(appCtx.filesDir, HISTORY_FILE_NAME).delete() } catch (_: Exception) {}
                try { File(appCtx.filesDir, "${HISTORY_FILE_NAME}.tmp").delete() } catch (_: Exception) {}
                try { File(appCtx.filesDir, QUEUE_FILE_NAME).delete() } catch (_: Exception) {}
                try { File(appCtx.filesDir, "${QUEUE_FILE_NAME}.tmp").delete() } catch (_: Exception) {}
                try {
                    appCtx.getSharedPreferences(PREF_STORE, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit()
                } catch (_: Exception) {}
                if (!hasActiveDownloads()) {
                    itemsMap.clear()
                    requestsMap.clear()
                    try { File(appCtx.filesDir, "dl_parts").deleteRecursively() } catch (_: Exception) {}
                    _downloadsFlow.value = emptyList()
                } else {
                    val staleIds = itemsMap.values
                        .filter { it.status != DownloadStatus.DOWNLOADING && it.status != DownloadStatus.QUEUED }
                        .map { it.id }
                    for (id in staleIds) {
                        itemsMap.remove(id)
                        requestsMap.remove(id)
                        deletePartFile(appCtx, id)
                    }
                    _downloadsFlow.value = buildSortedSnapshot()
                }
            }
        }

        fun enqueue(
            context: Context,
            url: String,
            userAgent: String,
            contentDisposition: String = "",
            mimeType: String = "",
            refererUrl: String = "",
            cookiesHeader: String = "",
            allowDomFallback: Boolean = true
        ): Long {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            ensureQueueRestored(appCtx)
            val id = idGen.incrementAndGet()
            val (initialName, initialMime) = DownloadFileClassifier.resolveFileNameAndMime(
                url = url,
                contentDisposition = contentDisposition,
                serverMime = mimeType,
                hintMime = mimeType
            )
            val category = DownloadFileClassifier.categorize(initialMime, initialName)
            val now = System.currentTimeMillis()
            val item = DownloadProgressItem(
                id = id,
                url = url,
                fileName = initialName,
                mimeType = initialMime,
                category = category,
                status = DownloadStatus.QUEUED,
                createdAtMs = now,
                updatedAtMs = now
            )
            requestsMap[id] = EnqueueRequest(
                id = id,
                url = url,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                mimeType = mimeType,
                refererUrl = refererUrl,
                cookiesHeader = cookiesHeader,
                allowDomFallback = allowDomFallback
            )
            itemsMap[id] = item
            publishSnapshot()

            startServiceAction(appCtx, ACTION_START, id)
            return id
        }

        fun pause(context: Context, id: Long) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            ensureQueueRestored(appCtx)
            val ctrl = activeWorkers[id]
            if (ctrl != null) {
                ctrl.pauseRequested = true
                try { ctrl.activeConn?.disconnect() } catch (_: Exception) {}
            } else {
                val cur = itemsMap[id] ?: return
                if (cur.status == DownloadStatus.QUEUED || cur.status == DownloadStatus.DOWNLOADING) {
                    itemsMap[id] = cur.copy(
                        status = DownloadStatus.PAUSED,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    publishSnapshot()
                    instance?.updateNotificationsFor(id)
                    instance?.stopForegroundIfIdle()
                }
            }
        }

        fun resume(context: Context, id: Long) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            ensureQueueRestored(appCtx)
            val cur = itemsMap[id] ?: return
            if (cur.status != DownloadStatus.PAUSED && cur.status != DownloadStatus.FAILED) return
            if (!requestsMap.containsKey(id)) return
            itemsMap[id] = cur.copy(
                status = DownloadStatus.QUEUED,
                errorMessage = "",
                speedBytesPerSec = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
            publishSnapshot()
            startServiceAction(appCtx, ACTION_START, id)
        }

        fun retry(context: Context, id: Long) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            ensureQueueRestored(appCtx)
            val cur = itemsMap[id] ?: return
            if (!requestsMap.containsKey(id)) return
            if (cur.status == DownloadStatus.DOWNLOADING || cur.status == DownloadStatus.QUEUED) return
            itemsMap[id] = cur.copy(
                status = DownloadStatus.QUEUED,
                errorMessage = "",
                speedBytesPerSec = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
            publishSnapshot()
            startServiceAction(appCtx, ACTION_START, id)
        }

        fun cancel(context: Context, id: Long) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            ensureQueueRestored(appCtx)
            val ctrl = activeWorkers[id]
            if (ctrl != null) {
                ctrl.cancelRequested = true
                try { ctrl.activeConn?.disconnect() } catch (_: Exception) {}
            }
            deletePartFile(appCtx, id)
            val cur = itemsMap[id]
            if (cur != null) {
                itemsMap[id] = cur.copy(
                    status = DownloadStatus.CANCELLED,
                    speedBytesPerSec = 0L,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            requestsMap.remove(id)
            publishSnapshot()
            try {
                appCtx.getSystemService(NotificationManager::class.java)?.cancel(notifIdFor(id))
            } catch (_: Exception) {}
            instance?.stopForegroundIfIdle()
        }

        fun clearFinished() {
            val toRemove = itemsMap.values.filter {
                it.status == DownloadStatus.COMPLETED ||
                    it.status == DownloadStatus.CANCELLED ||
                    it.status == DownloadStatus.FAILED
            }.map { it.id }
            for (id in toRemove) {
                itemsMap.remove(id)
                requestsMap.remove(id)
            }
            publishSnapshot()
        }

        fun notifyExternalCompleted(
            context: Context,
            fileName: String,
            mimeType: String,
            uri: Uri?,
            filePath: String?,
            sizeBytes: Long
        ) {
            val appCtx = context.applicationContext
            ensureChannels(appCtx)
            val id = idGen.incrementAndGet()
            val cleanMime = mimeType.ifBlank {
                DownloadFileClassifier.mimeFromExtension(fileName).ifEmpty { "application/octet-stream" }
            }
            val sizeText = DownloadFileClassifier.formatBytes(sizeBytes)
            val openIntent = buildOpenFilePendingIntent(
                appCtx,
                id,
                fileName,
                cleanMime,
                uri?.toString().orEmpty(),
                filePath.orEmpty()
            )
            val builder = Notification.Builder(appCtx, CHANNEL_COMPLETE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(fileName)
                .setContentText(if (sizeText.isNotEmpty()) "Download complete • $sizeText" else "Download complete")
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .setOngoing(false)
            try {
                appCtx.getSystemService(NotificationManager::class.java)?.notify(notifIdFor(id), builder.build())
            } catch (_: Exception) {}
        }

        private fun startServiceAction(context: Context, action: String, id: Long) {
            val intent = Intent(context, UniversalDownloadService::class.java).apply {
                this.action = action
                putExtra(EXTRA_DOWNLOAD_ID, id)
            }
            try {
                context.startForegroundService(intent)
            } catch (_: Exception) {
                try { context.startService(intent) } catch (_: Exception) {}
            }
        }

        private fun publishSnapshot(persistQueue: Boolean = true) {
            _downloadsFlow.value = buildSortedSnapshot()
            if (persistQueue) {
                persistQueueSnapshot(appContextRef)
            }
        }

        private fun notifIdFor(downloadId: Long): Int = 6200 + ((downloadId and 0x7FFFFFFFL) % 500L).toInt()

        private fun partFileFor(context: Context, id: Long): File {
            val dir = File(context.filesDir, "dl_parts")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, "dl_$id.part")
        }

        private fun deletePartFile(context: Context, id: Long) {
            try { partFileFor(context, id).delete() } catch (_: Exception) {}
        }

        private fun ensureChannels(context: Context) {
            val mgr = context.getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(CHANNEL_PROGRESS) == null) {
                val progressChannel = NotificationChannel(
                    CHANNEL_PROGRESS,
                    "Active Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live download progress in the background"
                    setShowBadge(false)
                }
                mgr.createNotificationChannel(progressChannel)
            }
            if (mgr.getNotificationChannel(CHANNEL_COMPLETE) == null) {
                val completeChannel = NotificationChannel(
                    CHANNEL_COMPLETE,
                    "Completed Downloads",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when background downloads finish or fail"
                }
                mgr.createNotificationChannel(completeChannel)
            }
        }

        private fun buildOpenDownloadsPendingIntent(context: Context, reqCode: Int): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_DOWNLOADS
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return PendingIntent.getActivity(
                context,
                reqCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildOpenFilePendingIntent(
            context: Context,
            id: Long,
            fileName: String,
            mimeType: String,
            uriString: String,
            filePath: String
        ): PendingIntent {
            val reqCode = 7000 + ((id and 0x7FFFFFFFL) % 1000L).toInt()
            val resolvedUri: Uri? = when {
                uriString.startsWith("content://") -> runCatching { Uri.parse(uriString) }.getOrNull()
                filePath.isNotBlank() -> {
                    val f = File(filePath)
                    if (f.exists()) {
                        runCatching {
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                        }.getOrNull()
                    } else null
                }
                else -> null
            }
            if (resolvedUri != null) {
                val effectiveMime = mimeType.ifBlank {
                    DownloadFileClassifier.mimeFromExtension(fileName).ifEmpty { "*/*" }
                }
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(resolvedUri, effectiveMime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                return PendingIntent.getActivity(
                    context,
                    reqCode,
                    viewIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            return buildOpenDownloadsPendingIntent(context, reqCode)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        appContextRef = applicationContext
        ensureQueueRestored(this)
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        promoteToForeground()

        val action = intent?.action
        val targetId = intent?.getLongExtra(EXTRA_DOWNLOAD_ID, -1L) ?: -1L
        when (action) {
            ACTION_PAUSE -> if (targetId > 0L) pause(this, targetId)
            ACTION_RESUME -> if (targetId > 0L) resume(this, targetId)
            ACTION_RETRY -> if (targetId > 0L) retry(this, targetId)
            ACTION_CANCEL -> if (targetId > 0L) cancel(this, targetId)
        }

        dispatchQueuedTasks()
        stopForegroundIfIdle()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        persistQueueSnapshot(this)
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun promoteToForeground() {
        try {
            val notif = buildSummaryNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    SUMMARY_NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(SUMMARY_NOTIF_ID, notif)
            }
        } catch (_: Exception) {}
    }

    private fun buildSummaryNotification(): Notification {
        val active = itemsMap.values.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        val count = active.size
        val title = if (count <= 1) {
            active.firstOrNull()?.fileName ?: "Pulse Download Manager"
        } else {
            "Downloading $count files"
        }
        val avgPct = if (active.isNotEmpty() && active.all { it.progressPercent >= 0 }) {
            active.sumOf { it.progressPercent } / active.size
        } else -1
        val text = when {
            count == 0 -> "Preparing downloads..."
            count == 1 -> {
                val item = active.first()
                buildProgressSubtitle(item)
            }
            avgPct >= 0 -> "$avgPct% total progress"
            else -> "Downloading in background"
        }
        return Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(buildOpenDownloadsPendingIntent(this, 6101))
            .build()
    }

    private fun updateSummaryNotification() {
        if (!hasActiveDownloads()) return
        try {
            getSystemService(NotificationManager::class.java)
                ?.notify(SUMMARY_NOTIF_ID, buildSummaryNotification())
        } catch (_: Exception) {}
    }

    private fun stopForegroundIfIdle() {
        if (!hasActiveDownloads() && activeWorkers.isEmpty()) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {}
            try {
                getSystemService(NotificationManager::class.java)?.cancel(SUMMARY_NOTIF_ID)
            } catch (_: Exception) {}
            stopSelf()
        }
    }

    private fun dispatchQueuedTasks() {
        val queued = itemsMap.values
            .filter { it.status == DownloadStatus.QUEUED && !activeWorkers.containsKey(it.id) }
            .sortedBy { it.createdAtMs }
        for (item in queued) {
            val req = requestsMap[item.id] ?: continue
            val ctrl = WorkerControl()
            if (activeWorkers.putIfAbsent(item.id, ctrl) == null) {
                downloadExecutor.execute {
                    runDownloadWorker(req, ctrl)
                }
            }
        }
    }

    private fun serviceActionIntent(action: String, id: Long, reqCodeOffset: Int): PendingIntent {
        val i = Intent(this, UniversalDownloadService::class.java).apply {
            this.action = action
            putExtra(EXTRA_DOWNLOAD_ID, id)
        }
        val reqCode = 8000 + (((id and 0x7FFFFFFFL) % 400L).toInt() * 4) + reqCodeOffset
        return PendingIntent.getService(
            this,
            reqCode,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildProgressSubtitle(item: DownloadProgressItem): String {
        val parts = mutableListOf<String>()
        parts.add(item.category.label)
        if (item.progressPercent >= 0) parts.add("${item.progressPercent}%")
        val downloadedStr = DownloadFileClassifier.formatBytes(item.bytesDownloaded)
        if (item.totalBytes > 0L) {
            parts.add("$downloadedStr / ${DownloadFileClassifier.formatBytes(item.totalBytes)}")
        } else if (downloadedStr.isNotEmpty()) {
            parts.add(downloadedStr)
        }
        val speedStr = DownloadFileClassifier.formatSpeed(item.speedBytesPerSec)
        if (speedStr.isNotEmpty()) parts.add(speedStr)
        val etaStr = DownloadFileClassifier.formatEta(
            item.bytesDownloaded,
            item.totalBytes,
            item.speedBytesPerSec
        )
        if (etaStr.isNotEmpty()) parts.add(etaStr)
        return parts.joinToString(" • ")
    }

    private fun updateNotificationsFor(id: Long) {
        val item = itemsMap[id] ?: return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val notifId = notifIdFor(id)
        val openListPi = buildOpenDownloadsPendingIntent(this, notifId)

        when (item.status) {
            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> {
                val pausePi = serviceActionIntent(ACTION_PAUSE, id, 0)
                val cancelPi = serviceActionIntent(ACTION_CANCEL, id, 1)
                val pct = item.progressPercent
                val b = Notification.Builder(this, CHANNEL_PROGRESS)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(item.fileName)
                    .setContentText(
                        if (item.status == DownloadStatus.QUEUED) "Queued • ${item.category.label}"
                        else buildProgressSubtitle(item)
                    )
                    .setProgress(100, pct.coerceAtLeast(0), pct < 0)
                    .setGroup(GROUP_KEY)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .setContentIntent(openListPi)
                    .addAction(
                        Notification.Action.Builder(
                            null as android.graphics.drawable.Icon?,
                            "Pause",
                            pausePi
                        ).build()
                    )
                    .addAction(
                        Notification.Action.Builder(
                            null as android.graphics.drawable.Icon?,
                            "Cancel",
                            cancelPi
                        ).build()
                    )
                mgr.notify(notifId, b.build())
                updateSummaryNotification()
            }

            DownloadStatus.PAUSED -> {
                val resumePi = serviceActionIntent(ACTION_RESUME, id, 2)
                val cancelPi = serviceActionIntent(ACTION_CANCEL, id, 1)
                val pct = item.progressPercent.coerceAtLeast(0)
                val sizeInfo = if (item.totalBytes > 0L) {
                    "${DownloadFileClassifier.formatBytes(item.bytesDownloaded)} / ${DownloadFileClassifier.formatBytes(item.totalBytes)}"
                } else {
                    DownloadFileClassifier.formatBytes(item.bytesDownloaded)
                }
                val b = Notification.Builder(this, CHANNEL_PROGRESS)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("${item.fileName} (Paused)")
                    .setContentText(if (sizeInfo.isNotEmpty()) "Paused • $sizeInfo" else "Paused")
                    .setProgress(100, pct, false)
                    .setOnlyAlertOnce(true)
                    .setOngoing(false)
                    .setContentIntent(openListPi)
                    .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Resume", resumePi).build())
                    .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Cancel", cancelPi).build())
                mgr.notify(notifId, b.build())
            }

            DownloadStatus.COMPLETED -> {
                val sizeStr = DownloadFileClassifier.formatBytes(item.bytesDownloaded)
                val openFilePi = buildOpenFilePendingIntent(
                    this,
                    id,
                    item.fileName,
                    item.mimeType,
                    item.savedUriString,
                    item.savedFilePath
                )
                val b = Notification.Builder(this, CHANNEL_COMPLETE)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(item.fileName)
                    .setContentText(
                        if (sizeStr.isNotEmpty()) "${item.category.label} complete • $sizeStr"
                        else "${item.category.label} download complete"
                    )
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .setContentIntent(openFilePi)
                mgr.notify(notifId, b.build())
            }

            DownloadStatus.FAILED -> {
                val retryPi = serviceActionIntent(ACTION_RETRY, id, 3)
                val cancelPi = serviceActionIntent(ACTION_CANCEL, id, 1)
                val err = item.errorMessage.ifBlank { "Download interrupted" }
                val b = Notification.Builder(this, CHANNEL_COMPLETE)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("Failed: ${item.fileName}")
                    .setContentText(err)
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .setContentIntent(openListPi)
                    .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Retry", retryPi).build())
                    .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Dismiss", cancelPi).build())
                mgr.notify(notifId, b.build())
            }

            DownloadStatus.CANCELLED -> {
                mgr.cancel(notifId)
            }
        }
    }

    private data class Strategy(
        val referer: String?,
        val cookie: String?,
        val secFetchMode: String,
        val secFetchDest: String,
        val secFetchSite: String?,
        val acceptHeader: String
    )

    private fun buildStrategies(req: EnqueueRequest): List<Strategy> {
        val cookieMgr = runCatching { CookieManager.getInstance() }.getOrNull()
        val urlCookies = runCatching { cookieMgr?.getCookie(req.url) }.getOrNull()
        val mergedCookie = req.cookiesHeader.ifBlank { urlCookies.orEmpty() }.ifBlank { null }
        val ref = req.refererUrl.ifBlank { req.url }
        val isVideoHint = req.mimeType.startsWith("video/") ||
            req.url.contains(".mp4", ignoreCase = true) ||
            req.url.contains(".webm", ignoreCase = true)
        val isMediaHint = isVideoHint || req.mimeType.startsWith("image/") || req.mimeType.startsWith("audio/")

        return listOf(
            Strategy(
                referer = ref,
                cookie = mergedCookie,
                secFetchMode = "navigate",
                secFetchDest = "document",
                secFetchSite = null,
                acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
            ),
            Strategy(
                referer = ref,
                cookie = mergedCookie,
                secFetchMode = "no-cors",
                secFetchDest = if (isVideoHint) "video" else if (isMediaHint) "image" else "document",
                secFetchSite = null,
                acceptHeader = "*/*"
            ),
            Strategy(
                referer = "https://gemini.google.com/",
                cookie = mergedCookie,
                secFetchMode = "no-cors",
                secFetchDest = if (isVideoHint) "video" else "image",
                secFetchSite = "cross-site",
                acceptHeader = "*/*"
            ),
            Strategy(
                referer = null,
                cookie = mergedCookie,
                secFetchMode = "navigate",
                secFetchDest = "document",
                secFetchSite = "none",
                acceptHeader = "*/*"
            ),
            Strategy(
                referer = null,
                cookie = urlCookies?.ifBlank { null },
                secFetchMode = "navigate",
                secFetchDest = "document",
                secFetchSite = "none",
                acceptHeader = "*/*"
            ),
            Strategy(
                referer = null,
                cookie = null,
                secFetchMode = "navigate",
                secFetchDest = "document",
                secFetchSite = "none",
                acceptHeader = "*/*"
            )
        )
    }

    private fun openConfiguredConnection(
        targetUrl: String,
        ua: String,
        strat: Strategy,
        rangeStart: Long
    ): HttpURLConnection {
        return (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", ua)
            val targetHost = runCatching { URI(targetUrl).host?.lowercase() ?: "" }.getOrDefault("")
            val refHost = runCatching {
                if (!strat.referer.isNullOrEmpty()) URI(strat.referer).host?.lowercase() ?: "" else ""
            }.getOrDefault("")
            val isGoogleDomain = targetHost.endsWith(".google.com") ||
                targetHost.endsWith(".googleapis.com") ||
                targetHost.endsWith(".googleusercontent.com")

            if (!isGoogleDomain) {
                setRequestProperty("X-Requested-With", packageName)
            }
            setRequestProperty("Accept", strat.acceptHeader)
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty(
                "Sec-Ch-Ua",
                if (isGoogleDomain) "\"Chromium\";v=\"130\", \"Google Chrome\";v=\"130\", \"Not?A_Brand\";v=\"99\""
                else "\"Android WebView\";v=\"130\", \"Chromium\";v=\"130\", \"Not?A_Brand\";v=\"99\""
            )
            setRequestProperty("Sec-Ch-Ua-Mobile", "?1")
            setRequestProperty("Sec-Ch-Ua-Platform", "\"Android\"")
            setRequestProperty("Upgrade-Insecure-Requests", "1")

            val computedSite = strat.secFetchSite ?: when {
                strat.referer.isNullOrEmpty() -> "none"
                targetHost.isNotEmpty() && targetHost == refHost -> "same-origin"
                targetHost.endsWith(".google.com") && refHost.endsWith(".google.com") -> "same-site"
                else -> "cross-site"
            }
            setRequestProperty("Sec-Fetch-Site", computedSite)
            setRequestProperty("Sec-Fetch-Mode", strat.secFetchMode)
            setRequestProperty("Sec-Fetch-Dest", strat.secFetchDest)
            if (strat.secFetchMode == "navigate") {
                setRequestProperty("Sec-Fetch-User", "?1")
            }
            if (!strat.cookie.isNullOrEmpty()) {
                setRequestProperty("Cookie", strat.cookie)
            }
            if (!strat.referer.isNullOrEmpty()) {
                setRequestProperty("Referer", strat.referer)
                val origin = runCatching {
                    val u = URI(strat.referer)
                    "${u.scheme}://${u.host}"
                }.getOrNull()
                if (!origin.isNullOrEmpty()) {
                    setRequestProperty("Origin", origin)
                }
            }
            if (rangeStart > 0L) {
                setRequestProperty("Range", "bytes=$rangeStart-")
            }
        }
    }

    private fun runDownloadWorker(req: EnqueueRequest, ctrl: WorkerControl) {
        val partFile = partFileFor(this, req.id)
        try {
            val existingOffset = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
            val currentItem = itemsMap[req.id] ?: return
            itemsMap[req.id] = currentItem.copy(
                status = DownloadStatus.DOWNLOADING,
                bytesDownloaded = existingOffset,
                updatedAtMs = System.currentTimeMillis()
            )
            publishSnapshot()
            updateNotificationsFor(req.id)

            val strategies = buildStrategies(req)
            var lastCode = 0
            var lastErr = ""
            var handled = false

            for (strat in strategies) {
                if (ctrl.pauseRequested || ctrl.cancelRequested) break
                var rangeOffset = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
                var conn: HttpURLConnection? = null
                try {
                    var currentUrl = req.url
                    var redirects = 0
                    while (redirects < 6) {
                        if (ctrl.pauseRequested || ctrl.cancelRequested) break
                        conn = openConfiguredConnection(currentUrl, req.userAgent, strat, rangeOffset)
                        ctrl.activeConn = conn
                        val code = conn.responseCode
                        if (code in 300..399) {
                            val loc = conn.getHeaderField("Location")
                            conn.disconnect()
                            ctrl.activeConn = null
                            if (!loc.isNullOrEmpty()) {
                                currentUrl = if (loc.startsWith("http")) loc else URL(URL(currentUrl), loc).toString()
                                redirects++
                                continue
                            }
                        }
                        if (code == 416 && rangeOffset > 0L) {
                            conn.disconnect()
                            ctrl.activeConn = null
                            partFile.delete()
                            rangeOffset = 0L
                            conn = openConfiguredConnection(currentUrl, req.userAgent, strat, 0L)
                            ctrl.activeConn = conn
                        }
                        break
                    }

                    if (ctrl.pauseRequested || ctrl.cancelRequested) {
                        conn?.disconnect()
                        break
                    }

                    val activeConn = conn ?: continue
                    val code = activeConn.responseCode
                    lastCode = code

                    if (code !in 200..299) {
                        lastErr = "HTTP $code"
                        activeConn.disconnect()
                        ctrl.activeConn = null
                        continue
                    }

                    val isPartial = (code == HttpURLConnection.HTTP_PARTIAL && rangeOffset > 0L)
                    if (!isPartial && rangeOffset > 0L) {
                        // Server ignored Range header and sent full file from 0
                        rangeOffset = 0L
                    }

                    val contentLength = activeConn.contentLengthLong
                    val totalBytes = when {
                        isPartial -> parseContentRangeTotal(activeConn.getHeaderField("Content-Range"))
                            ?: if (contentLength > 0L) rangeOffset + contentLength else -1L
                        contentLength > 0L -> contentLength
                        else -> -1L
                    }
                    val serverCd = activeConn.getHeaderField("Content-Disposition") ?: req.contentDisposition
                    val serverMime = activeConn.contentType

                    val (resolvedInitialName, resolvedInitialMime) = DownloadFileClassifier.resolveFileNameAndMime(
                        url = currentUrl,
                        contentDisposition = serverCd,
                        serverMime = serverMime,
                        hintMime = req.mimeType
                    )
                    val initialCat = DownloadFileClassifier.categorize(resolvedInitialMime, resolvedInitialName)
                    itemsMap[req.id]?.let { prev ->
                        itemsMap[req.id] = prev.copy(
                            fileName = resolvedInitialName,
                            mimeType = resolvedInitialMime,
                            category = initialCat,
                            totalBytes = totalBytes,
                            bytesDownloaded = rangeOffset,
                            updatedAtMs = System.currentTimeMillis()
                        )
                        publishSnapshot()
                        updateNotificationsFor(req.id)
                    }

                    var bytesWrittenTotal = rangeOffset
                    var windowStartMs = SystemClock.elapsedRealtime()
                    var windowBytes = 0L
                    var lastNotifyMs = windowStartMs
                    var currentSpeed = 0L

                    FileOutputStream(partFile, isPartial).use { out ->
                        val buf = ByteArray(65536)
                        val input = activeConn.inputStream
                        while (true) {
                            if (ctrl.pauseRequested || ctrl.cancelRequested) break
                            val read = input.read(buf)
                            if (read == -1) break
                            out.write(buf, 0, read)
                            bytesWrittenTotal += read
                            windowBytes += read

                            val nowElapsed = SystemClock.elapsedRealtime()
                            val elapsedWin = nowElapsed - windowStartMs
                            if (elapsedWin >= 500L) {
                                currentSpeed = (windowBytes * 1000L) / elapsedWin.coerceAtLeast(1L)
                                windowStartMs = nowElapsed
                                windowBytes = 0L
                            }
                            if (nowElapsed - lastNotifyMs >= 400L) {
                                lastNotifyMs = nowElapsed
                                itemsMap[req.id]?.let { cur ->
                                    itemsMap[req.id] = cur.copy(
                                        bytesDownloaded = bytesWrittenTotal,
                                        totalBytes = if (totalBytes > 0L) totalBytes else cur.totalBytes,
                                        speedBytesPerSec = currentSpeed,
                                        updatedAtMs = System.currentTimeMillis()
                                    )
                                }
                                publishSnapshot(persistQueue = false)
                                updateNotificationsFor(req.id)
                            }
                        }
                        out.flush()
                    }

                    activeConn.disconnect()
                    ctrl.activeConn = null

                    if (ctrl.cancelRequested) {
                        deletePartFile(this, req.id)
                        handled = true
                        break
                    }
                    if (ctrl.pauseRequested) {
                        itemsMap[req.id]?.let { cur ->
                            itemsMap[req.id] = cur.copy(
                                status = DownloadStatus.PAUSED,
                                bytesDownloaded = partFile.length(),
                                speedBytesPerSec = 0L,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        }
                        publishSnapshot()
                        updateNotificationsFor(req.id)
                        handled = true
                        break
                    }

                    if (partFile.exists() && partFile.length() > 0L) {
                        val sniffBuffer = ByteArray(128)
                        var sniffLen = 0
                        runCatching {
                            partFile.inputStream().use { ins ->
                                while (sniffLen < 128) {
                                    val r = ins.read(sniffBuffer, sniffLen, 128 - sniffLen)
                                    if (r <= 0) break
                                    sniffLen += r
                                }
                            }
                        }
                        val (sniffedMime, sniffedExt) = DownloadFileClassifier.sniffMagicBytes(sniffBuffer, sniffLen)
                        val explicitlyHtml = req.mimeType.contains("html", ignoreCase = true) ||
                            req.url.substringBefore('?').lowercase().endsWith(".html") ||
                            req.url.substringBefore('?').lowercase().endsWith(".htm") ||
                            (serverCd.contains(".htm", ignoreCase = true))

                        if (sniffedMime == "text/html" && !explicitlyHtml) {
                            deletePartFile(this, req.id)
                            markFailed(req.id, "Site returned a web page instead of the file")
                            handled = true
                            break
                        }

                        val (finalName, finalMime) = DownloadFileClassifier.resolveFileNameAndMime(
                            url = currentUrl,
                            contentDisposition = serverCd,
                            serverMime = serverMime,
                            hintMime = req.mimeType,
                            sniffedMime = sniffedMime,
                            sniffedExt = sniffedExt
                        )
                        val finalSize = partFile.length()
                        val published = publishPartFile(partFile, finalName, finalMime)
                        if (published != null) {
                            val savedUri = published.first
                            val savedPath = published.second
                            appendDownloadHistory(
                                fileName = finalName,
                                mimeType = finalMime,
                                uri = savedUri,
                                filePath = savedPath,
                                sizeBytes = finalSize
                            )
                            val cat = DownloadFileClassifier.categorize(finalMime, finalName)
                            itemsMap[req.id]?.let { cur ->
                                itemsMap[req.id] = cur.copy(
                                    fileName = finalName,
                                    mimeType = finalMime,
                                    category = cat,
                                    status = DownloadStatus.COMPLETED,
                                    bytesDownloaded = finalSize,
                                    totalBytes = finalSize,
                                    speedBytesPerSec = 0L,
                                    savedUriString = savedUri?.toString().orEmpty(),
                                    savedFilePath = savedPath.orEmpty(),
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            }
                            publishSnapshot()
                            updateNotificationsFor(req.id)
                            MainActivity.instance?.onServiceDownloadCompleted(finalName, finalMime, savedUri, savedPath)
                            handled = true
                            break
                        } else {
                            lastErr = "Could not save file to Downloads"
                        }
                    } else {
                        lastErr = "Empty response received"
                    }
                } catch (e: Exception) {
                    if (ctrl.cancelRequested) {
                        deletePartFile(this, req.id)
                        handled = true
                        break
                    }
                    if (ctrl.pauseRequested) {
                        itemsMap[req.id]?.let { cur ->
                            itemsMap[req.id] = cur.copy(
                                status = DownloadStatus.PAUSED,
                                bytesDownloaded = if (partFile.exists()) partFile.length() else cur.bytesDownloaded,
                                speedBytesPerSec = 0L,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        }
                        publishSnapshot()
                        updateNotificationsFor(req.id)
                        handled = true
                        break
                    }
                    lastErr = e.message ?: "Connection failed"
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                    ctrl.activeConn = null
                }
            }

            if (!handled) {
                if (ctrl.cancelRequested) {
                    deletePartFile(this, req.id)
                } else if (ctrl.pauseRequested) {
                    itemsMap[req.id]?.let { cur ->
                        itemsMap[req.id] = cur.copy(
                            status = DownloadStatus.PAUSED,
                            bytesDownloaded = if (partFile.exists()) partFile.length() else cur.bytesDownloaded,
                            speedBytesPerSec = 0L,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    publishSnapshot()
                    updateNotificationsFor(req.id)
                } else if (req.allowDomFallback && (lastCode == 401 || lastCode == 403 || lastCode == 0) &&
                    MainActivity.instance != null
                ) {
                    deletePartFile(this, req.id)
                    itemsMap.remove(req.id)
                    requestsMap.remove(req.id)
                    publishSnapshot()
                    try {
                        getSystemService(NotificationManager::class.java)?.cancel(notifIdFor(req.id))
                    } catch (_: Exception) {}
                    MainActivity.instance?.tryDomFallbackFromService(req.url)
                } else {
                    val detail = if (lastCode > 0) "Error $lastCode" else lastErr.ifBlank { "Download failed" }
                    markFailed(req.id, detail)
                }
            }
        } finally {
            activeWorkers.remove(req.id)
            dispatchQueuedTasks()
            stopForegroundIfIdle()
        }
    }

    private fun markFailed(id: Long, message: String) {
        itemsMap[id]?.let { cur ->
            itemsMap[id] = cur.copy(
                status = DownloadStatus.FAILED,
                speedBytesPerSec = 0L,
                errorMessage = message,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        publishSnapshot()
        updateNotificationsFor(id)
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.substringAfter('/', "").trim()
        return slash.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun ensureUniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (candidate.exists() && index < 500) {
            candidate = File(dir, "$stem ($index)$ext")
            index++
        }
        return candidate
    }

    private fun publishPartFile(part: File, fileName: String, mime: String): Pair<Uri?, String?>? {
        val safeMime = mime.ifBlank { "application/octet-stream" }
        try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val target = ensureUniqueFile(dir, fileName)
            part.copyTo(target, overwrite = true)
            part.delete()
            MediaScannerConnection.scanFile(this, arrayOf(target.absolutePath), arrayOf(safeMime), null)
            val fpUri = runCatching {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", target)
            }.getOrNull()
            return Pair(fpUri, target.absolutePath)
        } catch (_: Exception) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, safeMime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                contentResolver.openOutputStream(uri)?.use { out ->
                    part.inputStream().use { it.copyTo(out) }
                } ?: return null
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                contentResolver.update(uri, doneValues, null, null)
                part.delete()
                return Pair(uri, null)
            } catch (_: Exception) {
                return null
            }
        }
        return null
    }

    private fun appendDownloadHistory(
        fileName: String,
        mimeType: String,
        uri: Uri?,
        filePath: String?,
        sizeBytes: Long
    ) {
        recordCompletedHistory(
            context = this,
            fileName = fileName,
            mimeType = mimeType,
            uri = uri,
            filePath = filePath,
            sizeBytes = sizeBytes,
            dmId = -1L
        )
    }
}
