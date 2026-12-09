package com.example.mockgps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import kotlin.random.Random

/**
 * 핵심: 일정 간격(TICK_MS)마다
 *   1) step(): 모드에 따라 위치를 계산하고
 *   2) pushAll(): 그 위치를 '테스트 프로바이더'에 주입한다.
 * 다른 앱들은 GPS 대신 이 값을 받게 된다.
 */
class MockLocationService : Service() {

    companion object {
        const val CHANNEL_ID = "mock_gps"
        const val NOTIF_ID = 1
        const val TICK_MS = 500L
        const val ACTION_STOP = "com.example.mockgps.STOP"
        const val ERR_NOT_MOCK_APP =
            "이 앱이 '모의 위치 앱'으로 지정되지 않았어요. 개발자 옵션 > 모의 위치 앱 선택 > MockGps"
    }

    private lateinit var lm: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private val rnd = Random(System.nanoTime())
    private val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
    private val activeProviders = mutableListOf<String>()
    private var lastTick = 0L

    private val loop = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastTick) / 1000.0
            lastTick = now
            step(dt.coerceIn(0.0, 2.0))
            if (!pushAll()) {
                stopSelf()
                return
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (activeProviders.isEmpty() && !setupProviders()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!SimState.running) {
            SimState.running = true
            SimState.lastError = null
            if (SimState.mode == SimState.Mode.IDLE) SimState.mode = SimState.Mode.HOLD
            lastTick = SystemClock.elapsedRealtime()
            handler.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        for (p in activeProviders) {
            try {
                lm.setTestProviderEnabled(p, false)
                lm.removeTestProvider(p)
            } catch (_: Exception) {
            }
        }
        activeProviders.clear()
        SimState.running = false
        SimState.currentSpeed = 0.0
        super.onDestroy()
    }

    // ---------- 1. 테스트 프로바이더 등록 ----------

    @Suppress("DEPRECATION")
    private fun setupProviders(): Boolean {
        for (p in providers) {
            try {
                try { lm.removeTestProvider(p) } catch (_: Exception) {}
                lm.addTestProvider(
                    p,
                    false, false, false, false, // network/satellite/cell/비용 필요 여부
                    true, true, true,           // 고도/속도/방위 지원
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE
                )
                lm.setTestProviderEnabled(p, true)
                activeProviders += p
            } catch (e: SecurityException) {
                // 개발자 옵션에서 모의 위치 앱으로 지정되지 않으면 여기로 옴
                SimState.lastError = ERR_NOT_MOCK_APP
                activeProviders.clear()
                return false
            } catch (e: IllegalArgumentException) {
                // 기기에 해당 프로바이더가 없으면 건너뜀
            }
        }
        if (activeProviders.isEmpty()) SimState.lastError = "사용할 수 있는 위치 프로바이더가 없어요."
        return activeProviders.isNotEmpty()
    }

    // ---------- 2. 이동 시뮬레이션 ----------

    /** 속도에 ±10% 흔들림을 줘서 기계적인 움직임을 줄임 */
    private fun vary() = 1.0 + (rnd.nextDouble() - 0.5) * 0.2

    private fun step(dt: Double) {
        when (SimState.mode) {
            SimState.Mode.IDLE, SimState.Mode.HOLD -> SimState.currentSpeed = 0.0

            SimState.Mode.JOYSTICK -> {
                val power = SimState.joyPower
                if (power < 0.05) {
                    SimState.currentSpeed = 0.0
                } else {
                    val v = SimState.speedMps * power * vary()
                    SimState.setPosition(GeoUtils.move(SimState.position, SimState.joyAngle, v * dt))
                    SimState.bearing = SimState.joyAngle
                    SimState.currentSpeed = v
                }
            }

            SimState.Mode.ROUTE -> advanceRoute(dt)
        }
    }

    /** 이번 틱에 갈 수 있는 거리만큼 경로 점들을 따라 전진 */
    private fun advanceRoute(dt: Double) {
        val route = SimState.route
        if (route.isEmpty()) {
            SimState.mode = SimState.Mode.HOLD
            return
        }
        val v = SimState.speedMps * vary()
        var remaining = v * dt
        var cur = SimState.position

        while (remaining > 0) {
            if (SimState.routeIndex >= route.size) {
                if (SimState.loopRoute) {
                    SimState.routeIndex = 0
                } else {
                    SimState.mode = SimState.Mode.HOLD
                    SimState.currentSpeed = 0.0
                    SimState.setPosition(cur)
                    return
                }
            }
            val target = route[SimState.routeIndex]
            val d = GeoUtils.distance(cur, target)
            if (d <= remaining) {
                cur = target
                remaining -= d
                SimState.routeIndex++
                if (route.size == 1) break
            } else {
                val b = GeoUtils.bearing(cur, target)
                cur = GeoUtils.move(cur, b, remaining)
                SimState.bearing = b
                remaining = 0.0
            }
        }
        SimState.setPosition(cur)
        SimState.currentSpeed = v
    }

    // ---------- 3. 위치 주입 ----------

    private fun pushAll(): Boolean {
        // GPS 특유의 미세한 흔들림 재현: 1~1.5m 랜덤 노이즈 (진짜 위치에는 누적 안 됨)
        val noise = if (SimState.currentSpeed > 0.1) 1.0 else 1.5
        val p = GeoUtils.move(SimState.position, rnd.nextDouble() * 360, rnd.nextDouble() * noise)

        for (prov in activeProviders) {
            val loc = Location(prov).apply {
                latitude = p.lat
                longitude = p.lng
                altitude = 30.0 + rnd.nextDouble() * 2
                accuracy = 3f + rnd.nextFloat() * 5f
                speed = SimState.currentSpeed.toFloat()
                bearing = SimState.bearing.toFloat()
                bearingAccuracyDegrees = 10f
                speedAccuracyMetersPerSecond = 0.5f
                verticalAccuracyMeters = 5f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            try {
                lm.setTestProviderLocation(prov, loc)
            } catch (e: SecurityException) {
                SimState.lastError = ERR_NOT_MOCK_APP
                return false
            } catch (e: IllegalArgumentException) {
                // 프로바이더가 사라진 경우 등: 이번 틱은 건너뜀
            }
        }
        return true
    }

    // ---------- 알림(포그라운드 서비스 필수) ----------

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "가짜 위치", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openPi = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("가짜 위치 실행 중")
            .setContentText("알림의 '정지'를 누르면 원래 위치로 돌아가요")
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "정지", stopPi
                ).build()
            )
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }
}
