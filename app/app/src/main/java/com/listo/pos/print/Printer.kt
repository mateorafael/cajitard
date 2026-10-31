package com.listo.pos.print

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import java.util.UUID

/** Printer adapter: swap for USB/LAN later without touching receipt code. */
interface PrinterTransport {
    data class Device(val name: String, val address: String)
    fun paired(): List<Device>
    fun send(address: String, bytes: ByteArray)
}

/** Native Bluetooth Classic SPP (RFCOMM) — no third-party library. Requires BLUETOOTH_CONNECT on API 31+. */
class BluetoothSppTransport(private val ctx: Context) : PrinterTransport {
    private val spp: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val adapter get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    @SuppressLint("MissingPermission")
    override fun paired() = adapter?.bondedDevices.orEmpty().map { PrinterTransport.Device(it.name ?: it.address, it.address) }

    @SuppressLint("MissingPermission")
    override fun send(address: String, bytes: ByteArray) {
        val a = adapter ?: error("Bluetooth not available")
        runCatching { a.cancelDiscovery() }
        a.getRemoteDevice(address).createRfcommSocketToServiceRecord(spp).use { s ->
            s.connect()
            s.outputStream.apply { bytes.asList().chunked(1024).forEach { write(it.toByteArray()); flush() } }
            Thread.sleep(300) // let the printer drain before closing the socket
        }
    }
}
