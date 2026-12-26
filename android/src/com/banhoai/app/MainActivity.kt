package com.banhoai.app

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class MainActivity : Activity() {
    private lateinit var web: WebView
    // Sem supressão "uma vez por versão": toda abertura com versão nova
    // disponível mostra o aviso, até atualizar. O guard abaixo só evita
    // dois diálogos empilhados (onCreate + onResume).
    private var updateDialogShowing = false
    private var permDialogShowing = false
    private var lastUpdateCheckMs = 0L

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        web = WebView(this)
        web.layoutParams = ViewGroup.LayoutParams(-1, -1)
        val s = web.settings
        s.javaScriptEnabled = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.domStorageEnabled = true
        @Suppress("DEPRECATION") s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.userAgentString = s.userAgentString + " BanhoAiAndroid/1.3"
        CookieManager.getInstance().setAcceptCookie(true)
        web.webChromeClient = object : WebChromeClient() {
            // window.open (ex.: botão WhatsApp wa.me do painel) abre fora do app.
            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean {
                val tmp = WebView(this@MainActivity)
                tmp.webViewClient = object : WebViewClient() {
                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(v: WebView?, url: String?): Boolean {
                        if (url != null && !url.startsWith(BASE)) {
                            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            catch (ignored: Exception) {}
                        }
                        return true
                    }
                }
                (resultMsg?.obj as? WebView.WebViewTransport)?.webView = tmp
                resultMsg?.sendToTarget()
                return true
            }
        }
        web.webViewClient = object : WebViewClient() {
            private var fellBackToRoot = false
            override fun onReceivedHttpError(
                v: WebView?, req: android.webkit.WebResourceRequest?,
                resp: android.webkit.WebResourceResponse?
            ) {
                if (!fellBackToRoot && req?.isForMainFrame == true &&
                    resp?.statusCode == 404 && req.url?.path?.endsWith("dashboard") == true
                ) {
                    fellBackToRoot = true
                    v?.loadUrl("$BASE/")
                }
            }
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(v: WebView?, url: String?): Boolean {
                if (url == null || url.startsWith(BASE)) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (ignored: Exception) {}
                return true
            }
        }
        // Dois nomes para a mesma ponte: AndroidBridge (padrão) e
        // BanhoAiNative (nome usado pelo painel web).
        val bridge = NativeBridge()
        web.addJavascriptInterface(bridge, "AndroidBridge")
        web.addJavascriptInterface(bridge, "BanhoAiNative")
        setContentView(web)
        if (!showTutorialIfFirstTime()) askPermissions()
        if (saved != null) web.restoreState(saved)
        else web.loadUrl("$BASE/dashboard")
        checkUpdate()
    }

    /** Ponte do painel: guarda a sessão para o aviso de novos agendamentos. */
    inner class NativeBridge {
        @JavascriptInterface
        fun setSession(token: String?, userId: String?) {
            if (token.isNullOrEmpty()) return
            val p = getSharedPreferences(NotifyService.PREFS, MODE_PRIVATE)
            if (token != p.getString("token", null))
                p.edit().putString("token", token).putString("userId", userId)
                    .remove("lastCheck").remove("proNotifyKey").remove("proNotifyDay").apply()
            runOnUiThread { try { NotifyService.start(this@MainActivity) } catch (ignored: Exception) {} }
        }

        @JavascriptInterface
        fun clearSession() {
            getSharedPreferences(NotifyService.PREFS, MODE_PRIVATE).edit().clear().apply()
            try { getSystemService(NotificationManager::class.java)?.cancel(NotifyService.NOTIF_PRO) }
            catch (ignored: Exception) {}
            stopService(Intent(this@MainActivity, NotifyService::class.java))
        }

        @JavascriptInterface
        fun checkNow() {
            runOnUiThread { try { NotifyService.start(this@MainActivity) } catch (ignored: Exception) {} }
        }

        @JavascriptInterface
        fun resolved(id: String?) {
            // Aceitar/recusar na janela do painel para o som em looping já.
            try {
                val i = Intent(this@MainActivity, NotifyService::class.java)
                    .setAction(NotifyService.ACTION_RESOLVED).putExtra("id", id)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            } catch (ignored: Exception) {}
        }

        @JavascriptInterface fun isApp(): Boolean = true
        @JavascriptInterface fun getVersionCode(): Int = installedCode()
        @JavascriptInterface
        fun getVersionName(): String = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) { "" }
    }

    /** Tutorial curto na primeira abertura; depois pede as permissões. */
    private fun showTutorialIfFirstTime(): Boolean {
        val ui = getSharedPreferences("banhoai_ui", MODE_PRIVATE)
        if (ui.getBoolean("tutorialSeen", false)) return false
        ui.edit().putBoolean("tutorialSeen", true).apply()
        permDialogShowing = true // não empilhar diálogo de permissão por cima
        AlertDialog.Builder(this)
            .setTitle("Bem-vindo ao BanhoAí 🐾")
            .setMessage(
                "1. Entre com a conta do seu pet shop.\n\n" +
                "2. Compartilhe seu link com os tutores.\n\n" +
                "3. Novo agendamento toca em looping, mesmo bloqueado, " +
                "até você Aceitar ou Recusar. O WhatsApp abre pronto " +
                "para o tutor.\n\n" +
                "Nas próximas telas deixe notificações e bateria " +
                "sem restrições — só aparecem o que o seu Android pede."
            )
            .setPositiveButton("Entendi") { _, _ -> permDialogShowing = false; askPermissions() }
            .setOnCancelListener { permDialogShowing = false; askPermissions() }
            .show()
        return true
    }

    /** Dica curta por marca: o caminho da bateria muda no Samsung,
     *  Motorola, Xiaomi/POCO/Redmi e no Android genérico. */
    private fun dicaBateria(): String {
        val marca = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return when {
            marca.contains("samsung") -> " No Samsung, marque \"Sem restrições\" e tire o BanhoAí de \"Aplicativos em suspensão\"."
            marca.contains("motorola") || marca.contains("moto") -> " No Motorola, marque \"Sem restrições\" (em alguns, \"Não otimizar\")."
            marca.contains("xiaomi") || marca.contains("redmi") || marca.contains("poco") -> " No Xiaomi/POCO/Redmi, marque \"Nenhuma restrição\" e ligue \"Início automático\" se o aviso atrasar."
            else -> " Marque \"Sem restrições\" para o aviso não atrasar."
        }
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        val p = getSharedPreferences(NotifyService.PREFS, MODE_PRIVATE)
        val pm = getSystemService(PowerManager::class.java)
        val nm = getSystemService(NotificationManager::class.java)
        val notifOff = Build.VERSION.SDK_INT >= 33 &&
            (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                || (nm != null && !nm.areNotificationsEnabled()))
        if (notifOff && !permDialogShowing) {
            permDialogShowing = true
            AlertDialog.Builder(this)
                .setTitle("Ative as notificações")
                .setMessage("Sem as notificações ativadas, o BanhoAí não consegue avisar quando um cliente agendar um banho ou tosa. Toque em Ativar e permita as notificações do BanhoAí.")
                .setPositiveButton("Ativar") { _, _ ->
                    permDialogShowing = false
                    try {
                        startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        )
                    } catch (e: Exception) {
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
                    }
                }
                .setNegativeButton("Depois") { _, _ -> permDialogShowing = false }
                .setOnCancelListener { permDialogShowing = false }.show()
            return
        }
        // Android 14+: mostrar o novo agendamento por cima da tela bloqueada
        // (como uma ligação) precisa dessa permissão liberada pelo usuário.
        if (!permDialogShowing && Build.VERSION.SDK_INT >= 34 && nm != null && !nm.canUseFullScreenIntent()) {
            permDialogShowing = true
            AlertDialog.Builder(this)
                .setTitle("Aviso na tela bloqueada")
                .setMessage("Para o novo agendamento aparecer na tela mesmo com o celular bloqueado, igual a uma ligação, permita as notificações em tela cheia do BanhoAí na próxima tela.")
                .setPositiveButton("Permitir") { _, _ ->
                    permDialogShowing = false
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (e: Exception) {
                        try {
                            startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                            )
                        } catch (ignored: Exception) {}
                    }
                }
                .setNegativeButton("Depois") { _, _ -> permDialogShowing = false }
                .setOnCancelListener { permDialogShowing = false }.show()
            return
        }
        if (!permDialogShowing && pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            permDialogShowing = true
            AlertDialog.Builder(this)
                .setTitle("Não perder nenhum agendamento")
                .setMessage("Para o BanhoAí avisar com som mesmo fechado, permita bateria sem restrições na próxima tela." + dicaBateria())
                .setPositiveButton("Permitir") { _, _ ->
                    permDialogShowing = false
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (ignored: Exception) {}
                }
                .setNegativeButton("Depois") { _, _ -> permDialogShowing = false }
                .setOnCancelListener { permDialogShowing = false }.show()
        }
        val token = p.getString("token", null)
        if (!token.isNullOrEmpty()) {
            try { NotifyService.start(this) } catch (ignored: Exception) {}
        }
    }

    override fun onPause() {
        // Economia de bateria: painel dorme junto com o app; quem vigia
        // agendamento é o NotifyService.
        try { web.onPause() } catch (ignored: Exception) {}
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        try { web.onResume() } catch (ignored: Exception) {}
        // Voltar ao app religa o aviso de agendamentos e confere permissões.
        try { askPermissions() } catch (ignored: Exception) {}
        // Fechar e reabrir pelos recentes não passa pelo onCreate: conferir
        // a atualização também ao voltar para o app.
        checkUpdate()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web.saveState(out)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    private fun installedCode(): Int = try {
        val p = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt()
        else @Suppress("DEPRECATION") p.versionCode
    } catch (e: Exception) { 1 }

    private fun checkUpdate() {
        if (updateDialogShowing) return
        // Voltar ao app toda hora (ex.: retorno do WhatsApp) não precisa
        // conferir de novo: no máximo 1x a cada 6h por esta via.
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastUpdateCheckMs < 6 * 3600_000L) return
        lastUpdateCheckMs = nowMs
        Thread {
            try {
                // Cache-buster: nenhum cache (CDN/WebView) pode segurar versão velha.
                val c = URL("$BASE/version.json?t=${System.currentTimeMillis()}")
                    .openConnection() as HttpURLConnection
                c.useCaches = false
                c.setRequestProperty("Cache-Control", "no-cache")
                c.setRequestProperty("User-Agent", "BanhoAi-Android/${installedCode()}")
                c.connectTimeout = 8000; c.readTimeout = 8000
                if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
                val sb = StringBuilder()
                BufferedReader(InputStreamReader(c.inputStream, StandardCharsets.UTF_8)).use { r ->
                    var line: String?
                    while (r.readLine().also { line = it } != null) sb.append(line)
                }
                val j = JSONObject(sb.toString())
                val remote = j.optInt("versionCode", 0)
                val apkUrl = j.optString("apkUrl", "").ifEmpty { "$BASE/BanhoAi.apk" }
                if (remote <= installedCode()) return@Thread
                val notes = j.optString("notes", "")
                runOnUiThread {
                    if (isFinishing || updateDialogShowing) return@runOnUiThread
                    updateDialogShowing = true
                    AlertDialog.Builder(this)
                        .setTitle("Atualização do BanhoAí")
                        .setMessage("Tem versão nova do aplicativo. $notes Baixar e instalar agora? O Android vai pedir sua confirmação.")
                        .setPositiveButton("Atualizar") { _, _ ->
                            updateDialogShowing = false; download(apkUrl)
                        }
                        .setNegativeButton("Depois") { _, _ -> updateDialogShowing = false }
                        .setOnCancelListener { updateDialogShowing = false }
                        .show()
                }
            } catch (e: Exception) {
                logUpdateError(e)
            }
        }.start()
    }

    /** Falha na checagem de atualização vai para os logs do painel admin. */
    private fun logUpdateError(e: Exception) {
        try {
            val c = URL("$BASE/api/logs/client").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.setRequestProperty("Content-Type", "application/json")
            c.connectTimeout = 5000; c.readTimeout = 5000; c.doOutput = true
            val body = JSONObject()
                .put("source", "apk")
                .put("where", "checkUpdate v${installedCode()}")
                .put("message", "Falha ao conferir atualização: $e")
                .put("context", "").toString()
            c.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            c.responseCode
        } catch (ignored: Exception) {}
    }

    private fun download(apkUrl: String) {
        Toast.makeText(this, "Baixando atualização…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val dir = File(cacheDir, "updates"); if (!dir.exists()) dir.mkdirs()
                val apk = File(dir, "BanhoAi.apk")
                val c = URL(apkUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 60000
                c.instanceFollowRedirects = true
                c.inputStream.use { input ->
                    FileOutputStream(apk).use { out ->
                        val buf = ByteArray(65536); var n: Int
                        while (input.read(buf).also { n = it } > 0) out.write(buf, 0, n)
                    }
                }
                runOnUiThread { install(apk) }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Não consegui baixar a atualização.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun install(apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                this, "Permita instalar aplicativos por aqui para concluir a atualização.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(ApkFileProvider.uriForFile(this, apk), "application/vnd.android.package-archive")
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
    }

    companion object {
        const val BASE = "https://banhoai.diegovansaviscabal.workers.dev"
    }
}
