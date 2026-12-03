package com.luogen.filehub.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 地图数据：.geojson / .json（GeoJSON）把点线面投影成一张 SVG 预览图。 */
object GeoView {

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("geojson", "topojson")

    fun page(ctx: Context, f: File): String? {
        val text = try { f.readText() } catch (_: Throwable) { return null }
        if (!text.contains("\"Feature") && !text.contains("\"coordinates\"")) return null
        val root = try { JSONObject(text) } catch (_: Throwable) { return null }
        val shapes = ArrayList<Pair<String, List<Pair<Double, Double>>>>() // 名称, 点列（首尾可能不闭合）
        val points = ArrayList<Pair<String, Pair<Double, Double>>>()
        var minLon = Double.MAX_VALUE; var maxLon = -Double.MAX_VALUE
        var minLat = Double.MAX_VALUE; var maxLat = -Double.MAX_VALUE

        fun addLine(name: String, arr: org.json.JSONArray, closed: Boolean) {
            val pts = ArrayList<Pair<Double, Double>>()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONArray(i) ?: continue
                val lon = c.optDouble(0, Double.NaN); val lat = c.optDouble(1, Double.NaN)
                if (lon.isNaN() || lat.isNaN()) continue
                pts.add(lon to lat)
                minLon = minOf(minLon, lon); maxLon = maxOf(maxLon, lon)
                minLat = minOf(minLat, lat); maxLat = maxOf(maxLat, lat)
            }
            if (pts.size >= 2) shapes.add((if (closed) "面" else "线") to pts)
        }

        fun walkGeom(name: String, geom: JSONObject?) {
            if (geom == null) return
            when (geom.optString("type", "")) {
                "Point" -> {
                    val c = geom.optJSONArray("coordinates") ?: return
                    val lon = c.optDouble(0, Double.NaN); val lat = c.optDouble(1, Double.NaN)
                    if (!lon.isNaN() && !lat.isNaN()) {
                        points.add((name.ifBlank { "点" }) to (lon to lat))
                        minLon = minOf(minLon, lon); maxLon = maxOf(maxLon, lon)
                        minLat = minOf(minLat, lat); maxLat = maxOf(maxLat, lat)
                    }
                }
                "MultiPoint" -> {
                    val arr = geom.optJSONArray("coordinates") ?: return
                    for (i in 0 until arr.length()) {
                        val c = arr.optJSONArray(i) ?: continue
                        val lon = c.optDouble(0, Double.NaN); val lat = c.optDouble(1, Double.NaN)
                        if (!lon.isNaN() && !lat.isNaN()) {
                            points.add("点" to (lon to lat))
                            minLon = minOf(minLon, lon); maxLon = maxOf(maxLon, lon)
                            minLat = minOf(minLat, lat); maxLat = maxOf(maxLat, lat)
                        }
                    }
                }
                "LineString" -> geom.optJSONArray("coordinates")?.let { addLine(name, it, false) }
                "MultiLineString", "Polygon" -> {
                    val arr = geom.optJSONArray("coordinates") ?: return
                    for (i in 0 until arr.length()) {
                        val line = arr.optJSONArray(i) ?: continue
                        if (geom.optString("type") == "Polygon") addLine(name, line, true)
                        else addLine(name, line, false)
                    }
                }
                "MultiPolygon" -> {
                    val arr = geom.optJSONArray("coordinates") ?: return
                    for (i in 0 until arr.length()) {
                        val poly = arr.optJSONArray(i) ?: continue
                        for (j in 0 until poly.length()) {
                            poly.optJSONArray(j)?.let { addLine(name, it, true) }
                        }
                    }
                }
                "GeometryCollection" -> {
                    val gs = geom.optJSONArray("geometries") ?: return
                    for (i in 0 until gs.length()) walkGeom(name, gs.optJSONObject(i))
                }
            }
        }

        val features = root.optJSONArray("features")
        var count = 0
        if (features != null) {
            for (i in 0 until features.length()) {
                val feat = features.optJSONObject(i) ?: continue
                val props = feat.optJSONObject("properties")
                val name = props?.optString("name", "")?.ifBlank {
                    props?.optString("NAME", "") ?: ""
                } ?: ""
                walkGeom(name, feat.optJSONObject("geometry"))
                count++
            }
        } else {
            walkGeom("", root)
            if (shapes.isEmpty() && points.isEmpty()) return null
        }
        if (shapes.isEmpty() && points.isEmpty()) return null
        if (maxLon - minLon < 1e-9) { maxLon = minLon + 0.01 }
        if (maxLat - minLat < 1e-9) { maxLat = minLat + 0.01 }

        val W = 1000.0
        val H = 1000.0 * (maxLat - minLat) / (maxLon - minLon)
        fun px(lon: Double) = (lon - minLon) / (maxLon - minLon) * W
        fun py(lat: Double) = H - (lat - minLat) / (maxLat - minLat) * H

        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;background:#0f1116;color:#dce0e8;font-family:sans-serif}")
        sb.append("h1{font-size:15px;margin:12px 14px 4px}.k{color:#8c93a8;font-size:12px;margin:0 14px 10px}")
        sb.append("svg{display:block;width:100%;height:auto;background:#11151c}</style></head><body>")
        sb.append("<h1>").append(MailView.esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">地图数据 · ").append(count).append(" 个要素 · 边界 ")
        sb.append(String.format("%.4f,%.4f ~ %.4f,%.4f", minLon, minLat, maxLon, maxLat))
        sb.append("</div>")
        sb.append("<svg viewBox=\"0 0 ").append(W.toInt()).append(" ").append(H.toInt()).append("\">")
        for ((kind, pts) in shapes.take(400)) {
            val d = StringBuilder()
            for ((i, p) in pts.withIndex()) {
                d.append(if (i == 0) "M" else "L").append(px(p.first)).append(",").append(py(p.second)).append(" ")
            }
            if (kind == "面") {
                sb.append("<path d=\"").append(d).append("Z\" fill=\"rgba(127,178,255,0.22)\" stroke=\"#7fb2ff\" stroke-width=\"1.4\"/>")
            } else {
                sb.append("<path d=\"").append(d).append("\" fill=\"none\" stroke=\"#7fb2ff\" stroke-width=\"1.2\"/>")
            }
        }
        for ((_, p) in points.take(800)) {
            sb.append("<circle cx=\"").append(px(p.first)).append("\" cy=\"").append(py(p.second))
                .append("\" r=\"3\" fill=\"#ffd166\"/>")
        }
        sb.append("</svg>")
        sb.append("<div class=\"k\">这是按经纬度投影画出的预览，不是真实底图；道路、地块的形状可以直接看出来。</div>")
        sb.append("</body></html>")
        val out = File(File(ctx.cacheDir, "geoview").apply { mkdirs() }, f.name.hashCode().toString() + ".html")
        out.writeText(sb.toString())
        return out.absolutePath
    }
}
