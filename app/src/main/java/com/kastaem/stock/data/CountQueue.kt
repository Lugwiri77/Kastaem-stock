package com.kastaem.stock.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import timber.log.Timber
import java.io.File
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** A count scan on this device: waiting to go, counted, or refused (with why) */
data class QueuedScan(
    val id: String,
    val countId: String,
    val code: String?,
    val productId: String?,
    val quantity: Double,
    val at: String,
    /** What the device thinks it is (from the catalog), until the server says */
    val name: String?,
    val unit: String?,
    val units: Double,
    val status: String = WAITING,
    val error: String? = null,
    /** What's counted of the product after this scan, from the server */
    val counted: Double? = null,
) {
    companion object {
        const val WAITING = "waiting"
        const val COUNTED = "counted"
        const val REFUSED = "refused"
    }
}

/**
 * Count scans, kept on the device until Kastaem has them (backend `scanner.rs`).
 *
 * Every scan is saved before anything is sent, with an id made here, then sent in batches
 * whenever there's a connection: straight away, when the network comes back, and every 20
 * seconds while some wait. The server counts each id once, so a batch whose answer was
 * lost is simply sent again. Nothing is lost if the app is closed: the file is read back
 * on start.
 */
@Singleton
class CountQueue @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: ShopApi,
    private val gson: Gson,
) {
    private val file get() = File(context.filesDir, "count_scans.json")
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val type = object : TypeToken<List<QueuedScan>>() {}.type

    private val _scans = MutableStateFlow<List<QueuedScan>>(emptyList())
    /** Newest first */
    val scans: StateFlow<List<QueuedScan>> = _scans.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    /** The count as the server last answered for it, by count id */
    private val _counts = MutableStateFlow<Map<String, Count>>(emptyMap())
    val counts: StateFlow<Map<String, Count>> = _counts.asStateFlow()

    private val _offline = MutableStateFlow(false)
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    private val device = "${Build.MANUFACTURER} ${Build.MODEL}".take(60)
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            lock.withLock {
                if (file.exists()) {
                    _scans.value = runCatching { gson.fromJson<List<QueuedScan>>(file.readText(), type) }.getOrNull().orEmpty()
                }
            }
            while (true) {
                if (_scans.value.any { it.status == QueuedScan.WAITING }) send()
                delay(20_000)
            }
        }
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch { send() }
                }
            })
        }.onFailure { Timber.w(it, "No network callback") }
    }

    /** A scan (or a product picked by name, or a correction below 0): saved, then sent */
    fun add(countId: String, code: String?, productId: String?, quantity: Double, name: String?, unit: String?, units: Double) {
        val s = QueuedScan(UUID.randomUUID().toString(), countId, code, productId, quantity, Instant.now().toString(), name, unit, units)
        scope.launch {
            lock.withLock {
                _scans.value = trim(listOf(s) + _scans.value)
                save()
            }
            send()
        }
    }

    fun waiting(countId: String): Int = _scans.value.count { it.countId == countId && it.status == QueuedScan.WAITING }

    /** Clears the device's list for a count that's done (anything waiting is kept) */
    fun forget(countId: String) = scope.launch {
        lock.withLock {
            _scans.value = _scans.value.filter { it.countId != countId || it.status == QueuedScan.WAITING }
            save()
        }
    }

    fun sendNow() = scope.launch { send() }

    fun noteCount(c: Count) {
        _counts.value = _counts.value + (c.id to c)
    }

    private suspend fun send() {
        if (_sending.value) return
        _sending.value = true
        try {
            while (true) {
                val batch = _scans.value.filter { it.status == QueuedScan.WAITING }.reversed()
                    .groupBy { it.countId }.entries.firstOrNull() ?: break
                val (countId, list) = batch.key to batch.value.take(BATCH)
                val answer = try {
                    api.sendScans(countId, ScansBody(list.map { ScanOut(it.id, it.code, it.productId, it.quantity, it.at) }, device))
                } catch (e: HttpException) {
                    // Signed out, or Kastaem itself failing: kept, and tried again later
                    if (e.isSignedOut() || e.code() >= 500) break
                    // The whole batch refused (the count gone, or no permission): say why on each
                    val why = e.say()
                    update(list.associate { it.id to { s: QueuedScan -> s.copy(status = QueuedScan.REFUSED, error = why) } })
                    continue
                } catch (e: Exception) {
                    _offline.value = e.isOffline()
                    break
                }
                _offline.value = false
                noteCount(answer.count)
                val byId = answer.results.associateBy { it.id }
                update(list.associate { q ->
                    q.id to { s: QueuedScan ->
                        val r = byId[q.id]
                        when {
                            r == null -> s
                            r.ok -> s.copy(status = QueuedScan.COUNTED, name = r.name ?: s.name, unit = r.unit ?: s.unit, counted = r.counted ?: s.counted, error = null)
                            else -> s.copy(status = QueuedScan.REFUSED, error = r.error)
                        }
                    }
                })
            }
        } finally {
            _sending.value = false
        }
    }

    private suspend fun update(changes: Map<String, (QueuedScan) -> QueuedScan>) = lock.withLock {
        _scans.value = _scans.value.map { s -> changes[s.id]?.invoke(s) ?: s }
        save()
    }

    /** Waiting scans are never dropped; only the older counted and refused ones */
    private fun trim(list: List<QueuedScan>): List<QueuedScan> {
        var done = 0
        return list.filter { it.status == QueuedScan.WAITING || ++done <= MAX_KEPT }
    }

    private fun save() {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(gson.toJson(_scans.value))
            tmp.renameTo(file)
        }.onFailure { Timber.w(it, "Couldn't save scans") }
    }

    private companion object {
        const val BATCH = 100
        const val MAX_KEPT = 2_000
    }
}
