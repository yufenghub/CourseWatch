package com.owc.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.owc.shared.BleProtocol
import com.owc.shared.ScheduleCodec
import com.owc.shared.SchedulePayload
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.concurrent.thread

data class WatchTarget(
    val device: BluetoothDevice,
    val label: String,
    val fromBleScan: Boolean,
    val bonded: Boolean,
)

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class BleSyncClient(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val serviceId = UUID.fromString(BleProtocol.SERVICE_UUID)
    private val advertisedUuid = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        .putLong(serviceId.leastSignificantBits).putLong(serviceId.mostSignificantBits).array()
    private val watchNameParts = listOf("Watch", "OPPO", "OW", "HeyTap", "OWC")
    private var stopScan: (() -> Unit)? = null
    private var active: Transfer? = null

    fun scan(onFound: (WatchTarget) -> Unit, onError: (String) -> Unit) = onMain {
        stopScanning()
        val targets = mutableMapOf<String, WatchTarget>()
        val adapter = runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter
        }.getOrNull()
        val scanner = runCatching { adapter?.bluetoothLeScanner }.getOrNull()
        val bonded = runCatching { adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())

        lateinit var cancel: () -> Unit
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = found(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::found)
            }

            private fun found(result: ScanResult) {
                val record = result.scanRecord ?: return
                if (record.serviceUuids?.any { it.uuid == serviceId } != true && !containsUuid(record.bytes)) return
                handler.post {
                    if (stopScan !== cancel) return@post
                    val device = result.device
                    val previous = targets[device.address]
                    if (previous?.fromBleScan == true) return@post
                    val name = record.deviceName?.takeIf { it.isNotBlank() } ?: deviceName(device)
                    val paired = previous?.bonded == true ||
                        runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
                    val target = WatchTarget(device, "$name · 蓝牙直连", fromBleScan = true, bonded = paired)
                    targets[device.address] = target
                    onFound(target)
                }
            }
        }
        val timeout = Runnable {
            if (stopScan === cancel) {
                stopScanning()
                if (targets.isEmpty()) onError("未找到手表，请在手表上打开蓝牙接收页面")
            }
        }
        cancel = {
            handler.removeCallbacks(timeout)
            runCatching { scanner?.stopScan(callback) }
        }
        stopScan = cancel
        handler.postDelayed(timeout, 10_000)
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner?.startScan(null, settings, callback) }
        val named = bonded.map { it to deviceName(it) }
        for ((device, name) in named.sortedBy { (_, name) ->
            watchNameParts.none { name.contains(it, ignoreCase = true) }
        }) {
            if (stopScan !== cancel) break
            val target = WatchTarget(device, "$name · 已配对", fromBleScan = false, bonded = true)
            targets[device.address] = target
            onFound(target)
        }
    }

    private fun containsUuid(bytes: ByteArray?): Boolean {
        if (bytes == null) return false
        return (0..(bytes.size - advertisedUuid.size)).any { offset ->
            advertisedUuid.indices.all { bytes[offset + it] == advertisedUuid[it] }
        }
    }

    private fun deviceName(device: BluetoothDevice): String =
        runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: device.address

    fun stopScanning() = onMain {
        val stop = stopScan
        stopScan = null
        stop?.invoke()
    }

    fun sendSchedule(
        context: Context, target: WatchTarget, payload: SchedulePayload,
        onProgress: (Int) -> Unit, onDone: (Result<String>) -> Unit,
    ) = send(context, target, onProgress, onDone) { maxChunkPayload ->
        BleProtocol.encodeFrames(ScheduleCodec.toJson(payload).toByteArray(Charsets.UTF_8),
            compress = true, maxChunkPayload = maxChunkPayload)
    }

    fun sendTestReminder(context: Context, target: WatchTarget, onDone: (Result<String>) -> Unit) =
        send(context, target, {}, onDone) { listOf(byteArrayOf(BleProtocol.TEST_REMINDER)) }

    fun close() = onMain {
        stopScanning()
        val transfer = active
        active = null
        transfer?.cancel()
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == handler.looper) action() else handler.post { action() }
    }

    private fun send(
        context: Context, target: WatchTarget, onProgress: (Int) -> Unit, onDone: (Result<String>) -> Unit,
        encode: (Int) -> List<ByteArray>,
    ) = onMain {
        stopScanning()
        if (active != null) {
            handler.post { onDone(Result.failure(IllegalStateException("蓝牙传输正在进行"))) }
            return@onMain
        }
        val transfer = Transfer(context.applicationContext, target, encode, onProgress, onDone)
        active = transfer
        handler.post { if (active === transfer) transfer.start() }
    }

    private inner class Transfer(
        private val context: Context,
        private val target: WatchTarget,
        private val encode: (Int) -> List<ByteArray>,
        private val onProgress: (Int) -> Unit,
        private val onDone: (Result<String>) -> Unit,
    ) {
        private var cancelAttempt: (() -> Unit)? = null

        fun start() = startAttempt(useBle = target.fromBleScan || !target.bonded, allowFallback = target.bonded)

        private fun startAttempt(useBle: Boolean, allowFallback: Boolean) {
            val finished: (Result<String>) -> Unit = { result ->
                if (active === this) {
                    cancel()
                    if (result.isFailure && allowFallback) {
                        onProgress(0)
                        if (active === this) startAttempt(useBle = !useBle, allowFallback = false)
                    } else {
                        active = null
                        onDone(result)
                    }
                }
            }
            if (useBle) {
                val attempt = GattAttempt(encode, onProgress, finished)
                cancelAttempt = attempt::close
                attempt.connect(context, target.device)
            } else {
                val attempt = ClassicAttempt(target.device, encode, onProgress, finished)
                cancelAttempt = attempt::close
                attempt.start()
            }
        }

        fun cancel() {
            val cancel = cancelAttempt
            cancelAttempt = null
            cancel?.invoke()
        }
    }

    private inner class ClassicAttempt(
        private val device: BluetoothDevice,
        private val encode: (Int) -> List<ByteArray>,
        private val onProgress: (Int) -> Unit,
        private val onDone: (Result<String>) -> Unit,
    ) {
        private val lock = Any()
        @Volatile private var closed = false
        private var socket: BluetoothSocket? = null
        private val timeout = Runnable {
            onDone(Result.failure(IllegalStateException("手表连接或传输超时")))
        }

        fun start() {
            armTimeout()
            thread(isDaemon = true, name = "OWC RFCOMM transfer") {
                val result = runCatching {
                    val connection = device.createRfcommSocketToServiceRecord(serviceId)
                    try {
                        synchronized(lock) {
                            if (closed) return@thread
                            socket = connection
                        }
                        connection.connect()
                        exchange(connection)
                    } finally {
                        synchronized(lock) { socket = null }
                        runCatching { connection.close() }
                    }
                }
                handler.post { if (!closed) onDone(result) }
            }
        }

        private fun exchange(connection: BluetoothSocket): String {
            val input = DataInputStream(connection.inputStream)
            val output = DataOutputStream(connection.outputStream)
            val frames = encode(180)
            frames.forEachIndexed { index, frame ->
                output.writeShort(frame.size)
                output.write(frame)
                output.flush()
                if (frame[0] == BleProtocol.BEGIN) {
                    check(readReply(input) == "READY") { "手表未确认开始接收" }
                }
                handler.post {
                    if (!closed) {
                        armTimeout()
                        onProgress((index + 1) * 100 / frames.size)
                    }
                }
            }
            return readReply(input).also { check(it != "READY") { "手表未确认接收完成" } }
        }

        private fun readReply(input: DataInputStream): String {
            val message = input.readUTF()
            if (message.startsWith(BleProtocol.ERR_PREFIX)) {
                error(message.removePrefix(BleProtocol.ERR_PREFIX))
            }
            check(message.startsWith(BleProtocol.OK_PREFIX)) { "手表返回了无效响应" }
            return message.removePrefix(BleProtocol.OK_PREFIX)
        }

        private fun armTimeout() {
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, 12_000)
        }

        fun close() {
            handler.removeCallbacks(timeout)
            synchronized(lock) {
                closed = true
                runCatching { socket?.close() }
            }
        }
    }

    private enum class Phase { CONNECT, MTU, DISCOVER, SUBSCRIBE, WRITE, READY, REPLY }

    private inner class GattAttempt(
        private val encode: (Int) -> List<ByteArray>,
        private val onProgress: (Int) -> Unit,
        private val onDone: (Result<String>) -> Unit,
    ) : BluetoothGattCallback() {
        private var gatt: BluetoothGatt? = null
        private var writer: BluetoothGattCharacteristic? = null
        private var phase = Phase.CONNECT
        private var mtu = 23
        private var frames = emptyList<ByteArray>()
        private var index = 0
        private var ready = false
        private var reply: String? = null
        private val timeout = Runnable { fail("手表连接或传输超时") }
        private val mtuFallback = Runnable { onFallback(Phase.MTU, ::discover) }
        private val readyFallback = Runnable { onFallback(Phase.READY, ::writeNext) }

        private fun onFallback(expected: Phase, action: () -> Unit) {
            gatt?.let { connection -> onMain(connection) { if (phase == expected) action() } }
        }

        fun connect(context: Context, device: BluetoothDevice) {
            try {
                gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
                check(gatt != null) { "无法连接手表" }
                armTimeout()
            } catch (error: Exception) {
                fail(error.message ?: "无法连接手表")
            }
        }

        private fun armTimeout() {
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, 12_000)
        }

        private fun onMain(source: BluetoothGatt, action: () -> Unit) {
            handler.post {
                if (gatt !== source) return@post
                try {
                    action()
                } catch (error: Exception) {
                    fail(error.message ?: "蓝牙传输失败")
                }
            }
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) = onMain(gatt) {
            check(status == BluetoothGatt.GATT_SUCCESS && newState != BluetoothProfile.STATE_DISCONNECTED) {
                "手表连接已断开（$status）"
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && phase == Phase.CONNECT) {
                runCatching { gatt.javaClass.getMethod("refresh").invoke(gatt) }
                phase = Phase.MTU
                armTimeout()
                if (gatt.requestMtu(247)) handler.postDelayed(mtuFallback, 2500) else discover()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = onMain(gatt) {
            if (phase != Phase.MTU) return@onMain
            if (status == BluetoothGatt.GATT_SUCCESS) this.mtu = mtu
            discover()
        }

        private fun discover() {
            handler.removeCallbacks(mtuFallback)
            phase = Phase.DISCOVER
            armTimeout()
            if (gatt?.discoverServices() != true) fail("无法发现手表服务")
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = onMain(gatt) {
            if (phase != Phase.DISCOVER) return@onMain
            check(status == BluetoothGatt.GATT_SUCCESS) { "查找手表服务失败（$status）" }
            val service = checkNotNull(gatt.getService(serviceId)) { "手表未开放课表服务" }
            writer = checkNotNull(service.getCharacteristic(UUID.fromString(BleProtocol.CHAR_WRITE_UUID))) {
                "手表缺少课表写入服务"
            }
            val notify = checkNotNull(service.getCharacteristic(UUID.fromString(BleProtocol.CHAR_NOTIFY_UUID))) {
                "手表缺少接收确认服务"
            }
            val descriptor = checkNotNull(notify.getDescriptor(UUID.fromString(BleProtocol.CCCD_UUID))) {
                "手表缺少通知描述符"
            }
            check(gatt.setCharacteristicNotification(notify, true)) { "无法启用手表通知" }
            phase = Phase.SUBSCRIBE
            armTimeout()
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = value
                gatt.writeDescriptor(descriptor)
            }
            check(started) { "无法订阅手表确认" }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            onMain(gatt) {
                if (phase != Phase.SUBSCRIBE) return@onMain
                check(status == BluetoothGatt.GATT_SUCCESS) { "订阅手表确认失败（$status）" }
                frames = encode((mtu - 6).coerceIn(17, 180))
                writeNext()
            }

        private fun writeNext() {
            handler.removeCallbacks(readyFallback)
            val connection = gatt ?: return
            val characteristic = writer ?: return
            val value = frames[index]
            phase = Phase.WRITE
            armTimeout()
            val writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val started = if (Build.VERSION.SDK_INT >= 33) {
                connection.writeCharacteristic(characteristic, value, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = writeType
                characteristic.value = value
                connection.writeCharacteristic(characteristic)
            }
            if (!started) fail("无法写入课表数据")
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int,
        ) = onMain(gatt) {
            if (phase != Phase.WRITE || characteristic.uuid != writer?.uuid) return@onMain
            check(status == BluetoothGatt.GATT_SUCCESS) { "手表写入失败（$status）" }
            val packet = frames[index++][0]
            onProgress(index * 100 / frames.size)
            if (this.gatt !== gatt) return@onMain
            when {
                index == frames.size -> {
                    phase = Phase.REPLY
                    armTimeout()
                    reply?.let { finish(Result.success(it)) }
                }
                packet == BleProtocol.BEGIN && !ready -> {
                    phase = Phase.READY
                    handler.postDelayed(readyFallback, 1500)
                }
                else -> writeNext()
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            receive(gatt, characteristic.uuid, characteristic.value?.toString(Charsets.UTF_8).orEmpty())
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray,
        ) = receive(gatt, characteristic.uuid, value.toString(Charsets.UTF_8))

        private fun receive(gatt: BluetoothGatt, uuid: UUID, message: String) = onMain(gatt) {
            if (uuid.toString() != BleProtocol.CHAR_NOTIFY_UUID) return@onMain
            when {
                message == "${BleProtocol.OK_PREFIX}READY" -> {
                    ready = true
                    if (phase == Phase.READY) writeNext()
                }
                message.startsWith(BleProtocol.ERR_PREFIX) -> fail(message.removePrefix(BleProtocol.ERR_PREFIX))
                message.startsWith(BleProtocol.OK_PREFIX) &&
                    (phase == Phase.REPLY || phase == Phase.WRITE && index == frames.lastIndex) -> {
                    reply = message.removePrefix(BleProtocol.OK_PREFIX)
                    if (phase == Phase.REPLY) finish(Result.success(checkNotNull(reply)))
                }
            }
        }

        private fun fail(message: String) = finish(Result.failure(IllegalStateException(message)))

        private fun finish(result: Result<String>) = onDone(result)

        fun close() {
            handler.removeCallbacks(timeout)
            handler.removeCallbacks(mtuFallback)
            handler.removeCallbacks(readyFallback)
            gatt?.let { connection ->
                runCatching { connection.disconnect() }
                runCatching { connection.close() }
            }
            gatt = null
        }
    }
}
