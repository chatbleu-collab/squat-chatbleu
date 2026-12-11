package com.dhkang.squatcounter.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 하강 감지 (웹앱 onDeviceMotion + processCountLogic 그대로).
 * 계수가 표본 단위라서 센서는 웹과 같은 약 60Hz로 받아야 한다.
 */
class Detector {
    enum class Phase { REST, DESCENDING }

    var phase = Phase.REST; private set
    var down = 0.0; private set
    var disp = 0.0; private set
    var faceForward = true; private set
    var lastCountMs = 0L; private set
    var linear = DoubleArray(3); private set

    private var gx = 0.0
    private var gy = 0.0
    private var gz = 0.0
    private var vel = 0.0
    private var lat = 0.0
    private var lastT = 0.0
    private var enteredAt = 0L
    private var counted = false

    fun start() {
        phase = Phase.REST
        lastCountMs = 0
        vel = 0.0; disp = 0.0; lastT = 0.0
    }

    /** @param acc 중력 포함 가속도, @param lin 중력 뺀 가속도(없으면 null), @param t 초 */
    fun motion(acc: DoubleArray, lin: DoubleArray?, t: Double) {
        gx = gx * 0.95 + acc[0] * 0.05
        gy = gy * 0.95 + acc[1] * 0.05
        gz = gz * 0.95 + acc[2] * 0.05
        val l = lin ?: doubleArrayOf(acc[0] - gx, acc[1] - gy, acc[2] - gz)
        linear = l
        val g = sqrt(gx * gx + gy * gy + gz * gz)
        val comp = if (g > 0.1) (l[0] * gx + l[1] * gy + l[2] * gz) / g else 0.0
        down = down * 0.7 + comp * 0.3
        val total = sqrt(l[0] * l[0] + l[1] * l[1] + l[2] * l[2])
        lat = sqrt(max(0.0, total * total - comp * comp))
        faceForward = g > 0.1 && abs(gz) / g < 0.5

        var dt = if (lastT != 0.0) t - lastT else 0.0
        lastT = t
        if (dt < 0 || dt > 0.2) dt = 0.0
        if (abs(down) < 0.4 && phase == Phase.REST) {
            vel = 0.0; disp = 0.0
        } else if (dt != 0.0) {
            vel += down * dt
            disp += vel * dt
            if (abs(disp) > 1.5) { vel = 0.0; disp = 0.0 }
        }
    }

    /** 한 번 세어야 하면 true */
    fun process(nowMs: Long, exercise: Exercise, sensitivity: Int, cooldown: Int): Boolean {
        val threshold = exercise.baseThreshold * (11 - sensitivity) / 6.0
        if (faceForward && lat > abs(down) * 1.5) {
            phase = Phase.REST
            vel = 0.0; disp = 0.0
            return false
        }
        if (phase == Phase.REST) {
            if (down > threshold) {
                phase = Phase.DESCENDING
                enteredAt = nowMs
                counted = false
            }
            return false
        }
        var count = false
        if (!counted && nowMs - enteredAt >= 80) {
            if (abs(disp) >= 0.10) {
                if (nowMs - lastCountMs >= cooldown) {
                    count = true
                    lastCountMs = nowMs
                }
                counted = true
            } else if (down <= threshold * 0.7) {
                phase = Phase.REST
                return false
            }
        }
        if (down < threshold * 0.3) phase = Phase.REST
        return count
    }
}
