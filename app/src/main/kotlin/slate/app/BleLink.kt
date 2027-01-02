package slate.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import slate.core.*
import java.util.UUID

/**
 * Bluetooth LE connection to the recorder. It runs on a thread of its own, so that a busy screen does
 * not delay the time stamps. The listener is called on the main thread.
 */
@SuppressLint("MissingPermission") // The activity asks for permission before calling in.
/** Android throws if Bluetooth is turned off at the same moment, instead of answering false. Null then. */
internal inline fun <T> radio(f: () -> T): T? = try { f() } catch (e: RuntimeException) { android.util.Log.w("radio", e); null }

class BleLink(private val context: Context, private val outer: Listener) {
    interface Listener {
        fun onFound(device: BluetoothDevice, name: String)
        fun onScanFailed(message: String)
        /** [at] is when the message arrived, in ms on [clock]. */
        fun onFrame(frame: Frame, at: Double)
        fun onAsked(at: Double)
        fun onHandshakeSent()
        /** [error] is null after a requested disconnect. */
        fun onClosed(error: String?)
        fun onLog(direction: String, text: String)
    }

    private val ui = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("ble", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val main = Handler(thread.looper)
    private val listener = object : Listener {
        override fun onFound(device: BluetoothDevice, name: String) { ui.post { outer.onFound(device, name) } }
        override fun onScanFailed(message: String) { ui.post { outer.onScanFailed(message) } }
        override fun onFrame(frame: Frame, at: Double) { ui.post { outer.onFrame(frame, at) } }
        override fun onAsked(at: Double) { ui.post { outer.onAsked(at) } }
        override fun onHandshakeSent() { ui.post { outer.onHandshakeSent() } }
        override fun onClosed(error: String?) { ui.post { outer.onClosed(error) } }
        override fun onLog(direction: String, text: String) { ui.post { outer.onLog(direction, text) } }
    }
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var scanner: BluetoothLeScanner? = null
    private var gatt: BluetoothGatt? = null
    private var write: BluetoothGattCharacteristic? = null
    private val parser = FrameParser()

    private var acks = 0
    private val commands = ArrayDeque<Frame>()
    private var handshakeLeft = 0
    private var found = Zoom.SERVICES[0]
    private var f6 = false
    /** Written with an answer, if the recorder allows nothing else. */
    private var writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
    private var busy = false
    private var nextWriteAt = 0L
    private var lastReceived = 0L

    val bluetoothOn get() = adapter?.isEnabled == true

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            val ours = result.scanRecord?.serviceUuids?.any { u -> Zoom.SERVICES.any { it.service == u.uuid.toString() } } == true
            val named = name?.contains("F8", true) == true || name == "F6" || name?.contains("ZOOM", true) == true
            if (ours || named) listener.onFound(result.device, name ?: t("Zoom recorder"))
        }
        override fun onScanFailed(errorCode: Int) = listener.onScanFailed(t("Bluetooth scan failed (code %s).", errorCode))
    }

    fun startScan() { main.post { scan() } }

    private fun scan() {
        endScan()
        val s = adapter?.bluetoothLeScanner ?: return listener.onScanFailed(t("Bluetooth is off."))
        scanner = s
        radio { s.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback) } ?: run { scanner = null; listener.onScanFailed(t("Bluetooth is off.")) }
    }

    fun stopScan() { main.post { endScan() } }

    private fun endScan() {
        if (bluetoothOn) radio { scanner?.stopScan(scanCallback) }
        scanner = null
    }

    fun connect(device: BluetoothDevice) { main.post { open(device) } }

    private fun open(device: BluetoothDevice) {
        endScan()
        close(null, notify = false)
        lastReceived = SystemClock.uptimeMillis()
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE,
            BluetoothDevice.PHY_LE_1M_MASK, main)
        if (gatt == null) return listener.onClosed(t("Could not open a Bluetooth connection."))
        main.postDelayed(watchdog, 1000)
    }

    fun disconnect() { main.post { close(null, notify = true) } }

    /** Asks for the frame rate; the answer also times the round trip. */
    fun askRate() { main.post { if (write != null && handshakeLeft == 0 && commands.isEmpty()) { commands += Zoom.ASK_RATE; pump() } } }

    private fun close(error: String?, notify: Boolean) {
        val g = gatt
        gatt = null
        write = null
        main.removeCallbacks(watchdog)
        main.removeCallbacks(pumpLater)
        f6 = false; acks = 0; commands.clear(); busy = false; handshakeLeft = 0; nextWriteAt = 0
        parser.reset()
        radio { g?.disconnect() }
        radio { g?.close() }
        if (notify && g != null) listener.onClosed(error)
    }

    private val watchdog = object : Runnable {
        override fun run() {
            val limit = if (write == null) 15_000 else 5_000
            if (SystemClock.uptimeMillis() - lastReceived > limit) close(t("The recorder stopped responding."), true)
            else main.postDelayed(this, 1000)
        }
    }

    private val pumpLater = Runnable { pump() }

    private fun pump() {
        val g = gatt ?: return
        val c = write ?: return
        if (busy) return
        val now = SystemClock.uptimeMillis()
        val isAck = acks > 0
        if (!isAck && now < nextWriteAt) {
            main.removeCallbacks(pumpLater)
            main.postDelayed(pumpLater, nextWriteAt - now)
            return
        }
        val frame = if (isAck) Zoom.ACK else commands.firstOrNull() ?: return
        val sentAt = clock()
        val sent = radio { send(g, c, frame.toBytes()) } ?: return close(t("Bluetooth is off."), true)
        if (!sent) {
            main.removeCallbacks(pumpLater)
            main.postDelayed(pumpLater, 10)
            return
        }
        busy = true
        if (isAck) { acks--; return }
        listener.onLog("TX", frame.toString())
        commands.removeFirst()
        nextWriteAt = now + if (found != Zoom.SERVICES[0] && handshakeLeft > 0) Zoom.F6_GAP_MS else Zoom.HANDSHAKE_GAP_MS
        if (handshakeLeft > 0) { if (--handshakeLeft == 0) listener.onHandshakeSent() }
        else if (frame == Zoom.ASK_RATE) listener.onAsked(sentAt)
    }

    private fun send(g: BluetoothGatt, c: BluetoothGattCharacteristic, bytes: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, bytes, writeType) == BluetoothStatusCodes.SUCCESS
        } else @Suppress("DEPRECATION") {
            c.writeType = writeType
            c.value = bytes
            g.writeCharacteristic(c)
        }

    private fun subscribe(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
        val d = c.getDescriptor(CCCD) ?: return false
        if (!g.setCharacteristicNotification(c, true)) return false
        val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothStatusCodes.SUCCESS
        else @Suppress("DEPRECATION") { d.value = v; g.writeDescriptor(d) }
    }

    private fun startHandshake(g: BluetoothGatt) {
        lastReceived = SystemClock.uptimeMillis()
        val c = g.getService(UUID.fromString(found.service)).getCharacteristic(UUID.fromString(found.write))
        writeType = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE == 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        write = c
        commands += Zoom.greeting(found)
        handshakeLeft = commands.size
        pump()
    }

    private fun received(c: BluetoothGattCharacteristic, value: ByteArray, at: Double) {
        lastReceived = SystemClock.uptimeMillis()
        if (c.uuid.toString() != found.notify) return listener.onLog("FLOW", value.hex())
        listener.onLog("RX", value.hex())
        val frames = parser.feed(value)
        if (!f6 && handshakeLeft > 0 && frames.any(Zoom::isF6)) { f6 = true; commands.clear(); commands += Zoom.F6_HANDSHAKE; handshakeLeft = commands.size }
        // The F6 is answered during the greeting only, as its own app does.
        if (!f6 || handshakeLeft > 0) acks++
        pump()
        frames.forEach { listener.onFrame(it, at) }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                if (radio { g.discoverServices() } != true) close(t("Could not read the recorder's services."), true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                close(t("Connection lost (code %s).", status), true)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            g.services.forEach { s ->
                listener.onLog("GATT", "${s.uuid}: ${s.characteristics.joinToString { "${it.uuid}/${it.properties}" }}")
            }
            found = Zoom.SERVICES.firstOrNull { s -> g.getService(UUID.fromString(s.service))?.let { it.getCharacteristic(UUID.fromString(s.notify)) != null && it.getCharacteristic(UUID.fromString(s.write)) != null } == true }
                ?: return close(t("This device is not a recorder that Samtaka knows."), true)
            val notify = g.getService(UUID.fromString(found.service)).getCharacteristic(UUID.fromString(found.notify))
            if (radio { subscribe(g, notify) } != true) close(t("Could not subscribe to the recorder."), true)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            if (d.characteristic.uuid.toString() == found.notify) {
                if (status != BluetoothGatt.GATT_SUCCESS) return close(t("Subscribing failed (code %s).", status), true)
                val flow = g.getService(UUID.fromString(found.service))?.getCharacteristic(FLOW)
                if (flow != null && subscribe(g, flow)) return // continue when this one is written
            }
            startHandshake(g)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (g !== gatt) return
            busy = false
            pump()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g === gatt) received(c, value, clock())
        }

        @Deprecated("Used before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33 && g === gatt) received(c, c.value.copyOf(), clock())
        }
    }

    companion object {
        /** Steady clock in ms that also runs while the phone sleeps. */
        fun clock() = SystemClock.elapsedRealtimeNanos() / 1e6

        private val FLOW: UUID = UUID.fromString(Zoom.FLOW)
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
