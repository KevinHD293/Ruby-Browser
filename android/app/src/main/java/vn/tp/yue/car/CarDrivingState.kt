package vn.tp.yue.car

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.support.car.Car
import android.support.car.CarConnectionCallback
import android.support.car.hardware.CarSensorEvent
import android.support.car.hardware.CarSensorManager
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Driving state as reported by Android Auto itself, via the legacy projection
 * SDK's CarSensorManager (SENSOR_TYPE_DRIVING_STATUS → DrivingStatusData).
 * This is the same signal AA uses for its own driver-distraction lock, so it is
 * authoritative on head units — no GPS heuristics. When no car connection
 * exists (plain phone use) the state stays "not driving".
 */
object CarDrivingState {
    private const val TAG = "CarDrivingState"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

    @Volatile private var car: Car? = null
    @Volatile private var sensors: CarSensorManager? = null
    @Volatile private var carThread: HandlerThread? = null
    @Volatile private var carHandler: Handler? = null
    @Volatile private var driving = false
    private var users = 0

    private val sensorListener = CarSensorManager.OnSensorChangedListener { _, event ->
        event?.let(::onEvent)
    }

    private val connectionCallback = object : CarConnectionCallback() {
        override fun onConnected(connectedCar: Car) {
            try {
                val manager = connectedCar.getCarManager(CarSensorManager::class.java) ?: return
                sensors = manager
                manager.getLatestSensorEvent(CarSensorManager.SENSOR_TYPE_DRIVING_STATUS)?.let(::onEvent)
                manager.addListener(
                    sensorListener,
                    CarSensorManager.SENSOR_TYPE_DRIVING_STATUS,
                    CarSensorManager.SENSOR_RATE_NORMAL
                )
            } catch (e: Exception) {
                Log.w(TAG, "driving status unavailable: ${e.javaClass.simpleName}")
            } catch (e: LinkageError) {
                Log.w(TAG, "driving status unavailable: ${e.javaClass.simpleName}")
            }
        }

        override fun onDisconnected(disconnectedCar: Car) {
            sensors = null
            update(false)
        }
    }

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
        listener(driving)
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    /** Call from the main thread while a car screen is visible. */
    fun acquire(context: Context) {
        users++
        if (car != null) return
        try {
            car = Car.createCar(context.applicationContext, connectionCallback, carHandler())?.also { it.connect() }
        } catch (e: Exception) {
            car = null
            Log.w(TAG, "car connect failed: ${e.javaClass.simpleName}")
        } catch (e: LinkageError) {
            car = null
            Log.w(TAG, "car connect failed: ${e.javaClass.simpleName}")
        }
    }

    fun release() {
        if (users > 0) users--
        if (users > 0) return
        val oldCar = car
        val oldSensors = sensors
        car = null
        sensors = null
        carHandler?.post {
            try { oldSensors?.removeListener(sensorListener) } catch (_: Exception) {}
            try { oldCar?.disconnect() } catch (_: Exception) {}
        }
        update(false)
    }

    private fun carHandler(): Handler {
        carThread?.takeIf { it.isAlive }?.let { return carHandler ?: Handler(it.looper) }
        val thread = HandlerThread("CarDrivingState").apply { start() }
        carThread = thread
        carHandler = Handler(thread.looper)
        return carHandler!!
    }

    private fun onEvent(event: CarSensorEvent) {
        if (event.sensorType != CarSensorManager.SENSOR_TYPE_DRIVING_STATUS) return
        val data = event.drivingStatusData ?: return
        Log.d(TAG, "drivingStatus: videoRestricted=${data.isVideoRestricted()} fullyRestricted=${data.isFullyRestricted()}")
        update(data.isVideoRestricted() || data.isFullyRestricted())
    }

    private fun update(moving: Boolean) {
        if (driving == moving) return
        driving = moving
        Log.d(TAG, "driving=$moving")
        mainHandler.post {
            listeners.forEach { runCatching { it(moving) } }
        }
    }
}
