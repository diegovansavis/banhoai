package com.banhoai.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Aceitar/Recusar pela notificação: resolve no servidor (PATCH status
 *  confirmed / DELETE), para o som em looping e abre o WhatsApp com a
 *  resposta pronta para o tutor (link wa.me, sem API paga). */
class ResolveActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        val intent = intent
        val id = intent.getStringExtra("id")
        val accept = intent.getBooleanExtra("accept", true)
        val name = AlertActivity.nz(intent.getStringExtra("customer_name"), "Cliente")
        val phone = AlertActivity.nz(intent.getStringExtra("customer_phone"), "")
            .replace(Regex("\\D"), "")
        val pet = AlertActivity.nz(intent.getStringExtra("pet_name"), "")
        val service = AlertActivity.nz(intent.getStringExtra("service_name"), "Serviço")
        val date = AlertActivity.brDate(AlertActivity.nz(intent.getStringExtra("date"), ""))
        val time = AlertActivity.nz(intent.getStringExtra("time"), "")
        val shop = AlertActivity.nz(intent.getStringExtra("barbershop_name"), "nosso pet shop")

        stopSoundNow(id) // corta o looping NA HORA do toque, antes da rede

        Thread {
            var ok = false
            try {
                val token = getSharedPreferences(NotifyService.PREFS, MODE_PRIVATE)
                    .getString("token", null)
                val url = NotifyService.BASE +
                    if (accept) "/api/appointments/$id/status" else "/api/appointments/$id"
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 15000
                c.requestMethod = if (accept) "PATCH" else "DELETE"
                if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
                if (accept) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use {
                        it.write("{\"status\":\"confirmed\"}".toByteArray(StandardCharsets.UTF_8))
                    }
                }
                ok = c.responseCode in 200..299
            } catch (ignored: Exception) {}
            val done = ok
            runOnUiThread {
                if (!done) {
                    Toast.makeText(
                        this,
                        "Não consegui resolver agora. Abra o BanhoAí e tente pelo painel.",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                    return@runOnUiThread
                }
                stopSoundNow(id)
                Toast.makeText(
                    this, if (accept) "Agendamento aceito! ✅" else "Agendamento recusado.",
                    Toast.LENGTH_SHORT
                ).show()
                if (phone.isNotEmpty()) {
                    val petTxt = if (pet.isEmpty()) "" else " do pet $pet"
                    val msg = if (accept)
                        "Olá $name! Seu agendamento$petTxt no $shop ($service) para $date às $time foi confirmado! Te esperamos lá! 🐾"
                    else
                        "Olá $name! Aqui é do $shop. Infelizmente não conseguiremos atender$petTxt no horário de $date às $time. Pedimos desculpas! Se quiser, escolha outro horário pelo nosso link de agendamento."
                    try {
                        val digits = if (phone.startsWith("55") && phone.length >= 12) phone
                                     else "55$phone"
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://wa.me/$digits?text=" +
                                    URLEncoder.encode(msg, "UTF-8"))
                            )
                        )
                    } catch (ignored: Exception) {}
                }
                finish()
            }
        }.start()
    }

    private fun stopSoundNow(id: String?) {
        try {
            val s = Intent(this, NotifyService::class.java)
                .setAction(NotifyService.ACTION_RESOLVED).putExtra("id", id)
            if (Build.VERSION.SDK_INT >= 26) {
                (this as Context).startForegroundService(s)
            } else {
                startService(s)
            }
        } catch (ignored: Exception) {}
    }
}
