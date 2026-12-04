package com.owc.watch

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.owc.shared.AssemblyEvent
import com.owc.shared.BleProtocol
import com.owc.shared.FrameAssembler
import com.owc.shared.ScheduleCodec
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlin.concurrent.thread

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class WatchBluetoothHost(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onImported: (Int) -> Unit,
    private val onTestReminder: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val serviceId = UUID.fromString(BleProtocol.SERVICE_UUID)
    private val cccdId = UUID.fromString(BleProtocol.CCCD_UUID)
    private val importLock = Any()
    private var session: Session? = null

    fun start() = onMain {
        if (session != null) return@onMain
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager?.adapter
        if (manager == null || adapter == null) {
            handler.post { onStatus("蓝牙不可用，请先开启蓝牙") }
            return@onMain
        }

        val receiver = Session()
        session = receiver
        receiver.startClassic(adapter)
        receiver.startBle(manager, adapter)
    }

    fun stop() = onMain {
        val receiver = session
        session = null
        receiver?.close()
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == handler.looper) action() else handler.post { action() }
    }

    private enum class TransportState { STARTING, READY, UNAVAILABLE }

    private inner class Session {
        private var ble = TransportState.STARTING
        private var classic = TransportState.STARTING
        private var advertiser: BluetoothLeAdvertiser? = null
        private var server: BluetoothGattServer? = null
        private val assemblers = mutableMapOf<BluetoothDevice, FrameAssembler>()
        private val subscriptions = mutableSetOf<BluetoothDevice>()
        private val write = BluetoothGattCharacteristic(
            UUID.fromString(BleProtocol.CHAR_WRITE_UUID),
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        private val notify = BluetoothGattCharacteristic(
            UUID.fromString(BleProtocol.CHAR_NOTIFY_UUID), BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0,
        )

        private val socketLock = Any()
        private var stopped = false
        private var listener: BluetoothServerSocket? = null
        private var peer: BluetoothSocket? = null

        private fun post(action: () -> Unit) {
            handler.post { if (session === this) action() }
        }

        private fun status(message: String) = post { onStatus(message) }

        private fun updateTransport(isBle: Boolean, state: TransportState) {
            val wasReady = ble == TransportState.READY || classic == TransportState.READY
            if (isBle) ble = state else classic = state
            val ready = ble == TransportState.READY || classic == TransportState.READY
            when {
                ready && !wasReady -> onStatus("等待蓝牙连接…")
                ble == TransportState.UNAVAILABLE && classic == TransportState.UNAVAILABLE ->
                    onStatus("蓝牙接收启动失败，请检查蓝牙是否已开启")
            }
        }

        private val advertising = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = post {
                updateTransport(isBle = true, TransportState.READY)
            }

            override fun onStartFailure(errorCode: Int) = post { failBle() }
        }

        private val gatt = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService) = post {
                if (server == null || service.uuid != serviceId) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failBle()
                    return@post
                }
                try {
                    checkNotNull(advertiser).startAdvertising(
                        AdvertiseSettings.Builder()
                            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setConnectable(true)
                            .build(),
                        AdvertiseData.Builder().addServiceUuid(ParcelUuid(serviceId)).build(),
                        AdvertiseData.Builder().setIncludeDeviceName(true).build(),
                        advertising,
                    )
                } catch (_: Exception) {
                    failBle()
                }
            }

            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) = post {
                if (server == null) return@post
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    onStatus("已连接，等待课表…")
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    subscriptions.remove(device)
                    assemblers.remove(device)
                }
            }

            override fun onDescriptorReadRequest(
                device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
            ) = post {
                val value = if (device in subscriptions) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                val result = when {
                    descriptor.uuid != cccdId -> BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                    offset !in 0..value.size -> BluetoothGatt.GATT_INVALID_OFFSET
                    else -> BluetoothGatt.GATT_SUCCESS
                }
                server?.sendResponse(
                    device, requestId, result, offset,
                    if (result == BluetoothGatt.GATT_SUCCESS) value.copyOfRange(offset, value.size) else null,
                )
            }

            override fun onDescriptorWriteRequest(
                device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
            ) {
                val requested = value.copyOf()
                post {
                    val result = when {
                        descriptor.uuid != cccdId || preparedWrite -> BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                        offset != 0 -> BluetoothGatt.GATT_INVALID_OFFSET
                        requested.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) -> {
                            subscriptions.add(device)
                            BluetoothGatt.GATT_SUCCESS
                        }
                        requested.contentEquals(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE) -> {
                            subscriptions.remove(device)
                            BluetoothGatt.GATT_SUCCESS
                        }
                        else -> BluetoothGatt.GATT_FAILURE
                    }
                    if (responseNeeded) server?.sendResponse(device, requestId, result, offset, null)
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
            ) {
                val packet = value.copyOf()
                post {
                    val connection = server ?: return@post
                    val result = when {
                        characteristic.uuid != write.uuid || preparedWrite ->
                            BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                        offset != 0 -> BluetoothGatt.GATT_INVALID_OFFSET
                        else -> BluetoothGatt.GATT_SUCCESS
                    }
                    if (responseNeeded) connection.sendResponse(device, requestId, result, offset, null)
                    if (result == BluetoothGatt.GATT_SUCCESS) {
                        val assembler = assemblers.getOrPut(device) { FrameAssembler() }
                        handle(assembler.onPacket(packet)) { reply(device, it) }
                    }
                }
            }
        }

        fun startBle(manager: BluetoothManager, adapter: BluetoothAdapter) {
            try {
                advertiser = checkNotNull(adapter.bluetoothLeAdvertiser)
                val service = BluetoothGattService(serviceId, BluetoothGattService.SERVICE_TYPE_PRIMARY)
                notify.addDescriptor(BluetoothGattDescriptor(
                    cccdId, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
                ))
                service.addCharacteristic(write)
                service.addCharacteristic(notify)
                val connection = checkNotNull(manager.openGattServer(context, gatt))
                server = connection
                check(connection.addService(service))
            } catch (_: Exception) {
                post { failBle() }
            }
        }

        private fun failBle() {
            closeBle()
            updateTransport(isBle = true, TransportState.UNAVAILABLE)
        }

        private fun closeBle() {
            runCatching { advertiser?.stopAdvertising(advertising) }
            runCatching { server?.close() }
            advertiser = null
            server = null
            assemblers.clear()
            subscriptions.clear()
        }

        private fun reply(device: BluetoothDevice, message: String) {
            if (device !in subscriptions) return
            val connection = server ?: return
            val value = message.toByteArray(Charsets.UTF_8)
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    connection.notifyCharacteristicChanged(device, notify, false, value)
                } else {
                    notify.value = value
                    connection.notifyCharacteristicChanged(device, notify, false)
                }
            }
        }

        fun startClassic(adapter: BluetoothAdapter) {
            thread(isDaemon = true, name = "OWC RFCOMM listener") {
                try {
                    val socket = adapter.listenUsingRfcommWithServiceRecord("OWC", serviceId)
                    try {
                        synchronized(socketLock) {
                            if (stopped) return@thread
                            listener = socket
                        }
                        post { updateTransport(isBle = false, TransportState.READY) }
                        while (true) {
                            val accepted = socket.accept()
                            try {
                                synchronized(socketLock) {
                                    if (stopped) return@thread
                                    peer = accepted
                                }
                                status("已连接，等待课表…")
                                receiveClassic(accepted)
                            } catch (_: IOException) {
                                // A disconnected peer leaves the listener available for the next connection.
                            } finally {
                                synchronized(socketLock) { peer = null }
                                runCatching { accepted.close() }
                            }
                        }
                    } finally {
                        synchronized(socketLock) { listener = null }
                        runCatching { socket.close() }
                    }
                } catch (_: Exception) {
                    post { updateTransport(isBle = false, TransportState.UNAVAILABLE) }
                }
            }
        }

        private fun receiveClassic(socket: BluetoothSocket) {
            val input = DataInputStream(socket.inputStream)
            val output = DataOutputStream(socket.outputStream)
            val assembler = FrameAssembler()
            val send: (String) -> Unit = { message ->
                output.writeUTF(message)
                output.flush()
            }
            while (true) {
                val size = try {
                    input.readUnsignedShort()
                } catch (_: EOFException) {
                    return
                }
                if (size !in 1..4096) {
                    fail("Invalid packet length", send)
                    return
                }
                val packet = ByteArray(size)
                input.readFully(packet)
                handle(assembler.onPacket(packet), send)
            }
        }

        private fun handle(event: AssemblyEvent, send: (String) -> Unit) {
            when (event) {
                AssemblyEvent.AckRequired -> {
                    send(BleProtocol.OK_PREFIX + "READY")
                    status("传输中…")
                }
                AssemblyEvent.Continue -> status("接收数据…")
                is AssemblyEvent.Complete -> {
                    val count = try {
                        val payload = ScheduleCodec.fromJson(event.jsonUtf8.toString(Charsets.UTF_8))
                        LocalDate.parse(payload.semesterStart)
                        synchronized(importLock) {
                            WatchStore.saveSchedule(context, payload)
                            WatchAlarm.scheduleNext(context)
                        }
                        payload.courses.size
                    } catch (error: Exception) {
                        fail(error.message ?: "课表导入失败", send)
                        return
                    }
                    try {
                        send(BleProtocol.OK_PREFIX + count)
                    } finally {
                        post {
                            onStatus("已导入 ${count} 门课")
                            onImported(count)
                        }
                    }
                }
                AssemblyEvent.TestReminder -> {
                    send(BleProtocol.OK_PREFIX + "TEST")
                    post {
                        onStatus("收到测试提醒")
                        onTestReminder()
                    }
                }
                is AssemblyEvent.Error -> fail(event.msg, send)
            }
        }

        private fun fail(message: String, send: (String) -> Unit) {
            status("失败: $message")
            send(BleProtocol.ERR_PREFIX + message)
        }

        fun close() {
            synchronized(socketLock) {
                stopped = true
                runCatching { listener?.close() }
                runCatching { peer?.close() }
            }
            closeBle()
        }
    }
}
