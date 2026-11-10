package com.listo.pos.print

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Printer adapter: swap for USB/LAN later without touching receipt code. */
interface PrinterTransport {
    data class Device(val name: String, val address: String)
    fun paired(): List<Device>
    fun send(address: String, bytes: ByteArray)
}

/**
 * Bluetooth Classic SPP (RFCOMM) with BLE GATT fallback.
 * RP425 / RLabel-class printers often bond as BLE-only on tablets; SPP then fails
 * and the vendor app is the only thing that can print unless we speak GATT too.
 */
class BluetoothSppTransport(private val ctx: Context) : PrinterTransport {
    private val spp: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val adapter get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    @SuppressLint("MissingPermission")
    override fun paired() = adapter?.bondedDevices.orEmpty().map { PrinterTransport.Device(it.name ?: it.address, it.address) }

    @SuppressLint("MissingPermission")
    override fun send(address: String, bytes: ByteArray) {
        val a = adapter ?: error("Bluetooth not available")
        runCatching { a.cancelDiscovery() }
        val errors = mutableListOf<String>()
        val d = a.getRemoteDevice(address)
        sppSockets(d).forEach { open ->
            try {
                open().use { s ->
                    connectTimed(s, 8_000)
                    s.outputStream.apply { bytes.asList().chunked(1024).forEach { write(it.toByteArray()); flush() } }
                    Thread.sleep((300 + bytes.size / 50).toLong().coerceAtMost(2_000))
                    return
                }
            } catch (e: Exception) {
                errors += "SPP: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        try {
            sendBle(d, bytes)
            return
        } catch (e: Exception) {
            errors += "BLE: ${e.message ?: e.javaClass.simpleName}"
        }
        error(errors.joinToString(" | ") + " — cierre RLabel si está abierta")
    }

    @SuppressLint("MissingPermission")
    private fun sppSockets(d: BluetoothDevice): List<() -> android.bluetooth.BluetoothSocket> = listOf(
        { d.createRfcommSocketToServiceRecord(spp) },
        { d.createInsecureRfcommSocketToServiceRecord(spp) },
        {
            @Suppress("UNCHECKED_CAST")
            d.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(d, 1) as android.bluetooth.BluetoothSocket
        },
    )

    private fun connectTimed(s: android.bluetooth.BluetoothSocket, ms: Long) {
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
        val started = AtomicBoolean(false)
        val finished = AtomicBoolean(false)
        fun complete(g: BluetoothGatt?, e: Exception?) {
            if (!finished.compareAndSet(false, true)) return
            fail = e
            runCatching { g?.disconnect() }
            runCatching { g?.close() }
            done.countDown()
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    g.requestMtu(512)
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    complete(g, if (finished.get()) null else Exception("BLE disconnected status=$status"))
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { g.discoverServices() }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (!started.compareAndSet(false, true)) return
                if (status != BluetoothGatt.GATT_SUCCESS) { complete(g, Exception("BLE services $status")); return }
                val ch = findWrite(g)
                if (ch == null) { complete(g, Exception("BLE: no write characteristic")); return }
                Thread {
                    try {
                        ch.writeType = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
                            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        val n = 20
                        var i = 0
                        while (i < bytes.size) {
                            val end = minOf(i + n, bytes.size)
                            val part = bytes.copyOfRange(i, end)
                            @Suppress("DEPRECATION")
                            ch.value = part
                            if (!g.writeCharacteristic(ch)) error("BLE write rejected at $i")
                            Thread.sleep(15)
                            i = end
                        }
                        Thread.sleep(500)
                        complete(g, null)
                    } catch (e: Exception) { complete(g, e) }
                }.start()
            }
        }
        val gatt = if (Build.VERSION.SDK_INT >= 23) d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        else d.connectGatt(ctx, false, cb)
        if (gatt == null) error("BLE connectGatt failed")
        if (!done.await(25, TimeUnit.SECONDS)) {
            runCatching { gatt.disconnect() }; runCatching { gatt.close() }
            error("BLE timeout")
        }
        fail?.let { throw it }
    }

    private fun findWrite(g: BluetoothGatt): BluetoothGattCharacteristic? {
        val prefer = listOf(
            UUID.fromString("49535343-8841-43f4-a8d4-ecbe34729bb3"),
            UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
            UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb"),
        )
        val all = g.services.orEmpty().flatMap { it.characteristics.orEmpty() }
        prefer.forEach { u -> all.firstOrNull { it.uuid == u }?.let { return it } }
        val mask = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        return all.firstOrNull { it.properties and mask != 0 }
    }
}
