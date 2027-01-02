package slate.app

import android.app.Application
import android.bluetooth.*
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.robolectric.shadow.api.Shadow
import slate.core.Frame
import java.util.UUID

/** As on a Pixel 8 Pro when Bluetooth is turned off while the recorder is connected. */
@Implements(BluetoothGatt::class)
class DeadGatt {
    @Implementation fun writeCharacteristic(c: BluetoothGattCharacteristic, b: ByteArray, type: Int): Int = throw RuntimeException(DeadObjectException())
    @Implementation fun disconnect() { throw RuntimeException(DeadObjectException()) }
    @Implementation fun close() { throw RuntimeException(DeadObjectException()) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [DeadGatt::class])
class RadioTest {
    private val closed = mutableListOf<String?>()
    private val link = BleLink(ApplicationProvider.getApplicationContext<Application>(), object : BleLink.Listener {
        override fun onFound(device: BluetoothDevice, name: String) = Unit
        override fun onScanFailed(message: String) = Unit
        override fun onFrame(frame: Frame, at: Double) = Unit
        override fun onAsked(at: Double) = Unit
        override fun onHandshakeSent() = Unit
        override fun onClosed(error: String?) { closed += error }
        override fun onLog(direction: String, text: String) = Unit
    })
    private fun field(name: String) = BleLink::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Test fun bluetoothTurnedOffIsALostLinkAndNotACrash() {
        field("gatt").set(link, Shadow.newInstanceOf(BluetoothGatt::class.java)); field("write").set(link, BluetoothGattCharacteristic(UUID.randomUUID(), 4, 0))
        link.askRate()
        shadowOf((field("main").get(link) as Handler).looper).idle(); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, closed.size); assertNotNull(closed[0]); assertNull(field("gatt").get(link))
    }
}
