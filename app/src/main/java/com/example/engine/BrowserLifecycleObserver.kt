package com.example.engine

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.io.File

/**
 * v166: rewritten with a Handler instead of kotlinx.coroutines.
 *
 * The previous version imported kotlinx.coroutines, which this module does not
 * declare as a dependency (app/build.gradle.kts has only appcompat, webkit,
 * zxing and junit) - so the whole module failed to compile. A Handler needs no
 * dependency, adds nothing to the APK, and does the same job: one delayed
 * callback that is cancelled whenever the app comes back to the foreground.
 *
 * Note: nothing instantiates this class today. It is kept so the module builds
 * and so the intent is not lost; wire it into BrowserApp only after deciding
 * whether killing the process 2 minutes after backgrounding is really wanted.
 */
class BrowserLifecycleObserver(
    private val app: Application,
    private val onPurgeRequested: () -> Unit
) : DefaultLifecycleObserver {

    private val handler = Handler(Looper.getMainLooper())

    private val reaper = Runnable {
        Log.d(TAG, "Reaper triggered. Purging...")
        try {
            onPurgeRequested()
            deleteRecursively(app.cacheDir)
            deleteRecursively(app.codeCacheDir)
        } catch (e: Exception) {
            Log.w(TAG, "Purge failed", e)
        }
        Log.d(TAG, "Caches wiped. Committing suicide...")
        Process.killProcess(Process.myPid())
    }

    override fun onStart(owner: LifecycleOwner) {
        super.onStart(owner)
        Log.d(TAG, "App in foreground, cancelling reaper.")
        handler.removeCallbacks(reaper)
    }

    override fun onStop(owner: LifecycleOwner) {
        super.onStop(owner)
        Log.d(TAG, "App in background, starting 2-minute reaper countdown.")
        handler.removeCallbacks(reaper)
        handler.postDelayed(reaper, 120_000L)
    }

    private fun deleteRecursively(fileOrDirectory: File?) {
        if (fileOrDirectory != null && fileOrDirectory.exists()) {
            if (fileOrDirectory.isDirectory) {
                fileOrDirectory.listFiles()?.forEach { child ->
                    deleteRecursively(child)
                }
            }
            fileOrDirectory.delete()
        }
    }

    private companion object {
        const val TAG = "BrowserLifecycleObserver"
    }
}
