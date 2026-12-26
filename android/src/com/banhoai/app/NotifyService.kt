package com.banhoai.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil

/** Segundo plano: espera longa em /api/shop/wait-appointments; ao chegar um
 *  agendamento novo, toca mensagempush.mp3 EM LOOPING + vibra até o pet shop
 *  Aceitar (status confirmed) ou Recusar (apaga). Porte Kotlin do AgendaFio. */
class NotifyService : Service() {
    @Volatile private var running = false
    private var waitThread: Thread? = null
    private val handler = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, JSONObject>()
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var previousAlarmVolume: Int? = null
    private var lastLogMs = 0L
    private var lastPlanCheckMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        val n = statusNotification()
        when {
            Build.VERSION.SDK_INT >= 34 ->
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            Build.VERSION.SDK_INT >= 29 ->
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(1, n)
        }
        val id = intent?.getStringExtra("id")
        if (id != null && ACTION_RESOLVED == intent.action) {
            pending.remove(id)
            getSystemService(NotificationManager::class.java)?.cancel(notifId(id))
            if (pending.isEmpty()) stopAlert()
        }
        checkPlanNow()
        if (!running) {
            running = true
            waitThread = Thread({ waitLoop() }, "banhoai-espera").also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        waitThread?.interrupt()
        handler.removeCallbacksAndMessages(null)
        stopAlert()
        super.onDestroy()
    }

    // Android 15: limite de tempo do FGS — parar limpo/religar em vez de travar.
    fun onTimeout(startId: Int, fgsType: Int) {
        logFailure(Exception("FGS timeout type=$fgsType"))
        try { start(this) } catch (ignored: Exception) {}
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH_ALERT) == null) {
            val ch = NotificationChannel(
                CH_ALERT, "Novos agendamentos", NotificationManager.IMPORTANCE_HIGH
            )
            ch.description = "Toca em looping até aceitar ou recusar o agendamento"
            ch.setSound(null, null) // som é do MediaPlayer em loop, não do canal
            ch.enableVibration(false)
            ch.setBypassDnd(true)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CH_PRO) == null) {
            val ch = NotificationChannel(
                CH_PRO, "Vencimento do PRO", NotificationManager.IMPORTANCE_HIGH
            )
            ch.description =
                "Lembrete com o toque de notificação do celular quando o PRO está vencendo ou vencido"
            ch.setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            ch.enableVibration(true)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CH_STATUS) == null) {
            val ch = NotificationChannel(
                CH_STATUS, "BanhoAí ativo", NotificationManager.IMPORTANCE_MIN
            )
            ch.description = "Mostra que o aviso de novos agendamentos está ligado"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    private fun builder(channel: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
        else @Suppress("DEPRECATION") Notification.Builder(this)

    private fun openApp(): PendingIntent {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun extras(i: Intent, a: JSONObject): Intent = i
        .putExtra("id", a.optString("id"))
        .putExtra("customer_name", a.optString("customer_name", ""))
        .putExtra("customer_phone", a.optString("customer_phone", ""))
        .putExtra("pet_name", a.optString("pet_name", ""))
        .putExtra("service_name", a.optString("service_name", ""))
        .putExtra("date", a.optString("date", ""))
        .putExtra("time", a.optString("time", ""))
        .putExtra("barbershop_name", a.optString("barbershop_name", ""))

    private fun actionIntent(action: String, a: JSONObject): PendingIntent {
        val id = a.optString("id")
        val i = extras(
            Intent(this, ResolveActivity::class.java).setAction(action)
                .putExtra("accept", ACTION_ACCEPT == action), a
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            this, (action + id).hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun statusNotification(): Notification = builder(CH_STATUS)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("BanhoAí ativo")
        .setContentText("Avisando quando um tutor agendar banho ou tosa")
        .setContentIntent(openApp()).setOngoing(true).build()

    /** Conexão permanente de espera ECONÔMICA: o servidor segura a resposta
     *  por até 150s e devolve NA HORA que um tutor agendar (ou resolver).
     *  Erro de rede: espera crescente (5s até 2min) em vez de martelar. */
    private fun waitLoop() {
        var backoffMs = 5000L
        while (running) {
            val token = getSharedPreferences(PREFS, MODE_PRIVATE).getString("token", null)
            if (token.isNullOrEmpty()) {
                // Sem sessão não há o que vigiar: encerra. O login religa.
                running = false
                handler.post { stopSelf() }
                return
            }
            try {
                val known = pending.keys.joinToString(",")
                val path = "/api/shop/wait-appointments?wait=150&known=" + Uri.encode(known)
                val j = JSONObject(httpWait(path, token))
                backoffMs = 5000
                val fresh = LinkedHashMap<String, JSONObject>()
                val list = j.optJSONArray("appointments")
                if (list != null) for (i in 0 until list.length()) {
                    val a = list.getJSONObject(i)
                    fresh[a.optString("id")] = a
                }
                val planInfo = j.optJSONObject("planInfo")
                handler.post { syncPending(fresh); checkPlanReminder(planInfo) }
            } catch (e: Exception) {
                if (!running) return
                logFailure(e)
                try { Thread.sleep(backoffMs) } catch (ie: InterruptedException) { return }
                backoffMs = minOf(backoffMs * 2, 120_000)
            }
        }
    }

    private fun httpWait(path: String, token: String): String {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 180000 // servidor segura até 150s
        c.setRequestProperty("Connection", "keep-alive")
        c.requestMethod = "GET"
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("User-Agent", "BanhoAi-Android/1")
        val code = c.responseCode
        if (code !in 200..299) throw Exception("HTTP $code")
        return readBody(c)
    }

    private fun http(method: String, path: String, token: String?, body: String?): String {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.requestMethod = method
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        }
        val code = c.responseCode
        if (code !in 200..299) throw Exception("HTTP $code")
        return readBody(c)
    }

    private fun readBody(c: HttpURLConnection): String {
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(c.inputStream, StandardCharsets.UTF_8)).use { r ->
            var line: String?
            while (r.readLine().also { line = it } != null) sb.append(line)
        }
        return sb.toString()
    }

    /** Falha da consulta vai para os logs do painel admin (no máx. 1 a cada 10 min). */
    private fun logFailure(e: Exception) {
        val now = System.currentTimeMillis()
        if (now - lastLogMs < 600_000) return
        lastLogMs = now
        try {
            val body = JSONObject().put("source", "apk")
                .put("where", "NotifyService poll")
                .put("message", "Falha ao consultar agendamentos pendentes: $e")
                .put("context", "").toString()
            http("POST", "/api/logs/client", null, body)
        } catch (ignored: Exception) {}
    }

    private fun checkPlanNow() {
        val now = System.currentTimeMillis()
        if (now - lastPlanCheckMs < 60_000) return
        lastPlanCheckMs = now
        Thread({
            try {
                val token = getSharedPreferences(PREFS, MODE_PRIVATE).getString("token", null)
                if (token.isNullOrEmpty()) return@Thread
                val j = JSONObject(http("GET", "/api/shop/new-appointments", token, null))
                val planInfo = j.optJSONObject("planInfo")
                handler.post { checkPlanReminder(planInfo) }
            } catch (ignored: Exception) {}
        }, "banhoai-plano").start()
    }

    private fun parseIso(iso: String?): Long {
        if (iso.isNullOrEmpty()) return 0
        for (pat in arrayOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")) {
            try {
                val f = SimpleDateFormat(pat, Locale.US)
                f.timeZone = TimeZone.getTimeZone("UTC")
                f.parse(iso)?.let { return it.time }
            } catch (ignored: Exception) {}
        }
        return 0
    }

    /** Lembrete de vencimento: notificação fixa com UM toque comum, no máximo
     *  uma vez por dia (e quando piora). Pagou/renovou, some sozinha. */
    private fun checkPlanReminder(planInfo: JSONObject?) {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val p = getSharedPreferences(PREFS, MODE_PRIVATE)
            if (planInfo == null) return
            val expires = parseIso(planInfo.optString("expires_at", ""))
            if (expires == 0L) return
            val daysLeft = ceil((expires - System.currentTimeMillis()) / 86400000.0).toLong()
            if (daysLeft > 5) {
                nm.cancel(NOTIF_PRO)
                p.edit().remove("proNotifyKey").remove("proNotifyDay").apply()
                return
            }
            val pro = "pro" == planInfo.optString("plan", "free")
            val title: String
            val body: String
            when {
                daysLeft <= 0 -> {
                    title = if (pro) "⚠️ Seu PRO venceu" else "⚠️ Seu teste grátis acabou"
                    body = (if (pro) "Renove o PRO" else "Assine o PRO") +
                        " por R$ 29,90 (30 dias, Pix ou cartão) para continuar usando o BanhoAí. Toque para renovar."
                }
                daysLeft == 1L -> {
                    title = if (pro) "⚠️ Seu PRO vence amanhã" else "⚠️ Seu teste grátis acaba amanhã"
                    body = "Renove por mais 30 dias no Pix ou cartão (R$ 29,90) para não ficar sem o BanhoAí. Toque para renovar."
                }
                else -> {
                    title = if (pro) "⚠️ Seu PRO vence em $daysLeft dias"
                            else "⚠️ Seu teste grátis acaba em $daysLeft dias"
                    body = "Renove por mais 30 dias no Pix ou cartão (R$ 29,90) para não ficar sem o BanhoAí. Toque para renovar."
                }
            }
            var vc = 0
            try {
                val pi = packageManager.getPackageInfo(packageName, 0)
                vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt()
                     else @Suppress("DEPRECATION") pi.versionCode
            } catch (ignored: Exception) {}
            val key = "$vc|${planInfo.optString("plan", "")}|${planInfo.optString("expires_at", "")}|" +
                if (daysLeft <= 0) "vencido" else daysLeft.toString()
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val shouldAlert = key != p.getString("proNotifyKey", "") ||
                today != p.getString("proNotifyDay", "")
            if (!shouldAlert) return
            p.edit().putString("proNotifyKey", key).putString("proNotifyDay", today).apply()

            val publicVersion = builder(CH_PRO)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title).setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body)).build()
            val b = builder(CH_PRO)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title).setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openApp())
                .setOngoing(true).setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setPublicVersion(publicVersion)
                .addAction(
                    Notification.Action.Builder(
                        null as Icon?,
                        (if (pro) "Renovar PRO" else "Assinar PRO") + " — R$ 29,90", openApp()
                    ).build()
                )
            if (Build.VERSION.SDK_INT < 26) {
                b.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
                @Suppress("DEPRECATION") b.setVibrate(longArrayOf(0, 250, 150, 250))
            }
            nm.notify(NOTIF_PRO, b.build())
        } catch (ignored: Exception) {}
    }

    /** Sincroniza fila: novos entram e alertam; resolvidos em outro lugar saem. */
    private fun syncPending(fresh: Map<String, JSONObject>) {
        val nm = getSystemService(NotificationManager::class.java)
        for (id in pending.keys.toList()) if (!fresh.containsKey(id)) {
            pending.remove(id); nm?.cancel(notifId(id))
        }
        var added = false
        for ((id, a) in fresh) if (!pending.containsKey(id)) {
            pending[id] = a; notifyNew(a); added = true
        }
        if (pending.isEmpty()) stopAlert()
        else if (added || player == null) startAlert()
    }

    private fun notifId(id: String): Int = 1000 + abs(id.hashCode() % 100000)

    private fun fullScreenIntent(a: JSONObject): PendingIntent {
        val i = extras(Intent(this, AlertActivity::class.java), a)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            this, ("full" + a.optString("id")).hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "banhoai:tela"
            )
            wl.acquire(15_000)
        } catch (ignored: Exception) {}
    }

    private fun notifyNew(a: JSONObject) {
        val id = a.optString("id")
        val cliente = a.optString("customer_name", "Cliente")
        val pet = a.optString("pet_name", "")
        val servico = a.optString("service_name", "Serviço")
        var data = a.optString("date", "")
        val parts = data.split("-")
        if (parts.size == 3) data = "${parts[2]}/${parts[1]}/${parts[0]}"
        val quem = if (pet.isEmpty()) cliente else "$cliente (pet: $pet)"
        val texto = "$quem • $servico • $data às ${a.optString("time", "")}"
        wakeScreen()
        val publicVersion = builder(CH_ALERT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Novo agendamento! 🐾")
            .setContentText(texto)
            .setStyle(Notification.BigTextStyle().bigText("$texto\nAceite ou recuse para parar o som."))
            .build()
        val n = builder(CH_ALERT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Novo agendamento! 🐾")
            .setContentText(texto)
            .setStyle(Notification.BigTextStyle().bigText("$texto\nAceite ou recuse para parar o som."))
            .setContentIntent(fullScreenIntent(a))
            .setFullScreenIntent(fullScreenIntent(a), true)
            .setOngoing(true).setAutoCancel(false)
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(Notification.PRIORITY_MAX)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setPublicVersion(publicVersion)
            .addAction(Notification.Action.Builder(null as Icon?, "✅ Aceitar", actionIntent(ACTION_ACCEPT, a)).build())
            .addAction(Notification.Action.Builder(null as Icon?, "❌ Recusar", actionIntent(ACTION_REFUSE, a)).build())
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        getSystemService(NotificationManager::class.java)?.notify(notifId(id), n)
    }

    private fun startAlert() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "banhoai:alerta")
            }
            wakeLock?.let { if (!it.isHeld) it.acquire(30 * 60 * 1000L) }
        } catch (ignored: Exception) {}
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audio != null && previousAlarmVolume == null) {
                previousAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
                audio.setStreamVolume(
                    AudioManager.STREAM_ALARM,
                    audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                    0
                )
            }
        } catch (ignored: Exception) {}
        try {
            if (player == null) {
                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    )
                    setDataSource(
                        this@NotifyService,
                        Uri.parse("android.resource://$packageName/${R.raw.mensagempush}")
                    )
                    isLooping = true
                    prepare()
                }
            }
            player?.let { if (!it.isPlaying) it.start() }
        } catch (ignored: Exception) {}
        try {
            if (vibrator == null)
                @Suppress("DEPRECATION")
                vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vibrator?.let { v ->
                val pattern = longArrayOf(0, 400, 200, 400, 1000)
                if (Build.VERSION.SDK_INT >= 26)
                    v.vibrate(VibrationEffect.createWaveform(pattern, 0))
                else @Suppress("DEPRECATION") v.vibrate(pattern, 0)
            }
        } catch (ignored: Exception) {}
    }

    private fun stopAlert() {
        try { player?.let { it.stop(); it.release() } } catch (ignored: Exception) {}
        player = null
        try { vibrator?.cancel() } catch (ignored: Exception) {}
        try {
            val previous = previousAlarmVolume
            if (previous != null) {
                val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audio?.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0)
            }
        } catch (ignored: Exception) {}
        previousAlarmVolume = null
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (ignored: Exception) {}
    }

    companion object {
        const val BASE = "https://banhoai.diegovansaviscabal.workers.dev"
        const val PREFS = "banhoai"
        const val ACTION_ACCEPT = "com.banhoai.app.ACCEPT"
        const val ACTION_REFUSE = "com.banhoai.app.REFUSE"
        const val ACTION_RESOLVED = "com.banhoai.app.RESOLVED"
        const val ACTION_CHECK = "com.banhoai.app.CHECK"
        const val NOTIF_PRO = 777001
        private const val CH_ALERT = "novos_agendamentos_v1"
        private const val CH_STATUS = "banhoai_ativo"
        private const val CH_PRO = "vencimento_pro"

        fun start(ctx: Context) {
            val i = Intent(ctx, NotifyService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }
    }
}
