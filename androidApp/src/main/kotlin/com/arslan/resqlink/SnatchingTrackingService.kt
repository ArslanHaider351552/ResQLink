package com.arslan.resqlink

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class SnatchingTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var trackingJob: Job? = null

    companion object {
        const val ACTION_START = "com.arslan.resqlink.ACTION_START_TRACKING"
        const val ACTION_STOP = "com.arslan.resqlink.ACTION_STOP_TRACKING"
        const val EXTRA_INCIDENT_ID = "EXTRA_INCIDENT_ID"
        private const val CHANNEL_ID = "snatching_live_gps_channel"
        private const val NOTIF_ID = 1515

        fun start(context: Context, incidentId: String) {
            val intent = Intent(context, SnatchingTrackingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_INCIDENT_ID, incidentId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SnatchingTrackingService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                trackingJob?.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val incidentId = intent.getStringExtra(EXTRA_INCIDENT_ID)
                if (incidentId.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundNotification()
                startLocationLoop(incidentId)
            }
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Emergency GPS Sync",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Maintains live location sync during active emergency alerts"
            }
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("ResQLink Protection Active")
            .setContentText("Syncing emergency location...")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()

        startForeground(NOTIF_ID, notification)
    }

    private fun startLocationLoop(incidentId: String) {
        trackingJob?.cancel()
        val fusedClient = LocationServices.getFusedLocationProviderClient(this)

        trackingJob = serviceScope.launch {
            while (isActive) {
                delay(8000L)
                val hasFine = ContextCompat.checkSelfPermission(
                    this@SnatchingTrackingService,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                val hasCoarse = ContextCompat.checkSelfPermission(
                    this@SnatchingTrackingService,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED

                if (!hasFine && !hasCoarse) break

                try {
                    val loc = fusedClient
                        .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                        .await()
                    if (loc != null) {
                        FirebaseFirestore.getInstance()
                            .collection("incidents")
                            .document(incidentId)
                            .update(
                                mapOf(
                                    "latitude" to loc.latitude,
                                    "longitude" to loc.longitude,
                                    "lastUpdated" to System.currentTimeMillis()
                                )
                            )
                    }
                } catch (_: Exception) {
                    // Retry on next 8-second tick
                }
            }
        }
    }

    override fun onDestroy() {
        trackingJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
