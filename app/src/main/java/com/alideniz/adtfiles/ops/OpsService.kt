package com.alideniz.adtfiles.ops

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.alideniz.adtfiles.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Çalışan işler sürerken ön plan (dataSync) bildirimi gösteren hizmet. İş kalmayınca kendini durdurur. */
class OpsService : Service() {
    companion object {
        const val CHANNEL_ID = "ops"
        const val NOTIFICATION_ID = 4711
        const val ACTION_CANCEL = "com.alideniz.adtfiles.action.CANCEL_TASK"
        const val EXTRA_TASK_ID = "task_id"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loop: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var foreground = false
    /** Son teslim alınan başlatma kimliği: stopSelf(startId) yolda bekleyen yeni bir başlatmayı ezmesin diye. */
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Dosya işlemleri", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Kopyalama, sıkıştırma, çıkarma ilerlemesi"
                setShowBadge(false)
            }
        )
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "adtfiles:ops").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // startForegroundService sonrası her durumda hemen ön plana geç (aksi halde sistem çökertir).
        goForeground(buildNotification())
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getLongExtra(EXTRA_TASK_ID, -1L)
            if (id >= 0) TaskManager.cancel(id) else TaskManager.runningTasks().forEach { TaskManager.cancel(it.id) }
        }
        if (loop?.isActive != true) {
            loop = scope.launch {
                while (isActive) {
                    if (TaskManager.runningTasks().isEmpty()) {
                        stopEverything()
                        break
                    }
                    post(buildNotification())
                    delay(500)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun goForeground(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
            foreground = true
        } catch (_: Throwable) {
            foreground = false
        }
    }

    private fun post(n: Notification) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, n) // izin yoksa sistem sessizce yok sayar
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val running = TaskManager.runningTasks()
        val first = running.firstOrNull()
        val title = when {
            running.size > 1 -> "${running.size} işlem sürüyor"
            first != null -> first.title
            else -> "ADT Files"
        }
        val fraction = if (running.size == 1) first?.fraction else null
        val pct = fraction?.let { (it * 100).toInt() }
        val text = when {
            first == null -> "Hazırlanıyor…"
            running.any { it.question != null } -> "Yanıtınız bekleniyor"
            else -> listOfNotNull(pct?.let { "%$it" }, first.current.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { "Çalışıyor…" }
        }

        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val contentPi = launch?.let { PendingIntent.getActivity(this, 0, it, immutable) }
        val cancelIntent = Intent(this, OpsService::class.java)
            .setAction(ACTION_CANCEL)
            .putExtra(EXTRA_TASK_ID, if (running.size == 1 && first != null) first.id else -1L)
        val cancelPi = PendingIntent.getService(this, 1, cancelIntent, immutable)

        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, pct ?: 0, pct == null)
            .addAction(0, if (running.size > 1) "Tümünü iptal et" else "İptal", cancelPi)
        if (contentPi != null) b.setContentIntent(contentPi)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return b.build()
    }

    private fun stopEverything(force: Boolean = false) {
        if (foreground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
            foreground = false
        }
        // Koşulsuz stopSelf(), henüz onStartCommand'ı gelmemiş yeni bir startForegroundService isteğini de
        // durdurur ve sistem "startForegroundService() did not then call startForeground()" ile uygulamayı çökertir.
        // stopSelf(startId) yalnızca daha yeni başlatma yoksa durdurur; varsa onStartCommand döngüyü yeniden kurar.
        if (force) stopSelf() else stopSelf(lastStartId)
    }

    /** Android 15: dataSync süre sınırı doldu — kibarca dur (işler sürer, yalnız bildirim kalkar). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopEverything(force = true)
    }

    override fun onDestroy() {
        scope.cancel()
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) { }
        super.onDestroy()
    }
}
