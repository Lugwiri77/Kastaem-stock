package com.kastaem.stock.scan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Codes read by a handheld scanner's own scan engine (the trigger button), as opposed to
 * the phone camera ([com.kastaem.stock.ui.CameraScanner]).
 *
 * Handhelds hand over what they read in one of two ways, and this takes both:
 *
 * - **Broadcast:** the scanner service sends an Intent. Each maker has its own action and
 *   extra ([BROADCASTS]). On Zebra devices the app sets up DataWedge itself
 *   ([configureDataWedge]), so the trigger works with no setup on the device.
 * - **Keyboard wedge:** the scanner types the code, usually ending with Enter. MainActivity
 *   passes key events to [onKeyEvent]. This is the default on Honeywell and most others.
 *
 * Anything that arrives here is only a code to look up; the server decides what it is.
 * So a broadcast from another app could do no more than typing a code by hand.
 */
@Singleton
class HardwareScanner @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val _scans = MutableSharedFlow<String>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val scans: SharedFlow<String> = _scans.asSharedFlow()

    private val prefs = context.getSharedPreferences("stock_scanner", Context.MODE_PRIVATE)

    /**
     * Whether the camera scans. Off by default on handhelds made by scanner makers, where
     * the trigger is quicker and the camera only drains the battery. The user's own
     * choice wins once they've made one.
     */
    private val _cameraOn = MutableStateFlow(
        if (prefs.contains(KEY_CAMERA)) prefs.getBoolean(KEY_CAMERA, true) else !isScannerDevice()
    )
    val cameraOn: StateFlow<Boolean> = _cameraOn.asStateFlow()

    fun setCameraOn(on: Boolean) {
        _cameraOn.value = on
        prefs.edit().putBoolean(KEY_CAMERA, on).apply()
    }

    /**
     * Set while a text field has focus, so typing (including a wedge scanner typing into
     * that field) goes to the field instead of being taken as a scan here.
     */
    @Volatile
    var typingInField = false

    /** Set while a scanning screen shows. Elsewhere (sign-in) keys are left alone. */
    @Volatile
    var listening = false

    private val wedge = WedgeBuffer()
    private val main = Handler(Looper.getMainLooper())
    private val flushWedge = Runnable {
        wedge.onIdle(System.currentTimeMillis())?.let(::emit)
    }

    private var lastCode: String? = null
    private var lastCodeAt = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            codeFrom(intent)?.let(::emit)
        }
    }
    private var registered = false

    /** While the app is in front. */
    fun start() {
        if (registered) return
        val filter = IntentFilter().apply { BROADCASTS.keys.forEach(::addAction) }
        // Exported: the scanner service is another app.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        registered = true
        configureDataWedge()
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
        main.removeCallbacks(flushWedge)
    }

    /**
     * A key event from MainActivity. Returns true when it was part of a scan and should go
     * no further.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        if (!listening || typingInField) return false
        val terminator = event.keyCode == KeyEvent.KEYCODE_ENTER ||
            event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            event.keyCode == KeyEvent.KEYCODE_TAB
        val char = event.unicodeChar.takeIf { it != 0 && !Character.isISOControl(it) }?.toChar()
        if (!terminator && char == null) return false // Back, volume, and so on.

        if (event.action == KeyEvent.ACTION_UP) return terminator && wedge.isCollecting || char != null
        if (event.action != KeyEvent.ACTION_DOWN) return false

        if (terminator) {
            main.removeCallbacks(flushWedge)
            val code = wedge.onTerminator() ?: return false
            emit(code)
            return true
        }
        wedge.onChar(char!!, System.currentTimeMillis())
        main.removeCallbacks(flushWedge)
        main.postDelayed(flushWedge, wedge.idleMs)
        return true
    }

    private fun emit(raw: String) {
        val code = raw.trim()
        if (code.isEmpty() || !listening) return
        val now = System.currentTimeMillis()
        // One read delivered twice (some engines send it two ways). Pressing the trigger
        // again on the same product is a deliberate second one: counting does that.
        if (code == lastCode && now - lastCodeAt < SAME_CODE_MS) return
        lastCode = code
        lastCodeAt = now
        // The scanner works: the camera is only a drain from here on, unless the user
        // chose it.
        if (!prefs.contains(KEY_CAMERA)) _cameraOn.value = false
        _scans.tryEmit(code)
    }

    private fun codeFrom(intent: Intent): String? {
        val extras = intent.extras ?: return null
        val keys = BROADCASTS[intent.action] ?: return null
        for (key in keys) {
            stringOrBytes(extras, key)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun stringOrBytes(extras: Bundle, key: String): String? =
        when (val value = extras.get(key)) {
            is String -> value
            is ByteArray -> {
                val length = extras.getInt("${key}len", value.size).coerceIn(0, value.size)
                String(value, 0, length, Charsets.UTF_8)
            }
            else -> null
        }

    /**
     * Creates (once) a DataWedge profile for this app: scanner on, codes sent as the
     * [ACTION_SCAN] broadcast, typing off so a code isn't also typed. Does nothing on
     * devices without DataWedge.
     */
    private fun configureDataWedge() {
        if (!Build.MANUFACTURER.equals("zebra technologies", true) &&
            !Build.MANUFACTURER.equals("zebra", true)
        ) return

        fun plugin(name: String, params: Bundle) = Bundle().apply {
            putString("PLUGIN_NAME", name)
            putString("RESET_CONFIG", "true")
            putBundle("PARAM_LIST", params)
        }
        val profile = Bundle().apply {
            putString("PROFILE_NAME", "KastaemStock")
            putString("PROFILE_ENABLED", "true")
            putString("CONFIG_MODE", "CREATE_IF_NOT_EXIST")
            putParcelableArray("APP_LIST", arrayOf(Bundle().apply {
                putString("PACKAGE_NAME", context.packageName)
                putStringArray("ACTIVITY_LIST", arrayOf("*"))
            }))
            putParcelableArrayList("PLUGIN_CONFIG", arrayListOf(
                plugin("BARCODE", Bundle().apply {
                    putString("scanner_selection", "auto")
                    putString("scanner_input_enabled", "true")
                }),
                plugin("INTENT", Bundle().apply {
                    putString("intent_output_enabled", "true")
                    putString("intent_action", ACTION_SCAN)
                    putString("intent_delivery", "2") // broadcast
                }),
                plugin("KEYSTROKE", Bundle().apply {
                    putString("keystroke_output_enabled", "false")
                }),
            ))
        }
        runCatching {
            context.sendBroadcast(
                Intent("com.symbol.datawedge.api.ACTION")
                    .putExtra("com.symbol.datawedge.api.SET_CONFIG", profile)
            )
        }.onFailure { Timber.w(it, "DataWedge setup failed") }
    }

    companion object {
        const val ACTION_SCAN = "com.kastaem.stock.SCAN"
        private const val KEY_CAMERA = "camera_on"
        private const val SAME_CODE_MS = 250L

        /**
         * Broadcast action → extras that may hold the code, per scanner maker. Anything
         * else (Honeywell, Datalogic, ...) works as a keyboard wedge, or can be set to
         * send [ACTION_SCAN] with a `data` extra.
         */
        val BROADCASTS: Map<String, List<String>> = mapOf(
            ACTION_SCAN to listOf("com.symbol.datawedge.data_string", "data", "barcode"),
            "android.intent.ACTION_DECODE_DATA" to listOf("barcode_string"), // Urovo
            "scan.rcv.message" to listOf("barocode"),                          // older Urovo
            "com.sunmi.scanner.ACTION_DATA_CODE_RECEIVED" to listOf("data"),   // Sunmi
            "nlscan.action.SCANNER_RESULT" to listOf("SCAN_BARCODE1"),         // Newland
            "android.intent.action.SCANRESULT" to listOf("value"),             // iData
            "com.android.server.scannerservice.broadcast" to listOf("scannerdata"), // Chainway
        )

        private val SCANNER_MAKERS = listOf(
            "zebra", "honeywell", "urovo", "sunmi", "newland", "chainway", "idata",
            "seuic", "point mobile", "datalogic", "cipherlab", "unitech", "m3 mobile",
        )

        fun isScannerDevice(): Boolean {
            val maker = Build.MANUFACTURER.lowercase()
            return SCANNER_MAKERS.any { maker.contains(it) }
        }
    }
}
