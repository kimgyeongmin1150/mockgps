package com.example.mockgps

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQ_PERM = 1
        private const val REQ_GPX = 2
        // 속도 범위(km/h). 최대 속도를 바꾸고 싶으면 MAX_KMH만 수정하세요.
        private const val MIN_KMH = 1.0
        private const val MAX_KMH = 19.0
    }

    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var speedLabel: TextView
    private lateinit var chkEdit: CheckBox
    private lateinit var chkLoop: CheckBox

    private val ui = Handler(Looper.getMainLooper())
    private val routePoints = mutableListOf<GeoPoint>()

    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 500)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        web = findViewById(R.id.web)
        status = findViewById(R.id.status)
        speedLabel = findViewById(R.id.speedLabel)
        chkEdit = findViewById(R.id.chkEdit)
        chkLoop = findViewById(R.id.chkLoop)

        // 지도(WebView + Leaflet)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/map.html")

        // 조이스틱: 움직이면 조이스틱 모드로 전환
        findViewById<JoystickView>(R.id.joystick).listener = { bearing, power ->
            if (power > 0) {
                SimState.joyAngle = bearing
                SimState.joyPower = power
                SimState.mode = SimState.Mode.JOYSTICK
            } else {
                SimState.joyPower = 0.0
            }
        }

        // 속도: 1 ~ 19 km/h (슬라이더 0~100)
        val seek = findViewById<SeekBar>(R.id.speed)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                val kmh = MIN_KMH + (MAX_KMH - MIN_KMH) * p / 100.0
                SimState.speedMps = kmh / 3.6
                speedLabel.text = String.format(Locale.US, "속도 %.1f km/h", SimState.speedMps * 3.6)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        seek.progress = 22 // ≈ 5 km/h (걷기)

        findViewById<Button>(R.id.btnStart).setOnClickListener { if (ensurePermissions()) startSim() }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, MockLocationService::class.java))
        }
        findViewById<Button>(R.id.btnDev).setOnClickListener { openDeveloperOptions() }
        findViewById<Button>(R.id.btnGpx).setOnClickListener { pickGpx() }
        findViewById<Button>(R.id.btnPlay).setOnClickListener { playRoute() }
        findViewById<Button>(R.id.btnClear).setOnClickListener {
            routePoints.clear()
            drawRoute()
            if (SimState.mode == SimState.Mode.ROUTE) SimState.mode = SimState.Mode.HOLD
        }
    }

    override fun onResume() {
        super.onResume()
        ui.post(refresher)
    }

    override fun onPause() {
        ui.removeCallbacks(refresher)
        super.onPause()
    }

    /** JS(지도) → Kotlin: 지도를 탭하면 호출됨 */
    inner class Bridge {
        @JavascriptInterface
        fun onMapClick(lat: Double, lng: Double) {
            ui.post { handleTap(GeoPoint(lat, lng)) }
        }
    }

    private fun handleTap(p: GeoPoint) {
        if (chkEdit.isChecked) {
            // 경로 찍기 모드: 점 추가
            routePoints += p
            drawRoute()
        } else {
            // 순간이동
            SimState.setPosition(p)
            SimState.joyPower = 0.0
            SimState.mode = SimState.Mode.HOLD
            refresh()
        }
    }

    private fun playRoute() {
        if (routePoints.isEmpty()) {
            toast("먼저 '경로 찍기'로 지도에 점을 찍거나 GPX를 여세요.")
            return
        }
        SimState.route = routePoints.toList()
        SimState.setPosition(routePoints[0]) // 첫 점으로 이동한 뒤 출발
        SimState.routeIndex = 1
        SimState.loopRoute = chkLoop.isChecked
        SimState.mode = SimState.Mode.ROUTE
        if (!SimState.running) toast("'시작'을 눌러야 실제 위치에 반영돼요.")
    }

    private fun drawRoute() {
        val js = routePoints.joinToString(",", "[", "]") { "[${it.lat},${it.lng}]" }
        web.evaluateJavascript("setRoute($js)", null)
    }

    private fun refresh() {
        val moving = SimState.mode == SimState.Mode.JOYSTICK || SimState.mode == SimState.Mode.ROUTE
        web.evaluateJavascript("setPos(${SimState.lat},${SimState.lng},$moving)", null)

        val err = SimState.lastError
        if (err != null && !SimState.running) {
            status.setTextColor(Color.RED)
            status.text = err
        } else {
            status.setTextColor(Color.DKGRAY)
            val modeName = when (SimState.mode) {
                SimState.Mode.IDLE -> "대기"
                SimState.Mode.HOLD -> "고정"
                SimState.Mode.JOYSTICK -> "조이스틱"
                SimState.Mode.ROUTE -> "경로 재생 (${SimState.routeIndex}/${SimState.route.size})"
            }
            status.text = String.format(
                Locale.US, "%s · %s · %.1f km/h · %.6f, %.6f",
                if (SimState.running) "● 실행 중" else "○ 꺼짐",
                modeName, SimState.currentSpeed * 3.6, SimState.lat, SimState.lng
            )
        }
    }

    // ---------- 시작 / 권한 ----------

    private fun startSim() {
        SimState.lastError = null
        startForegroundService(Intent(this, MockLocationService::class.java))
    }

    private fun ensurePermissions(): Boolean {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.ACCESS_FINE_LOCATION
            need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need += Manifest.permission.POST_NOTIFICATIONS
        }
        if (need.isEmpty()) return true
        requestPermissions(need.toTypedArray(), REQ_PERM)
        return false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERM) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startSim()
        } else {
            toast("위치 권한이 있어야 위치 서비스를 실행할 수 있어요.")
        }
    }

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (e: Exception) {
            toast("개발자 옵션을 먼저 켜 주세요: 설정 > 휴대전화 정보 > 소프트웨어 정보 > 빌드번호 7번 탭")
        }
    }

    // ---------- GPX ----------

    @Suppress("DEPRECATION")
    private fun pickGpx() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        startActivityForResult(intent, REQ_GPX)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_GPX || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val pts = contentResolver.openInputStream(uri)?.use { GpxParser.parse(it) } ?: emptyList()
            if (pts.isEmpty()) {
                toast("GPX에서 좌표를 찾지 못했어요.")
                return
            }
            routePoints.clear()
            routePoints += pts
            drawRoute()
            web.evaluateJavascript("fitRoute()", null)
            toast("${pts.size}개 점을 불러왔어요. '경로 재생'을 누르세요.")
        } catch (e: Exception) {
            toast("GPX 읽기 실패: ${e.message}")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
