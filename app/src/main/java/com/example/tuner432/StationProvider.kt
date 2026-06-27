package com.example.tuner432

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pobiera listę najpopularniejszych polskich stacji z radio-browser.info.
 *
 * radio-browser codziennie sprawdza streamy (lastcheckok=0/1), a parametr
 * hidebroken=true zwraca tylko działające. Sortujemy po clickcount
 * (popularność). Dzięki temu w apce NIE da się wybrać martwej stacji.
 */
object StationProvider {

    // Lustrzane serwery API - przy błędzie próbujemy kolejny
    private val SERVERS = listOf(
        "https://de1.api.radio-browser.info",
        "https://de2.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
        "https://at1.api.radio-browser.info"
    )

    /**
     * Zwraca top [limit] polskich stacji (działających), lub pustą listę
     * gdy wszystkie serwery zawiodą (brak netu itp.).
     */
    fun fetchTopPolish(limit: Int = 100): List<RadioStation> {
        for (server in SERVERS) {
            try {
                val spec = "$server/json/stations/bycountrycodeexact/PL" +
                        "?order=clickcount&reverse=true&limit=200&hidebroken=true"
                val conn = (URL(spec).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "Kamerton432/1.0")
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode != 200) { conn.disconnect(); continue }

                val text = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val arr = JSONArray(text)
                val seen = HashSet<String>()
                val out = ArrayList<RadioStation>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (o.optInt("lastcheckok", 0) != 1) continue
                    val name = o.optString("name").trim()
                    var url = o.optString("url_resolved").trim()
                    if (url.isEmpty()) url = o.optString("url").trim()
                    if (name.isEmpty() || url.isEmpty()) continue

                    val low = url.lowercase()
                    // Pomiń playlisty - ExoPlayer ich nie rozwija (.m3u8 zostaje)
                    if (low.endsWith(".pls") || low.endsWith(".m3u")) continue

                    val key = name.lowercase()
                    if (!seen.add(key)) continue
                    val logo = o.optString("favicon").trim().ifEmpty { null }
                    out.add(RadioStation(name, url, logoUrl = logo))
                    if (out.size >= limit) break
                }
                if (out.isNotEmpty()) return out
            } catch (_: Exception) {
                // spróbuj następny serwer
            }
        }
        return emptyList()
    }
}
