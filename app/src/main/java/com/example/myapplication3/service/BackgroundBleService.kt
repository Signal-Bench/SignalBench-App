package com.example.myapplication3.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.myapplication3.MainActivity
import com.example.myapplication3.R
import com.example.myapplication3.data.ble.BleManager
import com.example.myapplication3.data.datastore.AppPreferences
import com.example.myapplication3.data.model.ProtocolData
import com.example.myapplication3.data.tlv.TlvDecoder
import com.example.myapplication3.util.toHexString
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class BackgroundBleService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var bleManager: BleManager
    private lateinit var appPreferences: AppPreferences
    
    private val CHANNEL_ID = "ble_service_channel"
    private val NOTIFICATION_ID = 1
    private val TRIGGER_NOTIFICATION_ID = 2

    override fun onCreate() {
        super.onCreate()
        bleManager = BleManager.getInstance(this)
        appPreferences = AppPreferences(this)
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification("Service is running in background"))
        
        observeBleData()
    }

    private fun observeBleData() {
        serviceScope.launch {
            bleManager.receivedData.collect { data ->
                val packets = TlvDecoder.decode(data)
                packets.forEach { packet ->
                    val protocolData = TlvDecoder.parseProtocolData(packet)
                    val protocolName = when(protocolData) {
                        is ProtocolData.I2C -> "I2C"
                        is ProtocolData.SPI -> "SPI"
                        is ProtocolData.DigitalIO -> "Digital IO"
                        is ProtocolData.CAN -> "CAN"
                        is ProtocolData.UART -> "UART"
                        else -> "Unknown"
                    }
                    checkTrigger(protocolName, protocolData)
                }
            }
        }
    }

    private suspend fun checkTrigger(protocol: String, data: ProtocolData) {
        val pattern = appPreferences.getTriggerPattern(protocol).first()
        if (pattern.isNotEmpty()) {
            val hexData = when(data) {
                is ProtocolData.I2C -> data.data.toHexString()
                is ProtocolData.SPI -> data.mosi.toHexString()
                is ProtocolData.CAN -> data.data.toHexString()
                is ProtocolData.UART -> data.data.toHexString()
                else -> ""
            }
            if (hexData.contains(pattern, ignoreCase = true)) {
                showTriggerNotification(protocol)
            }
        }
    }

    private fun showTriggerNotification(protocol: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Trigger Detected!")
            .setContentText("Auto-recording triggered for $protocol")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(TRIGGER_NOTIFICATION_ID, notification)
    }

    private fun createNotification(contentText: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SignalBench Active")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Background BLE Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
