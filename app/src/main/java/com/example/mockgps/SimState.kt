package com.example.mockgps

/**
 * 화면(MainActivity)과 서비스(MockLocationService)가 같이 보는 시뮬레이션 상태.
 * 같은 프로세스 안이라 간단히 싱글톤으로 공유합니다.
 */
object SimState {
    enum class Mode { IDLE, HOLD, JOYSTICK, ROUTE }

    @Volatile var mode = Mode.IDLE

    // '진짜' 시뮬레이션 위치 (노이즈는 내보낼 때만 섞음)
    @Volatile var lat = 37.5665
    @Volatile var lng = 126.9780

    @Volatile var speedMps = 1.4          // 설정 속도(m/s). 1.4 ≈ 걷기 5km/h
    @Volatile var currentSpeed = 0.0      // 실제 현재 속도
    @Volatile var bearing = 0.0           // 진행 방향(도)

    // 조이스틱 입력
    @Volatile var joyAngle = 0.0
    @Volatile var joyPower = 0.0          // 0~1

    // 경로 재생
    @Volatile var route: List<GeoPoint> = emptyList()
    @Volatile var routeIndex = 0
    @Volatile var loopRoute = false

    @Volatile var running = false
    @Volatile var lastError: String? = null

    val position: GeoPoint get() = GeoPoint(lat, lng)
    fun setPosition(p: GeoPoint) { lat = p.lat; lng = p.lng }
}
