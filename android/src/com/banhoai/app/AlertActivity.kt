package com.banhoai.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Janela de Novo Agendamento por cima da tela bloqueada (full-screen
 *  intent, como uma ligação): Aceitar/Recusar cortam o som NA HORA. */
class AlertActivity : Activity() {
    private lateinit var details: TextView
    private var id: String? = null
    private var resolving = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        showOverLockScreen()
        buildUi()
        bind(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        resolving = false
        bind(intent)
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
            setBackgroundColor(Color.parseColor("#062A2A"))
        }
        root.addView(TextView(this).apply {
            text = "🐾 Novo agendamento!"
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        details = TextView(this).apply {
            setTextColor(Color.parseColor("#CFFAFE"))
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, 48, 0, 64)
        }
        root.addView(details)
        root.addView(Button(this).apply {
            text = "✅ Aceitar"; textSize = 20f
            setOnClickListener { resolve(true) }
        }, matchWrap(24))
        root.addView(Button(this).apply {
            text = "❌ Recusar"; textSize = 20f
            setOnClickListener { resolve(false) }
        }, matchWrap(24))
        root.addView(Button(this).apply {
            text = "Abrir o BanhoAí"; textSize = 16f
            setOnClickListener {
                startActivity(
                    Intent(this@AlertActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                finish()
            }
        }, matchWrap(48))
        setContentView(root)
    }

    private fun matchWrap(topMargin: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { this.topMargin = topMargin }

    private fun bind(intent: Intent) {
        id = intent.getStringExtra("id")
        val name = nz(intent.getStringExtra("customer_name"), "Cliente")
        val pet = nz(intent.getStringExtra("pet_name"), "")
        val service = nz(intent.getStringExtra("service_name"), "Serviço")
        val date = brDate(nz(intent.getStringExtra("date"), ""))
        val time = nz(intent.getStringExtra("time"), "")
        val quem = if (pet.isEmpty()) name else "$name (pet: $pet)"
        details.text = "$quem\n$service\n$date às $time\n\nAceite ou recuse para parar o som."
    }

    private fun resolve(accept: Boolean) {
        if (resolving) return
        resolving = true
        stopSoundNow() // corta o looping já, antes de qualquer rede
        val src = intent
        val r = Intent(this, ResolveActivity::class.java)
            .setAction(if (accept) NotifyService.ACTION_ACCEPT else NotifyService.ACTION_REFUSE)
            .putExtra("id", id)
            .putExtra("accept", accept)
            .putExtra("customer_name", src.getStringExtra("customer_name"))
            .putExtra("customer_phone", src.getStringExtra("customer_phone"))
            .putExtra("pet_name", src.getStringExtra("pet_name"))
            .putExtra("service_name", src.getStringExtra("service_name"))
            .putExtra("date", src.getStringExtra("date"))
            .putExtra("time", src.getStringExtra("time"))
            .putExtra("barbershop_name", src.getStringExtra("barbershop_name"))
        startActivity(r)
        finish()
    }

    private fun stopSoundNow() {
        try {
            val s = Intent(this, NotifyService::class.java)
                .setAction(NotifyService.ACTION_RESOLVED).putExtra("id", id)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(s) else startService(s)
        } catch (ignored: Exception) {}
    }

    companion object {
        fun nz(s: String?, d: String): String = if (s.isNullOrEmpty()) d else s
        fun brDate(d: String): String {
            val p = d.split("-")
            return if (p.size == 3) "${p[2]}/${p[1]}/${p[0]}" else d
        }
    }
}
