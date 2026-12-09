package com.example.mockgps

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/**
 * GPX(XML)에서 좌표 목록을 뽑습니다.
 * 우선순위: 트랙 점(trkpt) > 경로 점(rtept) > 웨이포인트(wpt)
 */
object GpxParser {
    fun parse(input: InputStream): List<GeoPoint> {
        val parser = Xml.newPullParser()
        parser.setInput(input, null)

        val trk = mutableListOf<GeoPoint>()
        val rte = mutableListOf<GeoPoint>()
        val wpt = mutableListOf<GeoPoint>()

        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                val lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                val lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                if (lat != null && lon != null) {
                    when (parser.name.substringAfter(':')) {
                        "trkpt" -> trk += GeoPoint(lat, lon)
                        "rtept" -> rte += GeoPoint(lat, lon)
                        "wpt" -> wpt += GeoPoint(lat, lon)
                    }
                }
            }
            ev = parser.next()
        }
        return trk.ifEmpty { rte.ifEmpty { wpt } }
    }
}
