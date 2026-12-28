package com.example

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.content.Intent
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

enum class BiometricStatus {
    AVAILABLE,
    NOT_ENROLLED,
    UNAVAILABLE
}

object AppLockBiometricHelper {

    fun checkBiometricStatus(context: Context): BiometricStatus {
        val manager = BiometricManager.from(context)
        val result = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        return when (result) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NOT_ENROLLED
            else -> BiometricStatus.UNAVAILABLE
        }
    }

    fun canUseDeviceCredential(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val res = BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            if (res == BiometricManager.BIOMETRIC_SUCCESS) return true
        }
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isDeviceSecure == true
    }

    fun canUseBiometricOrDeviceCredential(context: Context): Boolean {
        return checkBiometricStatus(context) == BiometricStatus.AVAILABLE || canUseDeviceCredential(context)
    }

    fun openBiometricEnrollSettings(activity: FragmentActivity) {
        val enrollIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                putExtra(
                    Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.BIOMETRIC_WEAK
                )
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        try {
            activity.startActivity(enrollIntent)
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(activity, "Open Android Settings > Security to set up Fingerprint or Screen Lock.", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Volatile
    var isAuthenticating: Boolean = false

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String?,
        allowDeviceCredentialFallback: Boolean,
        onSuccess: () -> Unit,
        onFallbackRequested: () -> Unit = {},
        onCancelled: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    isAuthenticating = false
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    isAuthenticating = false
                    when (errorCode) {
                        BiometricPrompt.ERROR_NEGATIVE_BUTTON -> onFallbackRequested()
                        BiometricPrompt.ERROR_USER_CANCELED,
                        BiometricPrompt.ERROR_CANCELED -> onCancelled()
                        else -> onError(errString.toString())
                    }
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onError("Not recognized. Try again.")
                }
            }
        )

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setConfirmationRequired(false)

        val bioStatus = checkBiometricStatus(activity)
        if (allowDeviceCredentialFallback && canUseDeviceCredential(activity)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
        } else {
            if (bioStatus != BiometricStatus.AVAILABLE) {
                onError(
                    if (bioStatus == BiometricStatus.NOT_ENROLLED) {
                        "Set up a device PIN/Pattern or enroll a fingerprint in Android Settings."
                    } else {
                        "Biometric hardware is unavailable on this device."
                    }
                )
                return
            }
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            builder.setNegativeButtonText(negativeButtonText ?: "Cancel")
        }

        try {
            isAuthenticating = true
            prompt.authenticate(builder.build())
        } catch (e: Exception) {
            isAuthenticating = false
            onError(e.localizedMessage ?: "Unable to start biometric prompt.")
        }
    }
}

class AppLockOverlay(
    private val activity: FragmentActivity,
    private val lockManager: AppLockManager,
    private val colBg: Int,
    private val colSurface: Int,
    private val colLine: Int,
    private val colText: Int,
    private val colDim: Int,
    private val colAccent: Int,
    private val onUnlocked: () -> Unit
) : FrameLayout(activity) {

    private val dp = activity.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val isDarkUi = androidx.core.graphics.ColorUtils.calculateLuminance(colBg) < 0.5
    private val palette = AppleDesignTokens.palette(activity, if (isDarkUi) "dark" else "light", isDarkUi)
    private var pinBuffer = StringBuilder()
    private lateinit var statusTv: TextView
    private lateinit var pinDotsTv: TextView
    private var patternView: PatternLockView? = null
    private var biometricAutoLaunched = false

    private val lockoutTickRunnable = object : Runnable {
        override fun run() {
            val rem = lockManager.stateMachine.remainingLockoutMs(System.currentTimeMillis())
            if (rem > 0L) {
                val secs = ((rem + 999L) / 1000L).toInt()
                statusTv.text = "Too many attempts · Try again in ${secs}s"
                statusTv.setTextColor(palette.red)
                handler.postDelayed(this, 500L)
            } else {
                statusTv.text = defaultHintText()
                statusTv.setTextColor(colDim)
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
        setBackgroundColor(colBg)
        elevation = 48f * dp
        buildUi()
    }

    private fun defaultHintText(): String {
        return when (lockManager.getLockType()) {
            LockType.BIOMETRIC -> {
                if (AppLockBiometricHelper.checkBiometricStatus(activity) == BiometricStatus.AVAILABLE) {
                    "Verify with fingerprint or face recognition"
                } else {
                    "Verify with Fingerprint, Face, or Device PIN"
                }
            }
            LockType.PIN -> "Enter your 4–8 digit PIN"
            LockType.PATTERN -> "Draw your unlock pattern"
            LockType.NONE -> ""
        }
    }

    private fun buildUi() {
        removeAllViews()
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((28 * dp).toInt(), (48 * dp).toInt(), (28 * dp).toInt(), (32 * dp).toInt())
        }

        val badgeSize = (68 * dp).toInt()
        val icon = FrameLayout(activity).apply {
            background = AppleUi.roundedDrawable(
                activity,
                Color.argb(32, Color.red(colAccent), Color.green(colAccent), Color.blue(colAccent)),
                34f,
                Color.argb(120, Color.red(colAccent), Color.green(colAccent), Color.blue(colAccent)),
                1.0f
            )
            contentDescription = "Pulse Horizon Locked"
            addView(ImageView(activity).apply {
                setImageDrawable(AppleUi.symbolDrawable(activity, "lock", colAccent, 28f))
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
        }
        container.addView(icon, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val titleTv = TextView(activity).apply {
            text = "Pulse Horizon Locked"
            setTextColor(colText)
            AppleType.apply(this, AppleType.Role.TITLE_2, bold = true)
            gravity = Gravity.CENTER
            setPadding(0, (18 * dp).toInt(), 0, (6 * dp).toInt())
        }
        container.addView(titleTv)

        statusTv = TextView(activity).apply {
            text = defaultHintText()
            setTextColor(colDim)
            AppleType.apply(this, AppleType.Role.SUBHEAD, tabular = true)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (22 * dp).toInt())
        }
        container.addView(statusTv)

        val lockType = lockManager.getLockType()
        when (lockType) {
            LockType.PIN -> buildPinSection(container)
            LockType.PATTERN -> buildPatternSection(container)
            LockType.BIOMETRIC -> buildBiometricOnlySection(container)
            LockType.NONE -> {}
        }

        if (lockManager.isBiometricEnabled() && (lockType == LockType.PIN || lockType == LockType.PATTERN)) {
            val bioReady = AppLockBiometricHelper.checkBiometricStatus(activity) == BiometricStatus.AVAILABLE
            val btnLabel = if (bioReady) {
                "Unlock with Fingerprint / Face"
            } else {
                "Unlock with Fingerprint / Device PIN"
            }
            val bioBtn = createSecondaryButton(btnLabel) {
                triggerBiometricPrompt()
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (20 * dp).toInt()
            }
            container.addView(bioBtn, lp)
        }

        scroll.addView(
            container,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun buildPinSection(parent: LinearLayout) {
        pinDotsTv = TextView(activity).apply {
            text = "○ ○ ○ ○"
            setTextColor(colText)
            AppleType.apply(this, AppleType.Role.TITLE_1, bold = true)
            letterSpacing = 0.24f
            gravity = Gravity.CENTER
            setPadding(0, (6 * dp).toInt(), 0, (22 * dp).toInt())
        }
        parent.addView(pinDotsTv)

        val keypad = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("⌫", "0", "✓")
        )
        val keySize = (68 * dp).toInt()
        val keyGap = (10 * dp).toInt()

        for (row in rows) {
            val rowLayout = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (label in row) {
                val isConfirm = label == "✓"
                val isDelete = label == "⌫"
                val btnFill = when {
                    isConfirm -> colAccent
                    isDelete -> Color.TRANSPARENT
                    else -> colSurface
                }
                val btnStroke = if (isDelete) Color.TRANSPARENT else colLine
                val btn = TextView(activity).apply {
                    text = label
                    AppleType.apply(
                        this,
                        if (isConfirm || isDelete) AppleType.Role.TITLE_3 else AppleType.Role.TITLE_2,
                        bold = !isDelete
                    )
                    setTextColor(
                        when {
                            isConfirm -> palette.accentOnFill
                            isDelete -> colDim
                            else -> colText
                        }
                    )
                    gravity = Gravity.CENTER
                    background = AppleUi.rippleSurface(
                        activity,
                        palette,
                        btnFill,
                        cornerRadiusDp = 34f,
                        strokeColor = btnStroke,
                        strokeDp = 0.85f
                    )
                    isClickable = true
                    isFocusable = true
                    contentDescription = when (label) {
                        "⌫" -> "Backspace"
                        "✓" -> "Unlock"
                        else -> "Digit $label"
                    }
                    setOnClickListener { onPinKeyTap(label) }
                    AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.80f, hapticOnDown = true)
                }
                val lp = LinearLayout.LayoutParams(keySize, keySize).apply {
                    setMargins(keyGap, keyGap / 2, keyGap, keyGap / 2)
                }
                rowLayout.addView(btn, lp)
            }
            keypad.addView(rowLayout)
        }
        parent.addView(keypad)
    }

    private fun onPinKeyTap(key: String) {
        val rem = lockManager.stateMachine.remainingLockoutMs(System.currentTimeMillis())
        if (rem > 0L) {
            handler.removeCallbacks(lockoutTickRunnable)
            handler.post(lockoutTickRunnable)
            return
        }
        when (key) {
            "⌫" -> {
                if (pinBuffer.isNotEmpty()) {
                    pinBuffer.deleteCharAt(pinBuffer.length - 1)
                    refreshPinDots()
                }
            }
            "✓" -> submitPin()
            else -> {
                if (pinBuffer.length < 8) {
                    pinBuffer.append(key)
                    refreshPinDots()
                }
            }
        }
    }

    private fun refreshPinDots() {
        val count = pinBuffer.length
        pinDotsTv.text = if (count == 0) {
            "○ ○ ○ ○"
        } else {
            List(count) { "●" }.joinToString(" ")
        }
        if (statusTv.currentTextColor != colDim) {
            statusTv.text = defaultHintText()
            statusTv.setTextColor(colDim)
        }
    }

    private fun submitPin() {
        val candidate = pinBuffer.toString()
        if (!AppLockCrypto.isValidPin(candidate)) {
            statusTv.text = "Enter at least 4 digits"
            statusTv.setTextColor(palette.red)
            AppleMotion.shakeError(pinDotsTv)
            return
        }
        if (lockManager.verifyPin(candidate)) {
            AppleMotion.hapticConfirm(this)
            pinBuffer.setLength(0)
            lockManager.stateMachine.recordSuccess()
            onUnlocked()
        } else {
            pinBuffer.setLength(0)
            refreshPinDots()
            AppleMotion.shakeError(pinDotsTv)
            val lockout = lockManager.stateMachine.recordFailure(System.currentTimeMillis())
            if (lockout > 0L) {
                handler.removeCallbacks(lockoutTickRunnable)
                handler.post(lockoutTickRunnable)
            } else {
                val left = (AppLockStateMachine.MAX_FAILED_ATTEMPTS - lockManager.stateMachine.failedAttempts)
                    .coerceAtLeast(1)
                statusTv.text = "Incorrect PIN ($left attempts left)"
                statusTv.setTextColor(palette.red)
            }
        }
    }

    private fun buildPatternSection(parent: LinearLayout) {
        val pv = PatternLockView(activity).apply {
            setThemeColors(
                idleColor = colDim,
                accentColor = colAccent,
                errorCol = palette.red
            )
            onPatternStarted = {
                if (lockManager.stateMachine.remainingLockoutMs(System.currentTimeMillis()) <= 0L) {
                    statusTv.text = "Release to verify pattern"
                    statusTv.setTextColor(colDim)
                }
            }
            onPatternCompleted = { dots ->
                val rem = lockManager.stateMachine.remainingLockoutMs(System.currentTimeMillis())
                if (rem > 0L) {
                    showErrorAndClear()
                    AppleMotion.shakeError(this)
                    handler.removeCallbacks(lockoutTickRunnable)
                    handler.post(lockoutTickRunnable)
                } else if (!AppLockCrypto.isValidPattern(dots)) {
                    showErrorAndClear()
                    AppleMotion.shakeError(this)
                    statusTv.text = "Connect at least 4 dots"
                    statusTv.setTextColor(palette.red)
                } else if (lockManager.verifyPattern(dots)) {
                    AppleMotion.hapticConfirm(this)
                    clearPattern()
                    lockManager.stateMachine.recordSuccess()
                    onUnlocked()
                } else {
                    showErrorAndClear()
                    AppleMotion.shakeError(this)
                    val lockout = lockManager.stateMachine.recordFailure(System.currentTimeMillis())
                    if (lockout > 0L) {
                        handler.removeCallbacks(lockoutTickRunnable)
                        handler.post(lockoutTickRunnable)
                    } else {
                        val left = (AppLockStateMachine.MAX_FAILED_ATTEMPTS - lockManager.stateMachine.failedAttempts)
                            .coerceAtLeast(1)
                        statusTv.text = "Incorrect pattern ($left attempts left)"
                        statusTv.setTextColor(palette.red)
                    }
                }
            }
        }
        patternView = pv
        val size = (272 * dp).toInt()
        parent.addView(pv, LinearLayout.LayoutParams(size, size))
    }

    private fun buildBiometricOnlySection(parent: LinearLayout) {
        val bioReady = AppLockBiometricHelper.checkBiometricStatus(activity) == BiometricStatus.AVAILABLE
        val label = if (bioReady) "Unlock with Fingerprint / Face" else "Unlock with Fingerprint / Device PIN"
        val primaryBtn = AppleUi.createActionButton(
            context = activity,
            palette = palette,
            label = label,
            primary = true,
            cornerRadiusDp = 24f
        ) {
            triggerBiometricPrompt()
        }
        parent.addView(
            primaryBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10 * dp).toInt()
            }
        )
    }

    private fun createSecondaryButton(label: String, onClick: () -> Unit): TextView {
        return AppleUi.createActionButton(
            context = activity,
            palette = palette,
            label = label,
            primary = false,
            cornerRadiusDp = 24f,
            onClick = onClick
        )
    }

    fun launchBiometricIfNeeded() {
        if (!lockManager.isBiometricEnabled()) return
        if (biometricAutoLaunched) return
        biometricAutoLaunched = true
        post { triggerBiometricPrompt() }
    }

    fun resetAutoPromptFlag() {
        biometricAutoLaunched = false
    }

    fun triggerBiometricPrompt() {
        val type = lockManager.getLockType()
        val bioStatus = AppLockBiometricHelper.checkBiometricStatus(activity)
        val canCred = AppLockBiometricHelper.canUseDeviceCredential(activity)
        val allowCredentialFallback = (type == LockType.BIOMETRIC) || (bioStatus != BiometricStatus.AVAILABLE && canCred)
        val negativeText = when (type) {
            LockType.PIN -> "Use PIN"
            LockType.PATTERN -> "Use Pattern"
            else -> "Cancel"
        }
        AppLockBiometricHelper.authenticate(
            activity = activity,
            title = "Unlock Pulse Horizon",
            subtitle = if (bioStatus == BiometricStatus.AVAILABLE) {
                "Confirm your identity to continue"
            } else {
                "Confirm with your Device PIN, Pattern, or Fingerprint"
            },
            negativeButtonText = negativeText,
            allowDeviceCredentialFallback = allowCredentialFallback,
            onSuccess = {
                lockManager.stateMachine.recordSuccess()
                onUnlocked()
            },
            onFallbackRequested = {
                statusTv.text = defaultHintText()
                statusTv.setTextColor(colDim)
            },
            onCancelled = {
                statusTv.text = "Authentication cancelled. Tap below to retry."
                statusTv.setTextColor(colDim)
            },
            onError = { msg ->
                statusTv.text = msg
                statusTv.setTextColor(palette.red)
            }
        )
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(lockoutTickRunnable)
        patternView?.clearPattern()
    }
}

object AppLockSettingsUi {

    fun showSecurityAndPrivacyDialog(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colText: Int,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        adBlockEnabled: Boolean,
        fingerprintBlockEnabled: Boolean,
        thirdPartyCookiesBlocked: Boolean,
        stripTrackingParamsEnabled: Boolean,
        httpsOnlyEnabled: Boolean,
        onAdBlockToggle: (Boolean) -> Unit,
        onFingerprintBlockToggle: (Boolean) -> Unit,
        onThirdPartyCookiesToggle: (Boolean) -> Unit,
        onStripTrackingParamsToggle: (Boolean) -> Unit,
        onHttpsOnlyToggle: (Boolean) -> Unit,
        onOpenAllowedHosts: () -> Unit,
        onOpenBlockedHosts: () -> Unit,
        onBackToSettings: (() -> Unit)?,
        incognitoEnabled: Boolean = false,
        onIncognitoToggle: (Boolean) -> Unit = {}
    ) {
        val isDarkUi = androidx.core.graphics.ColorUtils.calculateLuminance(colText) > 0.45
        val palette = AppleDesignTokens.palette(activity, if (isDarkUi) "dark" else "light", isDarkUi)
        val dp = activity.resources.displayMetrics.density
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
        }

        var secDialog: AlertDialog? = null
        var curAdBlock = adBlockEnabled
        var curFpBlock = fingerprintBlockEnabled
        var curCookieBlock = thirdPartyCookiesBlocked
        var curStripParams = stripTrackingParamsEnabled
        var curHttpsOnly = httpsOnlyEnabled
        var curIncognito = incognitoEnabled

        val lockCard = AppleUi.createGroupedCard(activity, palette, 18f)
        lockCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = palette,
                title = "App Lock",
                valueText = lockManager.describeLockStatus(),
                subtitle = "Fingerprint, Face, PIN, or Pattern",
                icon = AppleUi.symbolDrawable(activity, "lock", palette.indigo, 20f),
                iconBg = palette.indigo
            ) {
                secDialog?.dismiss()
                openLockSettingsGuarded(
                    activity = activity,
                    lockManager = lockManager,
                    colText = colText,
                    colDim = colDim,
                    colAccent = colAccent,
                    dialogThemeRes = dialogThemeRes,
                    showStyled = showStyled,
                    onBackToSecurity = {
                        showSecurityAndPrivacyDialog(
                            activity = activity,
                            lockManager = lockManager,
                            colText = colText,
                            colDim = colDim,
                            colAccent = colAccent,
                            dialogThemeRes = dialogThemeRes,
                            showStyled = showStyled,
                            adBlockEnabled = curAdBlock,
                            fingerprintBlockEnabled = curFpBlock,
                            thirdPartyCookiesBlocked = curCookieBlock,
                            stripTrackingParamsEnabled = curStripParams,
                            httpsOnlyEnabled = curHttpsOnly,
                            onAdBlockToggle = onAdBlockToggle,
                            onFingerprintBlockToggle = onFingerprintBlockToggle,
                            onThirdPartyCookiesToggle = onThirdPartyCookiesToggle,
                            onStripTrackingParamsToggle = onStripTrackingParamsToggle,
                            onHttpsOnlyToggle = onHttpsOnlyToggle,
                            onOpenAllowedHosts = onOpenAllowedHosts,
                            onOpenBlockedHosts = onOpenBlockedHosts,
                            onBackToSettings = onBackToSettings,
                            incognitoEnabled = curIncognito,
                            onIncognitoToggle = onIncognitoToggle
                        )
                    }
                )
            }
        )
        box.addView(lockCard)

        box.addView(AppleUi.createSectionHeader(activity, palette, "Privacy Shields"))
        val shieldCard = AppleUi.createGroupedCard(activity, palette, 18f)
        shieldCard.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Incognito Mode",
                subtitle = "Don't save history, cookies, or site data",
                checked = curIncognito,
                icon = AppleUi.symbolDrawable(activity, "incognito", Color.parseColor("#AF52DE"), 20f),
                iconBg = Color.parseColor("#AF52DE")
            ) { checked ->
                curIncognito = checked
                onIncognitoToggle(checked)
            }
        )
        shieldCard.addView(AppleUi.createSeparator(activity, palette, 66f))
        shieldCard.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Block Ads & Trackers",
                subtitle = "Block third-party ad networks and tracker scripts",
                checked = curAdBlock,
                icon = AppleUi.symbolDrawable(activity, "shield", palette.green, 20f),
                iconBg = palette.green
            ) { checked ->
                curAdBlock = checked
                onAdBlockToggle(checked)
            }
        )
        shieldCard.addView(AppleUi.createSeparator(activity, palette, 66f))
        shieldCard.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Anti-Fingerprinting",
                subtitle = "Protect canvas, WebGL, and device identifiers",
                checked = curFpBlock
            ) { checked ->
                curFpBlock = checked
                onFingerprintBlockToggle(checked)
            }
        )
        shieldCard.addView(AppleUi.createSeparator(activity, palette, 16f))
        shieldCard.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Block Third-Party Cookies",
                checked = curCookieBlock
            ) { checked ->
                curCookieBlock = checked
                onThirdPartyCookiesToggle(checked)
            }
        )
        shieldCard.addView(AppleUi.createSeparator(activity, palette, 16f))
        shieldCard.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Strip Tracking URL Params",
                subtitle = "Remove utm_*, fbclid, gclid, and share IDs",
                checked = curStripParams
            ) { checked ->
                curStripParams = checked
                onStripTrackingParamsToggle(checked)
            }
        )
        shieldCard.addView(AppleUi.createSeparator(activity, palette, 16f))
        shieldCard.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "HTTPS-Only Mode",
                subtitle = "Automatically upgrade http:// links to HTTPS",
                checked = curHttpsOnly
            ) { checked ->
                curHttpsOnly = checked
                onHttpsOnlyToggle(checked)
            }
        )
        box.addView(shieldCard)

        val stats = PrivacyShieldModule.getStats()
        val statsTv = TextView(activity).apply {
            text = "Session blocked: ${stats.trackerCount} trackers · ${stats.fingerprintCount} fingerprinting probes"
            setTextColor(palette.textSecondary)
            AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
            setPadding((6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt())
        }
        box.addView(statsTv)

        box.addView(AppleUi.createSectionHeader(activity, palette, "Site Exceptions"))
        val rulesCard = AppleUi.createGroupedCard(activity, palette, 18f)
        rulesCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = palette,
                title = "Sites You Allow",
                subtitle = "Always permit scripts and media"
            ) {
                secDialog?.dismiss()
                onOpenAllowedHosts()
            }
        )
        rulesCard.addView(AppleUi.createSeparator(activity, palette, 16f))
        rulesCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = palette,
                title = "Sites You Block",
                subtitle = "Always deny access for listed hosts"
            ) {
                secDialog?.dismiss()
                onOpenBlockedHosts()
            }
        )
        box.addView(rulesCard)

        val scroll = ScrollView(activity).apply {
            addView(box)
        }
        val builder = AlertDialog.Builder(activity, dialogThemeRes)
            .setTitle("Security & Privacy")
            .setView(scroll)
            .setPositiveButton("Done", null)
        if (onBackToSettings != null) {
            builder.setNegativeButton("Back") { _, _ -> onBackToSettings() }
            builder.setOnCancelListener { onBackToSettings() }
        } else {
            builder.setNegativeButton("Close", null)
        }
        secDialog = showStyled(builder)
    }

    private fun openLockSettingsGuarded(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colText: Int,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        onBackToSecurity: () -> Unit
    ) {
        if (!lockManager.isLockEnabled()) {
            showLockSettingsDialog(
                activity = activity,
                lockManager = lockManager,
                colText = colText,
                colDim = colDim,
                colAccent = colAccent,
                dialogThemeRes = dialogThemeRes,
                showStyled = showStyled,
                onBackToSecurity = onBackToSecurity
            )
            return
        }

        verifyCurrentCredential(
            activity = activity,
            lockManager = lockManager,
            colText = colText,
            colDim = colDim,
            colAccent = colAccent,
            dialogThemeRes = dialogThemeRes,
            showStyled = showStyled,
            reason = "Verify current lock to open Lock Settings"
        ) {
            showLockSettingsDialog(
                activity = activity,
                lockManager = lockManager,
                colText = colText,
                colDim = colDim,
                colAccent = colAccent,
                dialogThemeRes = dialogThemeRes,
                showStyled = showStyled,
                onBackToSecurity = onBackToSecurity
            )
        }
    }

    private fun verifyCurrentCredential(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colText: Int,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        reason: String,
        onVerified: () -> Unit
    ) {
        val lockType = lockManager.getLockType()
        if (lockManager.isBiometricEnabled()) {
            val bioStatus = AppLockBiometricHelper.checkBiometricStatus(activity)
            val canCred = AppLockBiometricHelper.canUseDeviceCredential(activity)
            if (bioStatus == BiometricStatus.AVAILABLE || canCred || lockType == LockType.BIOMETRIC) {
                val allowCredFallback = (lockType == LockType.BIOMETRIC) || (bioStatus != BiometricStatus.AVAILABLE && canCred)
                AppLockBiometricHelper.authenticate(
                    activity = activity,
                    title = "Confirm Identity",
                    subtitle = reason,
                    negativeButtonText = when (lockType) {
                        LockType.PIN -> "Use PIN"
                        LockType.PATTERN -> "Use Pattern"
                        else -> "Cancel"
                    },
                    allowDeviceCredentialFallback = allowCredFallback,
                    onSuccess = onVerified,
                    onFallbackRequested = {
                        if (lockType == LockType.PIN) {
                            promptVerifyPin(activity, lockManager, colText, colDim, dialogThemeRes, showStyled, reason, onVerified)
                        } else if (lockType == LockType.PATTERN) {
                            promptVerifyPattern(activity, lockManager, colDim, colAccent, dialogThemeRes, showStyled, reason, onVerified)
                        }
                    },
                    onError = { msg ->
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                        if (lockType == LockType.PIN) {
                            promptVerifyPin(activity, lockManager, colText, colDim, dialogThemeRes, showStyled, reason, onVerified)
                        } else if (lockType == LockType.PATTERN) {
                            promptVerifyPattern(activity, lockManager, colDim, colAccent, dialogThemeRes, showStyled, reason, onVerified)
                        }
                    }
                )
                return
            }
        }

        when (lockType) {
            LockType.PIN -> promptVerifyPin(activity, lockManager, colText, colDim, dialogThemeRes, showStyled, reason, onVerified)
            LockType.PATTERN -> promptVerifyPattern(activity, lockManager, colDim, colAccent, dialogThemeRes, showStyled, reason, onVerified)
            else -> onVerified()
        }
    }

    private fun promptVerifyPin(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colText: Int,
        colDim: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        reason: String,
        onVerified: () -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        val input = EditText(activity).apply {
            hint = "Enter current PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(8))
            setTextColor(colText)
            setHintTextColor(colDim)
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * dp).toInt(), (14 * dp).toInt(), (22 * dp).toInt(), (6 * dp).toInt())
            addView(TextView(activity).apply {
                text = reason
                textSize = 13f
                setTextColor(colDim)
                setPadding(0, 0, 0, (10 * dp).toInt())
            })
            addView(input)
        }
        val builder = AlertDialog.Builder(activity, dialogThemeRes)
            .setTitle("Verify PIN")
            .setView(wrap)
            .setPositiveButton("Verify") { _, _ ->
                val pin = input.text?.toString().orEmpty()
                if (lockManager.verifyPin(pin)) {
                    AppleMotion.hapticConfirm(input)
                    onVerified()
                } else {
                    AppleMotion.hapticReject(input)
                    Toast.makeText(activity, "Incorrect PIN", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
        showStyled(builder)
    }

    private fun promptVerifyPattern(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        reason: String,
        onVerified: () -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        var dlg: AlertDialog? = null
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        }
        val msgTv = TextView(activity).apply {
            text = reason
            textSize = 13f
            setTextColor(colDim)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        val patternView = PatternLockView(activity).apply {
            setThemeColors(colDim, colAccent)
            onPatternCompleted = { dots ->
                if (lockManager.verifyPattern(dots)) {
                    AppleMotion.hapticConfirm(this)
                    dlg?.dismiss()
                    onVerified()
                } else {
                    showErrorAndClear()
                    AppleMotion.shakeError(this)
                    msgTv.text = "Incorrect pattern. Try again."
                    msgTv.setTextColor(Color.parseColor("#F87171"))
                }
            }
        }
        wrap.addView(msgTv)
        val pvSize = (240 * dp).toInt()
        wrap.addView(patternView, LinearLayout.LayoutParams(pvSize, pvSize))

        dlg = showStyled(
            AlertDialog.Builder(activity, dialogThemeRes)
                .setTitle("Verify Pattern")
                .setView(wrap)
                .setNegativeButton("Cancel", null)
        )
    }

    fun showLockSettingsDialog(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colText: Int,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        onBackToSecurity: () -> Unit
    ) {
        val isDarkUi = androidx.core.graphics.ColorUtils.calculateLuminance(colText) > 0.45
        val palette = AppleDesignTokens.palette(activity, if (isDarkUi) "dark" else "light", isDarkUi)
        val dp = activity.resources.displayMetrics.density
        val currentType = lockManager.getLockType()
        val bioStatus = AppLockBiometricHelper.checkBiometricStatus(activity)
        val canCred = AppLockBiometricHelper.canUseDeviceCredential(activity)

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
        }

        val statusTv = TextView(activity).apply {
            text = "Current Lock: ${lockManager.describeLockStatus()}"
            setTextColor(palette.accent)
            AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (4 * dp).toInt())
        }
        box.addView(statusTv)

        val bioInfoTv = TextView(activity).apply {
            text = when {
                bioStatus == BiometricStatus.AVAILABLE ->
                    "Fingerprint / Face sensor ready"
                bioStatus == BiometricStatus.NOT_ENROLLED && canCred ->
                    "Device PIN/Pattern active. Fingerprint lock uses your Device PIN now and automatically accepts Fingerprint once enrolled in Android Settings."
                bioStatus == BiometricStatus.NOT_ENROLLED ->
                    "No device lock or fingerprint set on this device. Set an in-app PIN/Pattern below, or set up Fingerprint in Android Settings."
                canCred ->
                    "Biometric hardware unavailable; Device PIN/Pattern or in-app PIN/Pattern available."
                else ->
                    "Biometric hardware unavailable; use in-app PIN or Pattern."
            }
            setTextColor(palette.textSecondary)
            AppleType.apply(this, AppleType.Role.CAPTION_1)
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (12 * dp).toInt())
        }
        box.addView(bioInfoTv)

        var lockDlg: AlertDialog? = null

        fun reopenSelf() {
            lockDlg?.dismiss()
            showLockSettingsDialog(
                activity = activity,
                lockManager = lockManager,
                colText = colText,
                colDim = colDim,
                colAccent = colAccent,
                dialogThemeRes = dialogThemeRes,
                showStyled = showStyled,
                onBackToSecurity = onBackToSecurity
            )
        }

        val methodsCard = AppleUi.createGroupedCard(activity, palette, 18f)
        val bioLabel = when {
            currentType == LockType.BIOMETRIC -> "Fingerprint / Device Lock"
            bioStatus == BiometricStatus.AVAILABLE -> "Fingerprint / Face Lock"
            else -> "Fingerprint / Device PIN Lock"
        }
        methodsCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = palette,
                title = bioLabel,
                valueText = if (currentType == LockType.BIOMETRIC) "Active" else null,
                subtitle = if (currentType == LockType.BIOMETRIC) "Tap to verify sensor" else "Use device biometrics"
            ) {
                val nowBioStatus = AppLockBiometricHelper.checkBiometricStatus(activity)
                val nowCanCred = AppLockBiometricHelper.canUseDeviceCredential(activity)
                if (nowBioStatus != BiometricStatus.AVAILABLE && !nowCanCred) {
                    Toast.makeText(
                        activity,
                        "Set a Device PIN/Fingerprint in Android Settings first, or set an in-app PIN/Pattern below.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@createDisclosureRow
                }
                AppLockBiometricHelper.authenticate(
                    activity = activity,
                    title = "Enable Fingerprint / Device Lock",
                    subtitle = if (nowBioStatus == BiometricStatus.AVAILABLE) {
                        "Confirm biometric recognition to secure app launch"
                    } else {
                        "Confirm your Device PIN/Pattern (Fingerprint works automatically once enrolled)"
                    },
                    negativeButtonText = "Cancel",
                    allowDeviceCredentialFallback = nowCanCred && nowBioStatus != BiometricStatus.AVAILABLE,
                    onSuccess = {
                        lockManager.setBiometricOnlyLock()
                        Toast.makeText(activity, "Fingerprint / Device lock enabled", Toast.LENGTH_SHORT).show()
                        reopenSelf()
                    },
                    onError = { msg ->
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        )

        if (bioStatus == BiometricStatus.NOT_ENROLLED) {
            methodsCard.addView(AppleUi.createSeparator(activity, palette, 16f))
            methodsCard.addView(
                AppleUi.createDisclosureRow(
                    context = activity,
                    palette = palette,
                    title = "Enroll Fingerprint in Settings"
                ) {
                    AppLockBiometricHelper.openBiometricEnrollSettings(activity)
                }
            )
        }

        methodsCard.addView(AppleUi.createSeparator(activity, palette, 16f))
        methodsCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = palette,
                title = if (currentType == LockType.PIN) "Change PIN Lock" else "Set PIN Lock",
                valueText = if (currentType == LockType.PIN) "Active" else "4–8 digits"
            ) {
                lockDlg?.dismiss()
                showSetupPinDialog(
                    activity = activity,
                    lockManager = lockManager,
                    colText = colText,
                    colDim = colDim,
                    dialogThemeRes = dialogThemeRes,
                    showStyled = showStyled,
                    onComplete = { reopenSelf() }
                )
            }
        )

        methodsCard.addView(AppleUi.createSeparator(activity, palette, 16f))
        methodsCard.addView(
            AppleUi.createDisclosureRow(
                context = activity,
                palette = palette,
                title = if (currentType == LockType.PATTERN) "Change Pattern Lock" else "Set Pattern Lock",
                valueText = if (currentType == LockType.PATTERN) "Active" else null
            ) {
                lockDlg?.dismiss()
                showSetupPatternDialog(
                    activity = activity,
                    lockManager = lockManager,
                    colDim = colDim,
                    colAccent = colAccent,
                    dialogThemeRes = dialogThemeRes,
                    showStyled = showStyled,
                    onComplete = { reopenSelf() }
                )
            }
        )
        box.addView(methodsCard)

        if (currentType == LockType.PIN || currentType == LockType.PATTERN || currentType != LockType.NONE) {
            box.addView(AppleUi.createSectionHeader(activity, palette, "Lock Behavior"))
            val optCard = AppleUi.createGroupedCard(activity, palette, 18f)
            var addedFirst = false

            if (currentType == LockType.PIN || currentType == LockType.PATTERN) {
                val bioRow = AppleUi.createToggleRow(
                    context = activity,
                    palette = palette,
                    title = if (bioStatus == BiometricStatus.AVAILABLE) {
                        "Fingerprint / Face Unlock"
                    } else {
                        "Fingerprint / Device PIN Unlock"
                    },
                    checked = lockManager.isBiometricEnabled()
                ) { checked ->
                    if (!checked) {
                        lockManager.setBiometricCompanionEnabled(false)
                        statusTv.text = "Current Lock: ${lockManager.describeLockStatus()}"
                    } else {
                        val nowBioStatus = AppLockBiometricHelper.checkBiometricStatus(activity)
                        val nowCanCred = AppLockBiometricHelper.canUseDeviceCredential(activity)
                        if (nowBioStatus != BiometricStatus.AVAILABLE && !nowCanCred) {
                            Toast.makeText(
                                activity,
                                "Set a Device PIN or Fingerprint in Android Settings first.",
                                Toast.LENGTH_SHORT
                            ).show()
                            reopenSelf()
                            return@createToggleRow
                        }
                        AppLockBiometricHelper.authenticate(
                            activity = activity,
                            title = "Enable Fingerprint / Device Unlock",
                            subtitle = if (nowBioStatus == BiometricStatus.AVAILABLE) {
                                "Verify to link biometrics with your ${currentType.name}"
                            } else {
                                "Verify with Device PIN to link (Fingerprint works automatically once enrolled)"
                            },
                            negativeButtonText = "Cancel",
                            allowDeviceCredentialFallback = nowCanCred && nowBioStatus != BiometricStatus.AVAILABLE,
                            onSuccess = {
                                AppleMotion.hapticConfirm(statusTv)
                                lockManager.setBiometricCompanionEnabled(true)
                                statusTv.text = "Current Lock: ${lockManager.describeLockStatus()}"
                                Toast.makeText(activity, "Fingerprint / Device unlock linked", Toast.LENGTH_SHORT).show()
                            },
                            onCancelled = { reopenSelf() },
                            onError = { msg ->
                                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                                reopenSelf()
                            }
                        )
                    }
                }
                optCard.addView(bioRow)
                addedFirst = true
            }

            if (currentType != LockType.NONE) {
                if (addedFirst) optCard.addView(AppleUi.createSeparator(activity, palette, 16f))
                optCard.addView(
                    AppleUi.createToggleRow(
                        context = activity,
                        palette = palette,
                        title = "Re-lock After Leaving App",
                        subtitle = "Require authentication whenever returning",
                        checked = lockManager.isRelockOnBackgroundEnabled()
                    ) { checked ->
                        lockManager.setRelockOnBackground(checked)
                    }
                )
                optCard.addView(AppleUi.createSeparator(activity, palette, 16f))
                optCard.addView(
                    AppleUi.createDisclosureRow(
                        context = activity,
                        palette = palette,
                        title = "Turn Off App Lock",
                        destructive = true,
                        showChevron = false
                    ) {
                        AppleMotion.hapticSelection(statusTv)
                        lockManager.disableLock()
                        Toast.makeText(activity, "App lock turned off", Toast.LENGTH_SHORT).show()
                        reopenSelf()
                    }
                )
            }
            box.addView(optCard)
        }

        val scroll = ScrollView(activity).apply { addView(box) }
        val builder = AlertDialog.Builder(activity, dialogThemeRes)
            .setTitle("Lock Settings")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .setNegativeButton("Back") { _, _ -> onBackToSecurity() }
            .setOnCancelListener { onBackToSecurity() }
        lockDlg = showStyled(builder)
    }

    private fun showSetupPinDialog(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colText: Int,
        colDim: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        onComplete: () -> Unit
    ) {
        val isDarkUi = androidx.core.graphics.ColorUtils.calculateLuminance(colText) > 0.45
        val palette = AppleDesignTokens.palette(activity, if (isDarkUi) "dark" else "light", isDarkUi)
        val dp = activity.resources.displayMetrics.density
        val pinInput = EditText(activity).apply {
            hint = "New PIN (4–8 digits)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(8))
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            AppleType.apply(this, AppleType.Role.MONO_URL)
            minimumHeight = (48 * dp).toInt()
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            background = AppleUi.roundedDrawable(activity, palette.surfaceSecondary, 14f, palette.hairline)
        }
        val confirmInput = EditText(activity).apply {
            hint = "Confirm PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            filters = arrayOf(InputFilter.LengthFilter(8))
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            AppleType.apply(this, AppleType.Role.MONO_URL)
            minimumHeight = (48 * dp).toInt()
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            background = AppleUi.roundedDrawable(activity, palette.surfaceSecondary, 14f, palette.hairline)
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
            addView(pinInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(confirmInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (10 * dp).toInt()
            })
        }
        val builder = AlertDialog.Builder(activity, dialogThemeRes)
            .setTitle("Set PIN Lock")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                val p1 = pinInput.text?.toString().orEmpty()
                val p2 = confirmInput.text?.toString().orEmpty()
                when {
                    !AppLockCrypto.isValidPin(p1) -> {
                        AppleMotion.hapticReject(pinInput)
                        Toast.makeText(activity, "PIN must be 4 to 8 digits", Toast.LENGTH_SHORT).show()
                        showSetupPinDialog(activity, lockManager, colText, colDim, dialogThemeRes, showStyled, onComplete)
                    }
                    p1 != p2 -> {
                        AppleMotion.hapticReject(confirmInput)
                        Toast.makeText(activity, "PINs do not match", Toast.LENGTH_SHORT).show()
                        showSetupPinDialog(activity, lockManager, colText, colDim, dialogThemeRes, showStyled, onComplete)
                    }
                    else -> {
                        AppleMotion.hapticConfirm(pinInput)
                        val keepBio = lockManager.isBiometricEnabled() &&
                            AppLockBiometricHelper.canUseBiometricOrDeviceCredential(activity)
                        lockManager.setPinLock(p1, enableBiometric = keepBio)
                        Toast.makeText(activity, "PIN lock saved", Toast.LENGTH_SHORT).show()
                        onComplete()
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ -> onComplete() }
        showStyled(builder)
    }

    private fun showSetupPatternDialog(
        activity: FragmentActivity,
        lockManager: AppLockManager,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        onComplete: () -> Unit
    ) {
        val isDarkUi = androidx.core.graphics.ColorUtils.calculateLuminance(colDim) > 0.35
        val palette = AppleDesignTokens.palette(activity, if (isDarkUi) "dark" else "light", isDarkUi)
        val dp = activity.resources.displayMetrics.density
        var firstPattern: List<Int>? = null
        var dlg: AlertDialog? = null

        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        }
        val promptTv = TextView(activity).apply {
            text = "Draw a pattern connecting at least 4 dots"
            setTextColor(colDim)
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (12 * dp).toInt())
        }
        val patternView = PatternLockView(activity).apply {
            setThemeColors(colDim, colAccent, palette.red)
            onPatternCompleted = { dots ->
                if (!AppLockCrypto.isValidPattern(dots)) {
                    showErrorAndClear()
                    AppleMotion.shakeError(this)
                    promptTv.text = "Connect at least 4 dots"
                    promptTv.setTextColor(palette.red)
                } else if (firstPattern == null) {
                    firstPattern = dots
                    AppleMotion.hapticSelection(this)
                    clearPattern()
                    promptTv.text = "Draw the same pattern again to confirm"
                    promptTv.setTextColor(colAccent)
                } else if (firstPattern == dots) {
                    AppleMotion.hapticConfirm(this)
                    val keepBio = lockManager.isBiometricEnabled() &&
                        AppLockBiometricHelper.canUseBiometricOrDeviceCredential(activity)
                    lockManager.setPatternLock(dots, enableBiometric = keepBio)
                    dlg?.dismiss()
                    Toast.makeText(activity, "Pattern lock saved", Toast.LENGTH_SHORT).show()
                    onComplete()
                } else {
                    firstPattern = null
                    showErrorAndClear()
                    AppleMotion.shakeError(this)
                    promptTv.text = "Patterns did not match. Draw again"
                    promptTv.setTextColor(palette.red)
                }
            }
        }
        wrap.addView(promptTv)
        val pvSize = (244 * dp).toInt()
        wrap.addView(patternView, LinearLayout.LayoutParams(pvSize, pvSize))

        dlg = showStyled(
            AlertDialog.Builder(activity, dialogThemeRes)
                .setTitle("Set Pattern Lock")
                .setView(wrap)
                .setNegativeButton("Cancel") { _, _ -> onComplete() }
        )
    }
}
