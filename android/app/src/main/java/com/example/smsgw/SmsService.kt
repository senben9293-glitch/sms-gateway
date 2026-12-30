package com.example.smsgw

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class SmsService : Service() {

    private val CH = "sms_gateway"
    private val NID = 1
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "SMS Gateway", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif = NotificationCompat.Builder(this, CH)
            .setContentTitle("SMS Gateway Aktif")
            .setContentText("Komutlar dinleniyor...")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
        startForeground(NID, notif)

        scope.launch {
            while (isActive) {
                runCatching { poll() }
                delay(30_000)
            }
        }
        return START_STICKY
    }

    private fun poll() {
        val url = "${BuildConfig.API_BASE_URL}/api/commands.php?api_key=${BuildConfig.API_KEY}"
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val body = resp.body?.string() ?: return
            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                sendSms(o.getInt("id"), o.getString("phone"), o.getString("message"))
            }
        }
    }

    private fun sendSms(id: Int, phone: String, message: String) {
        try {
            val sm = getSystemService(SmsManager::class.java)
            val parts = sm.divideMessage(message)
            sm.sendMultipartTextMessage(phone, null, parts, null, null)
            report(id, "sent", null)
        } catch (e: Exception) {
            report(id, "failed", e.message)
        }
    }

    private fun report(id: Int, status: String, error: String?) {
        val json = JSONObject().apply {
            put("api_key", BuildConfig.API_KEY)
            put("command_id", id)
            put("status", status)
            if (error != null) put("error", error)
        }
        val req = Request.Builder()
            .url("${BuildConfig.API_BASE_URL}/api/report.php")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        runCatching { client.newCall(req).execute().close() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
