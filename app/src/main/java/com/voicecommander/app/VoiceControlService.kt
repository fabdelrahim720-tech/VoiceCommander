package com.voicecommander.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class VoiceControlService : Service() {

    companion object {
        const val ACTION_STOP = "com.voicecommander.app.STOP"
        @Volatile var running = false
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var engine: CommandEngine
    private var recognizer: SpeechRecognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var generation = 0
    private var errors = 0

    private val restart = Runnable { listen() }

    // يعيد إنشاء المتعرّف إذا علِق دون أي استدعاء
    private val watchdog = Runnable {
        release()
        listen()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        engine = CommandEngine(prefs)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(1, notification)
            }
        } catch (e: Exception) {
            // أندرويد 14+ يمنع بدء خدمة الميكروفون من الخلفية أو دون إذن
            prefs.log("الخدمة", "تعذر البدء: ${e.javaClass.simpleName}", 0)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceCommander:listen")
                .apply { acquire() }
            prefs.log("الخدمة", "بدأ الاستماع", 0)
        }
        release()
        listen()
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("voice", "الاستماع الصوتي", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, VoiceControlService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "voice")
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("VoiceCommander يستمع")
            .setContentText("اضغط لفتح الإعدادات")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
    }

    private fun schedule(delay: Long) {
        handler.removeCallbacks(restart)
        handler.removeCallbacks(watchdog)
        handler.postDelayed(restart, delay)
    }

    private fun kickWatchdog() {
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, 15000)
    }

    private fun release() {
        generation++
        handler.removeCallbacks(restart)
        handler.removeCallbacks(watchdog)
        recognizer?.destroy()
        recognizer = null
    }

    private fun listen() {
        if (!running) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            prefs.log("الخدمة", "لا توجد خدمة تعرف على الكلام في الجهاز", 0)
            stopSelf()
            return
        }
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(Listener(++generation))
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.language)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, prefs.preferOffline)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            recognizer?.startListening(intent)
            kickWatchdog()
        } catch (e: Exception) {
            release()
            schedule(2000)
        }
    }

    private fun run(heard: String, steps: List<Step>, started: Long) {
        if (steps.isEmpty()) {
            prefs.log(heard, "تنبيه: قل الأمر الآن", 0)
            return
        }
        val screen = ScreenActionService.instance
        if (screen == null) {
            prefs.log(heard, "خدمة إمكانية الوصول غير مفعلة", 0)
            return
        }
        screen.execute(steps) { result ->
            prefs.log(heard, result, SystemClock.elapsedRealtime() - started)
        }
    }

    private inner class Listener(private val id: Int) : RecognitionListener {
        private var speechEnd = 0L
        private var handled = false

        private fun stale() = id != generation

        private fun first(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.takeIf { it.isNotBlank() }

        override fun onReadyForSpeech(params: Bundle?) {
            if (stale()) return
            handled = false
            speechEnd = 0L
            kickWatchdog()
        }

        override fun onBeginningOfSpeech() {
            if (!stale()) kickWatchdog()
        }

        override fun onEndOfSpeech() {
            speechEnd = SystemClock.elapsedRealtime()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (stale() || handled) return
            val heard = first(partialResults) ?: return
            val steps = engine.matchPartial(heard) ?: return
            handled = true
            run(heard, steps, SystemClock.elapsedRealtime())
            release()
            schedule(150)
        }

        override fun onResults(results: Bundle?) {
            if (stale()) return
            errors = 0
            val heard = first(results)
            if (heard != null && !handled) {
                val started = if (speechEnd > 0) speechEnd else SystemClock.elapsedRealtime()
                val steps = engine.match(heard)
                when {
                    steps != null -> run(heard, steps, started)
                    !prefs.wakeEnabled -> prefs.log(heard, "لا يوجد أمر مطابق", 0)
                }
            }
            schedule(100)
        }

        override fun onError(error: Int) {
            if (stale()) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    errors = 0
                    schedule(150)
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    prefs.log("الخدمة", "إذن الميكروفون مفقود", 0)
                    stopSelf()
                }
                else -> {
                    errors++
                    if (errors == 1 || errors % 10 == 0) prefs.log("الخدمة", "خطأ تعرّف رقم $error", 0)
                    release()
                    schedule(minOf(500L * errors, 10000L))
                }
            }
        }

        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun onDestroy() {
        running = false
        release()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }
}
