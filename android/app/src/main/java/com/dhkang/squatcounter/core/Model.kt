// 안드로이드에 묶이지 않는 순수 Kotlin. 웹앱(app.js)의 규칙을 그대로 옮긴 것.
package com.dhkang.squatcounter.core

enum class Exercise(val key: String, val label: String, val baseThreshold: Double) {
    SQUAT("squat", "스쿼트", 4.0),
    LUNGE("lunge", "런지", 3.5),
    CALF("calfraise", "뒷꿈치 올리기", 2.0);

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: SQUAT
    }
}

enum class Side(val label: String) { L("좌"), R("우") }

enum class Status(val pill: String, val button: String) {
    IDLE("대기중", "시작"), RUNNING("운동중", "일시정지"), PAUSED("일시정지", "계속")
}

data class Config(
    val exercise: Exercise = Exercise.SQUAT,
    val sensitivity: Int = 5,
    val cooldown: Int = 500,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val debug: Boolean = false,
)

data class Part(val count: Int = 0, val completed: Boolean = false)

data class SetItem(
    val no: Int,
    val target: Int,
    val count: Int = 0,
    val completed: Boolean = false,
    val active: Boolean = true,
    val durationMs: Long = 0,
    val left: Part = Part(),
    val right: Part = Part(),
) {
    /** 1~3세트는 항상 활성, 4~6세트만 끌 수 있다. */
    val fixed: Boolean get() = no <= 3
    fun part(side: Side) = if (side == Side.L) left else right
    fun with(side: Side, p: Part) = if (side == Side.L) copy(left = p) else copy(right = p)
}

data class Record(
    val dateMs: Long,
    val exercise: String,
    val setNo: Int,
    val target: Int,
    val count: Int,
    val durationMs: Long,
    val completed: Boolean,
)

fun defaultSets(): List<SetItem> = (1..6).map { SetItem(no = it, target = 14 + it) }

data class State(
    val config: Config = Config(),
    val sets: List<SetItem> = defaultSets(),
    val index: Int = 0,
    val side: Side = Side.L,
    val status: Status = Status.IDLE,
    val elapsedMs: Long = 0,
    val notice: String? = null,
) {
    val lunge: Boolean get() = config.exercise == Exercise.LUNGE
    val running: Boolean get() = status == Status.RUNNING
    val current: SetItem get() = sets[index]
    val currentCount: Int get() = if (lunge) current.part(side).count else current.count
    val setLabel: String get() = if (lunge) "${current.no} (${side.label})" else "${current.no}"
    val totalTarget: Int get() = sets.filter { it.active }.sumOf { if (lunge) it.target * 2 else it.target }
    val doneCount: Int get() = sets.sumOf { if (lunge) it.left.count + it.right.count else it.count }
}
