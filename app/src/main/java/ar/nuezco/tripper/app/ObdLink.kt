package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * Byte pipe to an ELM327 adapter, over classic Bluetooth (SPP, most car dongles) or Bluetooth LE
 * (Vgate iCar Pro, OBDLink CX and clones). Callbacks arrive on the main thread.
 */
@SuppressLint("MissingPermission") // Asked in MainActivity.
abstract class ObdLink(protected val ctx: Context, protected val listener: Listener) {
    interface Listener {
        fun onOpen()
        fun onText(text: String)
        fun onClosed(reason: String)
    }

    protected val main = Handler(Looper.getMainLooper())
    abstract fun open()
    abstract fun send(text: String)
    abstract fun close()

    companion object {
        fun create(ctx: Context, address: String, ble: Boolean, l: Listener): ObdLink =
            if (ble) Ble(ctx, address, l) else Classic(ctx, address, l)

        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** Generic GATT services that are never the serial port. */
        private val STANDARD = setOf("1800", "1801", "180a", "180f", "1805")
        private fun short(u: UUID) = u.toString().substring(4, 8)
    }

    private class Classic(ctx: Context, val address: String, l: Listener) : ObdLink(ctx, l) {
        @Volatile private var socket: BluetoothSocket? = null
        @Volatile private var closed = false

        override fun open() {
            Thread {
                val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                val dev = adapter.getRemoteDevice(address)
                runCatching { adapter.cancelDiscovery() }
                val s = runCatching { dev.createRfcommSocketToServiceRecord(SPP).also { it.connect() } }
                    .recoverCatching { dev.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() } }
                    .getOrElse { e -> main.post { listener.onClosed("No conecta: ${e.message}") }; return@Thread }
                if (closed) { runCatching { s.close() }; return@Thread }
                socket = s
                main.post { listener.onOpen() }
                val buf = ByteArray(512)
                try {
                    val input = s.inputStream
                    while (!closed) {
                        val n = input.read(buf)
                        if (n < 0) break
                        val t = String(buf, 0, n, Charsets.ISO_8859_1)
                        main.post { listener.onText(t) }
                    }
                } catch (e: Exception) {
                    if (!closed) main.post { listener.onClosed("Se cortó: ${e.message}") }
                    return@Thread
                }
                if (!closed) main.post { listener.onClosed("El lector cerró la conexión") }
            }.apply { isDaemon = true; name = "obd-classic" }.start()
        }

        override fun send(text: String) {
            val s = socket ?: return
            Thread { runCatching { s.outputStream.write(text.toByteArray(Charsets.ISO_8859_1)); s.outputStream.flush() } }.start()
        }

        override fun close() {
            closed = true
            runCatching { socket?.close() }
            socket = null
        }
    }

    private class Ble(ctx: Context, val address: String, l: Listener) : ObdLink(ctx, l) {
        private var gatt: BluetoothGatt? = null
        private var tx: BluetoothGattCharacteristic? = null
        private var closed = false
        private val pending = ArrayDeque<ByteArray>()
        private var writing = false

        override fun open() {
            val dev: BluetoothDevice = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter.getRemoteDevice(address)
            gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        }

        private val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                main.post {
                    if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                    else if (!closed) { closed = true; g.close(); listener.onClosed("Desconectado (BLE $status)") }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                main.post { pickUart(g) }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                main.post { if (!closed) listener.onOpen() }
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION") val v = c.value ?: return
                val t = String(v, Charsets.ISO_8859_1)
                main.post { listener.onText(t) }
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                val t = String(value, Charsets.ISO_8859_1)
                main.post { listener.onText(t) }
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                main.post { writing = false; pump() }
            }
        }

        /** Finds the serial-port characteristics: one that notifies (replies) and one that takes writes. */
        private fun pickUart(g: BluetoothGatt) {
            val chars = g.services.filter { short(it.uuid) !in STANDARD || !it.uuid.toString().endsWith("00805f9b34fb") }
                .sortedByDescending { short(it.uuid) in setOf("fff0", "ffe0", "18f0") }
                .flatMap { it.characteristics }
            val notify = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
            val write = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            val rx = chars.firstOrNull { it.properties and notify != 0 }
            tx = chars.firstOrNull { it.properties and write != 0 && it.service == rx?.service } ?: chars.firstOrNull { it.properties and write != 0 }
            if (rx == null || tx == null) { listener.onClosed("Este lector BLE no tiene puerto serie conocido"); close(); return }
            g.setCharacteristicNotification(rx, true)
            val d = rx.getDescriptor(CCCD)
            if (d == null) { listener.onOpen(); return }
            val value = if (rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, value) else legacyWrite(g, d, value)
        }

        override fun send(text: String) {
            text.toByteArray(Charsets.ISO_8859_1).toList().chunked(20).forEach { pending.addLast(it.toByteArray()) }
            pump()
        }

        private fun pump() {
            if (writing || closed) return
            val g = gatt ?: return
            val c = tx ?: return
            val data = pending.removeFirstOrNull() ?: return
            writing = true
            val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, data, type) else legacyWrite(g, c, data, type)
            // Some adapters never confirm no-response writes: don't stall.
            main.postDelayed({ if (writing) { writing = false; pump() } }, 300)
        }

        @Suppress("DEPRECATION")
        private fun legacyWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray) { d.value = v; g.writeDescriptor(d) }

        @Suppress("DEPRECATION")
        private fun legacyWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray, type: Int) {
            c.writeType = type; c.value = v; g.writeCharacteristic(c)
        }

        override fun close() {
            closed = true
            runCatching { gatt?.disconnect(); gatt?.close() }
            gatt = null
        }
    }
}
