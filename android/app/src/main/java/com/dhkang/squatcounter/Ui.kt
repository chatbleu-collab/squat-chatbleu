package com.dhkang.squatcounter

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dhkang.squatcounter.core.*
import com.dhkang.squatcounter.core.State
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.roundToInt

private val Bg = Color(0xFF0F1117)
private val Card = Color(0xFF1A1D27)
private val Raised = Color(0xFF232734)
private val Dim = Color(0xFF8A8F9C)
private val Accent = Color(0xFF00D4AA)
private val Danger = Color(0xFFFF4757)
private val Warn = Color(0xFFFFA502)
private val Line = Color(0xFF2D3142)

private enum class Tab(val icon: String, val label: String) {
    WORKOUT("💪", "운동"), TOUCH("👆", "터치"), HISTORY("📊", "기록"), SETTINGS("⚙️", "설정")
}

private fun clock(ms: Long) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
fun App(c: Controller) {
    var tab by remember { mutableStateOf(Tab.WORKOUT) }
    var confirmReset by remember { mutableStateOf(false) }
    val s = c.state
    val focus = LocalFocusManager.current

    LaunchedEffect(s.running) {
        while (s.running) {
            delay(200)
            c.session.tick()
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, onPrimary = Bg, background = Bg, surface = Card,
            onBackground = Color.White, onSurface = Color.White, surfaceVariant = Raised,
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                // 폴드를 펼쳐도 너무 넓어지지 않게
                Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
                    Header(s)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        val reset = { focus.clearFocus(); confirmReset = true }
                        when (tab) {
                            Tab.WORKOUT -> WorkoutScreen(c, reset)
                            Tab.TOUCH -> TouchScreen(c, reset)
                            Tab.HISTORY -> HistoryScreen(c)
                            Tab.SETTINGS -> SettingsScreen(c)
                        }
                    }
                    Row(Modifier.fillMaxWidth().background(Card)) {
                        Tab.entries.forEach {
                            Column(
                                Modifier.weight(1f).clickable { focus.clearFocus(); tab = it }.padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(it.icon, fontSize = 20.sp)
                                Text(it.label, fontSize = 11.sp, color = if (it == tab) Accent else Dim)
                            }
                        }
                    }
                }
            }
        }

        if (confirmReset) Confirm(
            "현재 운동 진행 상태와 모든 세트를 기본값으로 초기화합니다. 과거 기록은 유지됩니다. 진행할까요?",
            onDismiss = { confirmReset = false },
        ) { c.session.resetAll() }

        c.update?.let { u ->
            AlertDialog(
                onDismissRequest = { if (!c.updating) c.update = null },
                title = { Text("새 버전 ${u.version}") },
                text = {
                    Text(
                        if (c.updating) "설치를 준비하는 중입니다…"
                        else if (Updater.samsung) "운동 기록은 그대로 남습니다.\n\n① 자동 차단 끄기 → 뒤로\n② 설치\n③ 끝나고 자동 차단 다시 켜기\n\n처음 한 번은 '이 앱의 설치 허용'을 켠 뒤 ②를 다시 눌러 주세요."
                        else "운동 기록은 그대로 남습니다.\n처음 한 번은 '이 앱의 설치 허용'을 켠 뒤 다시 눌러 주세요."
                    )
                },
                confirmButton = {
                    Row {
                        if (Updater.samsung) TextButton({ c.openBlocker() }, enabled = !c.updating) { Text("① 차단 끄기") }
                        TextButton({ c.installUpdate() }, enabled = !c.updating) { Text(if (Updater.samsung) "② 설치" else "업데이트") }
                    }
                },
                dismissButton = { TextButton({ c.update = null }, enabled = !c.updating) { Text("나중에") } },
            )
        }

        if (c.reblock && c.update == null) AlertDialog(
            onDismissRequest = { c.closeReblock(false) },
            title = { Text("업데이트 완료") },
            text = { Text("③ 껐던 '보안 위험 자동 차단'을 다시 켜 주세요.") },
            confirmButton = { TextButton({ c.closeReblock(true) }) { Text("설정 열기") } },
            dismissButton = { TextButton({ c.closeReblock(false) }) { Text("닫기") } },
        )
    }
}

@Composable
private fun Confirm(message: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = { TextButton({ onOk(); onDismiss() }) { Text("확인") } },
        dismissButton = { TextButton(onDismiss) { Text("취소") } },
    )
}

@Composable
private fun Header(s: State) {
    Row(
        Modifier.fillMaxWidth().background(Card).padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(s.config.exercise.label, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        val bg = when (s.status) { Status.RUNNING -> Accent; Status.PAUSED -> Warn; else -> Raised }
        Text(
            s.status.pill, fontSize = 12.sp, color = if (s.status == Status.IDLE) Dim else Bg,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun Btn(
    text: String, color: Color, modifier: Modifier = Modifier, textColor: Color = Color.White,
    size: Int = 15, onClick: () -> Unit,
) {
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(10.dp)).background(color).clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = textColor, fontSize = size.sp, lineHeight = (size + 4).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
}

@Composable
private fun MinusButton(onClick: () -> Unit) {
    Text(
        "횟수\n초기화", fontSize = 11.sp, lineHeight = 15.sp, color = Dim, textAlign = TextAlign.Center,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Raised)
            .border(1.dp, Line, RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun Info(s: State) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf("세트" to s.setLabel, "목표" to "${s.current.target}", "시간" to clock(s.elapsedMs)).forEach { (k, v) ->
            Row {
                Text("$k ", fontSize = 12.sp, color = Dim)
                Text(v, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Notice(text: String?) {
    if (text != null) Text(
        text, fontSize = 13.sp, color = Warn,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(8.dp))
            .background(Warn.copy(alpha = 0.12f)).padding(10.dp),
    )
}

@Composable
private fun ColumnScope.WorkoutScreen(c: Controller, onReset: () -> Unit) {
    val s = c.state
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Exercise.entries.forEach {
            val on = it == s.config.exercise
            Btn(it.label, if (on) Accent else Raised, Modifier.weight(if (it == Exercise.CALF) 1.35f else 1f).height(38.dp), if (on) Bg else Dim, 12) {
                c.session.setConfig(s.config.copy(exercise = it))
            }
        }
    }
    Text("목표 회수 (전체 세트 적용)  ${s.sets[0].target}회", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
    Slider(
        value = s.sets[0].target.coerceIn(1, 100).toFloat(),
        onValueChange = { c.session.setBaseTarget(it.roundToInt()) },
        valueRange = 1f..100f, modifier = Modifier.height(28.dp),
    )
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val falling = c.sensorPhase == Detector.Phase.DESCENDING
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(if (falling) Accent else Raised)
                .border(2.dp, if (s.running) Accent else Line, CircleShape)
        )
        Text("${s.currentCount}", fontSize = 68.sp, lineHeight = 72.sp, fontWeight = FontWeight.Black, color = Accent)
        MinusButton { c.session.minusOne() }
    }
    Box(Modifier.align(Alignment.CenterHorizontally)) { Info(s) }
    Notice(if (!c.sensorSupported) "이 기기는 움직임 센서를 지원하지 않습니다." else s.notice)
    SetList(c, Modifier.weight(1f).padding(top = 8.dp))
    if (s.config.debug) Text(c.debugText, fontSize = 11.sp, color = Dim)
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Btn(s.status.button, if (s.running) Warn else Accent, Modifier.weight(1.6f), Bg, 17) { c.toggleStart() }
        Btn("세트저장", Raised, Modifier.weight(1f)) { c.session.saveCurrentSet() }
        Btn("전체세트\n초기화", Danger, Modifier.weight(0.8f), size = 12, onClick = onReset)
    }
}

/** C안: 세트 목록(초기화 버튼은 제목줄 오른쪽) 아래에 큰 터치 칸 */
@Composable
private fun ColumnScope.TouchScreen(c: Controller, onReset: () -> Unit) {
    val s = c.state
    SetList(c, Modifier.weight(1f).padding(top = 8.dp)) {
        Text(
            "전체세트 초기화", fontSize = 12.sp, color = Danger, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, Danger, RoundedCornerShape(6.dp))
                .clickable(onClick = onReset).padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
    Notice(s.notice)
    var pressed by remember { mutableStateOf(false) }
    Box(Modifier.padding(vertical = 8.dp)) {
        val tall = LocalScreenTall()
        Column(
            Modifier.fillMaxWidth().height(if (tall) 280.dp else 210.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (pressed) Color(0xFF12332F) else Card)
                .drawBehind {
                    drawRoundRect(
                        Accent, cornerRadius = CornerRadius(16.dp.toPx()),
                        style = Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f))),
                    )
                }
                // 손가락이 닿는 순간 센다
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        pressed = true
                        c.session.touch()
                        do {
                            val e = awaitPointerEvent()
                        } while (e.changes.any { it.pressed })
                        pressed = false
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Spacer(Modifier.width(48.dp))
                Text("${s.currentCount}", fontSize = 96.sp, lineHeight = 104.sp, fontWeight = FontWeight.Black, color = Accent)
                MinusButton { c.session.minusOne() }
            }
            Info(s)
            Text("화면을 터치하면 카운트됩니다", fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun LocalScreenTall() = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 780

@Composable
private fun SetList(c: Controller, modifier: Modifier, action: (@Composable () -> Unit)? = null) {
    val s = c.state
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("세트 목록", fontSize = 12.sp, color = Dim, fontWeight = FontWeight.SemiBold)
            action?.invoke()
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val rows = if (s.lunge) 12 else 6
            // 남는 높이를 나눠 갖되 36~44dp, 모자라면 스크롤
            val rowHeight = ((maxHeight - 36.dp - 4.dp * rows) / rows).coerceIn(32.dp, 44.dp)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).background(Raised)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("총  ", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("${s.totalTarget}회", fontSize = 14.sp)
                    Text("      실행한 횟수  ", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("${s.doneCount}회", fontSize = 14.sp)
                }
                s.sets.forEachIndexed { i, set ->
                    if (s.lunge) Side.entries.forEach { SetRow(c, i, set, it, rowHeight) }
                    else SetRow(c, i, set, null, rowHeight)
                }
            }
        }
    }
}

@Composable
private fun SetRow(c: Controller, i: Int, set: SetItem, side: Side?, height: androidx.compose.ui.unit.Dp) {
    val s = c.state
    val count = side?.let { set.part(it).count } ?: set.count
    val completed = side?.let { set.part(it).completed } ?: set.completed
    val selected = i == s.index && (side == null || s.side == side)
    val running = selected && s.running
    val status = when {
        completed -> "완료"
        running -> "진행중"
        selected -> "선택됨"
        !set.active -> "비활성"
        else -> "대기"
    }
    val bg = when {
        running -> Color(0xFF2B2519)
        completed -> Color(0xFF12332F)
        !set.active -> Raised
        else -> Card
    }
    val edge = if (running) Warn else if (selected) Accent else Color.Transparent
    Row(
        Modifier.fillMaxWidth().height(height).alpha(if (set.active) 1f else 0.4f)
            .clip(RoundedCornerShape(10.dp)).background(bg).border(2.dp, edge, RoundedCornerShape(10.dp))
            .clickable { c.session.select(i, side ?: Side.L) }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${set.no}세트", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.width(56.dp))
        Text("$count / ", fontSize = 14.sp)
        TargetField(set.target) { c.session.setTarget(i, it) }
        Text("회" + (side?.let { " (${it.label})" } ?: ""), fontSize = 14.sp, color = Dim)
        Spacer(Modifier.weight(1f))
        if (!set.fixed && side != Side.R) {
            Box(
                Modifier.size(width = 36.dp, height = 20.dp).clip(CircleShape)
                    .background(if (set.active) Accent else Line).clickable { c.session.toggleActive(i) }.padding(2.dp),
                contentAlignment = if (set.active) Alignment.CenterEnd else Alignment.CenterStart,
            ) { Box(Modifier.size(16.dp).clip(CircleShape).background(Color.White)) }
        }
        Text(
            status, fontSize = 12.sp, textAlign = TextAlign.End, modifier = Modifier.width(52.dp),
            color = if (completed) Accent else if (running) Warn else Dim,
        )
    }
}

@Composable
private fun TargetField(value: Int, onCommit: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun commit() {
        val n = text.toIntOrNull()
        if (n != null && n in 1..999 && n != value) onCommit(n) else text = value.toString()
    }
    BasicTextField(
        value = text,
        onValueChange = { v -> text = v.filter { it.isDigit() }.take(3) },
        singleLine = true,
        textStyle = TextStyle(color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold),
        cursorBrush = SolidColor(Accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.width(46.dp).clip(RoundedCornerShape(6.dp)).background(Raised)
            .border(1.dp, if (focused) Accent else Line, RoundedCornerShape(6.dp)).padding(vertical = 3.dp)
            .onFocusChanged {
                if (focused && !it.isFocused) commit()
                focused = it.isFocused
            },
    )
}

@Composable
private fun ColumnScope.HistoryScreen(c: Controller) {
    var confirm by remember { mutableStateOf(false) }
    Text("운동 기록", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
    fun dayKey(ms: Long) = Calendar.getInstance().run {
        timeInMillis = ms
        get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR)
    }
    val today = dayKey(System.currentTimeMillis())
    val yesterday = dayKey(System.currentTimeMillis() - 86_400_000)
    if (c.history.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text("아직 기록이 없습니다.", color = Dim)
    } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        c.history.groupBy { dayKey(it.dateMs) }.forEach { (key, list) ->
            item {
                val cal = Calendar.getInstance().apply { timeInMillis = list[0].dateMs }
                val label = when (key) {
                    today -> "오늘"
                    yesterday -> "어제"
                    else -> "${cal.get(Calendar.MONTH) + 1}월 ${cal.get(Calendar.DAY_OF_MONTH)}일 (${"일월화수목금토"[cal.get(Calendar.DAY_OF_WEEK) - 1]})"
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, fontWeight = FontWeight.Bold)
                    Text("${list.size}세트 · 총 ${list.sumOf { it.count }}회", color = Dim, fontSize = 13.sp)
                }
            }
            items(list) { r ->
                val cal = Calendar.getInstance().apply { timeInMillis = r.dateMs }
                val time = "%02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
                val sec = r.durationMs / 1000
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.exercise} · ${r.setNo}세트", fontWeight = FontWeight.SemiBold)
                        Text(
                            "$time · 목표 ${r.target}회 · ${sec / 60}분 ${sec % 60}초 · ${if (r.completed) "✓ 완료" else "미완료"}",
                            fontSize = 12.sp, color = Dim,
                        )
                    }
                    Text("${r.count}", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Accent)
                }
            }
        }
    }
    Btn("전체 기록 삭제", Danger, Modifier.fillMaxWidth().padding(vertical = 0.dp)) { confirm = true }
    Spacer(Modifier.height(8.dp))
    if (confirm) Confirm("모든 운동 기록을 삭제할까요? 되돌릴 수 없습니다.", { confirm = false }) { c.clearHistory() }
}

@Composable
private fun ColumnScope.SettingsScreen(c: Controller) {
    val cfg = c.state.config
    fun set(v: Config) = c.session.setConfig(v)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("설정", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
        Text("민감도  ${cfg.sensitivity}")
        Slider(cfg.sensitivity.toFloat(), { set(cfg.copy(sensitivity = it.roundToInt())) }, valueRange = 1f..10f, steps = 8)
        Text("낮을수록 큰 움직임만 카운트, 높을수록 작은 움직임도 카운트", fontSize = 12.sp, color = Dim)
        Text("쿨다운(ms)  ${cfg.cooldown}")
        Slider(
            cfg.cooldown.toFloat(), { set(cfg.copy(cooldown = (it / 50).roundToInt() * 50)) },
            valueRange = 200f..2000f,
        )
        Text("한 번 카운트 후 다음 카운트까지 최소 대기시간", fontSize = 12.sp, color = Dim)
        Toggle("소리 피드백", cfg.sound) { set(cfg.copy(sound = it)) }
        Toggle("진동 피드백", cfg.vibrate) { set(cfg.copy(vibrate = it)) }
        Toggle("디버그 모드", cfg.debug) { set(cfg.copy(debug = it)) }
        HorizontalDivider(color = Line)
        Text("앱 버전 ${c.version}", color = Dim, fontSize = 13.sp)
        Btn("업데이트 확인", Raised, Modifier.fillMaxWidth()) { c.checkUpdate(manual = true) }
        c.updateMessage?.let { Text(it, fontSize = 13.sp, color = Dim) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label)
        Switch(on, onChange)
    }
}
