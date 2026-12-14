package io.github.lengsukq.opaldesk.gamepad

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.input.InputManager
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.pushGamepadGyroAsync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** Reads connected controller gyroscopes and forwards accumulated deltas to the daemon. */
object GamepadGyroBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dx = AtomicLong()
    private val dy = AtomicLong()
    private var started = false

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
            dx.addAndGet((event.values[0] * 1_000_000f).toLong())
            dy.addAndGet((event.values[1] * 1_000_000f).toLong())
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun ensureStarted(ctx: Context) {
        if (started) return
        started = true
        val manager = ctx.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
        for (id in manager.inputDeviceIds) {
            val device = manager.getInputDevice(id) ?: continue
            val sensorManager = runCatching {
                device.javaClass.getMethod("getSensorManager").invoke(device) as? SensorManager
            }.getOrNull() ?: continue
            val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: continue
            sensorManager.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
        }
        scope.launch {
            while (true) {
                delay(16L)
                val x = dx.getAndSet(0) / 1_000_000f
                val y = dy.getAndSet(0) / 1_000_000f
                if (x != 0f || y != 0f) BridgeClient.pushGamepadGyroAsync(x, y)
            }
        }
    }
}
