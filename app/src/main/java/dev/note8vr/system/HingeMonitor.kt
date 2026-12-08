package dev.note8vr.system

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.util.Log

/**
 * Foldables (Galaxy Z Flip5): watches the hinge angle sensor (API 30+). In a
 * VR box the phone must be unfolded flat, otherwise the two screen halves are
 * tilted against the lenses and the stereo image is wrong.
 */
class HingeMonitor(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? =
        if (Build.VERSION.SDK_INT >= 30) sensorManager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) else null

    val isAvailable: Boolean get() = sensor != null

    /** Hinge angle in degrees (180 = flat), NaN until the first reading or without a sensor. */
    @Volatile var angleDeg = Float.NaN
        private set

    /** Flat enough for VR (with hysteresis); true when there is no hinge. */
    @Volatile var isFlat = true
        private set

    fun start() {
        sensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() {
        if (sensor != null) sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val a = event.values.firstOrNull() ?: return
        angleDeg = a
        val flat = if (isFlat) a >= NOT_FLAT_BELOW_DEG else a >= FLAT_FROM_DEG
        if (flat != isFlat) {
            isFlat = flat
            Log.i(TAG, if (flat) "unfolded flat (%.0f°)".format(a) else "not flat: hinge %.0f°, unfold the phone fully".format(a))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}

    companion object {
        private const val TAG = "note8vr.Hinge"
        private const val FLAT_FROM_DEG = 170f
        private const val NOT_FLAT_BELOW_DEG = 165f
    }
}
