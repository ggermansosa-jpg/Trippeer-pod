package ar.nuezco.tripper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import ar.nuezco.tripper.protocol.Packets
import ar.nuezco.tripper.protocol.Pod

/**
 * Low-level BLE link to the Tripper Pod.
 *
 * - Hosts a local GATT server with the same UART service: the pod writes its replies there (it has no NOTIFY).
 * - Connects as a GATT client and writes 20-byte packets one at a time, ~55 ms apart.
 * All callbacks are delivered on the main thread.
 */
@SuppressLint("MissingPermission") // Permissions are requested by MainActivity before connecting.
class PodConnection(
    private val ctx: Context,
    private val listener: Listener,
    /** When true, scanning never gives up: the app waits for the bike to be switched on. */
    private val keepScanning: () -> Boolean = { false },
) {

    interface Listener {
        fun onStatus(text: String)
        fun onReady(device: BluetoothDevice)
        fun onDisconnected(byPod: Boolean)
        fun onPodWrote(data: ByteArray)
    }

    private val main = Handler(Looper.getMainLooper())
    private val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private var gatt: BluetoothGatt? = null
    private var server: BluetoothGattServer? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private val queue = ArrayDeque<ByteArray>()
    private var writing = false
    private var scanning = false
    private var closingByPhone = false

    var ready = false
        private set

    // ---- Scanning -------------------------------------------------------------------------------

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            if (name == Pod.DEVICE_NAME || name?.startsWith("RE_") == true) {
                stopScan()
                listener.onStatus("Encontrado ${result.device.address}, conectando…")
                connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            listener.onStatus("Error al buscar ($errorCode)")
        }
    }

    fun startScan() {
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            listener.onStatus("Activá el Bluetooth")
            return
        }
        if (scanning || gatt != null) return
        val scanner = adapter.bluetoothLeScanner ?: return
        scanning = true
        listener.onStatus(
            if (keepScanning()) "Esperando el Tripper… se conecta solo al prender la moto"
            else "Buscando el Tripper… (encendé el contacto de la moto)",
        )
        val filters = listOf(ScanFilter.Builder().setDeviceName(Pod.DEVICE_NAME).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, scanCallback)
        // The pod advertises for under ~30 s after ignition. Without auto-connect, give up after 60 s.
        // With auto-connect, restart the scan every 10 minutes (Android weakens scans that run too long).
        main.removeCallbacks(scanTimeout)
        main.postDelayed(scanTimeout, if (keepScanning()) 10 * 60_000L else 60_000L)
    }

    private val scanTimeout = Runnable {
        if (!scanning) return@Runnable
        stopScan()
        if (keepScanning()) {
            main.postDelayed({ startScan() }, 2_000)
        } else {
            listener.onStatus("No se encontró el Tripper. Apagá y prendé el contacto y volvé a conectar.")
        }
    }

    private fun stopScan() {
        main.removeCallbacks(scanTimeout)
        if (!scanning) return
        scanning = false
        manager.adapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    // ---- Connecting -----------------------------------------------------------------------------

    private fun openServer() {
        if (server != null) return
        val s = manager.openGattServer(ctx, serverCallback) ?: return
        val service = BluetoothGattService(Pod.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val ch = BluetoothGattCharacteristic(
            Pod.CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        service.addCharacteristic(ch)
        s.addService(service)
        server = s
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val data = value ?: return
            main.post { listener.onPodWrote(data) }
        }
    }

    fun connect(device: BluetoothDevice) {
        openServer()
        closingByPhone = false
        gatt = device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    listener.onStatus("Conectado, leyendo servicios…")
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val byPod = !closingByPhone
                    cleanupGatt()
                    listener.onStatus(if (byPod) "El Tripper cortó la conexión (código $status)" else "Desconectado")
                    listener.onDisconnected(byPod)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                val ch = g.getService(Pod.SERVICE_UUID)?.getCharacteristic(Pod.CHAR_UUID)
                if (ch == null) {
                    listener.onStatus("Este dispositivo no tiene el servicio del Tripper")
                    disconnect()
                    return@post
                }
                characteristic = ch
                // The pod's chip needs ~200-300 ms to settle before the first write.
                main.postDelayed({
                    ready = true
                    listener.onReady(g.device)
                }, 250)
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.postDelayed({ writing = false; pump() }, 55)
        }
    }

    // ---- Writing --------------------------------------------------------------------------------

    /** Queues a packet. If the queue is backed up, keeps only the newest packets. */
    fun send(packet: ByteArray) {
        if (!ready) return
        while (queue.size >= 4) queue.removeFirst()
        queue.addLast(packet)
        pump()
    }

    private val writeTimeout = Runnable { writing = false; pump() }

    private fun pump() {
        if (writing || !ready) return
        val g = gatt ?: return
        val ch = characteristic ?: return
        val packet = queue.removeFirstOrNull() ?: return
        writing = true
        val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, packet, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = type
            @Suppress("DEPRECATION")
            ch.value = packet
            @Suppress("DEPRECATION")
            g.writeCharacteristic(ch)
        }
        PodLog.add("→ ${Packets.hex(packet)}${if (ok) "" else " (falló)"}")
        main.removeCallbacks(writeTimeout)
        main.postDelayed(writeTimeout, 600)
    }

    // ---- Teardown -------------------------------------------------------------------------------

    private fun cleanupGatt() {
        ready = false
        writing = false
        queue.clear()
        characteristic = null
        gatt?.close()
        gatt = null
    }

    val isConnected get() = gatt != null

    fun disconnect() {
        stopScan()
        closingByPhone = true
        gatt?.disconnect() ?: run { cleanupGatt() }
    }

    fun close() {
        disconnect()
        cleanupGatt()
        server?.close()
        server = null
    }
}
