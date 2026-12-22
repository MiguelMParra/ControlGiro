package com.stormvr.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Orientacao do celular-controle. Prioriza o rotation vector real. Quando ele nao existe,
 * estima inclinacao com acelerometro e, se disponivel, rumo com magnetometro.
 * IMPORTANTE: este modo alternativo nao substitui um giroscopio. Aceleracao linear
 * contamina a estimativa durante movimentos rapidos e sem magnetometro nao ha yaw absoluto.
 */
class PhoneOrientation(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotation: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accel: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnet: Sensor? = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val r = FloatArray(9)
    private val orientation = FloatArray(3)
    private val gravity = FloatArray(3)
    private val magnetic = FloatArray(3)
    private var haveGravity = false
    private var haveMagnetic = false
    private var psi0 = 0f
    private var haveRef = false
    private var usingFallback = false
    @Volatile private var recenterReq = false
    // Modo experimental sem giroscopio: inclinacao lateral vira velocidade de yaw.
    private var tiltRef = 0f
    private var tiltHaveRef = false
    private var lastAccelTime = 0L
    private var integratedYaw = 0f

    @Volatile var yaw = 0f
        private set
    @Volatile var pitch = 0f
        private set
    @Volatile var roll = 0f
        private set
    @Volatile var hasData = false
        private set
    @Volatile var psiRaw = 0f
        private set
    @Volatile var psiRef = 0f
        private set
    @Volatile var fHoriz = 0f
        private set

    fun available(): Boolean = rotation != null || accel != null

    fun start(): Boolean {
        stop()
        val rot = rotation
        if (rot != null) {
            usingFallback = false
            return sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_FASTEST)
        }
        val a = accel ?: return false
        usingFallback = true
        haveGravity = false
        haveMagnetic = false
        tiltHaveRef = false
        integratedYaw = 0f
        lastAccelTime = 0L
        val aOk = sm.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME)
        if (magnet != null) sm.registerListener(this, magnet, SensorManager.SENSOR_DELAY_GAME)
        return aOk
    }

    fun stop() { sm.unregisterListener(this) }
    fun recenter() { recenterReq = true }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        if (!usingFallback) {
            if (e.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR && e.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            SensorManager.getRotationMatrixFromVector(r, e.values)
            updateFromMatrix()
            return
        }

        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> lowPass(e.values, gravity).also { haveGravity = true }
            Sensor.TYPE_MAGNETIC_FIELD -> lowPass(e.values, magnetic).also { haveMagnetic = true }
            else -> return
        }
        if (!haveGravity) return

        if (haveMagnetic && SensorManager.getRotationMatrix(r, null, gravity, magnetic)) {
            SensorManager.getOrientation(r, orientation)
            // A bussola pode fornecer rumo, mas e sensivel a interferencia magnetica.
            val psi = Math.toDegrees(orientation[0].toDouble()).toFloat()
            setYaw(psi)
            pitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
            roll = Math.toDegrees(orientation[2].toDouble()).toFloat()
            val fx = r[1]; val fy = r[4]
            fHoriz = sqrt(fx * fx + fy * fy)
        } else {
            // Sem magnetometro: inclinacao pela gravidade; yaw nao pode ser medido.
            val gx = gravity[0]; val gy = gravity[1]; val gz = gravity[2]
            pitch = Math.toDegrees(atan2((-gx).toDouble(), sqrt((gy * gy + gz * gz).toDouble())).toDouble()).toFloat()
            roll = Math.toDegrees(atan2(gy.toDouble(), gz.toDouble()).toDouble()).toFloat()
            // A inclinacao no eixo X controla a velocidade horizontal.
            // Nao mede rotacao real em torno da gravidade.
            if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                val now = e.timestamp
                if (!tiltHaveRef || recenterReq) {
                    tiltRef = pitch
                    tiltHaveRef = true
                    integratedYaw = 0f
                    lastAccelTime = now
                    recenterReq = false
                }
                val dt = ((now - lastAccelTime) * 1e-9).coerceIn(0.0, 0.05)
                lastAccelTime = now
                val delta = pitch - tiltRef
                val deadZone = 5f
                val effective = when {
                    delta > deadZone -> delta - deadZone
                    delta < -deadZone -> delta + deadZone
                    else -> 0f
                }
                val speed = (effective * 2f).coerceIn(-90f, 90f)
                integratedYaw += (speed * dt).toFloat()
                while (integratedYaw > 180f) integratedYaw -= 360f
                while (integratedYaw < -180f) integratedYaw += 360f
                yaw = integratedYaw
                psiRaw = pitch
                psiRef = tiltRef
            }
            fHoriz = sqrt(gy * gy + gz * gz) / (sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1e-6f))
        }
        hasData = true
    }

    private fun lowPass(input: FloatArray, output: FloatArray) {
        // Suavizacao moderada do sinal dos sensores de baixa frequencia.
        val alpha = if (output[0] == 0f && output[1] == 0f && output[2] == 0f) 1f else 0.18f
        for (i in 0..2) output[i] += alpha * (input[i] - output[i])
    }

    private fun updateFromMatrix() {
        val fx = r[1]; val fy = r[4]; val fz = r[7]
        val psi = Math.toDegrees(atan2(fy.toDouble(), fx.toDouble())).toFloat()
        setYaw(psi)
        pitch = Math.toDegrees(kotlin.math.asin(fz.coerceIn(-1f, 1f).toDouble())).toFloat()
        val len = sqrt(fx * fx + fy * fy)
        fHoriz = len
        roll = if (len > 1e-3f) {
            val r0x = fy / len; val r0y = -fx / len
            Math.toDegrees(atan2(r[6].toDouble(), (r[0] * r0x + r[3] * r0y).toDouble())).toFloat()
        } else 0f
        hasData = true
    }

    private fun setYaw(psi: Float) {
        if (!haveRef || recenterReq) { psi0 = psi; haveRef = true; recenterReq = false }
        psiRaw = psi
        psiRef = psi0
        var y = psi - psi0
        while (y > 180f) y -= 360f
        while (y < -180f) y += 360f
        yaw = y
    }
}
