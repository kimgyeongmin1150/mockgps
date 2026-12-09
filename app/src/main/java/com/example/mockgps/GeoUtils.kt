package com.example.mockgps

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lng: Double)

/** 구면(지구) 위에서 거리·방위각·이동을 계산하는 도구 모음 */
object GeoUtils {
    private const val R = 6_371_000.0 // 지구 평균 반지름(m)

    /** 하버사인 공식: 두 점 사이 거리(m) */
    fun distance(a: GeoPoint, b: GeoPoint): Double {
        val phi1 = Math.toRadians(a.lat)
        val phi2 = Math.toRadians(b.lat)
        val dPhi = phi2 - phi1
        val dLambda = Math.toRadians(b.lng - a.lng)
        val h = sin(dPhi / 2).pow(2) + cos(phi1) * cos(phi2) * sin(dLambda / 2).pow(2)
        return 2 * R * asin(min(1.0, sqrt(h)))
    }

    /** a에서 b를 바라보는 방위각(도, 북=0, 동=90) */
    fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val phi1 = Math.toRadians(a.lat)
        val phi2 = Math.toRadians(b.lat)
        val dLambda = Math.toRadians(b.lng - a.lng)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** p에서 bearingDeg 방향으로 dist(m)만큼 이동한 점 */
    fun move(p: GeoPoint, bearingDeg: Double, dist: Double): GeoPoint {
        val phi1 = Math.toRadians(p.lat)
        val lambda1 = Math.toRadians(p.lng)
        val theta = Math.toRadians(bearingDeg)
        val delta = dist / R
        val phi2 = asin(sin(phi1) * cos(delta) + cos(phi1) * sin(delta) * cos(theta))
        val lambda2 = lambda1 + atan2(
            sin(theta) * sin(delta) * cos(phi1),
            cos(delta) - sin(phi1) * sin(phi2)
        )
        val lng = (Math.toDegrees(lambda2) + 540) % 360 - 180 // -180~180로 정규화
        return GeoPoint(Math.toDegrees(phi2), lng)
    }
}
