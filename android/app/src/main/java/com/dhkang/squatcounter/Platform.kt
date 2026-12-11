// 안드로이드 전용: 저장, 소리, 진동, 센서
package com.dhkang.squatcounter

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import com.dhkang.squatcounter.core.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("squat", Context.MODE_PRIVATE)

    fun load(): State = runCatching {
        val c = JSONObject(prefs.getString("config", "{}")!!)
        val d = Config()
        val config = Config(
            Exercise.of(c.optString("exercise")), c.optInt("sensitivity", d.sensitivity),
            c.optInt("cooldown", d.cooldown), c.optBoolean("sound", d.sound),
            c.optBoolean("vibrate", d.vibrate), c.optBoolean("debug", d.debug),
        )
        val w = JSONObject(prefs.getString("work", "{}")!!)
        val arr = w.optJSONArray("sets")
        val sets = defaultSets().mapIndexed { i, base ->
            val o = arr?.optJSONObject(i) ?: return@mapIndexed base
            SetItem(
                base.no, o.optInt("target", base.target), o.optInt("count"), o.optBoolean("completed"),
                o.optBoolean("active", true), o.optLong("duration"),
                Part(o.optInt("lc"), o.optBoolean("ld")), Part(o.optInt("rc"), o.optBoolean("rd")),
            )
        }
        State(
            config = config, sets = sets, index = w.optInt("index").coerceIn(0, 5),
            side = if (w.optString("side") == "R") Side.R else Side.L,
        )
    }.getOrDefault(State())

    fun save(s: State) {
        val c = s.config
        val config = JSONObject().put("exercise", c.exercise.key).put("sensitivity", c.sensitivity)
            .put("cooldown", c.cooldown).put("sound", c.sound).put("vibrate", c.vibrate).put("debug", c.debug)
        val sets = JSONArray()
        s.sets.forEach {
            sets.put(
                JSONObject().put("target", it.target).put("count", it.count).put("completed", it.completed)
                    .put("active", it.active).put("duration", it.durationMs)
                    .put("lc", it.left.count).put("ld", it.left.completed)
                    .put("rc", it.right.count).put("rd", it.right.completed)
            )
        }
        val work = JSONObject().put("sets", sets).put("index", s.index).put("side", s.side.name)
        prefs.edit().putString("config", config.toString()).putString("work", work.toString()).apply()
    }

    fun history(): List<Record> = runCatching {
        val a = JSONArray(prefs.getString("history", "[]"))
        List(a.length()) {
            val o = a.getJSONObject(it)
            Record(
                o.getLong("date"), o.getString("exercise"), o.getInt("setNo"), o.getInt("target"),
                o.getInt("count"), o.getLong("duration"), o.getBoolean("completed"),
            )
        }
    }.getOrDefault(emptyList())

    /** 최신순, 최대 200건 */
    fun addRecord(r: Record) = writeHistory((listOf(r) + history()).take(200))

    fun writeHistory(list: List<Record>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject().put("date", it.dateMs).put("exercise", it.exercise).put("setNo", it.setNo)
                    .put("target", it.target).put("count", it.count).put("duration", it.durationMs)
                    .put("completed", it.completed)
            )
        }
        prefs.edit().putString("history", a.toString()).apply()
    }
}

/** 웹앱과 같은 사인파 알림음 */
class Sound {
    private val rate = 44100
    private val handler = Handler(Looper.getMainLooper())

    fun beep() = play(listOf(880.0), 0.15, 0.15)
    fun success() = play(listOf(523.25, 659.25, 783.99), 0.15, 0.2)

    private fun play(freqs: List<Double>, step: Double, length: Double) {
        val total = ((step * (freqs.size - 1) + length) * rate).toInt()
        val mix = DoubleArray(total)
        freqs.forEachIndexed { n, f ->
            val start = (n * step * rate).toInt()
            val len = (length * rate).toInt()
            for (i in 0 until len) {
                if (start + i >= total) break
                val gain = 0.3 * (0.001 / 0.3).pow(i.toDouble() / len)
                mix[start + i] += sin(2 * PI * f * i / rate) * gain
            }
        }
        val pcm = ShortArray(total) { (mix[it].coerceIn(-1.0, 1.0) * 32767).toInt().toShort() }
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(total * 2)
                .build()
            track.write(pcm, 0, total)
            track.play()
            handler.postDelayed({ track.release() }, total * 1000L / rate + 200)
        }
    }
}

@Suppress("DEPRECATION")
fun vibrate(context: Context, pattern: LongArray) {
    val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    val effect = if (pattern.size == 1) VibrationEffect.createOneShot(pattern[0], VibrationEffect.DEFAULT_AMPLITUDE)
    else VibrationEffect.createWaveform(longArrayOf(0) + pattern, -1)
    v.vibrate(effect)
}

/** 운동 중일 때만 켠다 (배터리) */
class Motion(
    context: Context,
    private val onMotion: (acc: DoubleArray, lin: DoubleArray?, t: Double) -> Unit,
) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accel = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val linear = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private var lastLinear: DoubleArray? = null
    var on = false; private set
    val supported get() = accel != null

    fun start() {
        if (on || accel == null) return
        lastLinear = null
        linear?.let { manager.registerListener(this, it, PERIOD_US) }
        manager.registerListener(this, accel, PERIOD_US)
        on = true
    }

    fun stop() {
        if (!on) return
        manager.unregisterListener(this)
        on = false
    }

    override fun onSensorChanged(e: SensorEvent) {
        val v = doubleArrayOf(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
        if (e.sensor.type == Sensor.TYPE_LINEAR_ACCELERATION) lastLinear = v
        else onMotion(v, lastLinear, e.timestamp / 1e9)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val PERIOD_US = 16_667
    }
}
