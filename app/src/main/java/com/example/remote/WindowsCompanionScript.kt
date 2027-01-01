package com.example.remote

object WindowsCompanionScript {

    fun buildCmdScript(
        hostIp: String,
        tcpPort: Int,
        udpPort: Int,
        token: String,
        e2eeKeyBase64: String
    ): String {
        val safeHost = hostIp.replace("'", "")
        val safeToken = token.replace("'", "")
        val safeKeyB64 = e2eeKeyBase64.replace("'", "")
        return """
@echo off
setlocal
title PulseBeam Remote PC Companion (E2EE)
set "PB_SELF=%~f0"
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -STA -Command "${'$'}raw = [System.IO.File]::ReadAllText(${'$'}env:PB_SELF, [System.Text.Encoding]::UTF8); ${'$'}m = '<#PB_PS_' + 'START#>'; ${'$'}i = ${'$'}raw.LastIndexOf(${'$'}m); if (${'$'}i -lt 0) { Write-Host 'PulseBeam script payload missing.' -ForegroundColor Red; exit 1 }; & ([scriptblock]::Create(${'$'}raw.Substring(${'$'}i + ${'$'}m.Length)))"
if errorlevel 1 (
    echo.
    echo PulseBeam Remote stopped with an error. Check the message above.
    pause
)
exit /b
<#PB_PS_START#>
${'$'}ErrorActionPreference = 'Stop'

try {
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type -AssemblyName System.Drawing

    ${'$'}win32Code = @"
using System;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;

public static class PbCrypto {
    private static readonly RNGCryptoServiceProvider Rng = new RNGCryptoServiceProvider();

    private static uint Load32Le(byte[] b, int o) {
        return (uint)(b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24));
    }

    private static void Store32Le(byte[] b, int o, uint v) {
        b[o] = (byte)(v & 0xff);
        b[o + 1] = (byte)((v >> 8) & 0xff);
        b[o + 2] = (byte)((v >> 16) & 0xff);
        b[o + 3] = (byte)((v >> 24) & 0xff);
    }

    private static uint Rotl(uint v, int n) {
        return (v << n) | (v >> (32 - n));
    }

    private static void QRound(uint[] x, int a, int b, int c, int d) {
        x[a] += x[b]; x[d] = Rotl(x[d] ^ x[a], 16);
        x[c] += x[d]; x[b] = Rotl(x[b] ^ x[c], 12);
        x[a] += x[b]; x[d] = Rotl(x[d] ^ x[a], 8);
        x[c] += x[d]; x[b] = Rotl(x[b] ^ x[c], 7);
    }

    private static byte[] ChaCha20Block(byte[] key, uint counter, byte[] nonce) {
        uint[] st = new uint[16];
        st[0] = 0x61707865; st[1] = 0x3320646e; st[2] = 0x79622d32; st[3] = 0x6b206574;
        for (int i = 0; i < 8; i++) st[4 + i] = Load32Le(key, i * 4);
        st[12] = counter;
        st[13] = Load32Le(nonce, 0);
        st[14] = Load32Le(nonce, 4);
        st[15] = Load32Le(nonce, 8);
        uint[] w = (uint[])st.Clone();
        for (int i = 0; i < 10; i++) {
            QRound(w, 0, 4, 8, 12); QRound(w, 1, 5, 9, 13); QRound(w, 2, 6, 10, 14); QRound(w, 3, 7, 11, 15);
            QRound(w, 0, 5, 10, 15); QRound(w, 1, 6, 11, 12); QRound(w, 2, 7, 8, 13); QRound(w, 3, 4, 9, 14);
        }
        byte[] outBytes = new byte[64];
        for (int i = 0; i < 16; i++) Store32Le(outBytes, i * 4, w[i] + st[i]);
        return outBytes;
    }

    private static byte[] ChaCha20Xor(byte[] key, uint initCounter, byte[] nonce, byte[] input) {
        byte[] output = new byte[input.Length];
        uint ctr = initCounter;
        for (int off = 0; off < input.Length; off += 64) {
            byte[] ks = ChaCha20Block(key, ctr++, nonce);
            int n = Math.Min(64, input.Length - off);
            for (int i = 0; i < n; i++) output[off + i] = (byte)(input[off + i] ^ ks[i]);
        }
        return output;
    }

    private static byte[] Poly1305Mac(byte[] key, byte[] data) {
        ulong t0 = Load32Le(key, 0);
        ulong t1 = Load32Le(key, 4);
        ulong t2 = Load32Le(key, 8);
        ulong t3 = Load32Le(key, 12);

        ulong r0 = t0 & 0x3ffffffUL;
        ulong r1 = ((t0 >> 26) | (t1 << 6)) & 0x3ffff03UL;
        ulong r2 = ((t1 >> 20) | (t2 << 12)) & 0x3ffc0ffUL;
        ulong r3 = ((t2 >> 14) | (t3 << 18)) & 0x3f03fffUL;
        ulong r4 = (t3 >> 8) & 0x00fffffUL;

        ulong s1 = r1 * 5UL; ulong s2 = r2 * 5UL; ulong s3 = r3 * 5UL; ulong s4 = r4 * 5UL;
        ulong h0 = 0, h1 = 0, h2 = 0, h3 = 0, h4 = 0;
        byte[] block = new byte[17];

        for (int off = 0; off < data.Length; off += 16) {
            int len = Math.Min(16, data.Length - off);
            Array.Clear(block, 0, 17);
            Array.Copy(data, off, block, 0, len);
            block[len] = 1;

            ulong b0 = Load32Le(block, 0);
            ulong b1 = Load32Le(block, 4);
            ulong b2 = Load32Le(block, 8);
            ulong b3 = Load32Le(block, 12);
            ulong b4 = block[16];

            h0 += b0 & 0x3ffffffUL;
            h1 += ((b0 >> 26) | (b1 << 6)) & 0x3ffffffUL;
            h2 += ((b1 >> 20) | (b2 << 12)) & 0x3ffffffUL;
            h3 += ((b2 >> 14) | (b3 << 18)) & 0x3ffffffUL;
            h4 += ((b3 >> 8) | (b4 << 24));

            ulong d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1;
            ulong d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2;
            ulong d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3;
            ulong d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4;
            ulong d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0;

            ulong c = d0 >> 26; h0 = d0 & 0x3ffffffUL;
            d1 += c; c = d1 >> 26; h1 = d1 & 0x3ffffffUL;
            d2 += c; c = d2 >> 26; h2 = d2 & 0x3ffffffUL;
            d3 += c; c = d3 >> 26; h3 = d3 & 0x3ffffffUL;
            d4 += c; c = d4 >> 26; h4 = d4 & 0x3ffffffUL;
            h0 += c * 5UL; c = h0 >> 26; h0 &= 0x3ffffffUL;
            h1 += c;
        }

        ulong cc = h1 >> 26; h1 &= 0x3ffffffUL; h2 += cc;
        cc = h2 >> 26; h2 &= 0x3ffffffUL; h3 += cc;
        cc = h3 >> 26; h3 &= 0x3ffffffUL; h4 += cc;
        cc = h4 >> 26; h4 &= 0x3ffffffUL; h0 += cc * 5UL;
        cc = h0 >> 26; h0 &= 0x3ffffffUL; h1 += cc;

        ulong g0 = h0 + 5UL; cc = g0 >> 26; g0 &= 0x3ffffffUL;
        ulong g1 = h1 + cc; cc = g1 >> 26; g1 &= 0x3ffffffUL;
        ulong g2 = h2 + cc; cc = g2 >> 26; g2 &= 0x3ffffffUL;
        ulong g3 = h3 + cc; cc = g3 >> 26; g3 &= 0x3ffffffUL;
        ulong g4 = unchecked(h4 + cc - (1UL << 26));

        ulong mask = (g4 >> 63) - 1UL;
        ulong invMask = ~mask;
        h0 = (h0 & invMask) | (g0 & mask);
        h1 = (h1 & invMask) | (g1 & mask);
        h2 = (h2 & invMask) | (g2 & mask);
        h3 = (h3 & invMask) | (g3 & mask);
        h4 = (h4 & invMask) | (g4 & mask);

        ulong f0 = (h0 | (h1 << 26)) & 0xffffffffUL;
        ulong f1 = ((h1 >> 6) | (h2 << 20)) & 0xffffffffUL;
        ulong f2 = ((h2 >> 12) | (h3 << 14)) & 0xffffffffUL;
        ulong f3 = ((h3 >> 18) | (h4 << 8)) & 0xffffffffUL;

        f0 += Load32Le(key, 16);
        f1 += Load32Le(key, 20) + (f0 >> 32);
        f2 += Load32Le(key, 24) + (f1 >> 32);
        f3 += Load32Le(key, 28) + (f2 >> 32);

        byte[] tag = new byte[16];
        Store32Le(tag, 0, (uint)f0);
        Store32Le(tag, 4, (uint)f1);
        Store32Le(tag, 8, (uint)f2);
        Store32Le(tag, 12, (uint)f3);
        return tag;
    }

    private static byte[] AeadTag(byte[] polyKey, byte[] aad, byte[] ct) {
        int aadPad = (16 - (aad.Length % 16)) % 16;
        int ctPad = (16 - (ct.Length % 16)) % 16;
        byte[] macIn = new byte[aad.Length + aadPad + ct.Length + ctPad + 16];
        Array.Copy(aad, 0, macIn, 0, aad.Length);
        Array.Copy(ct, 0, macIn, aad.Length + aadPad, ct.Length);
        int lenOff = aad.Length + aadPad + ct.Length + ctPad;
        Store32Le(macIn, lenOff, (uint)aad.Length);
        Store32Le(macIn, lenOff + 8, (uint)ct.Length);
        return Poly1305Mac(polyKey, macIn);
    }

    public static byte[] Encrypt(byte[] key, byte[] plaintext, byte[] aad) {
        byte[] nonce = new byte[12];
        Rng.GetBytes(nonce);
        byte[] polyKey = ChaCha20Block(key, 0, nonce);
        byte[] ct = ChaCha20Xor(key, 1, nonce, plaintext);
        byte[] tag = AeadTag(polyKey, aad, ct);
        byte[] pkt = new byte[12 + ct.Length + 16];
        Array.Copy(nonce, 0, pkt, 0, 12);
        Array.Copy(ct, 0, pkt, 12, ct.Length);
        Array.Copy(tag, 0, pkt, 12 + ct.Length, 16);
        return pkt;
    }

    public static byte[] Decrypt(byte[] key, byte[] packet, byte[] aad) {
        if (packet.Length < 28) throw new CryptographicException("Truncated E2EE packet");
        byte[] nonce = new byte[12];
        Array.Copy(packet, 0, nonce, 0, 12);
        int ctLen = packet.Length - 28;
        byte[] ct = new byte[ctLen];
        Array.Copy(packet, 12, ct, 0, ctLen);
        byte[] polyKey = ChaCha20Block(key, 0, nonce);
        byte[] expTag = AeadTag(polyKey, aad, ct);
        int diff = 0;
        for (int i = 0; i < 16; i++) diff |= (expTag[i] ^ packet[12 + ctLen + i]);
        if (diff != 0) throw new CryptographicException("Poly1305 tag mismatch");
        return ChaCha20Xor(key, 1, nonce, ct);
    }

    public static string EncryptLine(byte[] key, string json, byte[] aad) {
        byte[] pt = Encoding.UTF8.GetBytes(json);
        return "E1:" + Convert.ToBase64String(Encrypt(key, pt, aad));
    }

    public static string DecryptLine(byte[] key, string line, byte[] aad) {
        if (string.IsNullOrEmpty(line) || !line.StartsWith("E1:")) throw new CryptographicException("Missing E1 header");
        byte[] raw = Convert.FromBase64String(line.Substring(3));
        return Encoding.UTF8.GetString(Decrypt(key, raw, aad));
    }
}

public static class PbInput {
    [StructLayout(LayoutKind.Sequential)]
    public struct MOUSEINPUT {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct KEYBDINPUT {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct HARDWAREINPUT {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [StructLayout(LayoutKind.Explicit)]
    public struct INPUTUNION {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
        [FieldOffset(0)] public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct INPUT {
        public uint type;
        public INPUTUNION u;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct RECT {
        public int Left; public int Top; public int Right; public int Bottom;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct GUITHREADINFO {
        public uint cbSize;
        public uint flags;
        public IntPtr hwndActive;
        public IntPtr hwndFocus;
        public IntPtr hwndCapture;
        public IntPtr hwndMenuOwner;
        public IntPtr hwndMoveSize;
        public IntPtr hwndCaret;
        public RECT rcCaret;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct MSG {
        public IntPtr hwnd;
        public uint message;
        public IntPtr wParam;
        public IntPtr lParam;
        public uint time;
        public int ptX;
        public int ptY;
    }

    public delegate void WinEventDelegate(
        IntPtr hWinEventHook,
        uint eventType,
        IntPtr hwnd,
        int idObject,
        int idChild,
        uint dwEventThread,
        uint dwmsEventTime
    );

    [DllImport("user32.dll", SetLastError = true)]
    public static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    public static extern bool GetGUIThreadInfo(uint idThread, ref GUITHREADINFO lpgui);

    [DllImport("user32.dll")]
    public static extern int GetSystemMetrics(int nIndex);

    [DllImport("user32.dll")]
    public static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    public static extern int GetWindowText(IntPtr hWnd, StringBuilder text, int count);

    [DllImport("user32.dll")]
    public static extern int GetWindowTextLength(IntPtr hWnd);

    [DllImport("user32.dll")]
    public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("user32.dll")]
    public static extern IntPtr SetWinEventHook(
        uint eventMin,
        uint eventMax,
        IntPtr hmodWinEventProc,
        WinEventDelegate lpfnWinEventProc,
        uint idProcess,
        uint idThread,
        uint dwFlags
    );

    [DllImport("user32.dll")]
    public static extern bool UnhookWinEvent(IntPtr hWinEventHook);

    [DllImport("user32.dll")]
    public static extern int GetMessage(out MSG lpMsg, IntPtr hWnd, uint wMsgFilterMin, uint wMsgFilterMax);

    [DllImport("user32.dll")]
    public static extern bool TranslateMessage(ref MSG lpMsg);

    [DllImport("user32.dll")]
    public static extern IntPtr DispatchMessage(ref MSG lpMsg);

    [DllImport("user32.dll")]
    public static extern bool PostThreadMessage(uint idThread, uint Msg, IntPtr wParam, IntPtr lParam);

    [DllImport("kernel32.dll")]
    public static extern uint GetCurrentThreadId();

    public const uint INPUT_MOUSE = 0;
    public const uint INPUT_KEYBOARD = 1;
    public const uint MOUSEEVENTF_MOVE = 0x0001;
    public const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    public const uint MOUSEEVENTF_LEFTUP = 0x0004;
    public const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    public const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    public const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020;
    public const uint MOUSEEVENTF_MIDDLEUP = 0x0040;
    public const uint MOUSEEVENTF_WHEEL = 0x0800;
    public const uint MOUSEEVENTF_HWHEEL = 0x01000;
    public const uint KEYEVENTF_KEYUP = 0x0002;
    public const uint KEYEVENTF_UNICODE = 0x0004;
    private const int SM_CXDRAG = 68;
    private const int SM_CYDRAG = 69;
    private const uint EVENT_SYSTEM_FOREGROUND = 0x0003;
    private const uint WINEVENT_OUTOFCONTEXT = 0x0000;
    private const uint WM_QUIT = 0x0012;

    private static readonly object _btnLock = new object();
    private static bool _leftHeld = false;
    private static bool _dragThresholdPending = false;
    private static int _dragAccumX = 0;
    private static int _dragAccumY = 0;
    private static long _lastHeldInputTicks = 0L;

    private static volatile bool _foregroundDirty = true;
    private static System.Threading.Thread _hookThread;
    private static uint _hookThreadId = 0;
    private static WinEventDelegate _hookDelegate;

    public static bool IsLeftHeld {
        get { lock (_btnLock) { return _leftHeld; } }
    }

    public static bool ConsumeForegroundDirty() {
        if (_foregroundDirty) {
            _foregroundDirty = false;
            return true;
        }
        return false;
    }

    public static void StartForegroundHook() {
        if (_hookThread != null && _hookThread.IsAlive) return;
        _hookDelegate = new WinEventDelegate((h, ev, hwnd, idObj, idChild, th, t) => {
            _foregroundDirty = true;
        });
        _hookThread = new System.Threading.Thread(() => {
            _hookThreadId = GetCurrentThreadId();
            IntPtr hook = SetWinEventHook(
                EVENT_SYSTEM_FOREGROUND,
                EVENT_SYSTEM_FOREGROUND,
                IntPtr.Zero,
                _hookDelegate,
                0,
                0,
                WINEVENT_OUTOFCONTEXT
            );
            try {
                MSG msg;
                while (GetMessage(out msg, IntPtr.Zero, 0, 0) > 0) {
                    TranslateMessage(ref msg);
                    DispatchMessage(ref msg);
                }
            } finally {
                if (hook != IntPtr.Zero) UnhookWinEvent(hook);
                _hookThreadId = 0;
            }
        });
        _hookThread.IsBackground = true;
        _hookThread.SetApartmentState(System.Threading.ApartmentState.STA);
        _hookThread.Start();
    }

    public static void StopForegroundHook() {
        uint tid = _hookThreadId;
        if (tid != 0) {
            PostThreadMessage(tid, WM_QUIT, IntPtr.Zero, IntPtr.Zero);
        }
    }

    public static void BeginLeftHold(bool isDrag) {
        lock (_btnLock) {
            if (!_leftHeld) {
                MouseButton(MOUSEEVENTF_LEFTDOWN);
                _leftHeld = true;
            }
            _dragThresholdPending = isDrag;
            _dragAccumX = 0;
            _dragAccumY = 0;
            _lastHeldInputTicks = DateTime.UtcNow.Ticks;
        }
    }

    public static void EndLeftHold() {
        lock (_btnLock) {
            if (_leftHeld) {
                MouseButton(MOUSEEVENTF_LEFTUP);
                _leftHeld = false;
            }
            _dragThresholdPending = false;
            _dragAccumX = 0;
            _dragAccumY = 0;
        }
    }

    public static bool ReleaseHeldIfTimedOut(int timeoutSeconds) {
        lock (_btnLock) {
            if (!_leftHeld) return false;
            long elapsedTicks = DateTime.UtcNow.Ticks - _lastHeldInputTicks;
            if (elapsedTicks >= TimeSpan.FromSeconds(timeoutSeconds).Ticks) {
                MouseButton(MOUSEEVENTF_LEFTUP);
                _leftHeld = false;
                _dragThresholdPending = false;
                _dragAccumX = 0;
                _dragAccumY = 0;
                return true;
            }
            return false;
        }
    }

    public static void ReleaseAllButtons() {
        lock (_btnLock) {
            MouseButton(MOUSEEVENTF_LEFTUP);
            _leftHeld = false;
            _dragThresholdPending = false;
            _dragAccumX = 0;
            _dragAccumY = 0;
        }
    }

    public static void MoveMouse(int dx, int dy) {
        if (dx == 0 && dy == 0) return;
        bool stepForDrag = false;
        lock (_btnLock) {
            if (_leftHeld) {
                _lastHeldInputTicks = DateTime.UtcNow.Ticks;
                if (_dragThresholdPending) {
                    stepForDrag = true;
                    _dragAccumX += dx;
                    _dragAccumY += dy;
                    int cx = Math.Max(4, GetSystemMetrics(SM_CXDRAG));
                    int cy = Math.Max(4, GetSystemMetrics(SM_CYDRAG));
                    if (Math.Abs(_dragAccumX) >= cx || Math.Abs(_dragAccumY) >= cy) {
                        _dragThresholdPending = false;
                    }
                }
            }
        }

        if (!stepForDrag) {
            SendMoveSingle(dx, dy);
            return;
        }

        // Send smooth intermediate steps so Windows Explorer reliably crosses SM_CXDRAG/SM_CYDRAG
        int maxAbs = Math.Max(Math.Abs(dx), Math.Abs(dy));
        int steps = Math.Max(2, Math.Min(8, (maxAbs + 2) / 3));
        int sentX = 0;
        int sentY = 0;
        for (int i = 1; i <= steps; i++) {
            int targetX = (int)Math.Round((double)dx * i / steps);
            int targetY = (int)Math.Round((double)dy * i / steps);
            int stepX = targetX - sentX;
            int stepY = targetY - sentY;
            if (stepX != 0 || stepY != 0) {
                SendMoveSingle(stepX, stepY);
                sentX = targetX;
                sentY = targetY;
                System.Threading.Thread.Sleep(2);
            }
        }
    }

    private static void SendMoveSingle(int dx, int dy) {
        INPUT[] inp = new INPUT[1];
        inp[0].type = INPUT_MOUSE;
        inp[0].u.mi.dx = dx;
        inp[0].u.mi.dy = dy;
        inp[0].u.mi.dwFlags = MOUSEEVENTF_MOVE;
        SendInput(1, inp, Marshal.SizeOf(typeof(INPUT)));
    }

    public static void MouseButton(uint flags) {
        INPUT[] inp = new INPUT[1];
        inp[0].type = INPUT_MOUSE;
        inp[0].u.mi.dwFlags = flags;
        SendInput(1, inp, Marshal.SizeOf(typeof(INPUT)));
    }

    public static void MouseWheel(int delta, bool horizontal) {
        INPUT[] inp = new INPUT[1];
        inp[0].type = INPUT_MOUSE;
        inp[0].u.mi.mouseData = unchecked((uint)delta);
        inp[0].u.mi.dwFlags = horizontal ? MOUSEEVENTF_HWHEEL : MOUSEEVENTF_WHEEL;
        SendInput(1, inp, Marshal.SizeOf(typeof(INPUT)));
    }

    public static void SendVk(ushort vk, bool up) {
        INPUT[] inp = new INPUT[1];
        inp[0].type = INPUT_KEYBOARD;
        inp[0].u.ki.wVk = vk;
        inp[0].u.ki.dwFlags = up ? KEYEVENTF_KEYUP : 0;
        SendInput(1, inp, Marshal.SizeOf(typeof(INPUT)));
    }

    public static void SendUnicode(string text) {
        if (string.IsNullOrEmpty(text)) return;
        INPUT[] inp = new INPUT[text.Length * 2];
        int idx = 0;
        foreach (char c in text) {
            inp[idx].type = INPUT_KEYBOARD;
            inp[idx].u.ki.wScan = (ushort)c;
            inp[idx].u.ki.dwFlags = KEYEVENTF_UNICODE;
            idx++;

            inp[idx].type = INPUT_KEYBOARD;
            inp[idx].u.ki.wScan = (ushort)c;
            inp[idx].u.ki.dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP;
            idx++;
        }
        SendInput((uint)inp.Length, inp, Marshal.SizeOf(typeof(INPUT)));
    }

    public static long GetForegroundHwnd() {
        return GetForegroundWindow().ToInt64();
    }

    public static string GetWindowTitleText(long hwndVal) {
        IntPtr hwnd = new IntPtr(hwndVal);
        if (hwnd == IntPtr.Zero) return "";
        int len = GetWindowTextLength(hwnd);
        if (len <= 0) return "";
        var sb = new StringBuilder(len + 1);
        GetWindowText(hwnd, sb, sb.Capacity);
        return sb.ToString();
    }

    public static uint GetWindowPid(long hwndVal) {
        IntPtr hwnd = new IntPtr(hwndVal);
        if (hwnd == IntPtr.Zero) return 0;
        uint pid = 0;
        GetWindowThreadProcessId(hwnd, out pid);
        return pid;
    }

    public static bool IsTypingFocused() {
        IntPtr fg = GetForegroundWindow();
        uint pid = 0;
        uint tid = fg != IntPtr.Zero ? GetWindowThreadProcessId(fg, out pid) : 0;
        GUITHREADINFO info = new GUITHREADINFO();
        info.cbSize = (uint)Marshal.SizeOf(typeof(GUITHREADINFO));
        if (!GetGUIThreadInfo(tid, ref info)) return false;
        return info.hwndCaret != IntPtr.Zero || (info.flags & 0x0001) != 0;
    }

    public static long GetFocusedHandle() {
        IntPtr fg = GetForegroundWindow();
        uint pid = 0;
        uint tid = fg != IntPtr.Zero ? GetWindowThreadProcessId(fg, out pid) : 0;
        GUITHREADINFO info = new GUITHREADINFO();
        info.cbSize = (uint)Marshal.SizeOf(typeof(GUITHREADINFO));
        if (!GetGUIThreadInfo(tid, ref info)) return fg.ToInt64();
        return info.hwndFocus != IntPtr.Zero ? info.hwndFocus.ToInt64() : fg.ToInt64();
    }
}

public static class PbScreenWindow {
    private static System.Windows.Forms.Form _form;
    private static System.Windows.Forms.PictureBox _box;
    private static System.Threading.Thread _uiThread;
    private static readonly object _lock = new object();

    public static void ShowFrame(byte[] jpegBytes) {
        if (jpegBytes == null || jpegBytes.Length == 0) return;
        EnsureWindow();
        System.Windows.Forms.Form f = _form;
        System.Windows.Forms.PictureBox b = _box;
        if (f == null || b == null || f.IsDisposed || !f.IsHandleCreated) return;
        try {
            byte[] copy = (byte[])jpegBytes.Clone();
            f.BeginInvoke((System.Action)(() => {
                if (b.IsDisposed) return;
                try {
                    using (var ms = new System.IO.MemoryStream(copy)) {
                        var img = System.Drawing.Image.FromStream(ms);
                        var old = b.Image;
                        b.Image = img;
                        if (old != null) old.Dispose();
                    }
                } catch {}
            }));
        } catch {}
    }

    public static void CloseWindow() {
        lock (_lock) {
            var f = _form;
            _form = null;
            _box = null;
            if (f != null && !f.IsDisposed) {
                try {
                    if (f.IsHandleCreated) f.BeginInvoke((System.Action)(() => f.Close()));
                    else f.Dispose();
                } catch {}
            }
        }
    }

    private static void EnsureWindow() {
        lock (_lock) {
            if (_form != null && !_form.IsDisposed) return;
            var ready = new System.Threading.ManualResetEventSlim(false);
            _uiThread = new System.Threading.Thread(() => {
                var form = new System.Windows.Forms.Form();
                form.Text = "PulseBeam Screen Share (Android)";
                form.Width = 420;
                form.Height = 760;
                form.StartPosition = System.Windows.Forms.FormStartPosition.CenterScreen;
                form.BackColor = System.Drawing.Color.Black;
                var box = new System.Windows.Forms.PictureBox();
                box.Dock = System.Windows.Forms.DockStyle.Fill;
                box.SizeMode = System.Windows.Forms.PictureBoxSizeMode.Zoom;
                box.BackColor = System.Drawing.Color.Black;
                form.Controls.Add(box);
                form.Load += (s, e) => ready.Set();
                form.FormClosed += (s, e) => {
                    if (box.Image != null) { box.Image.Dispose(); box.Image = null; }
                };
                _form = form;
                _box = box;
                System.Windows.Forms.Application.Run(form);
            });
            _uiThread.SetApartmentState(System.Threading.ApartmentState.STA);
            _uiThread.IsBackground = true;
            _uiThread.Start();
            ready.Wait(1500);
        }
    }

    public static byte[] CaptureScreenJpeg(int maxWidth) {
        var bounds = System.Windows.Forms.Screen.PrimaryScreen.Bounds;
        int dstW = Math.Min(maxWidth, bounds.Width);
        int dstH = Math.Max(1, (int)((double)bounds.Height * dstW / Math.Max(1, bounds.Width)));
        using (var src = new System.Drawing.Bitmap(bounds.Width, bounds.Height))
        using (var gSrc = System.Drawing.Graphics.FromImage(src))
        using (var dst = new System.Drawing.Bitmap(dstW, dstH))
        using (var gDst = System.Drawing.Graphics.FromImage(dst))
        using (var ms = new System.IO.MemoryStream()) {
            gSrc.CopyFromScreen(bounds.Location, System.Drawing.Point.Empty, bounds.Size);
            gDst.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.Bilinear;
            gDst.DrawImage(src, 0, 0, dstW, dstH);
            dst.Save(ms, System.Drawing.Imaging.ImageFormat.Jpeg);
            return ms.ToArray();
        }
    }
}
"@

    if (-not ('PbInput' -as [type])) {
        Add-Type -TypeDefinition ${'$'}win32Code -Language CSharp -ReferencedAssemblies @("System.Windows.Forms", "System.Drawing")
    }

    ${'$'}uiaAvailable = ${'$'}false
    try {
        Add-Type -AssemblyName UIAutomationClient -ErrorAction Stop
        Add-Type -AssemblyName UIAutomationTypes -ErrorAction Stop
        ${'$'}uiaAvailable = ${'$'}true
    } catch {
        ${'$'}uiaAvailable = ${'$'}false
    }

    try { [PbInput]::StartForegroundHook() } catch {}

    ${'$'}hostIp = '$safeHost'
    ${'$'}tcpPort = $tcpPort
    ${'$'}udpPort = $udpPort
    ${'$'}token = '$safeToken'
    ${'$'}e2eeKey = [Convert]::FromBase64String('$safeKeyB64')
    ${'$'}tcpAad = [System.Text.Encoding]::UTF8.GetBytes("pb-remote-tcp")
    ${'$'}udpAad = [System.Text.Encoding]::UTF8.GetBytes("pb-remote-udp")

    function Write-EncryptedJson(${'$'}writerObj, ${'$'}hashObj) {
        try {
            ${'$'}jsonStr = (${'$'}hashObj | ConvertTo-Json -Compress -Depth 4)
            ${'$'}encLine = [PbCrypto]::EncryptLine(${'$'}e2eeKey, ${'$'}jsonStr, ${'$'}tcpAad)
            ${'$'}writerObj.WriteLine(${'$'}encLine)
            return ${'$'}true
        } catch {
            return ${'$'}false
        }
    }

    function Read-TcpBytesIntoBuffer(${'$'}netStream, [byte[]]${'$'}readBuf, ${'$'}pendingList) {
        ${'$'}gotAny = ${'$'}false
        while (${'$'}netStream.DataAvailable) {
            ${'$'}n = ${'$'}netStream.Read(${'$'}readBuf, 0, ${'$'}readBuf.Length)
            if (${'$'}n -le 0) { return -1 }
            if (${'$'}n -eq ${'$'}readBuf.Length) {
                ${'$'}pendingList.AddRange(${'$'}readBuf)
            } else {
                for (${'$'}i = 0; ${'$'}i -lt ${'$'}n; ${'$'}i++) {
                    [void]${'$'}pendingList.Add(${'$'}readBuf[${'$'}i])
                }
            }
            if (${'$'}pendingList.Count -gt 1048576) {
                ${'$'}pendingList.Clear()
            }
            ${'$'}gotAny = ${'$'}true
        }
        if (${'$'}gotAny) { return 1 }
        return 0
    }

    function Take-NextLine(${'$'}pendingList) {
        ${'$'}nlIdx = ${'$'}pendingList.IndexOf([byte]10)
        if (${'$'}nlIdx -lt 0) { return ${'$'}null }
        ${'$'}lineLen = ${'$'}nlIdx
        if (${'$'}lineLen -gt 0 -and ${'$'}pendingList[${'$'}lineLen - 1] -eq [byte]13) {
            ${'$'}lineLen--
        }
        ${'$'}lineStr = ""
        if (${'$'}lineLen -gt 0) {
            ${'$'}lineBytes = ${'$'}pendingList.GetRange(0, ${'$'}lineLen).ToArray()
            ${'$'}lineStr = [System.Text.Encoding]::UTF8.GetString(${'$'}lineBytes)
        }
        ${'$'}pendingList.RemoveRange(0, ${'$'}nlIdx + 1)
        return ${'$'}lineStr
    }

    function Get-DiscoveredApps {
        ${'$'}list = New-Object System.Collections.ArrayList
        ${'$'}seen = @{}

        if (Get-Command Get-StartApps -ErrorAction SilentlyContinue) {
            try {
                Get-StartApps | ForEach-Object {
                    ${'$'}name = [string]${'$'}_.Name
                    ${'$'}appId = [string]${'$'}_.AppID
                    if (-not [string]::IsNullOrWhiteSpace(${'$'}name) -and -not [string]::IsNullOrWhiteSpace(${'$'}appId) -and -not ${'$'}seen.ContainsKey(${'$'}name) -and ${'$'}name -notmatch 'Uninstall|Help|Readme|Website') {
                        ${'$'}seen[${'$'}name] = ${'$'}true
                        [void]${'$'}list.Add(@{ id = "uwp_" + ${'$'}list.Count; label = ${'$'}name; command = "shell:AppsFolder\" + ${'$'}appId; category = "Installed" })
                    }
                }
            } catch {}
        }

        ${'$'}dirs = @(
            [Environment]::GetFolderPath('CommonPrograms'),
            [Environment]::GetFolderPath('Programs')
        ) | Where-Object { -not [string]::IsNullOrWhiteSpace(${'$'}_) -and (Test-Path ${'$'}_) }

        foreach (${'$'}d in ${'$'}dirs) {
            Get-ChildItem -Path ${'$'}d -Filter '*.lnk' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 80 | ForEach-Object {
                ${'$'}name = [System.IO.Path]::GetFileNameWithoutExtension(${'$'}_.Name)
                if (-not ${'$'}seen.ContainsKey(${'$'}name) -and ${'$'}name -notmatch 'Uninstall|Help|Readme|Website') {
                    ${'$'}seen[${'$'}name] = ${'$'}true
                    [void]${'$'}list.Add(@{ id = "lnk_" + ${'$'}list.Count; label = ${'$'}name; command = ${'$'}_.FullName; category = "Installed" })
                }
            }
        }
        return @(${'$'}list | Select-Object -First 120 | Where-Object { ${'$'}null -ne ${'$'}_ })
    }

    function Invoke-LaunchCommand([string]${'$'}cmd) {
        if ([string]::IsNullOrWhiteSpace(${'$'}cmd)) { return }
        ${'$'}trimmed = ${'$'}cmd.Trim()
        switch (${'$'}trimmed.ToLowerInvariant()) {
            "explorer" { Start-Process "explorer.exe"; return }
            "browser"  { Start-Process "https://about:blank"; return }
            "notepad"  { Start-Process "notepad.exe"; return }
            "terminal" {
                if (Get-Command wt.exe -ErrorAction SilentlyContinue) { Start-Process "wt.exe" }
                else { Start-Process "powershell.exe" }
                return
            }
            "calc"     { Start-Process "calc.exe"; return }
            "settings" { Start-Process "ms-settings:"; return }
            "taskmgr"  { Start-Process "taskmgr.exe"; return }
            "snip"     { Start-Process "ms-screenclip:"; return }
            "vscode"   { Start-Process "code"; return }
            "word"     { Start-Process "winword"; return }
            "edge"     { Start-Process "msedge"; return }
            "camera"   { Start-Process "microsoft.windows.camera:"; return }
            "photos"   { Start-Process "ms-photos:"; return }
        }
        if (${'$'}trimmed.StartsWith("shell:", [System.StringComparison]::OrdinalIgnoreCase)) {
            Start-Process "explorer.exe" -ArgumentList ${'$'}trimmed
        } else {
            Start-Process -FilePath ${'$'}trimmed
        }
    }

    function Send-UdpHello {
        try {
            ${'$'}helloBytes = [System.Text.Encoding]::ASCII.GetBytes("H")
            ${'$'}encHello = [PbCrypto]::Encrypt(${'$'}e2eeKey, ${'$'}helloBytes, ${'$'}udpAad)
            [void]${'$'}udp.Send(${'$'}encHello, ${'$'}encHello.Length, ${'$'}hostIp, ${'$'}udpPort)
        } catch {}
    }

    function Invoke-KeyAction(${'$'}msg) {
        if (${'$'}null -eq ${'$'}msg -or ${'$'}null -eq ${'$'}msg.code) { return }
        ${'$'}codeInt = [int]${'$'}msg.code
        if (${'$'}codeInt -lt 0 -or ${'$'}codeInt -gt 65535) { return }
        ${'$'}vk = [uint16]${'$'}codeInt
        ${'$'}mods = @()
        if (${'$'}msg.mods) { ${'$'}mods = @(${'$'}msg.mods) }
        ${'$'}modVks = @{
            "ctrl"  = 0x11
            "alt"   = 0x12
            "shift" = 0x10
            "win"   = 0x5B
        }
        foreach (${'$'}m in ${'$'}mods) {
            if (${'$'}modVks.ContainsKey(${'$'}m)) { [PbInput]::SendVk([uint16]${'$'}modVks[${'$'}m], ${'$'}false) }
        }
        [PbInput]::SendVk(${'$'}vk, ${'$'}false)
        [PbInput]::SendVk(${'$'}vk, ${'$'}true)
        if (${'$'}mods.Count -gt 1) { [array]::Reverse(${'$'}mods) }
        foreach (${'$'}m in ${'$'}mods) {
            if (${'$'}modVks.ContainsKey(${'$'}m)) { [PbInput]::SendVk([uint16]${'$'}modVks[${'$'}m], ${'$'}true) }
        }
    }

    function Get-FriendlyAppName([string]${'$'}procName) {
        if ([string]::IsNullOrWhiteSpace(${'$'}procName)) { return "Windows" }
        switch (${'$'}procName.ToLowerInvariant()) {
            "notepad" { return "Notepad" }
            "wordpad" { return "WordPad" }
            "winword" { return "Word" }
            "excel" { return "Excel" }
            "powerpnt" { return "PowerPoint" }
            "explorer" { return "File Explorer" }
            "code" { return "VS Code" }
            "chrome" { return "Chrome" }
            "msedge" { return "Edge" }
            "firefox" { return "Firefox" }
            "windowsterminal" { return "Terminal" }
            "powershell" { return "PowerShell" }
            "pwsh" { return "PowerShell" }
            "cmd" { return "Command Prompt" }
            "calc" { return "Calculator" }
            "applicationframehost" { return "App" }
            default {
                return (${'$'}procName.Substring(0, 1).ToUpperInvariant() + ${'$'}procName.Substring(1))
            }
        }
    }

    function Parse-DocumentName([string]${'$'}title, [string]${'$'}appName) {
        if ([string]::IsNullOrWhiteSpace(${'$'}title)) { return "" }
        ${'$'}t = ${'$'}title.Trim().TrimStart('*').Trim()
        ${'$'}seps = @(" - ", " — ", " – ")
        foreach (${'$'}sep in ${'$'}seps) {
            ${'$'}idx = ${'$'}t.LastIndexOf(${'$'}sep)
            if (${'$'}idx -gt 0) {
                ${'$'}left = ${'$'}t.Substring(0, ${'$'}idx).Trim().TrimStart('*').Trim()
                ${'$'}right = ${'$'}t.Substring(${'$'}idx + ${'$'}sep.Length).Trim()
                if (${'$'}right -and (${'$'}right.IndexOf(${'$'}appName, [System.StringComparison]::OrdinalIgnoreCase) -ge 0 -or ${'$'}left.Contains('.'))) {
                    return ${'$'}left
                }
            }
        }
        if (${'$'}t.Equals(${'$'}appName, [System.StringComparison]::OrdinalIgnoreCase)) { return "" }
        return ${'$'}t
    }

    function Get-ActiveWindowContext {
        ${'$'}hwnd = [PbInput]::GetForegroundHwnd()
        ${'$'}focusHwnd = [PbInput]::GetFocusedHandle()
        ${'$'}title = [PbInput]::GetWindowTitleText(${'$'}hwnd)
        ${'$'}pidVal = [PbInput]::GetWindowPid(${'$'}hwnd)
        ${'$'}procName = ""
        if (${'$'}pidVal -gt 0) {
            try { ${'$'}procName = (Get-Process -Id ${'$'}pidVal -ErrorAction Stop).ProcessName } catch {}
        }
        ${'$'}appName = Get-FriendlyAppName ${'$'}procName
        ${'$'}docName = Parse-DocumentName ${'$'}title ${'$'}appName
        ${'$'}typing = [PbInput]::IsTypingFocused()

        ${'$'}uiaTextSupported = ${'$'}false
        ${'$'}editorText = ""
        ${'$'}selectionText = ""
        ${'$'}isPassword = ${'$'}false
        ${'$'}isReadOnly = ${'$'}false
        ${'$'}textTruncated = ${'$'}false

        if (${'$'}uiaAvailable) {
            try {
                ${'$'}el = [System.Windows.Automation.AutomationElement]::FocusedElement
                if (${'$'}null -ne ${'$'}el) {
                    try { ${'$'}isPassword = [bool]${'$'}el.Current.IsPassword } catch {}
                    ${'$'}ctrlType = ${'$'}null
                    try { ${'$'}ctrlType = ${'$'}el.Current.ControlType } catch {}
                    if (${'$'}ctrlType -eq [System.Windows.Automation.ControlType]::Edit -or ${'$'}ctrlType -eq [System.Windows.Automation.ControlType]::Document) {
                        ${'$'}typing = ${'$'}true
                    }
                    if (-not ${'$'}isPassword) {
                        ${'$'}vp = ${'$'}null
                        if (${'$'}el.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]${'$'}vp)) {
                            ${'$'}uiaTextSupported = ${'$'}true
                            try { ${'$'}isReadOnly = [bool]${'$'}vp.Current.IsReadOnly } catch {}
                            try {
                                ${'$'}v = [string]${'$'}vp.Current.Value
                                if (${'$'}null -ne ${'$'}v) {
                                    if (${'$'}v.Length -gt 4000) {
                                        ${'$'}editorText = ${'$'}v.Substring(${'$'}v.Length - 4000)
                                        ${'$'}textTruncated = ${'$'}true
                                    } else {
                                        ${'$'}editorText = ${'$'}v
                                    }
                                }
                            } catch {}
                        }
                        ${'$'}tp = ${'$'}null
                        if (${'$'}el.TryGetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern, [ref]${'$'}tp)) {
                            ${'$'}uiaTextSupported = ${'$'}true
                            if ([string]::IsNullOrEmpty(${'$'}editorText)) {
                                try {
                                    ${'$'}docRange = ${'$'}tp.DocumentRange.Clone()
                                    ${'$'}probe = ${'$'}docRange.GetText(4001)
                                    if (${'$'}null -ne ${'$'}probe -and ${'$'}probe.Length -gt 4000) {
                                        ${'$'}textTruncated = ${'$'}true
                                        try {
                                            ${'$'}tailRange = ${'$'}tp.DocumentRange.Clone()
                                            ${'$'}tailRange.MoveEndpointByUnit(
                                                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start,
                                                [System.Windows.Automation.Text.TextUnit]::Character,
                                                0
                                            ) | Out-Null
                                            ${'$'}tailRange.MoveEndpointByRange(
                                                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start,
                                                ${'$'}tp.DocumentRange,
                                                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End
                                            ) | Out-Null
                                            ${'$'}tailRange.MoveEndpointByUnit(
                                                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start,
                                                [System.Windows.Automation.Text.TextUnit]::Character,
                                                -4000
                                            ) | Out-Null
                                            ${'$'}rawTail = ${'$'}tailRange.GetText(4000)
                                            if (${'$'}null -ne ${'$'}rawTail) { ${'$'}editorText = ${'$'}rawTail.TrimEnd("`r", "`n") }
                                            else { ${'$'}editorText = ${'$'}probe.Substring(0, 4000).TrimEnd("`r", "`n") }
                                        } catch {
                                            ${'$'}editorText = ${'$'}probe.Substring(0, 4000).TrimEnd("`r", "`n")
                                        }
                                    } elseif (${'$'}null -ne ${'$'}probe) {
                                        ${'$'}editorText = ${'$'}probe.TrimEnd("`r", "`n")
                                    }
                                } catch {}
                            }
                            try {
                                ${'$'}selRanges = ${'$'}tp.GetSelection()
                                if (${'$'}null -ne ${'$'}selRanges -and ${'$'}selRanges.Length -gt 0) {
                                    ${'$'}sTxt = ${'$'}selRanges[0].GetText(500)
                                    if (${'$'}null -ne ${'$'}sTxt) { ${'$'}selectionText = ${'$'}sTxt }
                                }
                            } catch {}
                        }
                    }
                }
            } catch {}
        }

        return @{
            t = "win_ctx"
            hwnd = [long]${'$'}hwnd
            focusHwnd = [long]${'$'}focusHwnd
            process = ${'$'}procName
            app = ${'$'}appName
            title = ${'$'}title
            doc = ${'$'}docName
            typing = [bool]${'$'}typing
            uiaText = [bool]${'$'}uiaTextSupported
            text = ${'$'}editorText
            selection = ${'$'}selectionText
            isPassword = [bool]${'$'}isPassword
            isReadOnly = [bool]${'$'}isReadOnly
            truncated = [bool]${'$'}textTruncated
        }
    }

    function Set-FocusedUiaText([string]${'$'}newText, [bool]${'$'}allowPasteFallback) {
        ${'$'}winText = (${'$'}newText -replace "\r?\n", "`r`n")
        if (${'$'}uiaAvailable) {
            try {
                ${'$'}el = [System.Windows.Automation.AutomationElement]::FocusedElement
                if (${'$'}null -ne ${'$'}el) {
                    if (${'$'}el.Current.IsPassword) { return ${'$'}false }
                    ${'$'}vp = ${'$'}null
                    if (${'$'}el.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]${'$'}vp)) {
                        if (-not ${'$'}vp.Current.IsReadOnly) {
                            ${'$'}vp.SetValue(${'$'}winText)
                            return ${'$'}true
                        }
                    }
                }
            } catch {}
        }
        if (${'$'}allowPasteFallback) {
            try {
                ${'$'}prevClip = ${'$'}null
                ${'$'}hadText = [System.Windows.Forms.Clipboard]::ContainsText()
                if (${'$'}hadText) { ${'$'}prevClip = [System.Windows.Forms.Clipboard]::GetText() }
                [System.Windows.Forms.Clipboard]::SetText(${'$'}winText)
                [PbInput]::SendVk(0x11, ${'$'}false)
                [PbInput]::SendVk(0x41, ${'$'}false)
                [PbInput]::SendVk(0x41, ${'$'}true)
                [PbInput]::SendVk(0x56, ${'$'}false)
                [PbInput]::SendVk(0x56, ${'$'}true)
                [PbInput]::SendVk(0x11, ${'$'}true)
                Start-Sleep -Milliseconds 120
                if (${'$'}hadText -and ${'$'}null -ne ${'$'}prevClip) {
                    [System.Windows.Forms.Clipboard]::SetText(${'$'}prevClip)
                }
                return ${'$'}true
            } catch {}
        }
        return ${'$'}false
    }

    function Get-QuickFolders([string]${'$'}currentFolder) {
        ${'$'}dests = New-Object System.Collections.ArrayList
        ${'$'}seen = @{}
        ${'$'}userHome = [Environment]::GetFolderPath('UserProfile')
        ${'$'}candidates = @(
            @{ name = "Desktop"; path = [Environment]::GetFolderPath('Desktop') },
            @{ name = "Documents"; path = [Environment]::GetFolderPath('MyDocuments') },
            @{ name = "Downloads"; path = (Join-Path ${'$'}userHome "Downloads") },
            @{ name = "Pictures"; path = [Environment]::GetFolderPath('MyPictures') },
            @{ name = "Videos"; path = [Environment]::GetFolderPath('MyVideos') },
            @{ name = "Music"; path = [Environment]::GetFolderPath('MyMusic') }
        )
        if (-not [string]::IsNullOrWhiteSpace(${'$'}currentFolder) -and (Test-Path -LiteralPath ${'$'}currentFolder)) {
            try {
                ${'$'}parent = Split-Path -Path ${'$'}currentFolder -Parent
                if (-not [string]::IsNullOrWhiteSpace(${'$'}parent) -and (Test-Path -LiteralPath ${'$'}parent)) {
                    ${'$'}candidates = @(@{ name = "Parent Folder"; path = ${'$'}parent }) + ${'$'}candidates
                }
                Get-ChildItem -LiteralPath ${'$'}currentFolder -Directory -ErrorAction SilentlyContinue | Select-Object -First 8 | ForEach-Object {
                    ${'$'}candidates += @{ name = ${'$'}_.Name; path = ${'$'}_.FullName }
                }
            } catch {}
        }
        foreach (${'$'}c in ${'$'}candidates) {
            ${'$'}p = [string]${'$'}c.path
            if (-not [string]::IsNullOrWhiteSpace(${'$'}p) -and -not ${'$'}seen.ContainsKey(${'$'}p.ToLowerInvariant()) -and (Test-Path -LiteralPath ${'$'}p)) {
                ${'$'}seen[${'$'}p.ToLowerInvariant()] = ${'$'}true
                [void]${'$'}dests.Add(@{ name = [string]${'$'}c.name; path = ${'$'}p })
            }
        }
        return @(${'$'}dests)
    }

    function Get-ExplorerSelection {
        ${'$'}files = New-Object System.Collections.ArrayList
        ${'$'}currentFolder = ""
        try {
            ${'$'}fgHwnd = [PbInput]::GetForegroundHwnd()
            ${'$'}shell = New-Object -ComObject Shell.Application
            ${'$'}targetWin = ${'$'}null
            foreach (${'$'}w in ${'$'}shell.Windows()) {
                try {
                    if ([string]${'$'}w.FullName -notmatch 'explorer\.exe${'$'}') { continue }
                    if ([long]${'$'}w.HWND -eq ${'$'}fgHwnd) {
                        ${'$'}targetWin = ${'$'}w
                        break
                    }
                    if (${'$'}null -eq ${'$'}targetWin) { ${'$'}targetWin = ${'$'}w }
                } catch {}
            }
            if (${'$'}null -ne ${'$'}targetWin) {
                try {
                    ${'$'}folderObj = ${'$'}targetWin.Document.Folder
                    if (${'$'}null -ne ${'$'}folderObj -and ${'$'}null -ne ${'$'}folderObj.Self) {
                        ${'$'}currentFolder = [string]${'$'}folderObj.Self.Path
                    }
                } catch {}
                try {
                    ${'$'}sel = ${'$'}targetWin.Document.SelectedItems()
                    if (${'$'}null -ne ${'$'}sel) {
                        ${'$'}count = 0
                        foreach (${'$'}item in ${'$'}sel) {
                            if (${'$'}count -ge 50) { break }
                            ${'$'}ip = [string]${'$'}item.Path
                            ${'$'}in = [string]${'$'}item.Name
                            if (-not [string]::IsNullOrWhiteSpace(${'$'}ip) -and -not [string]::IsNullOrWhiteSpace(${'$'}in)) {
                                [void]${'$'}files.Add(@{ name = ${'$'}in; path = ${'$'}ip; isDir = [bool]${'$'}item.IsFolder })
                                ${'$'}count++
                            }
                        }
                    }
                } catch {}
            }
        } catch {}
        return @{
            t = "explorer_sel"
            folder = ${'$'}currentFolder
            files = @(${'$'}files)
            dests = @(Get-QuickFolders ${'$'}currentFolder)
        }
    }

    function Move-SelectedPcFiles(${'$'}sources, [string]${'$'}destDir) {
        if ([string]::IsNullOrWhiteSpace(${'$'}destDir)) { return "Destination path is empty" }
        ${'$'}destClean = ${'$'}destDir.Trim()
        if (-not [System.IO.Directory]::Exists(${'$'}destClean)) {
            [void][System.IO.Directory]::CreateDirectory(${'$'}destClean)
        }
        ${'$'}moved = 0
        ${'$'}failed = 0
        foreach (${'$'}src in ${'$'}sources) {
            ${'$'}sPath = ([string]${'$'}src).Trim()
            if ([string]::IsNullOrWhiteSpace(${'$'}sPath)) { continue }
            try {
                ${'$'}leaf = [System.IO.Path]::GetFileName(${'$'}sPath.TrimEnd('\', '/'))
                if ([string]::IsNullOrWhiteSpace(${'$'}leaf)) { ${'$'}failed++; continue }
                ${'$'}target = [System.IO.Path]::Combine(${'$'}destClean, ${'$'}leaf)
                if ([string]::Equals([System.IO.Path]::GetFullPath(${'$'}sPath), [System.IO.Path]::GetFullPath(${'$'}target), [System.StringComparison]::OrdinalIgnoreCase)) {
                    continue
                }
                if ([System.IO.File]::Exists(${'$'}sPath)) {
                    if ([System.IO.File]::Exists(${'$'}target)) {
                        ${'$'}stem = [System.IO.Path]::GetFileNameWithoutExtension(${'$'}leaf)
                        ${'$'}ext = [System.IO.Path]::GetExtension(${'$'}leaf)
                        ${'$'}n = 1
                        while ([System.IO.File]::Exists(${'$'}target)) {
                            ${'$'}target = [System.IO.Path]::Combine(${'$'}destClean, "${'$'}{stem}_${'$'}{n}${'$'}{ext}")
                            ${'$'}n++
                        }
                    }
                    [System.IO.File]::Move(${'$'}sPath, ${'$'}target)
                    ${'$'}moved++
                } elseif ([System.IO.Directory]::Exists(${'$'}sPath)) {
                    ${'$'}n = 1
                    while ([System.IO.Directory]::Exists(${'$'}target)) {
                        ${'$'}target = [System.IO.Path]::Combine(${'$'}destClean, "${'$'}{leaf}_${'$'}{n}")
                        ${'$'}n++
                    }
                    [System.IO.Directory]::Move(${'$'}sPath, ${'$'}target)
                    ${'$'}moved++
                } else {
                    ${'$'}failed++
                }
            } catch {
                ${'$'}failed++
            }
        }
        if (${'$'}failed -eq 0) {
            return "Moved ${'$'}moved item(s) to ${'$'}destClean"
        }
        return "Moved ${'$'}moved item(s), ${'$'}failed failed"
    }

    function Get-PcBrowserRoots {
        ${'$'}roots = New-Object System.Collections.ArrayList
        ${'$'}seen = @{}
        ${'$'}userHome = [Environment]::GetFolderPath('UserProfile')
        ${'$'}quick = @(
            @{ name = "Desktop"; path = [Environment]::GetFolderPath('Desktop') },
            @{ name = "Documents"; path = [Environment]::GetFolderPath('MyDocuments') },
            @{ name = "Downloads"; path = (Join-Path ${'$'}userHome "Downloads") },
            @{ name = "Pictures"; path = [Environment]::GetFolderPath('MyPictures') },
            @{ name = "Videos"; path = [Environment]::GetFolderPath('MyVideos') },
            @{ name = "Music"; path = [Environment]::GetFolderPath('MyMusic') }
        )
        foreach (${'$'}q in ${'$'}quick) {
            ${'$'}p = [string]${'$'}q.path
            if (-not [string]::IsNullOrWhiteSpace(${'$'}p) -and -not ${'$'}seen.ContainsKey(${'$'}p.ToLowerInvariant()) -and [System.IO.Directory]::Exists(${'$'}p)) {
                ${'$'}seen[${'$'}p.ToLowerInvariant()] = ${'$'}true
                [void]${'$'}roots.Add(@{ name = [string]${'$'}q.name; path = ${'$'}p })
            }
        }
        try {
            foreach (${'$'}d in [System.IO.DriveInfo]::GetDrives()) {
                if (${'$'}d.IsReady) {
                    ${'$'}dp = ${'$'}d.RootDirectory.FullName
                    if (-not ${'$'}seen.ContainsKey(${'$'}dp.ToLowerInvariant())) {
                        ${'$'}seen[${'$'}dp.ToLowerInvariant()] = ${'$'}true
                        ${'$'}label = if ([string]::IsNullOrWhiteSpace(${'$'}d.VolumeLabel)) { "Drive ${'$'}(${'$'}d.Name.TrimEnd('\'))" } else { "${'$'}(${'$'}d.VolumeLabel) (${'$'}(${'$'}d.Name.TrimEnd('\')))" }
                        [void]${'$'}roots.Add(@{ name = ${'$'}label; path = ${'$'}dp })
                    }
                }
            }
        } catch {}
        return @(${'$'}roots)
    }

    function Get-PcFileSystemEntries([string]${'$'}targetPath) {
        ${'$'}roots = @(Get-PcBrowserRoots)
        ${'$'}entries = New-Object System.Collections.ArrayList
        ${'$'}cleanPath = if (${'$'}null -eq ${'$'}targetPath) { "" } else { ${'$'}targetPath.Trim() }
        ${'$'}parentPath = ""
        ${'$'}err = ""

        if ([string]::IsNullOrWhiteSpace(${'$'}cleanPath)) {
            foreach (${'$'}r in ${'$'}roots) {
                [void]${'$'}entries.Add(@{ name = [string]${'$'}r.name; path = [string]${'$'}r.path; isDir = ${'$'}true; sizeBytes = [long]0; modifiedMs = [long]0 })
            }
            return @{ t = "fs_entries"; path = ""; parent = ""; entries = @(${'$'}entries); roots = ${'$'}roots; error = "" }
        }

        try {
            if (-not [System.IO.Directory]::Exists(${'$'}cleanPath)) {
                return @{ t = "fs_entries"; path = ${'$'}cleanPath; parent = ""; entries = @(); roots = ${'$'}roots; error = "Folder not found" }
            }
            ${'$'}di = New-Object System.IO.DirectoryInfo(${'$'}cleanPath)
            ${'$'}cleanPath = ${'$'}di.FullName
            if (${'$'}null -ne ${'$'}di.Parent) { ${'$'}parentPath = ${'$'}di.Parent.FullName }

            ${'$'}dirs = @()
            try { ${'$'}dirs = @(Get-ChildItem -LiteralPath ${'$'}cleanPath -Directory -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -First 150) } catch {}
            foreach (${'$'}d in ${'$'}dirs) {
                ${'$'}modMs = [long]([DateTimeOffset]${'$'}d.LastWriteTimeUtc).ToUnixTimeMilliseconds()
                [void]${'$'}entries.Add(@{ name = [string]${'$'}d.Name; path = [string]${'$'}d.FullName; isDir = ${'$'}true; sizeBytes = [long]0; modifiedMs = ${'$'}modMs })
            }
            ${'$'}files = @()
            try { ${'$'}files = @(Get-ChildItem -LiteralPath ${'$'}cleanPath -File -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -First 200) } catch {}
            foreach (${'$'}f in ${'$'}files) {
                ${'$'}modMs = [long]([DateTimeOffset]${'$'}f.LastWriteTimeUtc).ToUnixTimeMilliseconds()
                [void]${'$'}entries.Add(@{ name = [string]${'$'}f.Name; path = [string]${'$'}f.FullName; isDir = ${'$'}false; sizeBytes = [long]${'$'}f.Length; modifiedMs = ${'$'}modMs })
            }
        } catch {
            ${'$'}err = [string]${'$'}_.Exception.Message
        }
        return @{ t = "fs_entries"; path = ${'$'}cleanPath; parent = ${'$'}parentPath; entries = @(${'$'}entries); roots = ${'$'}roots; error = ${'$'}err }
    }

    function New-PcDirectory([string]${'$'}parentDir, [string]${'$'}folderName) {
        if ([string]::IsNullOrWhiteSpace(${'$'}parentDir) -or [string]::IsNullOrWhiteSpace(${'$'}folderName)) {
            return "Invalid folder name"
        }
        ${'$'}safeName = ${'$'}folderName.Trim()
        foreach (${'$'}ch in [System.IO.Path]::GetInvalidFileNameChars()) {
            ${'$'}safeName = ${'$'}safeName.Replace(${'$'}ch.ToString(), "")
        }
        if ([string]::IsNullOrWhiteSpace(${'$'}safeName) -or ${'$'}safeName -eq "." -or ${'$'}safeName -eq "..") {
            return "Invalid folder name"
        }
        try {
            ${'$'}full = [System.IO.Path]::Combine(${'$'}parentDir.Trim(), ${'$'}safeName)
            [void][System.IO.Directory]::CreateDirectory(${'$'}full)
            return "Created folder ${'$'}safeName"
        } catch {
            return "Could not create folder: ${'$'}(${'$'}_.Exception.Message)"
        }
    }

    function Rename-PcEntry([string]${'$'}sourcePath, [string]${'$'}newName) {
        if ([string]::IsNullOrWhiteSpace(${'$'}sourcePath) -or [string]::IsNullOrWhiteSpace(${'$'}newName)) {
            return "Invalid rename input"
        }
        ${'$'}safeName = ${'$'}newName.Trim()
        foreach (${'$'}ch in [System.IO.Path]::GetInvalidFileNameChars()) {
            ${'$'}safeName = ${'$'}safeName.Replace(${'$'}ch.ToString(), "")
        }
        if ([string]::IsNullOrWhiteSpace(${'$'}safeName) -or ${'$'}safeName -eq "." -or ${'$'}safeName -eq "..") {
            return "Invalid file name"
        }
        try {
            ${'$'}sClean = ${'$'}sourcePath.Trim()
            ${'$'}parent = [System.IO.Path]::GetDirectoryName(${'$'}sClean.TrimEnd('\', '/'))
            ${'$'}dest = [System.IO.Path]::Combine(${'$'}parent, ${'$'}safeName)
            if ([System.IO.File]::Exists(${'$'}sClean)) {
                [System.IO.File]::Move(${'$'}sClean, ${'$'}dest)
                return "Renamed to ${'$'}safeName"
            } elseif ([System.IO.Directory]::Exists(${'$'}sClean)) {
                [System.IO.Directory]::Move(${'$'}sClean, ${'$'}dest)
                return "Renamed to ${'$'}safeName"
            }
            return "Item not found"
        } catch {
            return "Rename failed: ${'$'}(${'$'}_.Exception.Message)"
        }
    }

    function Remove-PcEntriesToRecycleBin(${'$'}paths) {
        ${'$'}deleted = 0
        ${'$'}failed = 0
        try { Add-Type -AssemblyName Microsoft.VisualBasic -ErrorAction Stop } catch {}
        foreach (${'$'}p in ${'$'}paths) {
            ${'$'}sPath = ([string]${'$'}p).Trim()
            if ([string]::IsNullOrWhiteSpace(${'$'}sPath)) { continue }
            try {
                if ([System.IO.File]::Exists(${'$'}sPath)) {
                    [Microsoft.VisualBasic.FileIO.FileSystem]::DeleteFile(
                        ${'$'}sPath,
                        [Microsoft.VisualBasic.FileIO.UIOption]::OnlyErrorDialogs,
                        [Microsoft.VisualBasic.FileIO.RecycleOption]::SendToRecycleBin
                    )
                    ${'$'}deleted++
                } elseif ([System.IO.Directory]::Exists(${'$'}sPath)) {
                    [Microsoft.VisualBasic.FileIO.FileSystem]::DeleteDirectory(
                        ${'$'}sPath,
                        [Microsoft.VisualBasic.FileIO.UIOption]::OnlyErrorDialogs,
                        [Microsoft.VisualBasic.FileIO.RecycleOption]::SendToRecycleBin
                    )
                    ${'$'}deleted++
                } else {
                    ${'$'}failed++
                }
            } catch {
                ${'$'}failed++
            }
        }
        if (${'$'}failed -eq 0) { return "Sent ${'$'}deleted item(s) to Recycle Bin" }
        return "Recycled ${'$'}deleted item(s), ${'$'}failed failed"
    }

    Write-Host "=========================================================" -ForegroundColor Cyan
    Write-Host "  PulseBeam Remote PC Companion (100% E2EE ChaCha20)" -ForegroundColor Cyan
    Write-Host "  Connecting to ${'$'}{hostIp}:${'$'}{tcpPort} (UDP ${'$'}udpPort)..." -ForegroundColor Gray
    Write-Host "=========================================================" -ForegroundColor Cyan

    ${'$'}udp = New-Object System.Net.Sockets.UdpClient(0)
    try {
        ${'$'}udp.Client.IOControl(-1744830452, [byte[]]@(0, 0, 0, 0), ${'$'}null) | Out-Null
    } catch {}
    ${'$'}localUdpPort = ([System.Net.IPEndPoint]${'$'}udp.Client.LocalEndPoint).Port
    ${'$'}udp.Client.ReceiveTimeout = 20

    ${'$'}tcpReadBuf = New-Object byte[] 8192
    ${'$'}tcpPending = New-Object 'System.Collections.Generic.List[byte]'
    ${'$'}remoteEp = New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Any, 0)
    ${'$'}pcName = [System.Environment]::MachineName
    ${'$'}maxReconnects = 5
    ${'$'}attempt = 0

    try {
        while (${'$'}true) {
            ${'$'}tcp = ${'$'}null
            ${'$'}stream = ${'$'}null
            ${'$'}writer = ${'$'}null
            ${'$'}tcpPending.Clear()
            ${'$'}shouldReconnect = ${'$'}false

            try {
                ${'$'}tcp = New-Object System.Net.Sockets.TcpClient
                ${'$'}tcp.NoDelay = ${'$'}true
                ${'$'}connectResult = ${'$'}tcp.BeginConnect(${'$'}hostIp, ${'$'}tcpPort, ${'$'}null, ${'$'}null)
                if (-not ${'$'}connectResult.AsyncWaitHandle.WaitOne(5000, ${'$'}false)) {
                    throw "Timed out connecting to ${'$'}{hostIp}:${'$'}{tcpPort}. Make sure Windows is connected to your phone's PulseBeam hotspot."
                }
                ${'$'}tcp.EndConnect(${'$'}connectResult)

                ${'$'}stream = ${'$'}tcp.GetStream()
                ${'$'}stream.ReadTimeout = 5000
                ${'$'}writer = New-Object System.IO.StreamWriter(${'$'}stream, (New-Object System.Text.UTF8Encoding(${'$'}false)))
                ${'$'}writer.AutoFlush = ${'$'}true

                if (-not (Write-EncryptedJson ${'$'}writer @{ t = "auth"; token = ${'$'}token; udpPort = ${'$'}localUdpPort; pcName = ${'$'}pcName })) {
                    throw "Failed to send authentication packet to Android."
                }

                ${'$'}authWait = [System.Diagnostics.Stopwatch]::StartNew()
                ${'$'}respRaw = ${'$'}null
                while (${'$'}authWait.ElapsedMilliseconds -lt 5000) {
                    ${'$'}rc = Read-TcpBytesIntoBuffer ${'$'}stream ${'$'}tcpReadBuf ${'$'}tcpPending
                    if (${'$'}rc -lt 0) { break }
                    ${'$'}respRaw = Take-NextLine ${'$'}tcpPending
                    if (${'$'}null -ne ${'$'}respRaw) { break }
                    Start-Sleep -Milliseconds 10
                }
                if ([string]::IsNullOrWhiteSpace(${'$'}respRaw)) {
                    throw "Connection closed by Android during authentication. Re-download PulseBeam-Remote.cmd from the portal."
                }
                ${'$'}respPlain = [PbCrypto]::DecryptLine(${'$'}e2eeKey, ${'$'}respRaw, ${'$'}tcpAad)
                ${'$'}respObj = ${'$'}respPlain | ConvertFrom-Json
                if (-not ${'$'}respObj.ok) {
                    Write-Host "Session token expired or rejected by Android. Re-download PulseBeam-Remote.cmd from the active portal." -ForegroundColor Yellow
                    break
                }

                ${'$'}attempt = 0
                Write-Host "E2EE Connected! Mouse, Keyboard, Clipboard & Apps are protected." -ForegroundColor Green
                Write-Host "Keep this window open while controlling your PC. Press Ctrl+C to stop." -ForegroundColor DarkGray
                Send-UdpHello

                try {
                    ${'$'}apps = @(Get-DiscoveredApps | Where-Object { ${'$'}null -ne ${'$'}_ })
                    if (${'$'}apps.Count -gt 0) {
                        [void](Write-EncryptedJson ${'$'}writer @{ t = "apps"; items = ${'$'}apps })
                    }
                } catch {}

                ${'$'}lastClip = ""
                try {
                    if ([System.Windows.Forms.Clipboard]::ContainsText()) {
                        ${'$'}lastClip = [System.Windows.Forms.Clipboard]::GetText()
                    }
                } catch {}

                ${'$'}lastCtxSig = ""
                ${'$'}lastExplorerSig = ""
                ${'$'}lastSeq = -1
                ${'$'}watch = [System.Diagnostics.Stopwatch]::StartNew()
                ${'$'}lastCheckMs = 0L
                ${'$'}lastExplorerCheckMs = 0L
                ${'$'}lastActivityMs = 0L
                ${'$'}lastUdpHelloMs = 0L
                ${'$'}lastMirrorMs = 0L
                ${'$'}udpSeen = ${'$'}false
                ${'$'}pcMirrorOn = ${'$'}false

                try {
                    ${'$'}initCtx = Get-ActiveWindowContext
                    [void](Write-EncryptedJson ${'$'}writer ${'$'}initCtx)
                    ${'$'}lastCtxSig = "${'$'}(${'$'}initCtx.hwnd)|${'$'}(${'$'}initCtx.focusHwnd)|${'$'}(${'$'}initCtx.title)|${'$'}(${'$'}initCtx.typing)|${'$'}(${'$'}initCtx.text.Length)|${'$'}(${'$'}initCtx.selection)"
                } catch {}

                while (${'$'}tcp.Connected) {
                    ${'$'}hadIo = ${'$'}false

                    try {
                        if (${'$'}tcp.Client.Poll(0, [System.Net.Sockets.SelectMode]::SelectRead) -and ${'$'}tcp.Client.Available -eq 0) {
                            Write-Host "Android closed the remote session." -ForegroundColor Yellow
                            ${'$'}shouldReconnect = ${'$'}false
                            break
                        }
                    } catch {
                        ${'$'}shouldReconnect = ${'$'}true
                        break
                    }

                    # 1. Drain E2EE UDP low-latency pointer packets
                    try {
                        while (${'$'}udp.Available -gt 0) {
                            try {
                                ${'$'}encBytes = ${'$'}udp.Receive([ref]${'$'}remoteEp)
                                ${'$'}plainBytes = [PbCrypto]::Decrypt(${'$'}e2eeKey, ${'$'}encBytes, ${'$'}udpAad)
                                ${'$'}line = [System.Text.Encoding]::ASCII.GetString(${'$'}plainBytes).Trim()
                                ${'$'}p = ${'$'}line.Split(' ')
                                if (${'$'}p.Length -ge 4 -and ${'$'}p[0] -eq 'M') {
                                    ${'$'}seq = [int]${'$'}p[1]
                                    if (${'$'}seq -gt ${'$'}lastSeq -or (${'$'}lastSeq - ${'$'}seq) -gt 5000) {
                                        ${'$'}lastSeq = ${'$'}seq
                                        [PbInput]::MoveMouse([int]${'$'}p[2], [int]${'$'}p[3])
                                    }
                                } elseif (${'$'}p.Length -ge 4 -and ${'$'}p[0] -eq 'W') {
                                    ${'$'}seq = [int]${'$'}p[1]
                                    if (${'$'}seq -gt ${'$'}lastSeq -or (${'$'}lastSeq - ${'$'}seq) -gt 5000) {
                                        ${'$'}lastSeq = ${'$'}seq
                                        [PbInput]::MouseWheel([int]${'$'}p[2], (${'$'}p[3] -eq '1'))
                                    }
                                }
                                ${'$'}udpSeen = ${'$'}true
                                ${'$'}hadIo = ${'$'}true
                            } catch {
                                break
                            }
                        }
                    } catch {}

                    # 2. Drain E2EE TCP commands using non-blocking byte buffer
                    try {
                        ${'$'}rc = Read-TcpBytesIntoBuffer ${'$'}stream ${'$'}tcpReadBuf ${'$'}tcpPending
                        if (${'$'}rc -lt 0) {
                            ${'$'}shouldReconnect = ${'$'}true
                            break
                        }
                        if (${'$'}rc -gt 0) { ${'$'}hadIo = ${'$'}true }
                    } catch {
                        ${'$'}shouldReconnect = ${'$'}true
                        break
                    }

                    ${'$'}tcpWriteFailed = ${'$'}false
                    while (${'$'}true) {
                        ${'$'}rawTcpLine = Take-NextLine ${'$'}tcpPending
                        if (${'$'}null -eq ${'$'}rawTcpLine) { break }
                        if ([string]::IsNullOrWhiteSpace(${'$'}rawTcpLine)) { continue }
                        ${'$'}hadIo = ${'$'}true
                        try {
                            ${'$'}tcpLine = [PbCrypto]::DecryptLine(${'$'}e2eeKey, ${'$'}rawTcpLine, ${'$'}tcpAad)
                            ${'$'}msg = ${'$'}tcpLine | ConvertFrom-Json
                            switch (${'$'}msg.t) {
                                "ping" {
                                    if (-not (Write-EncryptedJson ${'$'}writer @{ t = "pong"; ts = ${'$'}msg.ts })) {
                                        ${'$'}tcpWriteFailed = ${'$'}true
                                    }
                                }
                                "move" {
                                    [PbInput]::MoveMouse([int]${'$'}msg.dx, [int]${'$'}msg.dy)
                                }
                                "scroll" {
                                    [PbInput]::MouseWheel([int]${'$'}msg.d, [bool]${'$'}msg.h)
                                }
                                "lock" {
                                    [PbInput]::ReleaseAllButtons()
                                    [void](Write-EncryptedJson ${'$'}writer @{ t = "btn_state"; leftHeld = ${'$'}false })
                                    Start-Process "rundll32.exe" -ArgumentList "user32.dll,LockWorkStation"
                                }
                                "start" {
                                    [PbInput]::SendVk(0x5B, ${'$'}false)
                                    [PbInput]::SendVk(0x5B, ${'$'}true)
                                }
                                "frame" {
                                    if (${'$'}msg.jpg) {
                                        ${'$'}fBytes = [Convert]::FromBase64String([string]${'$'}msg.jpg)
                                        [PbScreenWindow]::ShowFrame(${'$'}fBytes)
                                    }
                                }
                                "frame_stop" {
                                    [PbScreenWindow]::CloseWindow()
                                }
                                "pc_mirror" {
                                    ${'$'}pcMirrorOn = [bool]${'$'}msg.on
                                }
                                "click" {
                                    switch ("${'$'}(${'$'}msg.btn)_${'$'}(${'$'}msg.action)") {
                                        "left_click"   {
                                            [PbInput]::EndLeftHold()
                                            [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_LEFTDOWN)
                                            [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_LEFTUP)
                                        }
                                        "left_dbl"     {
                                            [PbInput]::EndLeftHold()
                                            [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_LEFTDOWN); [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_LEFTUP)
                                            [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_LEFTDOWN); [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_LEFTUP)
                                        }
                                        "left_down"        { [PbInput]::BeginLeftHold(${'$'}false) }
                                        "left_select_down" { [PbInput]::BeginLeftHold(${'$'}false) }
                                        "left_drag_start"  { [PbInput]::BeginLeftHold(${'$'}true) }
                                        "left_up"          { [PbInput]::EndLeftHold() }
                                        "right_click"      { [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_RIGHTDOWN); [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_RIGHTUP) }
                                        "middle_click"     { [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_MIDDLEDOWN); [PbInput]::MouseButton([PbInput]::MOUSEEVENTF_MIDDLEUP) }
                                    }
                                }
                                "text" {
                                    [PbInput]::SendUnicode([string]${'$'}msg.s)
                                }
                                "set_text" {
                                    ${'$'}allowPaste = [bool]${'$'}msg.replace
                                    ${'$'}silentSync = [bool]${'$'}msg.silent
                                    if (-not (Set-FocusedUiaText ([string]${'$'}msg.s) ${'$'}allowPaste)) {
                                        if (-not ${'$'}silentSync) {
                                            [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = "App uses direct keystroke mode" })
                                        }
                                    } elseif (-not ${'$'}silentSync) {
                                        try {
                                            ${'$'}ctxNow = Get-ActiveWindowContext
                                            [void](Write-EncryptedJson ${'$'}writer ${'$'}ctxNow)
                                        } catch {}
                                    }
                                }
                                "req_ctx" {
                                    try {
                                        ${'$'}ctxNow = Get-ActiveWindowContext
                                        [void](Write-EncryptedJson ${'$'}writer ${'$'}ctxNow)
                                        ${'$'}expNow = Get-ExplorerSelection
                                        [void](Write-EncryptedJson ${'$'}writer ${'$'}expNow)
                                    } catch {}
                                }
                                "move_files" {
                                    ${'$'}resMsg = Move-SelectedPcFiles @(${'$'}msg.sources) ([string]${'$'}msg.dest)
                                    [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = ${'$'}resMsg })
                                    try {
                                        ${'$'}expAfter = Get-ExplorerSelection
                                        [void](Write-EncryptedJson ${'$'}writer ${'$'}expAfter)
                                    } catch {}
                                    if (${'$'}msg.refreshPath) {
                                        try {
                                            ${'$'}fsAfter = Get-PcFileSystemEntries ([string]${'$'}msg.refreshPath)
                                            [void](Write-EncryptedJson ${'$'}writer ${'$'}fsAfter)
                                        } catch {}
                                    }
                                }
                                "fs_list" {
                                    try {
                                        ${'$'}fsRes = Get-PcFileSystemEntries ([string]${'$'}msg.path)
                                        [void](Write-EncryptedJson ${'$'}writer ${'$'}fsRes)
                                    } catch {}
                                }
                                "fs_mkdir" {
                                    ${'$'}mkMsg = New-PcDirectory ([string]${'$'}msg.parent) ([string]${'$'}msg.name)
                                    [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = ${'$'}mkMsg })
                                    try {
                                        ${'$'}fsAfter = Get-PcFileSystemEntries ([string]${'$'}msg.parent)
                                        [void](Write-EncryptedJson ${'$'}writer ${'$'}fsAfter)
                                    } catch {}
                                }
                                "fs_rename" {
                                    ${'$'}rnMsg = Rename-PcEntry ([string]${'$'}msg.path) ([string]${'$'}msg.newName)
                                    [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = ${'$'}rnMsg })
                                    if (${'$'}msg.refreshPath) {
                                        try {
                                            ${'$'}fsAfter = Get-PcFileSystemEntries ([string]${'$'}msg.refreshPath)
                                            [void](Write-EncryptedJson ${'$'}writer ${'$'}fsAfter)
                                        } catch {}
                                    }
                                }
                                "fs_delete" {
                                    ${'$'}delMsg = Remove-PcEntriesToRecycleBin @(${'$'}msg.paths)
                                    [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = ${'$'}delMsg })
                                    if (${'$'}msg.refreshPath) {
                                        try {
                                            ${'$'}fsAfter = Get-PcFileSystemEntries ([string]${'$'}msg.refreshPath)
                                            [void](Write-EncryptedJson ${'$'}writer ${'$'}fsAfter)
                                        } catch {}
                                    }
                                }
                                "fs_open" {
                                    try {
                                        ${'$'}op = ([string]${'$'}msg.path).Trim()
                                        if (-not [string]::IsNullOrWhiteSpace(${'$'}op) -and (Test-Path -LiteralPath ${'$'}op)) {
                                            Start-Process -FilePath ${'$'}op
                                            [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = "Opened on PC" })
                                        }
                                    } catch {
                                        [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = "Could not open item" })
                                    }
                                }
                                "key" {
                                    Invoke-KeyAction ${'$'}msg
                                }
                                "clip" {
                                    try {
                                        ${'$'}txt = [string]${'$'}msg.text
                                        if (-not [string]::IsNullOrEmpty(${'$'}txt) -and ${'$'}txt -ne ${'$'}lastClip) {
                                            ${'$'}lastClip = ${'$'}txt
                                            [System.Windows.Forms.Clipboard]::SetText(${'$'}txt)
                                        }
                                    } catch {}
                                }
                                "launch" {
                                    try {
                                        Invoke-LaunchCommand ([string]${'$'}msg.cmd)
                                        if (-not (Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = "Opened " + ${'$'}msg.app })) {
                                            ${'$'}tcpWriteFailed = ${'$'}true
                                        }
                                    } catch {
                                        if (-not (Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = "Could not open " + ${'$'}msg.app })) {
                                            ${'$'}tcpWriteFailed = ${'$'}true
                                        }
                                    }
                                }
                            }
                        } catch {}
                        if (${'$'}tcpWriteFailed) { break }
                    }
                    if (${'$'}tcpWriteFailed) {
                        ${'$'}shouldReconnect = ${'$'}true
                        break
                    }

                    # 3. Check held-button timeout, foreground window context, clipboard & Explorer selection
                    ${'$'}nowMs = ${'$'}watch.ElapsedMilliseconds
                    if (${'$'}hadIo) { ${'$'}lastActivityMs = ${'$'}nowMs }
                    if ([PbInput]::ReleaseHeldIfTimedOut(30)) {
                        [void](Write-EncryptedJson ${'$'}writer @{ t = "btn_state"; leftHeld = ${'$'}false })
                        [void](Write-EncryptedJson ${'$'}writer @{ t = "ack"; msg = "Auto-released stuck mouse button" })
                    }
                    ${'$'}fgDirty = [PbInput]::ConsumeForegroundDirty()
                    if (${'$'}fgDirty -or (${'$'}nowMs - ${'$'}lastCheckMs) -ge 220) {
                        ${'$'}lastCheckMs = ${'$'}nowMs
                        try {
                            if ([System.Windows.Forms.Clipboard]::ContainsText()) {
                                ${'$'}currClip = [System.Windows.Forms.Clipboard]::GetText()
                                if (-not [string]::IsNullOrEmpty(${'$'}currClip) -and ${'$'}currClip -ne ${'$'}lastClip) {
                                    ${'$'}lastClip = ${'$'}currClip
                                    if (-not (Write-EncryptedJson ${'$'}writer @{ t = "clip"; text = ${'$'}currClip })) {
                                        ${'$'}shouldReconnect = ${'$'}true
                                        break
                                    }
                                }
                            }
                        } catch {}

                        try {
                            ${'$'}ctx = Get-ActiveWindowContext
                            ${'$'}ctxSig = "${'$'}(${'$'}ctx.hwnd)|${'$'}(${'$'}ctx.focusHwnd)|${'$'}(${'$'}ctx.title)|${'$'}(${'$'}ctx.typing)|${'$'}(${'$'}ctx.uiaText)|${'$'}(${'$'}ctx.text.GetHashCode())|${'$'}(${'$'}ctx.selection)"
                            if (${'$'}fgDirty -or ${'$'}ctxSig -ne ${'$'}lastCtxSig) {
                                ${'$'}lastCtxSig = ${'$'}ctxSig
                                if (-not (Write-EncryptedJson ${'$'}writer ${'$'}ctx)) {
                                    ${'$'}shouldReconnect = ${'$'}true
                                    break
                                }
                            }
                        } catch {}
                    }

                    if ((${'$'}nowMs - ${'$'}lastExplorerCheckMs) -ge 650) {
                        ${'$'}lastExplorerCheckMs = ${'$'}nowMs
                        try {
                            ${'$'}exp = Get-ExplorerSelection
                            ${'$'}expSig = "${'$'}(${'$'}exp.folder)|" + ((${'$'}exp.files | ForEach-Object { ${'$'}_.path }) -join ";")
                            if (${'$'}expSig -ne ${'$'}lastExplorerSig) {
                                ${'$'}lastExplorerSig = ${'$'}expSig
                                if (-not (Write-EncryptedJson ${'$'}writer ${'$'}exp)) {
                                    ${'$'}shouldReconnect = ${'$'}true
                                    break
                                }
                            }
                        } catch {}
                    }

                    if (-not ${'$'}udpSeen -and (${'$'}nowMs - ${'$'}lastUdpHelloMs) -ge 3000) {
                        ${'$'}lastUdpHelloMs = ${'$'}nowMs
                        Send-UdpHello
                    }

                    if (${'$'}pcMirrorOn -and (${'$'}nowMs - ${'$'}lastMirrorMs) -ge 180) {
                        ${'$'}lastMirrorMs = ${'$'}nowMs
                        try {
                            ${'$'}scrBytes = [PbScreenWindow]::CaptureScreenJpeg(480)
                            if (${'$'}scrBytes.Length -gt 0) {
                                ${'$'}scrB64 = [Convert]::ToBase64String(${'$'}scrBytes)
                                if (-not (Write-EncryptedJson ${'$'}writer @{ t = "pc_frame"; jpg = ${'$'}scrB64 })) {
                                    ${'$'}shouldReconnect = ${'$'}true
                                    break
                                }
                            }
                        } catch {}
                    }

                    if ((${'$'}nowMs - ${'$'}lastActivityMs) -lt 500) {
                        Start-Sleep -Milliseconds 4
                    } else {
                        Start-Sleep -Milliseconds 16
                    }
                }
            } catch {
                if (${'$'}attempt -eq 0 -and -not ${'$'}shouldReconnect) {
                    throw
                }
            } finally {
                try { [PbInput]::ReleaseAllButtons() } catch {}
                try { if (${'$'}writer) { ${'$'}writer.Dispose() } } catch {}
                try { if (${'$'}tcp) { ${'$'}tcp.Close() } } catch {}
            }

            if (-not ${'$'}shouldReconnect) { break }
            ${'$'}attempt++
            if (${'$'}attempt -gt ${'$'}maxReconnects) {
                Write-Host "Lost connection to Android after ${'$'}maxReconnects reconnect attempts. Exiting cleanly." -ForegroundColor Yellow
                break
            }
            Write-Host "Connection interrupted. Reconnecting (${'$'}attempt/${'$'}maxReconnects)..." -ForegroundColor Yellow
            Start-Sleep -Seconds 2
        }
    } finally {
        try { [PbInput]::ReleaseAllButtons() } catch {}
        try { [PbInput]::StopForegroundHook() } catch {}
        try { [PbScreenWindow]::CloseWindow() } catch {}
        try { ${'$'}udp.Close() } catch {}
    }
} catch {
    Write-Host ""
    Write-Host "[PulseBeam Remote Error] ${'$'}(${'$'}_.Exception.Message)" -ForegroundColor Red
    exit 1
}
        """.trimIndent().replace("\n", "\r\n")
    }
}
