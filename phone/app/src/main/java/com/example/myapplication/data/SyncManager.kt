package com.example.myapplication.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL

/**
 * LAN auto-sync client (phone side).
 *
 * Mirrors the desktop `lan_sync.py` protocol: listen for a MedOS desktop's UDP
 * beacon on the local network, then PULL its Q-Bank progression (GET
 * /sync/export) and PUSH ours (POST /sync/push). Everything is a UNION of
 * answered ("used") question ids, so the two devices converge and neither can
 * delete the other's progress.
 *
 * Bank-qualified marks and durable session checkpoints travel with used IDs.
 * Bare legacy marks are retained locally because their bank is unknown.
 *
 * Call [syncNow] off the main thread (it does blocking socket + HTTP I/O).
 */
object SyncManager {
    private const val TAG = "MedOSSync"
    private const val DISCOVERY_PORT = 48653
    private const val MAGIC = "medos-sync"
    private const val PREFS = "medos_qbank_prefs"
    private const val HTTP_TIMEOUT = 4000

    // UWorld keys are identical on both sides; AMBOSS folder names differ.
    private val PHONE_TO_DESKTOP = mapOf(
        "amboss-step1" to "amboss1",
        "amboss-step2" to "amboss2",
        "amboss-step3" to "amboss3",
        "amboss-abim-2025" to "amboss-abim-2025",
        "uworld-abim-2026-march" to "uworld-abim-2026-march",
    )
    private val DESKTOP_TO_PHONE = PHONE_TO_DESKTOP.entries.associate { (k, v) -> v to k }
    private val PHONE_BANKS = listOf(
        "step1", "step2", "step3", "amboss-step1", "amboss-step2", "amboss-step3",
        "amboss-abim-2025", "uworld-abim-2026-march",
    )

    data class Peer(val name: String, val ip: String, val port: Int)
    data class Result(val peers: Int, val pulled: Int, val pushed: Int, val message: String, val successful: Boolean = false)
    data class Settings(val address: String, val token: String, val lastSuccessAt: Long, val lastMessage: String)
    fun settings(context: Context): Settings = context.getSharedPreferences("medos_sync_settings", Context.MODE_PRIVATE).let {
        Settings(it.getString("address", "").orEmpty(), it.getString("token", "").orEmpty(), it.getLong("last_success", 0), it.getString("message", "").orEmpty())
    }
    fun configure(context: Context, address: String, token: String) {
        require(address.isBlank() || normalizeSyncEndpoint(address) != null)
        context.getSharedPreferences("medos_sync_settings", Context.MODE_PRIVATE).edit()
            .putString("address", address.trim()).putString("token", token.trim()).apply()
    }

    /** Discover MedOS desktops by listening for their UDP beacons. */
    fun discover(context: Context, timeoutMs: Int = 5000): List<Peer> {
        val peers = LinkedHashMap<String, Peer>()
        var sock: DatagramSocket? = null
        // A multicast lock lets some Wi-Fi chipsets deliver broadcast packets to
        // userspace while the radio is in power-save; harmless where unneeded.
        val wifi = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        val lock = wifi?.createMulticastLock("medos-sync")?.also {
            it.setReferenceCounted(false)
            try { it.acquire() } catch (_: Exception) {}
        }
        try {
            sock = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 600
                bind(InetSocketAddress(DISCOVERY_PORT))
            }
            val buf = ByteArray(4096)
            // NB: fully-qualified — this package defines its own `System` class
            // (the Q-Bank body-system), which would otherwise shadow java.lang.System.
            val deadline = java.lang.System.currentTimeMillis() + timeoutMs
            while (java.lang.System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
                try {
                    val j = JSONObject(String(pkt.data, 0, pkt.length, Charsets.UTF_8))
                    if (j.optString("magic") != MAGIC) continue
                    val ip = pkt.address?.hostAddress ?: continue
                    peers[ip] = Peer(
                        name = j.optString("name", "MedOS desktop"),
                        ip = ip,
                        port = j.optInt("http", 8002),
                    )
                } catch (_: Exception) { /* not our packet */ }
            }
        } catch (e: Exception) {
            Log.w(TAG, "discovery failed: ${e.message}")
        } finally {
            try { sock?.close() } catch (_: Exception) {}
            try { lock?.release() } catch (_: Exception) {}
        }
        return peers.values.toList()
    }

    /** Account sync never falls back to the former anonymous LAN merge. */
    @Synchronized
    fun syncNow(context: Context, timeoutMs: Int = 5000): Result {
        return try {
            val profile = CompanionCredentials(context).load()
                ?: return Result(0, 0, 0, "Pair your phone in Laptop connection before syncing.")
            if (CompanionAccounts.namespace(context) != profile.namespace) {
                return Result(0, 0, 0, "The paired account changed. Reopen this screen before syncing.")
            }
            CompanionTransport.status(profile)
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val payload = buildLocalPayload(context, prefs)

            val pushed = postSyncPayload(profile, payload)
            val export = getSyncExport(profile)
            val pulled = mergeIntoPrefs(prefs, export)
            val pulledSessions = mergeSessions(context, export)
            val result = Result(
                peers = 1,
                pulled = pulled + pulledSessions,
                pushed = if (pushed) 1 else 0,
                message = "Synced with desktop. Pulled $pulled used-ID updates and $pulledSessions session updates.",
                successful = true,
            )
            context.getSharedPreferences("medos_sync_settings", Context.MODE_PRIVATE).edit()
                .putLong("last_success", java.lang.System.currentTimeMillis())
                .putString("message", result.message)
                .apply()
            result
        } catch (failure: Exception) {
            val msg = failure.message ?: "Could not connect to your paired desktop."
            context.getSharedPreferences("medos_sync_settings", Context.MODE_PRIVATE).edit()
                .putString("message", msg)
                .apply()
            Result(0, 0, 0, msg, successful = false)
        }
    }

    private fun postSyncPayload(profile: CompanionProfile, payload: String): Boolean {
        val body = JSONObject(payload)
        val errors = ArrayList<String>()
        for (path in listOf("/v1/sync/push")) {
            try {
                val response = CompanionTransport.request(profile.endpoint, profile.publicKeySha256, path, body, profile)
                if (response.optBoolean("ok", true)) return true
                errors += "$path: desktop rejected the sync payload"
            } catch (e: CompanionRequestException) {
                if (e.statusCode == 404 || e.statusCode == 405) {
                    errors += "$path: unavailable"
                    continue
                }
                throw e
            } catch (e: Exception) {
                errors += "$path: ${e.message ?: "failed"}"
            }
        }
        throw IllegalStateException("Desktop did not accept sync push (${errors.joinToString("; ")}).")
    }

    private fun getSyncExport(profile: CompanionProfile): String {
        val errors = ArrayList<String>()
        for (path in listOf("/v1/sync/export")) {
            try {
                val response = CompanionTransport.request(profile.endpoint, profile.publicKeySha256, path, null, profile)
                return response.toString()
            } catch (e: CompanionRequestException) {
                if (e.statusCode == 404 || e.statusCode == 405) {
                    errors += "$path: unavailable"
                    continue
                }
                throw e
            } catch (e: Exception) {
                errors += "$path: ${e.message ?: "failed"}"
            }
        }
        throw IllegalStateException("Desktop did not provide sync export (${errors.joinToString("; ")}).")
    }

    private fun mergeSessions(context: Context, exportJson: String): Int =
        SessionStore.mergeFrom(context, JSONObject(exportJson).optJSONArray("sessions"))

    // ── Merge helpers ────────────────────────────────────────────────────────
    private fun mergeIntoPrefs(prefs: SharedPreferences, exportJson: String): Int {
        var added = 0
        try {
            val qbank = JSONObject(exportJson).optJSONObject("qbank") ?: return 0
            val used = qbank.optJSONObject("usedIdsByDb") ?: JSONObject()
            val editor = prefs.edit()
            for (desktopKey in used.keys()) {
                val phoneKey = DESKTOP_TO_PHONE[desktopKey] ?: desktopKey
                if (!phoneKey.matches(Regex("[a-z0-9][a-z0-9-]{0,99}"))) continue
                val incoming = jsonToIntSet(used.optJSONArray(desktopKey))
                if (incoming.isEmpty()) continue
                val existing = prefs.getStringSet("used_qids_$phoneKey", emptySet())
                    .orEmpty().mapNotNull { it.toIntOrNull() }.toMutableSet()
                val before = existing.size
                existing.addAll(incoming)
                added += existing.size - before
                val capped = existing.map { it.toString() }.toSet()
                editor.putStringSet("used_qids_$phoneKey", capped)
            }
            val marks = prefs.getStringSet("flagged_qids", emptySet()).orEmpty().toMutableSet()
            val markedByDb = qbank.optJSONObject("markedIdsByDb") ?: JSONObject()
            for (desktopKey in markedByDb.keys()) {
                val bank = DESKTOP_TO_PHONE[desktopKey] ?: desktopKey
                if (!bank.matches(Regex("[a-z0-9][a-z0-9-]{0,99}"))) continue
                jsonToIntSet(markedByDb.optJSONArray(desktopKey)).forEach { marks.add("$bank:$it") }
            }
            editor.putStringSet("flagged_qids", marks)
            editor.apply()
        } catch (e: Exception) {
            Log.w(TAG, "merge failed: ${e.message}")
            throw e
        }
        return added
    }

    private fun buildLocalPayload(context: Context, prefs: SharedPreferences): String {
        val usedByDb = JSONObject()
        val phoneBanks = (PHONE_BANKS + DatabaseManager.discoverQbankKeys(context) + prefs.all.keys.filter { it.startsWith("used_qids_") }.map { it.removePrefix("used_qids_") }).distinct()
        for (phoneKey in phoneBanks) {
            val ids = prefs.getStringSet("used_qids_$phoneKey", emptySet())
                .orEmpty().mapNotNull { it.toIntOrNull() }
            if (ids.isEmpty()) continue
            val desktopKey = PHONE_TO_DESKTOP[phoneKey] ?: phoneKey
            usedByDb.put(desktopKey, JSONArray(ids))
        }
        val markedByDb = JSONObject()
        prefs.getStringSet("flagged_qids", emptySet()).orEmpty().forEach { key ->
            val bank = key.substringBeforeLast(':', "")
            val qid = key.substringAfterLast(':').toIntOrNull()
            if (bank.isNotBlank() && qid != null && qid > 0) {
                val desktopKey = desktopBankKey(bank)
                val ids = markedByDb.optJSONArray(desktopKey) ?: JSONArray().also { markedByDb.put(desktopKey, it) }
                ids.put(qid)
            }
        }
        return JSONObject()
            .put("qbank", JSONObject().put("usedIdsByDb", usedByDb).put("markedIdsByDb", markedByDb))
            .put("sessions", SessionStore.asJsonArray(context))
            .toString()
    }

    /** Map a phone bank dbKey to the desktop's canonical key (UWorld identical). */
    fun desktopBankKey(phoneKey: String): String = PHONE_TO_DESKTOP[phoneKey] ?: phoneKey

    private fun jsonToIntSet(arr: JSONArray?): Set<Int> {
        if (arr == null) return emptySet()
        val out = HashSet<Int>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optInt(i, Int.MIN_VALUE)
            if (v > 0) out.add(v)
        }
        return out
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────
    private fun httpGet(urlStr: String, token: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = HTTP_TIMEOUT
                readTimeout = HTTP_TIMEOUT
                requestMethod = "GET"
                instanceFollowRedirects = false
                if (token.isNotBlank()) setRequestProperty("X-Medos-Sync-Token", token)
            }
            if (conn.responseCode != 200) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.w(TAG, "GET $urlStr failed: ${e.message}")
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun httpPostJson(urlStr: String, body: String, token: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = HTTP_TIMEOUT
                readTimeout = HTTP_TIMEOUT
                requestMethod = "POST"
                instanceFollowRedirects = false
                if (token.isNotBlank()) setRequestProperty("X-Medos-Sync-Token", token)
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            conn.responseCode == 200 && conn.inputStream.bufferedReader().use {
                JSONObject(it.readText()).optBoolean("ok", false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "POST $urlStr failed: ${e.message}")
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
