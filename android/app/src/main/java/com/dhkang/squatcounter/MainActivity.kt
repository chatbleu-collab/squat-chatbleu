package com.dhkang.squatcounter

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.dhkang.squatcounter.core.*
import com.dhkang.squatcounter.core.State

class Controller(private val activity: MainActivity) : Effects {
    private val store = Store(activity)
    private val sound = Sound()
    private val detector = Detector()
    private val motion = Motion(activity, ::onMotion)

    var state by mutableStateOf(store.load()); private set
    var history by mutableStateOf(store.history()); private set
    var sensorPhase by mutableStateOf(Detector.Phase.REST); private set
    var debugText by mutableStateOf(""); private set
    var update by mutableStateOf<Update?>(null)
    var updating by mutableStateOf(false); private set
    var updateMessage by mutableStateOf<String?>(null); private set
    var reblock by mutableStateOf(Updater.reblockDue(activity)); private set
    val version = Updater.currentVersion(activity)

    // 화면 상태는 session이 바뀔 때마다 따라간다
    val session = Session(state, this, System::currentTimeMillis, ::onChange)

    private fun onChange(s: State) {
        val before = state
        state = s
        if (!s.running) {
            motion.stop()
            sensorPhase = Detector.Phase.REST
        }
        if (s.running != before.running) {
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (s.running) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
        }
        if (s.copy(elapsedMs = 0, notice = null) != before.copy(elapsedMs = 0, notice = null)) store.save(s)
    }

    private var lastDebug = 0L

    private fun onMotion(acc: DoubleArray, lin: DoubleArray?, t: Double) {
        detector.motion(acc, lin, t)
        val c = state.config
        if (state.running &&
            detector.process(SystemClock.elapsedRealtime(), c.exercise, c.sensitivity, c.cooldown)
        ) session.increment()
        if (motion.on) sensorPhase = detector.phase
        if (c.debug && SystemClock.elapsedRealtime() - lastDebug > 200) {
            lastDebug = SystemClock.elapsedRealtime()
            val l = detector.linear
            debugText = "acc  x %.2f  y %.2f  z %.2f\n하강 %.2f | %.1fcm | %s\nphase %s".format(
                l[0], l[1], l[2], detector.down, detector.disp * 100,
                if (detector.faceForward) "정면(상하만)" else "눕힘", detector.phase.name,
            )
        }
    }

    fun toggleStart() {
        if (state.running) session.pause()
        else if (motion.supported) {
            if (session.start()) {
                detector.start()
                motion.start()
            }
        }
    }

    val sensorSupported get() = motion.supported

    fun clearHistory() {
        store.writeHistory(emptyList())
        history = emptyList()
    }

    fun checkUpdate(manual: Boolean) {
        if (manual) updateMessage = "확인 중…"
        Updater.check(activity, force = manual) { found, ok ->
            update = found
            if (manual) updateMessage = when {
                !ok -> "확인하지 못했습니다. 인터넷을 확인해 주세요."
                found == null -> "최신 버전입니다."
                else -> null
            }
        }
    }

    fun installUpdate() {
        if (update == null) return
        if (!Updater.canInstall(activity)) {
            Updater.openInstallSetting(activity)
            return
        }
        updating = true
        session.pause()
        Updater.install(activity) { updating = false }
    }

    fun openBlocker() = Updater.openBlocker(activity)

    fun closeReblock(open: Boolean) {
        if (open) Updater.openBlocker(activity)
        Updater.clearReblock(activity)
        reblock = false
    }

    override fun beep() = sound.beep()
    override fun success() = sound.success()
    override fun vibrate(vararg pattern: Long) = vibrate(activity, pattern)
    override fun saveRecord(record: Record) {
        store.addRecord(record)
        history = store.history()
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var controller: Controller

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bar = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
        controller = Controller(this)
        setContent { App(controller) }
    }

    // 앱을 켜거나 다시 볼 때 새 버전 확인 (1분 안 반복은 건너뜀)
    override fun onResume() {
        super.onResume()
        controller.checkUpdate(manual = false)
    }

    // 화면을 벗어나면 센서를 끈다
    override fun onStop() {
        super.onStop()
        controller.session.pause()
    }
}
