package com.example.remote

import com.example.crypto.E2eeCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class RemoteControlServer(
    val authToken: String,
    val e2eeKey: ByteArray = E2eeCipher.randomBytes(E2eeCipher.KEY_SIZE),
    private val onClipboardFromPc: (String) -> Unit,
    private val onClientActivity: () -> Unit
) {

    companion object {
        private const val E2EE_PREFIX = "E1:"
        private const val MOVE_BATCH_INTERVAL_MS = 10L // ~100 Hz smooth batching
        private val TCP_AAD = "pb-remote-tcp".toByteArray(StandardCharsets.UTF_8)
        private val UDP_AAD = "pb-remote-udp".toByteArray(StandardCharsets.UTF_8)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val udpConfirmed = AtomicBoolean(false)
    private val leftButtonHeld = AtomicBoolean(false)
    private val udpSeq = AtomicInteger(0)

    private val moveLock = Any()
    private var pendingDx = 0
    private var pendingDy = 0
    private val moveFlushScheduled = AtomicBoolean(false)

    private var tcpServerSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var acceptThread: Thread? = null
    private var udpReceiveThread: Thread? = null
    private var clientExecutor: ExecutorService? = null
    private var udpExecutor: ExecutorService? = null
    private var tcpWriteExecutor: ExecutorService? = null
    private var moveScheduler: ScheduledExecutorService? = null
    private var pingJob: Job? = null

    @Volatile
    private var activeClientSocket: Socket? = null

    @Volatile
    private var activeClientWriter: BufferedWriter? = null

    @Volatile
    private var clientAddress: InetAddress? = null

    @Volatile
    private var clientUdpPort: Int = 0

    private val _state = MutableStateFlow(RemoteSessionState())
    val state: StateFlow<RemoteSessionState> = _state.asStateFlow()

    var tcpPort: Int = 0
        private set

    var udpPort: Int = 0
        private set

    fun start(preferredTcpPort: Int = 8766): Pair<Int, Int> {
        if (running.get()) return tcpPort to udpPort

        val bindAddr = InetAddress.getByName("0.0.0.0")
        val ss = try {
            ServerSocket(preferredTcpPort, 8, bindAddr)
        } catch (_: Throwable) {
            ServerSocket(0, 8, bindAddr)
        }
        val ds = try {
            DatagramSocket(ss.localPort + 1, bindAddr)
        } catch (_: Throwable) {
            DatagramSocket(0, bindAddr)
        }

        tcpServerSocket = ss
        udpSocket = ds
        tcpPort = ss.localPort
        udpPort = ds.localPort
        running.set(true)

        clientExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "PulseBeam-RemoteClient").apply { isDaemon = true }
        }
        udpExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "PulseBeam-RemoteUdp").apply { isDaemon = true }
        }
        tcpWriteExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "PulseBeam-RemoteTcpWrite").apply { isDaemon = true }
        }
        moveScheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "PulseBeam-MoveBatcher").apply { isDaemon = true }
        }

        _state.update {
            it.copy(
                status = RemoteClientStatus.WAITING_FOR_PC,
                pcHostAddress = null,
                pcName = null,
                rttLatencyMs = null,
                leftButtonHeld = false,
                activeWindow = ActiveWindowContext(),
                explorerSelection = ExplorerSelectionState(),
                pcFileBrowser = PcFileBrowserState(),
                lastStatusNote = "Ready for Windows E2EE companion"
            )
        }

        acceptThread = Thread({
            while (running.get() && !ss.isClosed) {
                try {
                    val socket = ss.accept()
                    socket.tcpNoDelay = true
                    socket.soTimeout = 0
                    clientExecutor?.execute { handlePcClient(socket) }
                } catch (_: Throwable) {
                    if (!running.get()) break
                }
            }
        }, "PulseBeam-RemoteAccept").apply {
            isDaemon = true
            start()
        }

        udpReceiveThread = Thread({
            val buf = ByteArray(512)
            val pkt = DatagramPacket(buf, buf.size)
            while (running.get() && !ds.isClosed) {
                try {
                    ds.receive(pkt)
                    val data = pkt.data.copyOf(pkt.length)
                    val plain = runCatching {
                        E2eeCipher.decrypt(e2eeKey, data, aad = UDP_AAD, nonceIncluded = true)
                    }.getOrNull() ?: continue
                    val msg = String(plain, StandardCharsets.US_ASCII).trim()
                    if (msg.startsWith("H")) {
                        udpConfirmed.set(true)
                        if (clientAddress == pkt.address && pkt.port > 0) {
                            clientUdpPort = pkt.port
                        }
                    }
                } catch (_: Throwable) {
                    if (!running.get()) break
                }
            }
        }, "PulseBeam-RemoteUdpRecv").apply {
            isDaemon = true
            start()
        }

        return tcpPort to udpPort
    }

    fun stop() {
        running.set(false)
        udpConfirmed.set(false)
        leftButtonHeld.set(false)
        clearPendingMoves()
        pingJob?.cancel()
        pingJob = null
        runCatching { activeClientSocket?.close() }
        activeClientSocket = null
        activeClientWriter = null
        clientAddress = null
        clientUdpPort = 0
        runCatching { tcpServerSocket?.close() }
        tcpServerSocket = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        udpReceiveThread = null
        moveScheduler?.shutdownNow()
        moveScheduler = null
        clientExecutor?.shutdownNow()
        clientExecutor = null
        udpExecutor?.shutdownNow()
        udpExecutor = null
        tcpWriteExecutor?.shutdownNow()
        tcpWriteExecutor = null
        _state.update {
            it.copy(
                status = RemoteClientStatus.DISCONNECTED,
                pcHostAddress = null,
                pcName = null,
                rttLatencyMs = null,
                pcTypingFocusDetected = false,
                leftButtonHeld = false,
                activeWindow = ActiveWindowContext(),
                explorerSelection = ExplorerSelectionState(),
                pcFileBrowser = PcFileBrowserState(),
                apps = defaultRemoteApps()
            )
        }
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    private fun clearPendingMoves() {
        synchronized(moveLock) {
            pendingDx = 0
            pendingDy = 0
        }
        moveFlushScheduled.set(false)
    }

    private fun flushPendingMoves() {
        val dx: Int
        val dy: Int
        synchronized(moveLock) {
            dx = pendingDx
            dy = pendingDy
            pendingDx = 0
            pendingDy = 0
        }
        moveFlushScheduled.set(false)
        if (dx == 0 && dy == 0) return

        // While left button is held (text selection or drag & move), send moves over TCP
        // so Windows always processes them strictly between left_down and left_up.
        if (udpConfirmed.get() && !leftButtonHeld.get()) {
            val seq = udpSeq.incrementAndGet()
            sendUdpPacket("M $seq $dx $dy\n")
        } else {
            sendTcpJson(JSONObject().put("t", "move").put("dx", dx).put("dy", dy))
        }
    }

    private fun decryptTcpLine(rawLine: String): String? {
        if (!rawLine.startsWith(E2EE_PREFIX)) return null
        val b64 = rawLine.substring(E2EE_PREFIX.length)
        return runCatching {
            val plain = E2eeCipher.decryptFromBase64(e2eeKey, b64, aad = TCP_AAD)
            String(plain, StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun encryptTcpLine(json: JSONObject): String {
        val enc = E2eeCipher.encryptToBase64(
            key = e2eeKey,
            plaintext = json.toString().toByteArray(StandardCharsets.UTF_8),
            aad = TCP_AAD
        )
        return "$E2EE_PREFIX$enc\n"
    }

    private fun handlePcClient(socket: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))

            val rawAuthLine = reader.readLine() ?: run {
                socket.close()
                return
            }
            val authPlain = decryptTcpLine(rawAuthLine) ?: run {
                socket.close()
                return
            }
            val authObj = JSONObject(authPlain)
            val token = authObj.optString("token")
            if (authObj.optString("t") != "auth" || token != authToken) {
                writer.write(encryptTcpLine(JSONObject().put("ok", false).put("error", "Invalid token")))
                writer.flush()
                socket.close()
                return
            }

            val pcUdpPort = authObj.optInt("udpPort", 0)
            val pcName = authObj.optString("pcName", "Windows PC").ifBlank { "Windows PC" }

            runCatching { activeClientSocket?.close() }
            udpConfirmed.set(false)
            leftButtonHeld.set(false)
            clearPendingMoves()

            activeClientSocket = socket
            activeClientWriter = writer
            clientAddress = socket.inetAddress
            clientUdpPort = pcUdpPort

            writer.write(encryptTcpLine(JSONObject().put("ok", true).put("udpPort", udpPort)))
            writer.flush()

            onClientActivity()
            _state.update {
                it.copy(
                    status = RemoteClientStatus.CONNECTED,
                    pcHostAddress = socket.inetAddress?.hostAddress,
                    pcName = pcName,
                    leftButtonHeld = false,
                    lastStatusNote = "E2EE connected to $pcName"
                )
            }
            startPingLoop()

            while (running.get() && !socket.isClosed) {
                val rawLine = reader.readLine() ?: break
                if (rawLine.isBlank()) continue
                val plainLine = decryptTcpLine(rawLine) ?: break
                onClientActivity()
                handleIncomingMessage(plainLine)
            }
        } catch (_: Throwable) {
        } finally {
            if (activeClientSocket == socket) {
                pingJob?.cancel()
                leftButtonHeld.set(false)
                clearPendingMoves()
                activeClientSocket = null
                activeClientWriter = null
                clientAddress = null
                clientUdpPort = 0
                _state.update {
                    it.copy(
                        status = if (running.get()) RemoteClientStatus.WAITING_FOR_PC else RemoteClientStatus.DISCONNECTED,
                        pcHostAddress = null,
                        pcName = null,
                        rttLatencyMs = null,
                        pcTypingFocusDetected = false,
                        leftButtonHeld = false,
                        activeWindow = ActiveWindowContext(),
                        explorerSelection = ExplorerSelectionState(),
                        pcFileBrowser = PcFileBrowserState(),
                        lastStatusNote = "Windows companion disconnected"
                    )
                }
            }
            runCatching { socket.close() }
        }
    }

    private fun handleIncomingMessage(rawLine: String) {
        val obj = runCatching { JSONObject(rawLine) }.getOrNull() ?: return
        when (obj.optString("t")) {
            "pong" -> {
                val sentTs = obj.optLong("ts", 0L)
                if (sentTs > 0L) {
                    val rtt = (System.currentTimeMillis() - sentTs).coerceAtLeast(1L)
                    _state.update { it.copy(rttLatencyMs = rtt) }
                }
            }

            "clip" -> {
                if (!_state.value.dynamicClipboardSync) return
                val text = obj.optString("text", "")
                if (text.isNotEmpty() && text != _state.value.lastSyncedClipboard) {
                    _state.update { it.copy(lastSyncedClipboard = text) }
                    onClipboardFromPc(text)
                }
            }

            "focus" -> {
                val typing = obj.optBoolean("typing", false)
                val hwnd = obj.optLong("hwnd", 0L)
                _state.update { prev ->
                    prev.copy(
                        pcTypingFocusDetected = typing,
                        focusedWindowHandle = hwnd,
                        activeWindow = prev.activeWindow.copy(
                            focusHwnd = hwnd,
                            typingFocused = typing
                        )
                    )
                }
            }

            "win_ctx" -> {
                val hwnd = obj.optLong("hwnd", 0L)
                val focusHwnd = obj.optLong("focusHwnd", 0L)
                val proc = obj.optString("process", "")
                val app = obj.optString("app", "")
                val title = obj.optString("title", "")
                val doc = obj.optString("doc", "")
                val typing = obj.optBoolean("typing", false)
                val uiaText = obj.optBoolean("uiaText", false)
                val isPassword = obj.optBoolean("isPassword", false)
                val isReadOnly = obj.optBoolean("isReadOnly", false)
                val truncated = obj.optBoolean("truncated", false)
                val text = if (isPassword) "" else obj.optString("text", "")
                val selection = if (isPassword) "" else obj.optString("selection", "")

                val ctx = ActiveWindowContext(
                    hwnd = hwnd,
                    focusHwnd = focusHwnd,
                    processName = proc,
                    appName = app,
                    windowTitle = title,
                    documentName = doc,
                    typingFocused = typing,
                    supportsUiaText = uiaText,
                    editorText = text,
                    selectionText = selection,
                    isPassword = isPassword,
                    isReadOnly = isReadOnly,
                    textTruncated = truncated
                )
                _state.update {
                    it.copy(
                        pcTypingFocusDetected = typing,
                        focusedWindowHandle = if (hwnd != 0L) hwnd else focusHwnd,
                        activeWindow = ctx
                    )
                }
            }

            "explorer_sel" -> {
                val folder = obj.optString("folder", "")
                val filesArr = obj.optJSONArray("files") ?: JSONArray()
                val files = mutableListOf<ExplorerFileEntry>()
                for (i in 0 until filesArr.length()) {
                    val f = filesArr.optJSONObject(i) ?: continue
                    val path = f.optString("path").trim()
                    val name = f.optString("name").trim()
                    if (path.isNotEmpty() && name.isNotEmpty()) {
                        files.add(
                            ExplorerFileEntry(
                                name = name,
                                path = path,
                                isDir = f.optBoolean("isDir", false)
                            )
                        )
                    }
                }
                val destArr = obj.optJSONArray("dests") ?: JSONArray()
                val dests = mutableListOf<ExplorerFileEntry>()
                for (i in 0 until destArr.length()) {
                    val d = destArr.optJSONObject(i) ?: continue
                    val path = d.optString("path").trim()
                    val name = d.optString("name").trim()
                    if (path.isNotEmpty() && name.isNotEmpty()) {
                        dests.add(
                            ExplorerFileEntry(
                                name = name,
                                path = path,
                                isDir = true
                            )
                        )
                    }
                }
                _state.update {
                    it.copy(
                        explorerSelection = ExplorerSelectionState(
                            currentFolder = folder,
                            selectedFiles = files,
                            quickFolders = dests
                        )
                    )
                }
            }

            "fs_entries" -> {
                val path = obj.optString("path", "")
                val parent = obj.optString("parent", "")
                val error = obj.optString("error", "").ifBlank { null }
                val entriesArr = obj.optJSONArray("entries") ?: JSONArray()
                val entries = mutableListOf<PcFsEntry>()
                for (i in 0 until entriesArr.length()) {
                    val e = entriesArr.optJSONObject(i) ?: continue
                    val entryPath = e.optString("path").trim()
                    val entryName = e.optString("name").trim()
                    if (entryPath.isNotEmpty() && entryName.isNotEmpty()) {
                        entries.add(
                            PcFsEntry(
                                name = entryName,
                                path = entryPath,
                                isDir = e.optBoolean("isDir", false),
                                sizeBytes = e.optLong("sizeBytes", 0L),
                                modifiedMs = e.optLong("modifiedMs", 0L)
                            )
                        )
                    }
                }
                val rootsArr = obj.optJSONArray("roots") ?: JSONArray()
                val roots = mutableListOf<ExplorerFileEntry>()
                for (i in 0 until rootsArr.length()) {
                    val r = rootsArr.optJSONObject(i) ?: continue
                    val rootPath = r.optString("path").trim()
                    val rootName = r.optString("name").trim()
                    if (rootPath.isNotEmpty() && rootName.isNotEmpty()) {
                        roots.add(
                            ExplorerFileEntry(
                                name = rootName,
                                path = rootPath,
                                isDir = true
                            )
                        )
                    }
                }
                _state.update {
                    it.copy(
                        pcFileBrowser = PcFileBrowserState(
                            currentPath = path,
                            parentPath = parent,
                            entries = entries,
                            roots = roots,
                            isLoading = false,
                            errorMessage = error
                        )
                    )
                }
            }

            "btn_state" -> {
                val held = obj.optBoolean("leftHeld", false)
                leftButtonHeld.set(held)
                _state.update { it.copy(leftButtonHeld = held) }
            }

            "apps" -> {
                val arr = obj.optJSONArray("items") ?: JSONArray()
                val discovered = mutableListOf<RemoteAppShortcut>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val label = item.optString("label").trim()
                    val cmd = item.optString("command").trim()
                    if (label.isNotEmpty() && cmd.isNotEmpty()) {
                        discovered.add(
                            RemoteAppShortcut(
                                id = item.optString("id", "app_$i"),
                                label = label,
                                command = cmd,
                                category = item.optString("category", "Installed"),
                                isBuiltIn = false
                            )
                        )
                    }
                }
                _state.update {
                    it.copy(apps = defaultRemoteApps() + discovered)
                }
            }

            "ack" -> {
                val msg = obj.optString("msg", "")
                if (msg.isNotBlank()) {
                    _state.update { it.copy(lastStatusNote = msg) }
                }
            }

            "pc_frame" -> {
                if (!_state.value.dynamicScreenSync) return
                val b64 = obj.optString("jpg", "")
                if (b64.isNotEmpty()) {
                    val bytes = runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        _state.update {
                            it.copy(
                                pcScreenFrameJpeg = bytes,
                                pcScreenFrameSeq = it.pcScreenFrameSeq + 1L
                            )
                        }
                    }
                }
            }
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive && running.get() && _state.value.status == RemoteClientStatus.CONNECTED) {
                sendTcpJson(JSONObject().put("t", "ping").put("ts", System.currentTimeMillis()))
                delay(2000L)
            }
        }
    }

    fun sendMouseMove(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        onClientActivity()
        synchronized(moveLock) {
            pendingDx = (pendingDx + dx).coerceIn(-600, 600)
            pendingDy = (pendingDy + dy).coerceIn(-600, 600)
        }
        val scheduler = moveScheduler
        if (scheduler == null || scheduler.isShutdown) {
            flushPendingMoves()
            return
        }
        if (moveFlushScheduled.compareAndSet(false, true)) {
            runCatching {
                scheduler.schedule({ flushPendingMoves() }, MOVE_BATCH_INTERVAL_MS, TimeUnit.MILLISECONDS)
            }.onFailure {
                moveFlushScheduled.set(false)
                flushPendingMoves()
            }
        }
    }

    fun sendScroll(wheelDelta: Int, horizontal: Boolean = false) {
        if (wheelDelta == 0) return
        onClientActivity()
        if (udpConfirmed.get() && !leftButtonHeld.get()) {
            val seq = udpSeq.incrementAndGet()
            sendUdpPacket("W $seq $wheelDelta ${if (horizontal) 1 else 0}\n")
        } else {
            sendTcpJson(JSONObject().put("t", "scroll").put("d", wheelDelta).put("h", horizontal))
        }
    }

    fun sendClick(button: String = "left", action: String = "click") {
        flushPendingMoves()
        if (button == "left") {
            when (action) {
                "down", "drag_start", "select_down" -> {
                    leftButtonHeld.set(true)
                    _state.update { it.copy(leftButtonHeld = true) }
                }
                "up", "click", "dbl" -> {
                    leftButtonHeld.set(false)
                    _state.update { it.copy(leftButtonHeld = false) }
                }
            }
        }
        onClientActivity()
        sendTcpJson(
            JSONObject()
                .put("t", "click")
                .put("btn", button)
                .put("action", action)
        )
    }

    fun sendUnicodeText(text: String) {
        if (text.isEmpty()) return
        onClientActivity()
        sendTcpJson(JSONObject().put("t", "text").put("s", text))
    }

    fun setFocusedWindowText(text: String, replace: Boolean = false, silent: Boolean = false) {
        onClientActivity()
        sendTcpJson(
            JSONObject()
                .put("t", "set_text")
                .put("s", text)
                .put("replace", replace)
                .put("silent", silent)
        )
    }

    fun requestWindowContextRefresh() {
        onClientActivity()
        sendTcpJson(JSONObject().put("t", "req_ctx"))
    }

    fun movePcFiles(sources: List<String>, destination: String, refreshPath: String? = null) {
        if (sources.isEmpty() || destination.isBlank()) return
        onClientActivity()
        val arr = JSONArray().apply { sources.forEach { put(it) } }
        val payload = JSONObject()
            .put("t", "move_files")
            .put("sources", arr)
            .put("dest", destination.trim())
        if (!refreshPath.isNullOrBlank()) {
            payload.put("refreshPath", refreshPath.trim())
        }
        sendTcpJson(payload)
    }

    fun listPcDirectory(path: String = "") {
        onClientActivity()
        _state.update {
            it.copy(
                pcFileBrowser = it.pcFileBrowser.copy(
                    isLoading = true,
                    errorMessage = null
                )
            )
        }
        sendTcpJson(JSONObject().put("t", "fs_list").put("path", path.trim()))
    }

    fun createPcFolder(parent: String, name: String) {
        if (parent.isBlank() || name.isBlank()) return
        onClientActivity()
        _state.update { it.copy(pcFileBrowser = it.pcFileBrowser.copy(isLoading = true)) }
        sendTcpJson(
            JSONObject()
                .put("t", "fs_mkdir")
                .put("parent", parent.trim())
                .put("name", name.trim())
        )
    }

    fun renamePcEntry(path: String, newName: String, refreshPath: String? = null) {
        if (path.isBlank() || newName.isBlank()) return
        onClientActivity()
        val payload = JSONObject()
            .put("t", "fs_rename")
            .put("path", path.trim())
            .put("newName", newName.trim())
        if (!refreshPath.isNullOrBlank()) {
            payload.put("refreshPath", refreshPath.trim())
        }
        sendTcpJson(payload)
    }

    fun deletePcEntries(paths: List<String>, refreshPath: String? = null) {
        if (paths.isEmpty()) return
        onClientActivity()
        val arr = JSONArray().apply { paths.forEach { put(it) } }
        val payload = JSONObject()
            .put("t", "fs_delete")
            .put("paths", arr)
        if (!refreshPath.isNullOrBlank()) {
            payload.put("refreshPath", refreshPath.trim())
        }
        sendTcpJson(payload)
    }

    fun openPcEntry(path: String) {
        if (path.isBlank()) return
        onClientActivity()
        sendTcpJson(JSONObject().put("t", "fs_open").put("path", path.trim()))
    }

    fun sendVirtualKey(vkCode: Int, modifiers: List<String> = emptyList()) {
        onClientActivity()
        val modArr = JSONArray().apply { modifiers.forEach { put(it) } }
        sendTcpJson(
            JSONObject()
                .put("t", "key")
                .put("code", vkCode)
                .put("mods", modArr)
        )
    }

    fun launchApp(shortcut: RemoteAppShortcut) {
        onClientActivity()
        sendTcpJson(
            JSONObject()
                .put("t", "launch")
                .put("app", shortcut.label)
                .put("cmd", shortcut.command)
        )
    }

    fun lockPc() {
        leftButtonHeld.set(false)
        _state.update { it.copy(leftButtonHeld = false) }
        onClientActivity()
        sendTcpJson(JSONObject().put("t", "lock"))
    }

    fun openStartMenu() {
        onClientActivity()
        sendTcpJson(JSONObject().put("t", "start"))
    }

    fun sendScreenFrameToPc(jpegBytes: ByteArray, width: Int, height: Int) {
        if (jpegBytes.isEmpty()) return
        onClientActivity()
        val b64 = android.util.Base64.encodeToString(jpegBytes, android.util.Base64.NO_WRAP)
        sendTcpJson(
            JSONObject()
                .put("t", "frame")
                .put("w", width)
                .put("h", height)
                .put("jpg", b64)
        )
    }

    fun setScreenSharingToPc(enabled: Boolean) {
        _state.update { it.copy(isScreenSharingToPc = enabled) }
        if (!enabled) {
            sendTcpJson(JSONObject().put("t", "frame_stop"))
        }
    }

    fun setDynamicScreenSync(enabled: Boolean) {
        _state.update {
            it.copy(
                dynamicScreenSync = enabled,
                pcScreenFrameJpeg = if (enabled) it.pcScreenFrameJpeg else null
            )
        }
        sendTcpJson(JSONObject().put("t", "pc_mirror").put("on", enabled))
    }

    fun sendClipboardToPc(text: String) {
        if (text.isEmpty()) return
        onClientActivity()
        _state.update { it.copy(lastSyncedClipboard = text) }
        sendTcpJson(JSONObject().put("t", "clip").put("text", text))
    }

    fun applyPointerPreset(preset: PointerPreset) {
        if (preset == PointerPreset.CUSTOM) {
            _state.update { it.copy(pointerPreset = PointerPreset.CUSTOM) }
            return
        }
        _state.update {
            it.copy(
                pointerPreset = preset,
                sensitivity = preset.sensitivity,
                accelerationStrength = preset.acceleration,
                scrollSpeed = preset.scrollSpeed
            )
        }
    }

    fun setSensitivity(value: Float) {
        _state.update {
            it.copy(
                pointerPreset = PointerPreset.CUSTOM,
                sensitivity = value.coerceIn(0.5f, 3.0f)
            )
        }
    }

    fun setAccelerationStrength(value: Float) {
        _state.update {
            it.copy(
                pointerPreset = PointerPreset.CUSTOM,
                accelerationStrength = value.coerceIn(0.4f, 1.8f)
            )
        }
    }

    fun setScrollSpeed(value: Float) {
        _state.update {
            it.copy(
                pointerPreset = PointerPreset.CUSTOM,
                scrollSpeed = value.coerceIn(0.4f, 3.0f)
            )
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _state.update { it.copy(hapticsEnabled = enabled) }
    }

    fun setAutoKeyboardOnFocus(enabled: Boolean) {
        _state.update { it.copy(autoKeyboardOnFocus = enabled) }
    }

    fun setInstantLiveTyping(enabled: Boolean) {
        _state.update { it.copy(instantLiveTyping = enabled) }
    }

    fun setDynamicClipboardSync(enabled: Boolean) {
        _state.update { it.copy(dynamicClipboardSync = enabled) }
    }

    fun clearPcTypingSignal() {
        _state.update { it.copy(pcTypingFocusDetected = false) }
    }

    private fun sendUdpPacket(payload: String) {
        val addr = clientAddress ?: return
        val port = clientUdpPort
        val ds = udpSocket ?: return
        if (port <= 0) return
        val plain = payload.toByteArray(StandardCharsets.US_ASCII)
        val encrypted = E2eeCipher.encrypt(e2eeKey, plain, aad = UDP_AAD, prependNonce = true)
        udpExecutor?.execute {
            runCatching {
                ds.send(DatagramPacket(encrypted, encrypted.size, addr, port))
            }
        }
    }

    private fun sendTcpJson(json: JSONObject) {
        val sock = activeClientSocket ?: return
        val writer = activeClientWriter ?: return
        val line = encryptTcpLine(json)
        tcpWriteExecutor?.execute {
            val ok = runCatching {
                writer.write(line)
                writer.flush()
            }.isSuccess
            if (!ok && activeClientSocket == sock) {
                runCatching { sock.close() }
            }
        }
    }
}
