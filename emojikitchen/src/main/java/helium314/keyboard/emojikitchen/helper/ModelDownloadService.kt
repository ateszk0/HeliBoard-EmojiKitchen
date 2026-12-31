// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Keeps downloading a model while the user does something else, and writes it into the keyboard. One model at
 * a time.
 */
class ModelDownloadService : Service() {
    enum class Stage { IDLE, DOWNLOADING, CHECKING, DONE, FAILED }

    class State(val stage: Stage, val bytes: Long = 0, val error: String? = null,
                val model: DownloadModel = DownloadModel.WRITING)

    private var worker: Thread? = null
    private var model = DownloadModel.WRITING // only changed while there is no worker
    @Volatile private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopped = true
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        // another request while downloading does not change what is downloaded
        if (worker == null) model = DownloadModel.of(intent?.getStringExtra(DownloadModel.EXTRA))
        // must be called soon after every startForegroundService
        val notification = notification(state(if (worker == null) Stage.DOWNLOADING else state.stage, state.bytes))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIFICATION, notification)
        stopped = false
        if (worker == null) {
            state = state(Stage.DOWNLOADING)
            worker = thread { run() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopped = true
        super.onDestroy()
    }

    // Android 15 limits how long a download may run
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopped = true
        stopSelf()
    }

    @SuppressLint("WakelockTimeout") // released when the download ends
    private fun run() {
        val wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "helper:model")
        wakeLock.acquire()
        val result = try {
            downloadWithRetries()
        } catch (e: Exception) {
            Log.w(TAG, "download failed", e)
            state(Stage.FAILED, state.bytes, e.message ?: e.javaClass.simpleName)
        } finally {
            wakeLock.release()
        }
        state = result
        worker = null
        @Suppress("DEPRECATION") // the replacement requires API 24
        stopForeground(true)
        stopSelf()
    }

    private fun downloadWithRetries(): State {
        var failures = 0
        var notified = 0L
        while (true) {
            val client = keyboard() ?: return state(Stage.FAILED, error = getString(R.string.model_no_keyboard))
            var before = 0L
            try {
                val (partial, installed) = state(client)
                if (installed) return state(Stage.DONE, model.size)
                before = partial
                state = state(Stage.DOWNLOADING, partial)
                var file: ParcelFileDescriptor? = null
                val complete = try {
                    ModelDownload.download(model.url, model.size, partial,
                        open = { append ->
                            val part = Uri.parse("content://$AUTHORITY/part${model.path}")
                            val descriptor = client.openFile(part, if (append) "wa" else "wt")
                                ?: throw IOException("the keyboard can't store the file")
                            file = descriptor
                            ParcelFileDescriptor.AutoCloseOutputStream(descriptor)
                        },
                        progress = { bytes ->
                            state = state(Stage.DOWNLOADING, bytes)
                            val now = SystemClock.elapsedRealtime()
                            if (now - notified > 1000) {
                                notified = now
                                notificationManager().notify(NOTIFICATION, notification(state))
                            }
                        },
                        cancelled = { stopped })
                } finally {
                    file?.close()
                }
                if (!complete) return state(Stage.IDLE, state.bytes)
                state = state(Stage.CHECKING, model.size)
                notificationManager().notify(NOTIFICATION, notification(state))
                return if (client.call("install", model.argument, null)?.getBoolean("installed") == true)
                    state(Stage.DONE, model.size)
                else state(Stage.FAILED, error = getString(R.string.model_broken))
            } catch (e: IOException) {
                if (stopped) return state(Stage.IDLE, state.bytes)
                // only give up if repeated attempts don't get any further
                failures = if (state.bytes > before) 1 else failures + 1
                if (failures >= MAX_FAILURES) throw e
                Log.i(TAG, "download interrupted, trying again: ${e.message}")
                SystemClock.sleep(2000L * failures)
            } finally {
                @Suppress("DEPRECATION") // close() requires API 24
                client.release()
            }
        }
    }

    private fun state(stage: Stage, bytes: Long = 0, error: String? = null) = State(stage, bytes, error, model)

    /** the keyboard's store for the models, if it is our keyboard */
    private fun keyboard(): ContentProviderClient? {
        val packageManager = packageManager
        if (packageManager.resolveContentProvider(AUTHORITY, 0)?.packageName != KEYBOARD_PACKAGE
            || packageManager.checkSignatures(packageName, KEYBOARD_PACKAGE) != PackageManager.SIGNATURE_MATCH)
            return null
        // unstable, so this app does not get killed if the keyboard's process dies
        return contentResolver.acquireUnstableContentProviderClient(AUTHORITY)
    }

    private fun state(client: ContentProviderClient): Pair<Long, Boolean> =
        client.query(Uri.parse("content://$AUTHORITY/state${model.path}"), null, null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0) to (it.getInt(1) != 0) else null
        } ?: throw IOException("the keyboard does not answer")

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notification(state: State): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager().createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.model_channel), NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val show = Intent(this, ModelDownloadActivity::class.java).putExtra(DownloadModel.EXTRA, model.id)
        val open = PendingIntent.getActivity(this, model.ordinal, show,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val percent = (state.bytes * 100 / model.size).toInt().coerceIn(0, 100)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(model.title))
            .setContentText(getString(
                if (state.stage == Stage.CHECKING) R.string.model_checking else R.string.model_downloading, percent))
            .setProgress(100, percent, state.stage == Stage.CHECKING)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val TAG = "ModelDownload"
        const val ACTION_STOP = "stop"
        private const val KEYBOARD_PACKAGE = "helium314.keyboard.emojikitchen"
        const val AUTHORITY = "$KEYBOARD_PACKAGE.model"
        private const val CHANNEL = "model"
        private const val NOTIFICATION = 1
        private const val MAX_FAILURES = 5

        /** for the activity, which runs in the same process */
        @Volatile var state = State(Stage.IDLE)
            internal set
    }
}
