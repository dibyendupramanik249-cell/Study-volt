package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

@Volatile
private var cachedDebugToken: String? = null
private val appCheckInstalledApps = java.util.Collections.synchronizedSet(mutableSetOf<String>())

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()?.takeIf { it.isNotEmpty() }
        if (intentToken != null) {
            cachedDebugToken = intentToken
        }
        val defaultApp = FirebaseApp.getApps(context).firstOrNull {
            it.name == FirebaseApp.DEFAULT_APP_NAME
        } ?: FirebaseApp.initializeApp(context)
        if (defaultApp == null) {
            Log.w(TAG, "FirebaseApp is not configured in this build; skipping App Check setup.")
            return
        }
        installAppCheckForApp(context, defaultApp, intent)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

fun installAppCheckForApp(context: Context, targetApp: FirebaseApp, intent: Intent? = null) {
    try {
        if (!appCheckInstalledApps.add(targetApp.name)) {
            return
        }
        if (BuildConfig.DEBUG) {
            val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()?.takeIf { it.isNotEmpty() }
            val tokenResId = context.resources.getIdentifier(
                "appcheck_debug_token",
                "string",
                context.packageName
            )
            val bakedToken = if (tokenResId != 0) context.getString(tokenResId).trim() else ""
            val debugToken = intentToken
                ?: cachedDebugToken
                ?: bakedToken.takeIf { it.isNotBlank() }

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = targetApp.persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() ensures the debug secret is persisted
                // before DebugAppCheckProviderFactory initializes.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured for app '${targetApp.name}'.")
            } else {
                Log.w(TAG, "No debug token found for app '${targetApp.name}'.")
            }

            FirebaseAppCheck.getInstance(targetApp).installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed for app '${targetApp.name}'.")
        } else {
            val resId = context.resources.getIdentifier(
                RECAPTCHA_SITE_KEY_RES,
                "string",
                context.packageName
            )
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance(targetApp).installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed for app '${targetApp.name}'.")
                } else {
                    Log.e(TAG, "recaptcha_site_key resource string is blank.")
                }
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found in package.")
            }
        }
    } catch (e: Exception) {
        appCheckInstalledApps.remove(targetApp.name)
        Log.e(TAG, "Failed to install App Check on '${targetApp.name}'", e)
    }
}
