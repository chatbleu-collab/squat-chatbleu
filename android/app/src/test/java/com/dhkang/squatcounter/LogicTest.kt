package com.dhkang.squatcounter

import com.dhkang.squatcounter.core.*
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private val records = mutableListOf<Record>()
    private var time = 1000L
    private fun session() = Session(State(), object : Effects {
        override fun beep() {}
        override fun success() {}
        override fun vibrate(vararg pattern: Long) {}
        override fun saveRecord(record: Record) { records.add(record) }
    }, { time })

    @Test fun touchCompletesSetAndMovesOn() {
        val s = session()
        repeat(15) { s.touch() }
        assertEquals(1, s.state.index)
        assertEquals(Status.PAUSED, s.state.status)
        assertEquals(15, records.single().count)
    }

    @Test fun lungeNeedsBothSides() {
        val s = session()
        s.setConfig(Config(exercise = Exercise.LUNGE))
        repeat(15) { s.touch() }
        assertEquals(Side.R, s.state.side)
        assertTrue(records.isEmpty())
        repeat(15) { s.touch() }
        assertEquals(30, records.single().count)
        assertEquals(Side.L, s.state.side)
    }

    @Test fun targetsAreProgressive() {
        val s = session()
        s.setTarget(0, 10)
        assertEquals(listOf(10, 11, 12, 13, 14, 15), s.state.sets.map { it.target })
    }

    @Test fun minusAndToggleAndReset() {
        val s = session()
        s.touch(); s.touch(); s.minusOne()
        assertEquals(1, s.state.currentCount)
        s.pause()
        s.toggleActive(0)
        assertTrue(s.state.sets[0].active)
        s.toggleActive(5)
        assertFalse(s.state.sets[5].active)
        s.resetAll()
        assertEquals(State(), s.state)
    }

    @Test fun stillPhoneDoesNotCount() {
        val d = Detector()
        var n = 0
        for (i in 0 until 600) {
            d.motion(doubleArrayOf(0.0, 9.8, 0.0), doubleArrayOf(0.0, 0.0, 0.0), 1 + i / 60.0)
            if (d.process(1000L + i * 16, Exercise.SQUAT, 5, 500)) n++
        }
        assertEquals(0, n)
    }

    @Test fun bigVerticalMoveCountsOnce() {
        val d = Detector()
        var n = 0
        for (i in 0 until 200) {
            val a = if (i in 100..130) 8.0 else 0.0
            d.motion(doubleArrayOf(0.0, 9.8 + a, 0.0), doubleArrayOf(0.0, a, 0.0), 1 + i / 60.0)
            if (d.process(1000L + i * 16, Exercise.SQUAT, 5, 500)) n++
        }
        assertEquals(1, n)
    }

    @Test fun versionCompare() {
        assertTrue(Updater.isNewer("1.0.1", "1.0.0"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.9"))
        assertFalse(Updater.isNewer("1.0.0", "1.0.0"))
    }
}
