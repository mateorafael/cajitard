package com.listo.pos.print

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Printer adapter: swap for USB/LAN later without touching receipt code. */
interface PrinterTransport {
    data class Device(val name: String, val address: String)
    fun paired(): List<Device>
    fun send(address: String, bytes: ByteArray)
}

/**
 * RP425 / RLabel talk BLE. Android often accepts a Classic SPP connect+write
 * against the same MAC and reports success while the printer never sees a byte.
 * Label printers: BLE first. Receipt printers: SPP first, BLE fallback.
 */
class BluetoothSppTransport(private val ctx: Context) : PrinterTransport {
    private val spp: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val adapter get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("MissingPermission")
    override fun paired() = adapter?.bondedDevices.orEmpty().map { PrinterTransport.Device(it.name ?: it.address, it.address) }

    @SuppressLint("MissingPermission")
    override fun send(address: String, bytes: ByteArray) {
        val a = adapter ?: error("Bluetooth not available")
        runCatching { a.cancelDiscovery() }
        val d = a.getRemoteDevice(address)
        val name = runCatching { d.name }.getOrNull()
        val typeLe = d.type == BluetoothDevice.DEVICE_TYPE_LE
        val bleFirst = typeLe || PrintJob.preferBle(name)
        val errors = mutableListOf<String>()
        fun tryBle(): Boolean = runCatching { sendBle(d, bytes); true }.getOrElse { errors += "BLE: ${it.message ?: it.javaClass.simpleName}"; false }
        fun trySpp(): Boolean {
            if (typeLe) return false
            sppSockets(d).forEach { open ->
                try {
                    val s = open()
                    try {
                        connectTimed(s, 8_000)
                        if (!s.isConnected) error("SPP not connected")
                        s.outputStream.apply { bytes.asList().chunked(512).forEach { write(it.toByteArray()); flush() } }
                        Thread.sleep((800 + bytes.size / 40).toLong().coerceAtMost(4_000))
                        return true
                    } finally { runCatching { s.close() } }
                } catch (e: Exception) {
                    errors += "SPP: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            return false
        }
        val ok = if (bleFirst) tryBle() || trySpp() else trySpp() || tryBle()
        if (!ok) error(errors.joinToString(" | ") + " — cierre RLabel si está abierta")
    }

    @SuppressLint("MissingPermission")
    private fun sppSockets(d: BluetoothDevice): List<() -> BluetoothSocket> = listOf(
        { d.createInsecureRfcommSocketToServiceRecord(spp) },
        { d.createRfcommSocketToServiceRecord(spp) },
        {
            @Suppress("UNCHECKED_CAST")
            d.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(d, 1) as BluetoothSocket
        },
    )

    private fun connectTimed(s: BluetoothSocket, ms: Long) {
        val err = arrayOfNulls<Exception>(1)
        val t = Thread {
            try { s.connect() } catch (e: Exception) { err[0] = e }
        }
        t.start()
        t.join(ms)
        if (t.isAlive) {
            runCatching { s.close() }
            error("Bluetooth connect timeout")
        }
        err[0]?.let { throw it }
    }

    @SuppressLint("MissingPermission")
    private fun sendBle(d: BluetoothDevice, bytes: ByteArray) {
        val done = CountDownLatch(1)
        var fail: Exception? = null
        val finished = AtomicBoolean(false)
        val discovered = AtomicBoolean(false)
        val mtu = AtomicInteger(23)
        val pendingAck = java.util.concurrent.atomic.AtomicReference<CountDownLatch?>(null)
        fun complete(g: BluetoothGatt?, e: Exception?) {
            if (!finished.compareAndSet(false, true)) return
            fail = e
            runCatching { g?.disconnect() }
            runCatching { g?.close() }
            pendingAck.get()?.countDown()
            done.countDown()
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!g.requestMtu(512)) g.discoverServices()
                    main.postDelayed({ if (!discovered.get()) g.discoverServices() }, 1500)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    complete(g, if (finished.get()) null else Exception("BLE disconnected status=$status"))
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
                if (newMtu > 23) mtu.set(newMtu)
                g.discoverServices()
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (!discovered.compareAndSet(false, true)) return
                if (status != BluetoothGatt.GATT_SUCCESS) { complete(g, Exception("BLE services $status")); return }
                val ch = findWrite(g)
                if (ch == null) { complete(g, Exception("BLE: no write characteristic")); return }
                Thread {
                    try {
                        val hasResp = ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
                        ch.writeType = if (hasResp) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        val n = (mtu.get() - 3).coerceIn(20, 180)
                        var i = 0
                        while (i < bytes.size) {
                            if (finished.get()) return@Thread
                            val end = minOf(i + n, bytes.size)
                            val part = bytes.copyOfRange(i, end)
                            @Suppress("DEPRECATION")
                            ch.value = part
                            val chunkAck = CountDownLatch(1)
                            pendingAck.set(chunkAck)
                            if (!g.writeCharacteristic(ch)) error("BLE write rejected at $i")
                            if (hasResp) {
                                if (!chunkAck.await(3, TimeUnit.SECONDS)) error("BLE write timeout at $i")
                            } else Thread.sleep(20)
                            i = end
                        }
                        Thread.sleep(800)
                        complete(g, null)
                    } catch (e: Exception) { complete(g, e) }
                }.start()
            }
            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) complete(g, Exception("BLE write status=$status"))
                else pendingAck.get()?.countDown()
            }
        }
        val posted = CountDownLatch(1)
        var gatt: BluetoothGatt? = null
        main.post {
            gatt = if (Build.VERSION.SDK_INT >= 23) d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
            else d.connectGatt(ctx, false, cb)
            if (gatt == null && Build.VERSION.SDK_INT >= 23) gatt = d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_AUTO)
            if (gatt == null) gatt = d.connectGatt(ctx, false, cb)
            posted.countDown()
        }
        if (!posted.await(5, TimeUnit.SECONDS) || gatt == null) error("BLE connectGatt failed")
        if (!done.await(30, TimeUnit.SECONDS)) {
            runCatching { gatt?.disconnect() }; runCatching { gatt?.close() }
            error("BLE timeout")
        }
        fail?.let { throw it }
    }

    private fun findWrite(g: BluetoothGatt): BluetoothGattCharacteristic? {
        val prefer = listOf(
            UUID.fromString("49535343-8841-43f4-a8d4-ecbe34729bb3"),
            UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
            UUID.fromString("00002af1-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
        )
        val all = g.services.orEmpty().flatMap { it.characteristics.orEmpty() }
        prefer.forEach { u -> all.firstOrNull { it.uuid == u }?.let { return it } }
        val mask = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        val skipPrefix = "000018"
        return all.firstOrNull { ch ->
            ch.properties and mask != 0 && !ch.uuid.toString().startsWith(skipPrefix)
        }
    }
}
