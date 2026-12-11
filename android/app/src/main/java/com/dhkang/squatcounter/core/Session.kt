package com.dhkang.squatcounter.core

/** 소리·진동·저장처럼 기기마다 다른 일 */
interface Effects {
    fun beep()
    fun success()
    /** 진동·쉼 길이를 번갈아 (ms) */
    fun vibrate(vararg pattern: Long)
    fun saveRecord(record: Record)
}

class Session(
    initial: State,
    private val effects: Effects,
    private val now: () -> Long,
    private val onChange: (State) -> Unit = {},
) {
    var state: State = initial
        private set
    private var startTime = 0L

    private fun update(s: State) {
        state = s
        onChange(s)
    }

    private fun notice(msg: String?) = update(state.copy(notice = msg))

    private fun replaceSet(i: Int, set: SetItem) =
        update(state.copy(sets = state.sets.toMutableList().also { it[i] = set }))

    fun nextActive(from: Int): Int {
        val order = (from + 1 until state.sets.size) + (0..from)
        return order.firstOrNull { state.sets[it].active && !state.sets[it].completed } ?: -1
    }

    /** 현재 세트를 못 하면 다음 세트로 옮긴다. 할 세트가 없으면 false */
    private fun ensureRunnable(): Boolean {
        if (state.current.active && !state.current.completed) return true
        val next = nextActive(state.index)
        if (next == -1) {
            notice("진행 가능한 세트가 없습니다. 전체세트 초기화를 눌러주세요.")
            return false
        }
        update(state.copy(index = next))
        return true
    }

    private fun run() {
        startTime = now() - state.elapsedMs
        update(state.copy(status = Status.RUNNING, notice = null))
    }

    fun start(): Boolean {
        if (!ensureRunnable()) return false
        run()
        return true
    }

    fun pause() {
        if (!state.running) return
        tick()
        update(state.copy(status = Status.PAUSED))
    }

    fun tick() {
        if (state.running) update(state.copy(elapsedMs = now() - startTime))
    }

    /** 터치 탭: 첫 터치에 타이머가 시작되고, 터치마다 +1 */
    fun touch() {
        if (!ensureRunnable()) return
        if (!state.running) run()
        increment()
    }

    fun increment() {
        tick()
        val s = state
        val set = s.current
        val cfg = s.config
        val counted = if (s.lunge) {
            val p = set.part(s.side)
            set.with(s.side, p.copy(count = p.count + 1))
        } else set.copy(count = set.count + 1)
        replaceSet(s.index, counted.copy(durationMs = state.elapsedMs))
        if (cfg.sound) effects.beep()
        if (cfg.vibrate) effects.vibrate(80)

        val cur = state.current
        if (state.lunge) {
            val p = cur.part(state.side)
            if (p.count < cur.target || p.completed) return
            val done = cur.with(state.side, p.copy(completed = true))
            if (state.side == Side.L) {
                replaceSet(state.index, done)
                update(state.copy(side = Side.R, notice = "${cur.no}세트 (좌) 완료! (우) 진행 중입니다."))
                if (cfg.sound) effects.success()
                if (cfg.vibrate) effects.vibrate(100, 50, 100)
            } else {
                replaceSet(state.index, done.copy(completed = true))
                celebrate()
                finishSet()
            }
        } else if (cur.count >= cur.target && !cur.completed) {
            replaceSet(state.index, cur.copy(completed = true))
            celebrate()
            finishSet()
        }
    }

    private fun celebrate() {
        if (state.config.vibrate) effects.vibrate(100, 50, 100, 50, 200)
        if (state.config.sound) effects.success()
    }

    private fun record(set: SetItem, count: Int, completed: Boolean) = effects.saveRecord(
        Record(now(), state.config.exercise.label, set.no, set.target, count, set.durationMs, completed)
    )

    /** 목표 도달: 일시정지 → 기록 저장 → 다음 세트 */
    private fun finishSet() {
        pause()
        val set = state.current
        record(set, if (state.lunge) set.left.count + set.right.count else set.count, true)
        advance(set, "${set.no}세트 완료!")
    }

    private fun advance(done: SetItem, head: String) {
        if (state.lunge) update(state.copy(side = Side.L))
        val next = nextActive(state.index)
        if (next != -1) {
            update(
                state.copy(
                    index = next, elapsedMs = 0,
                    notice = "$head ${state.sets[next].no}세트로 이동했습니다. 시작 버튼을 눌러주세요."
                )
            )
        } else notice("모든 활성 세트를 완료했습니다! 전체세트 초기화로 새로 시작하세요.")
    }

    fun saveCurrentSet() {
        val set = state.current
        val count = if (state.lunge) set.left.count + set.right.count else set.count
        if (count == 0) return notice("카운트된 횟수가 없습니다. 먼저 운동을 진행해주세요.")
        pause()
        val cur = state.current
        val full = if (state.lunge) cur.left.count >= cur.target && cur.right.count >= cur.target
        else cur.count >= cur.target
        record(cur, count, full)
        replaceSet(state.index, cur.copy(completed = true))
        advance(cur, "${cur.no}세트 저장 완료.")
    }

    /** "횟수 초기화" 버튼: 웹앱과 같이 1회씩 줄인다 (잘못 센 것 보정) */
    fun minusOne() {
        val set = state.current
        val changed = if (state.lunge) {
            val n = maxOf(0, set.part(state.side).count - 1)
            val s = set.with(state.side, Part(n, n >= set.target))
            s.copy(completed = s.left.completed && s.right.completed)
        } else {
            val n = maxOf(0, set.count - 1)
            set.copy(count = n, completed = n >= set.target)
        }
        replaceSet(state.index, changed)
        notice(null)
    }

    fun select(i: Int, side: Side) {
        if (state.running) return notice("운동 중에는 다른 세트를 선택할 수 없습니다. 일시정지 후 선택하세요.")
        if (!state.sets[i].active) return notice("비활성 세트는 선택할 수 없습니다. 활성으로 변경한 후 선택해주세요.")
        update(state.copy(index = i, side = if (state.lunge) side else state.side, elapsedMs = 0, notice = null))
    }

    fun toggleActive(i: Int) {
        val set = state.sets[i]
        if (set.fixed) return
        if (state.running && i == state.index) return notice("진행 중인 세트는 비활성화할 수 없습니다.")
        replaceSet(i, set.copy(active = !set.active))
        if (!state.sets[i].active && i == state.index) {
            val next = nextActive(i)
            if (next != -1) update(state.copy(index = next))
        }
    }

    /** 1세트 목표를 정하면 2세트부터 1회씩 늘어난다 */
    fun setBaseTarget(base: Int) {
        if (base < 1) return
        update(state.copy(sets = state.sets.mapIndexed { i, s -> s.copy(target = minOf(999, base + i)) }))
    }

    fun setTarget(i: Int, target: Int) {
        if (target !in 1..999) return
        if (i == 0) setBaseTarget(target) else replaceSet(i, state.sets[i].copy(target = target))
    }

    fun setConfig(config: Config) {
        val side = if (config.exercise != state.config.exercise) Side.L else state.side
        update(state.copy(config = config, side = side))
    }

    fun resetAll() {
        update(State(config = state.config))
    }
}
