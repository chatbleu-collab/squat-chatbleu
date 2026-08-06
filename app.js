// ============================================
// 센서 운동 카운터 v1.1
// 세트 시스템 추가 (1~6세트, 4~6 활성/비활성)
// ============================================

'use strict';

// ----------------------------------------
// 상수 / 저장소 키
// ----------------------------------------
const STORAGE_KEYS = {
  config: 'ec_config_v1',
  history: 'ec_history_v1',
  workState: 'ec_workstate_v1'   // 세트 진행 상태 저장 (v1.1 추가)
};

// 기본 설정값 (설정 탭에 남은 항목들)
const defaultConfig = {
  exercise: 'squat',
  sensitivity: 5,
  cooldown: 500,
  sound: true,
  vibrate: true,
  debug: false
};

// 운동 종목별 임계값
const EXERCISE_PRESETS = {
  squat:  { name: '스쿼트',     baseThreshold: 4.0, minDuration: 250 },
  lunge:  { name: '런지',       baseThreshold: 3.5, minDuration: 300 },
  calfraise: { name: '뒷꿈치 올리기', baseThreshold: 2.0, minDuration: 150 },  // 진폭 작은 운동 - 낮은 임계값
  pushup: { name: '팔굽혀펴기', baseThreshold: 2.5, minDuration: 200 },  // 구버전 데이터 호환용
  custom: { name: '기타',       baseThreshold: 3.0, minDuration: 200 }
};

// 세트 기본 구성 (1~3 고정 활성, 4~6 활성/비활성 토글 가능)
function createDefaultSets() {
  return [
    { no: 1, target: 15, count: 0, completed: false, active: true, fixed: true,  durationMs: 0 },
    { no: 2, target: 16, count: 0, completed: false, active: true, fixed: true,  durationMs: 0 },
    { no: 3, target: 17, count: 0, completed: false, active: true, fixed: true,  durationMs: 0 },
    { no: 4, target: 18, count: 0, completed: false, active: true, fixed: false, durationMs: 0 },
    { no: 5, target: 19, count: 0, completed: false, active: true, fixed: false, durationMs: 0 },
    { no: 6, target: 20, count: 0, completed: false, active: true, fixed: false, durationMs: 0 }
  ];
}

// ----------------------------------------
// 런지 좌/우 헬퍼
// ----------------------------------------
function isLunge() { return state.config.exercise === 'lunge'; }
// 1세트 기준 점진 증가: 2세트부터 1회씩 증가 (예: 15 → 16,17,18,19,20)
function applyProgressiveTargets(base) {
  const b = parseInt(base);
  if (!b || b < 1) return;
  state.sets.forEach((s, i) => {
    s.target = Math.min(999, b + i);
  });
}

// 세트에 좌/우 진행 데이터 보장 (구버전 저장 데이터 호환 - 없으면 생성)
function ensureSub(set) {
  if (!set.sub) set.sub = { L: { count: 0, completed: false }, R: { count: 0, completed: false } };
  return set.sub;
}

// ----------------------------------------
// 런타임 상태
// ----------------------------------------
const state = {
  config: { ...defaultConfig },
  sets: createDefaultSets(),
  currentSetIndex: 0,
  currentSide: 'L',  // 런지 전용: 현재 진행 방향 (L=좌, R=우)
  // 운동 진행
  running: false,
  startTime: 0,
  elapsedMs: 0,
  timerId: null,
  // 센서
  sensorEnabled: false,
  permissionGranted: false,
  // 감지 상태머신
  detectPhase: 'rest',
  descendCounted: false,  // 현재 하강에서 이미 카운트했는지 (중복 방지)
  lastCountTime: 0,
  activeEnteredAt: 0,
  smoothedAccel: 0,
  // ---- 하강 감지 전용 필드 (v1.1.7) ----
  gravity: { x: 0, y: 0, z: 0 },  // 저역 필터로 추정한 중력 벡터
  smoothedDown: 0,                 // 중력 방향으로의 선형 가속도 정사영(스무딩)
  // ---- 10cm 변위 판정 (v1.5) ----
  dispVel: 0,        // 상하 속도 적분값 (m/s)
  disp: 0,           // 상하 변위 적분값 (m, + = 아래)
  lastMotionT: 0,    // 직전 motion 이벤트 시각
  latMag: 0,         // 좌우(중력축 직교) 가속도 크기
  faceForward: true, // 화면이 정면(수직)을 향하는지
  // -------------------------------------
  lastMotion: { x: 0, y: 0, z: 0, mag: 0 },
  lastOrientation: { alpha: 0, beta: 0, gamma: 0 },
  // 화면
  currentScreen: 'workout',
  wakeLock: null
};

// ----------------------------------------
// DOM 참조
// ----------------------------------------
const $ = (id) => document.getElementById(id);
const ui = {
  exerciseName: $('exerciseName'),
  statusPill: $('statusPill'),
  // 운동탭 상단
  exerciseSegment: $('exerciseSegment'),
  workTarget: $('workTarget'),
  workTargetVal: $('workTargetVal'),
  // 카운터
  counterNumber: $('counterNumber'),
  setDisplay: $('setDisplay'),
  targetDisplay: $('targetDisplay'),
  timeDisplay: $('timeDisplay'),
  sensorLight: $('sensorLight'),
  btnCountReset: $('btnCountReset'),
  notice: $('notice'),
  // 세트 목록
  setsList: $('setsList'),
  // 터치 탭
  touchZone: $('touchZone'),
  touchCounterNumber: $('touchCounterNumber'),
  touchSetDisplay: $('touchSetDisplay'),
  touchTargetDisplay: $('touchTargetDisplay'),
  touchTimeDisplay: $('touchTimeDisplay'),
  setsListTouch: $('setsListTouch'),
  btnTouchCountReset: $('btnTouchCountReset'),
  btnResetAllTouch: $('btnResetAllTouch'),
  // 버튼
  btnStart: $('btnStart'),
  btnSaveSet: $('btnSaveSet'),
  btnResetAll: $('btnResetAll'),
  // 디버그
  debugPanel: $('debugPanel'),
  dbgAx: $('dbgAx'), dbgAy: $('dbgAy'), dbgAz: $('dbgAz'),
  dbgMag: $('dbgMag'),
  dbgAlpha: $('dbgAlpha'), dbgBeta: $('dbgBeta'), dbgGamma: $('dbgGamma'),
  dbgPhase: $('dbgPhase'), dbgLastCount: $('dbgLastCount'),
  // 기록
  historyList: $('historyList'),
  btnClearHistory: $('btnClearHistory'),
  // 설정
  cfgSensitivity: $('cfgSensitivity'),
  cfgSensitivityVal: $('cfgSensitivityVal'),
  cfgCooldown: $('cfgCooldown'),
  cfgCooldownVal: $('cfgCooldownVal'),
  cfgSound: $('cfgSound'),
  cfgVibrate: $('cfgVibrate'),
  cfgDebug: $('cfgDebug')
};

// ----------------------------------------
// 로컬 저장소
// ----------------------------------------
function loadConfig() {
  try {
    const raw = localStorage.getItem(STORAGE_KEYS.config);
    if (raw) state.config = { ...defaultConfig, ...JSON.parse(raw) };
  } catch (e) {}
}
function saveConfig() {
  try { localStorage.setItem(STORAGE_KEYS.config, JSON.stringify(state.config)); } catch (e) {}
}

function loadWorkState() {
  try {
    const raw = localStorage.getItem(STORAGE_KEYS.workState);
    if (raw) {
      const saved = JSON.parse(raw);
      if (Array.isArray(saved.sets) && saved.sets.length > 0) {
        // 기본 6세트 + 저장된 데이터 병합 (옛 버전 호환 - 5세트 이하 자동 확장)
        const defaults = createDefaultSets();
        for (let i = 0; i < 6; i++) {
          if (saved.sets[i]) {
            defaults[i] = {
              ...defaults[i],
              ...saved.sets[i],
              // fixed는 항상 기본값 사용 (구조 변경 방지)
              fixed: defaults[i].fixed
            };
          }
          // saved.sets[i]가 없으면 defaults[i] 그대로 (기본값)
        }
        state.sets = defaults;
      }
      if (typeof saved.currentSetIndex === 'number' && saved.currentSetIndex < 6) {
        state.currentSetIndex = saved.currentSetIndex;
      }
      if (saved.currentSide === 'L' || saved.currentSide === 'R') {
        state.currentSide = saved.currentSide;
      }
    }
  } catch (e) {}
}
function saveWorkState() {
  try {
    localStorage.setItem(STORAGE_KEYS.workState, JSON.stringify({
      sets: state.sets,
      currentSetIndex: state.currentSetIndex,
      currentSide: state.currentSide
    }));
  } catch (e) {}
}

function loadHistory() {
  try {
    const raw = localStorage.getItem(STORAGE_KEYS.history);
    return raw ? JSON.parse(raw) : [];
  } catch (e) { return []; }
}
function saveHistoryItem(item) {
  const history = loadHistory();
  history.unshift(item);
  if (history.length > 200) history.length = 200;
  localStorage.setItem(STORAGE_KEYS.history, JSON.stringify(history));
}
function clearHistory() {
  localStorage.removeItem(STORAGE_KEYS.history);
  renderHistory();
}

// ----------------------------------------
// 화면 전환
// ----------------------------------------
function switchScreen(name) {
  state.currentScreen = name;
  document.querySelectorAll('.screen').forEach((el) => {
    el.classList.toggle('active', el.id === `screen-${name}`);
  });
  document.querySelectorAll('.tab-btn').forEach((el) => {
    el.classList.toggle('active', el.dataset.screen === name);
  });
  if (name === 'history') renderHistory();
}

// ----------------------------------------
// 센서 권한/등록
// ----------------------------------------
async function requestSensorPermission() {
  if (typeof DeviceMotionEvent !== 'undefined' &&
      typeof DeviceMotionEvent.requestPermission === 'function') {
    try {
      const m = await DeviceMotionEvent.requestPermission();
      let o = 'granted';
      if (typeof DeviceOrientationEvent !== 'undefined' &&
          typeof DeviceOrientationEvent.requestPermission === 'function') {
        o = await DeviceOrientationEvent.requestPermission();
      }
      return m === 'granted' && o === 'granted';
    } catch (e) { return false; }
  }
  return true;
}

function checkSensorSupport() {
  return typeof DeviceMotionEvent !== 'undefined';
}

function enableSensors() {
  if (state.sensorEnabled) return;
  window.addEventListener('devicemotion', onDeviceMotion, { passive: true });
  window.addEventListener('deviceorientation', onDeviceOrientation, { passive: true });
  state.sensorEnabled = true;
}
function disableSensors() {
  window.removeEventListener('devicemotion', onDeviceMotion);
  window.removeEventListener('deviceorientation', onDeviceOrientation);
  state.sensorEnabled = false;
}

// ----------------------------------------
// 운동 감지 알고리즘
// ----------------------------------------
// ============================================
// 하강 전용 감지 알고리즘 (v1.1.7)
// ============================================
// 원리:
//  1. accelerationIncludingGravity에서 저역 필터로 중력 벡터를 추정
//     (중력은 정적 성분이므로 낮은 계수로 천천히 갱신하면 순수 중력만 남음)
//  2. 순수 움직임 가속도 = 전체 가속도 - 중력 (하이 패스 필터 효과)
//     iOS/Android가 이미 acceleration으로 분리 제공하면 그대로 사용
//  3. 중력 벡터 방향으로 선형 가속도를 정사영(내적/크기)
//     양수 = 중력 방향(=아래) 가속 = 하강
//     음수 = 반대 방향 가속 = 상승 (무시)
//  4. 저역 필터로 노이즈 제거
//  5. 임계값(데드존) + 쿨타임으로 손떨림/중복 감지 방지
// ============================================
function onDeviceMotion(e) {
  // [1단계] 중력 포함 가속도 (모든 기기에서 지원)
  const g = e.accelerationIncludingGravity;
  if (!g || (g.x === null && g.y === null && g.z === null)) return;
  const gx = g.x || 0, gy = g.y || 0, gz = g.z || 0;

  // [2단계] 저역 필터로 중력 벡터 추정
  // gAlpha가 낮을수록(0.05) 중력만 잡히고 움직임 성분은 통과 못 함
  const gAlpha = 0.05;
  state.gravity.x = state.gravity.x * (1 - gAlpha) + gx * gAlpha;
  state.gravity.y = state.gravity.y * (1 - gAlpha) + gy * gAlpha;
  state.gravity.z = state.gravity.z * (1 - gAlpha) + gz * gAlpha;

  // [3단계] 순수 선형 가속도 추출 (하이 패스 필터 = 전체 - 저역통과중력)
  let lx, ly, lz;
  const a = e.acceleration;
  if (a && (a.x !== null || a.y !== null || a.z !== null)) {
    // iOS/Android가 이미 중력 제거된 값 제공하면 그대로 사용
    lx = a.x || 0; ly = a.y || 0; lz = a.z || 0;
  } else {
    // 미지원 기기는 직접 빼기
    lx = gx - state.gravity.x;
    ly = gy - state.gravity.y;
    lz = gz - state.gravity.z;
  }

  // [4단계] 중력 방향으로의 정사영 (내적 / 크기)
  // downComponent > 0 = 폰이 중력 방향(아래)으로 가속 = 하강
  // downComponent < 0 = 폰이 위 방향으로 가속 = 상승 (이후 조건에서 무시됨)
  const gMag = Math.sqrt(
    state.gravity.x * state.gravity.x +
    state.gravity.y * state.gravity.y +
    state.gravity.z * state.gravity.z
  );
  let downComponent = 0;
  if (gMag > 0.1) {  // 중력 벡터가 유효할 때만 계산
    downComponent = (
      lx * state.gravity.x +
      ly * state.gravity.y +
      lz * state.gravity.z
    ) / gMag;
  }

  // [5단계] 노이즈 제거를 위한 저역 필터 (스무딩)
  const smoothAlpha = 0.3;
  state.smoothedDown = state.smoothedDown * (1 - smoothAlpha) + downComponent * smoothAlpha;

  // 호환성: 기존 magnitude 값도 유지 (디버그 표시용)
  const totalMag = Math.sqrt(lx * lx + ly * ly + lz * lz);
  state.smoothedAccel = state.smoothedAccel * (1 - smoothAlpha) + totalMag * smoothAlpha;

  // [6단계] 좌우(중력축과 직교) 성분 크기 = 전체² - 상하² (v1.5)
  state.latMag = Math.sqrt(Math.max(0, totalMag * totalMag - downComponent * downComponent));

  // [7단계] 화면 방향 판정 (v1.5)
  // z축 = 화면에 수직. 화면이 정면(사용자 쪽)을 보면 z축이 수평 → |gz|가 작다.
  // 화면이 하늘을 보면 z축이 중력과 나란함 → |gz|가 크다.
  state.faceForward = gMag > 0.1 && Math.abs(state.gravity.z) / gMag < 0.5;

  // [8단계] 상하 변위 적분 (v1.5) — 10cm 이상 이동만 인정
  const tNow = (typeof e.timeStamp === 'number' && e.timeStamp > 0) ? e.timeStamp : performance.now();
  let dt = state.lastMotionT ? (tNow - state.lastMotionT) / 1000 : 0;
  state.lastMotionT = tNow;
  if (dt < 0 || dt > 0.2) dt = 0;  // 이벤트 끊김/탭 전환 시 적분 오염 방지
  if (Math.abs(state.smoothedDown) < 0.4 && state.detectPhase === 'rest') {
    // 정지 상태 = 초기 위치 → 드리프트 리셋 (미세 움직임 무시)
    state.dispVel = 0; state.disp = 0;
  } else if (dt) {
    state.dispVel += state.smoothedDown * dt;
    state.disp += state.dispVel * dt;
    if (Math.abs(state.disp) > 1.5) { state.dispVel = 0; state.disp = 0; }  // 적분 폭주 방어
  }

  // 디버그용 마지막 값 저장 (mag 필드에 하강 정사영값을 넣어 디버그 패널에서 확인 가능)
  state.lastMotion = { x: lx, y: ly, z: lz, mag: state.smoothedDown };

  if (state.running) processCountLogic();
  if (state.config.debug) updateDebugPanel();
}

function onDeviceOrientation(e) {
  state.lastOrientation = {
    alpha: e.alpha || 0, beta: e.beta || 0, gamma: e.gamma || 0
  };
  if (state.config.debug) updateDebugPanel();
}

// ============================================
// 하강 감지 → 카운트 상태 머신 (v1.2 정밀화)
// ============================================
// 2단계 검증으로 오탐 최소화:
//  [1] rest → descending: 하강 가속도가 임계값 초과 (후보 감지)
//  [2] descending 상태에서 최소 지속시간(80ms) 동안 하강 유지 확인
//      → 순간 노이즈/충격은 지속시간 미달로 컷, 진짜 하강만 카운트
//  [3] 카운트 후 returnThreshold 아래로 떨어져야 재감지 가능 (히스테리시스)
// 상승(음수 가속도)·정지(데드존 이하)는 어떤 조건에도 안 걸림
// ============================================
function processCountLogic() {
  const preset = EXERCISE_PRESETS[state.config.exercise] || EXERCISE_PRESETS.custom;

  const sensitivityFactor = (11 - state.config.sensitivity) / 6;
  const downThreshold = preset.baseThreshold * sensitivityFactor;
  const returnThreshold = downThreshold * 0.3;
  // 최소 하강 지속시간 - 순간 충격 노이즈 필터 (80ms)
  const MIN_DESCEND_MS = 80;
  // 최소 상하 이동 거리 (v1.5) - 초기 위치 근처 미세 움직임 무시
  const MIN_DISP_M = 0.10;

  const now = Date.now();
  const downAccel = state.smoothedDown;

  // [v1.5] 화면이 정면일 때 좌우 감지 비활성:
  // 좌우 성분이 상하 성분보다 크면 좌우 움직임으로 보고 무시 + 상태 리셋
  if (state.faceForward && state.latMag > Math.abs(downAccel) * 1.5) {
    if (state.detectPhase !== 'rest') { state.detectPhase = 'rest'; updatePhaseUI('rest'); }
    state.dispVel = 0; state.disp = 0;
    return;
  }

  if (state.detectPhase === 'rest') {
    // [1단계] 하강 후보 감지 (상승=음수는 절대 안 걸림)
    if (downAccel > downThreshold) {
      state.detectPhase = 'descending';
      state.activeEnteredAt = now;
      state.descendCounted = false;  // 이번 하강에서 아직 카운트 안 됨
      updatePhaseUI('active');
    }
  } else if (state.detectPhase === 'descending') {
    // [2단계] 지속시간 검증 후 카운트 (한 하강당 1회만)
    if (!state.descendCounted && (now - state.activeEnteredAt) >= MIN_DESCEND_MS) {
      // 여전히 하강 중인지 재확인 (임계값의 70% 이상 유지)
      // + [v1.5] 실제 상하 이동 거리가 10cm 이상일 때만 카운트
      if (Math.abs(state.disp) >= MIN_DISP_M) {
        // 실제 상하 이동이 10cm 이상 → 카운트
        const sinceLast = now - state.lastCountTime;
        if (sinceLast >= state.config.cooldown) {
          incrementCount();
          state.lastCountTime = now;
        }
        state.descendCounted = true;
      } else if (downAccel <= downThreshold * 0.7) {
        // 하강이 사라졌는데 이동거리도 10cm 미만 = 노이즈/미세 움직임 → 리셋
        state.detectPhase = 'rest';
        updatePhaseUI('rest');
        return;
      }
    }
    // [3단계] 하강 종료 → rest 복귀 (히스테리시스)
    if (downAccel < returnThreshold) {
      state.detectPhase = 'rest';
      updatePhaseUI('rest');
    }
  }
}

// ----------------------------------------
// 카운트 처리
// ----------------------------------------
function incrementCount() {
  const set = state.sets[state.currentSetIndex];
  let curCount;
  if (isLunge()) {
    const sub = ensureSub(set)[state.currentSide];
    sub.count++;
    curCount = sub.count;
  } else {
    set.count++;
    curCount = set.count;
  }
  set.durationMs = state.elapsedMs;

  ui.counterNumber.textContent = curCount;
  ui.counterNumber.classList.remove('pulse');
  void ui.counterNumber.offsetWidth;
  ui.counterNumber.classList.add('pulse');
  // 터치 탭 카운터 동기화
  if (ui.touchCounterNumber) {
    ui.touchCounterNumber.textContent = curCount;
    ui.touchCounterNumber.classList.remove('pulse');
    void ui.touchCounterNumber.offsetWidth;
    ui.touchCounterNumber.classList.add('pulse');
  }

  if (state.config.sound) playBeep();
  if (state.config.vibrate && navigator.vibrate) navigator.vibrate(80);

  // 세트 목록 갱신 (진행 중 현재 세트 표시)
  updateCurrentSetInList();

  // 목표 도달 처리
  if (isLunge()) {
    const sub = ensureSub(set);
    const cur = sub[state.currentSide];
    if (cur.count >= set.target && !cur.completed) {
      cur.completed = true;
      if (state.currentSide === 'L') {
        // (좌) 완료 → 멈춤 없이 (우)로 즉시 전환 + 전환 알림음
        state.currentSide = 'R';
        if (state.config.sound) playSuccess();
        if (state.config.vibrate && navigator.vibrate) navigator.vibrate([100, 50, 100]);
        saveWorkState();
        renderSetsList();
        updateCurrentSetInfo();
        showNotice(`${set.no}세트 (좌) 완료! (우) 진행 중입니다.`);
      } else {
        // (우) 완료 → 세트 완료, 기록 1건 저장 + 다음 세트 (좌)로
        set.completed = true;
        if (state.config.vibrate && navigator.vibrate) navigator.vibrate([100, 50, 100, 50, 200]);
        if (state.config.sound) playSuccess();
        autoAdvanceSet();
      }
    }
  } else if (set.count >= set.target && !set.completed) {
    set.completed = true;
    if (state.config.vibrate && navigator.vibrate) {
      navigator.vibrate([100, 50, 100, 50, 200]);
    }
    if (state.config.sound) playSuccess();
    autoAdvanceSet();
  }
}

// ----------------------------------------
// 세트 완료 시 자동 처리
// 일시정지 → 기록 저장 → 다음 활성 세트 선택 (시작은 대기)
// ----------------------------------------
function autoAdvanceSet() {
  const idx = state.currentSetIndex;
  const set = state.sets[idx];

  // 1) 자동 일시정지
  pauseWorkout();

  // 2) 기록 자동 저장 (런지: 우 완료 시점에 좌+우 합산 1건)
  const recCount = isLunge()
    ? ensureSub(set).L.count + ensureSub(set).R.count
    : set.count;
  const record = {
    id: Date.now(),
    date: new Date().toISOString(),
    exercise: EXERCISE_PRESETS[state.config.exercise].name,
    exerciseKey: state.config.exercise,
    setNo: set.no,
    target: set.target,
    count: recCount,
    durationMs: set.durationMs,
    completed: true
  };
  saveHistoryItem(record);
  if (isLunge()) state.currentSide = 'L';  // 다음 세트는 (좌)부터 - 저장 전에 리셋
  saveWorkState();

  // 3) 다음 활성 세트로 자동 이동 (시작 버튼 대기, 런지는 (좌)부터)
  const next = findNextActiveSet(idx);
  if (next !== -1) {
    state.currentSetIndex = next;
    state.elapsedMs = 0;
    ui.timeDisplay.textContent = '00:00';
    showNotice(`${set.no}세트 완료! ${state.sets[next].no}세트로 이동했습니다. 시작 버튼을 눌러주세요.`);
  } else {
    showNotice('모든 활성 세트를 완료했습니다! 전체세트 초기화로 새로 시작하세요.');
  }

  renderSetsList();
  updateCurrentSetInfo();
}

// ----------------------------------------
// 운동 시작/일시정지
// ----------------------------------------
async function startWorkout() {
  if (!checkSensorSupport()) {
    showNotice('이 기기는 움직임 센서를 지원하지 않습니다.');
    return;
  }
  if (!state.permissionGranted) {
    const ok = await requestSensorPermission();
    if (!ok) {
      showNotice('센서 권한이 거부되었습니다. 설정에서 모션 센서 접근을 허용해주세요.');
      return;
    }
    state.permissionGranted = true;
  }

  // 현재 세트가 비활성이거나 이미 완료된 경우 자동으로 다음 활성 세트 선택
  if (!state.sets[state.currentSetIndex].active || state.sets[state.currentSetIndex].completed) {
    const next = findNextActiveSet(state.currentSetIndex);
    if (next === -1) {
      showNotice('진행 가능한 세트가 없습니다. 전체세트 초기화를 눌러주세요.');
      return;
    }
    state.currentSetIndex = next;
    renderSetsList();
    updateCurrentSetInfo();
  }

  hideNotice();
  enableSensors();
  state.running = true;
  state.startTime = Date.now() - state.elapsedMs;
  state.detectPhase = 'rest';
  state.lastCountTime = 0;
  // 시작 시점을 초기 위치로 삼아 변위 적분 리셋 (v1.5)
  state.dispVel = 0; state.disp = 0; state.lastMotionT = 0;

  ui.btnStart.textContent = '일시정지';
  ui.btnStart.classList.add('running');
  ui.statusPill.textContent = '운동중';
  ui.statusPill.classList.add('active');
  ui.statusPill.classList.remove('paused');
  updatePhaseUI('ready');
  renderSetsList();

  state.timerId = setInterval(updateTimer, 200);
  requestWakeLock();
}

function pauseWorkout() {
  state.running = false;
  if (state.timerId) { clearInterval(state.timerId); state.timerId = null; }
  ui.btnStart.textContent = '계속';
  ui.btnStart.classList.remove('running');
  ui.statusPill.textContent = '일시정지';
  ui.statusPill.classList.remove('active');
  ui.statusPill.classList.add('paused');
  releaseWakeLock();
  saveWorkState();
}

function updateTimer() {
  state.elapsedMs = Date.now() - state.startTime;
  const totalSec = Math.floor(state.elapsedMs / 1000);
  const m = String(Math.floor(totalSec / 60)).padStart(2, '0');
  const s = String(totalSec % 60).padStart(2, '0');
  ui.timeDisplay.textContent = `${m}:${s}`;
  if (ui.touchTimeDisplay) ui.touchTimeDisplay.textContent = `${m}:${s}`;
}

// ----------------------------------------
// 세트 저장 (현재 세트 결과 → 기록)
// ----------------------------------------
function saveCurrentSet() {
  const idx = state.currentSetIndex;
  const set = state.sets[idx];
  const saveCount = isLunge()
    ? ensureSub(set).L.count + ensureSub(set).R.count
    : set.count;

  if (saveCount === 0) {
    showNotice('카운트된 횟수가 없습니다. 먼저 운동을 진행해주세요.');
    return;
  }

  // 운동 중이면 일시정지
  if (state.running) pauseWorkout();

  // 기록에 저장
  const record = {
    id: Date.now(),
    date: new Date().toISOString(),
    exercise: EXERCISE_PRESETS[state.config.exercise].name,
    exerciseKey: state.config.exercise,
    setNo: set.no,
    target: set.target,
    count: saveCount,
    durationMs: set.durationMs,
    completed: isLunge()
      ? (ensureSub(set).L.count >= set.target && ensureSub(set).R.count >= set.target)
      : set.count >= set.target
  };
  saveHistoryItem(record);

  // 세트 완료 표시
  set.completed = true;
  if (isLunge()) state.currentSide = 'L';
  saveWorkState();

  // 다음 활성 세트로 자동 이동 (시작은 대기)
  const next = findNextActiveSet(idx);
  if (next !== -1) {
    state.currentSetIndex = next;
    state.elapsedMs = 0;
    ui.timeDisplay.textContent = '00:00';
    showNotice(`${set.no}세트 저장 완료. ${state.sets[next].no}세트가 선택되었습니다. 시작 버튼을 눌러주세요.`);
  } else {
    showNotice('모든 활성 세트를 완료했습니다! 전체세트 초기화로 새로 시작하세요.');
  }

  renderSetsList();
  updateCurrentSetInfo();
}

// 다음 활성/미완료 세트 찾기 (현재 세트 다음부터, 없으면 처음부터)
function findNextActiveSet(fromIndex) {
  // 현재 다음부터 탐색
  for (let i = fromIndex + 1; i < state.sets.length; i++) {
    if (state.sets[i].active && !state.sets[i].completed) return i;
  }
  // 처음부터 현재까지 탐색
  for (let i = 0; i <= fromIndex; i++) {
    if (state.sets[i].active && !state.sets[i].completed) return i;
  }
  return -1; // 가능한 세트 없음
}

// ----------------------------------------
// 전체세트 초기화
// ----------------------------------------
function resetAllSets() {
  if (!confirm('현재 운동 진행 상태와 모든 세트를 기본값으로 초기화합니다. 과거 기록은 유지됩니다. 진행할까요?')) {
    return;
  }
  // 운동 중이면 정지
  if (state.running) pauseWorkout();
  if (state.timerId) { clearInterval(state.timerId); state.timerId = null; }

  // 모든 것 초기화 (기본값 완전 복원)
  state.sets = createDefaultSets();  // sub 없는 새 세트 = 좌/우 진행도 함께 초기화
  state.currentSetIndex = 0;
  state.currentSide = 'L';
  state.elapsedMs = 0;
  state.startTime = 0;
  state.detectPhase = 'rest';
  state.running = false;

  // UI 초기화
  ui.btnStart.textContent = '시작';
  ui.btnStart.classList.remove('running');
  ui.statusPill.textContent = '대기중';
  ui.statusPill.classList.remove('active', 'paused');
  ui.timeDisplay.textContent = '00:00';
  ui.counterNumber.textContent = '0';

  // 목표회수 슬라이더도 기본값(15)로 복원
  ui.workTarget.value = 15;
  ui.workTargetVal.textContent = '15';

  saveWorkState();
  renderSetsList();
  updateCurrentSetInfo();
  hideNotice();
  updatePhaseUI('rest');
  releaseWakeLock();
}

// ----------------------------------------
// Wake Lock
// ----------------------------------------
async function requestWakeLock() {
  if ('wakeLock' in navigator) {
    try { state.wakeLock = await navigator.wakeLock.request('screen'); } catch (e) {}
  }
}
function releaseWakeLock() {
  if (state.wakeLock) { state.wakeLock.release().catch(() => {}); state.wakeLock = null; }
}

// ----------------------------------------
// 지금까지 실제로 실행한 총 횟수 (모든 세트 합계)
function calcDoneCount() {
  return state.sets.reduce((sum, set) => {
    if (isLunge()) {
      const sub = ensureSub(set);
      return sum + (sub.L.count || 0) + (sub.R.count || 0);
    }
    return sum + (set.count || 0);
  }, 0);
}

// UI 렌더링 - 세트 목록
// ----------------------------------------
function renderSetsList() {
  // 세트 행 1개 생성 (side: 런지 좌/우, 그 외 null)
  const buildRow = (set, i, side) => {
    const sub = side ? ensureSub(set)[side] : null;
    const count = side ? sub.count : set.count;
    const completed = side ? sub.completed : set.completed;
    const isSelected = i === state.currentSetIndex && (!side || state.currentSide === side);
    const isRunning = isSelected && state.running;
    const cls = [
      'set-item',
      isSelected ? 'selected' : '',
      completed ? 'completed' : '',
      !set.active ? 'inactive' : '',
      isRunning ? 'running' : ''
    ].filter(Boolean).join(' ');

    let statusText;
    if (completed) statusText = '완료';
    else if (isRunning) statusText = '진행중';
    else if (isSelected) statusText = '선택됨';
    else if (!set.active) statusText = '비활성';
    else statusText = '대기';

    // 토글은 4~6세트의 (좌) 행에만 표시 (세트 단위 활성/비활성)
    const showToggle = !set.fixed && side !== 'R';
    const toggleHtml = showToggle
      ? `<div class="set-toggle ${set.active ? 'on' : ''}" data-toggle="${i}" aria-label="활성 토글"></div>`
      : '';

    const sideAttr = side ? ` data-side="${side}"` : '';
    const sideLabel = side ? ` (${side === 'L' ? '좌' : '우'})` : '';

    return `
      <div class="${cls}" data-index="${i}"${sideAttr}>
        <div class="set-no">${set.no}세트</div>
        <div class="set-target">
          <span class="set-count-now">${count}</span> /
          <input class="set-target-input" type="text" inputmode="decimal"
                 value="${set.target}" data-target-input="${i}"
                 maxlength="5" aria-label="${set.no}세트 목표 횟수">회${sideLabel}
        </div>
        ${toggleHtml}
        <div class="set-status">${statusText}</div>
      </div>
    `;
  };

  const rowsHtml = state.sets.map((set, i) =>
    isLunge()
      ? buildRow(set, i, 'L') + buildRow(set, i, 'R')  // 런지: 좌/우 2행
      : buildRow(set, i, null)                          // 그 외: 기존 1행
  ).join('');

  // 1세트 위: 지금까지 입력된 전체 세트의 합계 (세트 행과 동일 폰트/크기)
  const totalCount = state.sets.reduce((sum, set) => {
    if (!set.active) return sum;
    const t = Number(set.target) || 0;
    return sum + (isLunge() ? t * 2 : t);   // 런지는 좌/우 각각 수행
  }, 0);

  // 실제로 실행한 횟수 합계
  const doneCount = calcDoneCount();

  const totalHtml = `
      <div class="set-total">
        <div class="set-no">총</div>
        <div class="set-target"><span class="set-count-now">${totalCount}</span>회</div>
        <div class="set-no done-label">실행한 횟수</div>
        <div class="set-target"><span class="set-count-now done-count">${doneCount}</span>회</div>
      </div>
    `;

  const html = totalHtml + rowsHtml;

  ui.setsList.innerHTML = html;
  if (ui.setsListTouch) ui.setsListTouch.innerHTML = html;

  // 남는 세로 공간만큼 세트 행 높이 확대
  requestAnimationFrame(fitSetRows);

  // 이벤트 바인딩 - 양쪽 목록에 동일 적용
  [ui.setsList, ui.setsListTouch].forEach((listEl) => {
    if (!listEl) return;
    // 세트 선택
    listEl.querySelectorAll('.set-item').forEach((el) => {
      el.addEventListener('click', (e) => {
        // 토글 클릭이면 처리 안 함 (별도 핸들러)
        if (e.target.classList.contains('set-toggle')) return;
        if (e.target.classList.contains('set-target-input')) return;
        const idx = parseInt(el.dataset.index);
        selectSet(idx, el.dataset.side || 'L');
      });
    });
    // 토글 클릭
    listEl.querySelectorAll('.set-toggle').forEach((el) => {
      el.addEventListener('click', (e) => {
        e.stopPropagation();
        const idx = parseInt(el.dataset.toggle);
        toggleSetActive(idx);
      });
    });
    // 목표 횟수 직접 입력
    listEl.querySelectorAll('.set-target-input').forEach((el) => {
      // 입력칸 터치 시 세트 선택 이벤트 전파 차단
      el.addEventListener('click', (e) => e.stopPropagation());
      el.addEventListener('pointerdown', (e) => e.stopPropagation());
      el.addEventListener('change', (e) => {
        const idx = parseInt(el.dataset.targetInput);
        // 기호(/ , .) 포함 입력 대비 - 숫자만 추출
        const num = parseInt(String(el.value).replace(/[^0-9]/g, ''));
        if (!num || num < 1 || num > 999) {
          el.value = state.sets[idx].target;  // 잘못된 값 → 원복
          return;
        }
        state.sets[idx].target = num;
        el.value = num;
        // 1세트 변경 시 2~6세트 점진 증가
        if (idx === 0) applyProgressiveTargets(num);
        saveWorkState();
        // 현재 세트면 상단 목표 표시도 갱신
        if (idx === state.currentSetIndex) updateCurrentSetInfo();
        renderSetsList();
      });
    });
  });
}

function selectSet(index, side) {
  // 운동 중에는 다른 세트 선택 불가
  if (state.running) {
    showNotice('운동 중에는 다른 세트를 선택할 수 없습니다. 일시정지 후 선택하세요.');
    return;
  }
  const set = state.sets[index];
  if (!set.active) {
    showNotice('비활성 세트는 선택할 수 없습니다. 활성으로 변경한 후 선택해주세요.');
    return;
  }
  state.currentSetIndex = index;
  if (isLunge()) state.currentSide = (side === 'R') ? 'R' : 'L';
  state.elapsedMs = 0;
  ui.timeDisplay.textContent = '00:00';
  if (ui.touchTimeDisplay) ui.touchTimeDisplay.textContent = '00:00';
  saveWorkState();
  renderSetsList();
  updateCurrentSetInfo();
  hideNotice();
}

function toggleSetActive(index) {
  const set = state.sets[index];
  if (set.fixed) return; // 1~3세트는 토글 불가
  if (state.running && index === state.currentSetIndex) {
    showNotice('진행 중인 세트는 비활성화할 수 없습니다.');
    return;
  }
  set.active = !set.active;
  // 현재 선택된 세트를 비활성화한 경우 다음 활성 세트로 이동
  if (!set.active && index === state.currentSetIndex) {
    const next = findNextActiveSet(index);
    if (next !== -1) state.currentSetIndex = next;
  }
  saveWorkState();
  renderSetsList();
  updateCurrentSetInfo();
}

function updateCurrentSetInList() {
  // 현재 세트의 카운트만 빠르게 갱신 (전체 리렌더링 방지) - 양쪽 목록
  const set = state.sets[state.currentSetIndex];
  const sideSel = isLunge() ? `[data-side="${state.currentSide}"]` : '';
  const count = isLunge() ? ensureSub(set)[state.currentSide].count : set.count;
  const done = calcDoneCount();
  [ui.setsList, ui.setsListTouch].forEach((listEl) => {
    if (!listEl) return;
    const el = listEl.querySelector(`.set-item[data-index="${state.currentSetIndex}"]${sideSel} .set-count-now`);
    if (el) el.textContent = count;
    // 횟수 1회 증가 시 '실행한 횟수'도 즉시 반영 (운동탭/터치탭 공통)
    const doneEl = listEl.querySelector('.set-total .done-count');
    if (doneEl) doneEl.textContent = done;
  });
}

function updateCurrentSetInfo() {
  const set = state.sets[state.currentSetIndex];
  const count = isLunge() ? ensureSub(set)[state.currentSide].count : set.count;
  const setLabel = isLunge() ? `${set.no} (${state.currentSide === 'L' ? '좌' : '우'})` : set.no;
  ui.counterNumber.textContent = count;
  ui.setDisplay.textContent = setLabel;
  ui.targetDisplay.textContent = set.target;
  // 터치 탭 동기화
  if (ui.touchCounterNumber) ui.touchCounterNumber.textContent = count;
  if (ui.touchSetDisplay) ui.touchSetDisplay.textContent = setLabel;
  if (ui.touchTargetDisplay) ui.touchTargetDisplay.textContent = set.target;
}

// ----------------------------------------
// UI 업데이트 - 기타
// ----------------------------------------
// 센서 감지 불빛 제어
// 'active' = 하강 감지 순간 (밝게 켜짐)
// 'ready'  = 운동 중 대기 (테두리만 강조)
// 'rest'   = 정지 상태 (꺼짐)
function updatePhaseUI(phase) {
  if (!ui.sensorLight) return;
  ui.sensorLight.classList.toggle('on', phase === 'active');
  ui.sensorLight.classList.toggle('armed', phase === 'ready' || (state.running && phase === 'rest'));
}

function updateDebugPanel() {
  if (!state.config.debug) return;
  ui.dbgAx.textContent = state.lastMotion.x.toFixed(2);
  ui.dbgAy.textContent = state.lastMotion.y.toFixed(2);
  ui.dbgAz.textContent = state.lastMotion.z.toFixed(2);
  // 하강가속도 / 이동거리(cm) / 화면방향 — 10cm 판정 확인용 (v1.5)
  ui.dbgMag.textContent = state.lastMotion.mag.toFixed(2) +
    ' | ' + (state.disp * 100).toFixed(1) + 'cm' +
    ' | ' + (state.faceForward ? '정면(상하만)' : '눕힘');
  ui.dbgAlpha.textContent = state.lastOrientation.alpha.toFixed(1);
  ui.dbgBeta.textContent = state.lastOrientation.beta.toFixed(1);
  ui.dbgGamma.textContent = state.lastOrientation.gamma.toFixed(1);
  ui.dbgPhase.textContent = state.detectPhase;
  ui.dbgLastCount.textContent = state.lastCountTime
    ? new Date(state.lastCountTime).toLocaleTimeString('ko-KR') : '-';
}

function showNotice(msg) {
  ui.notice.textContent = msg;
  ui.notice.hidden = false;
}
function hideNotice() { ui.notice.hidden = true; }

// ----------------------------------------
// 사운드 피드백
// ----------------------------------------
let audioCtx = null;
function getAudioCtx() {
  if (!audioCtx) {
    try { audioCtx = new (window.AudioContext || window.webkitAudioContext)(); }
    catch (e) { return null; }
  }
  return audioCtx;
}
function playBeep() {
  const ctx = getAudioCtx(); if (!ctx) return;
  const osc = ctx.createOscillator(), gain = ctx.createGain();
  osc.connect(gain); gain.connect(ctx.destination);
  osc.frequency.value = 880;
  gain.gain.setValueAtTime(0.3, ctx.currentTime);
  gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.15);
  osc.start(); osc.stop(ctx.currentTime + 0.15);
}
function playSuccess() {
  const ctx = getAudioCtx(); if (!ctx) return;
  [523.25, 659.25, 783.99].forEach((f, i) => {
    const osc = ctx.createOscillator(), gain = ctx.createGain();
    osc.connect(gain); gain.connect(ctx.destination);
    osc.frequency.value = f;
    gain.gain.setValueAtTime(0.3, ctx.currentTime + i * 0.15);
    gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + i * 0.15 + 0.2);
    osc.start(ctx.currentTime + i * 0.15);
    osc.stop(ctx.currentTime + i * 0.15 + 0.2);
  });
}

// ----------------------------------------
// 기록 렌더링
// ----------------------------------------
// ----------------------------------------
// 기록 렌더링 - 날짜별 그룹핑
// 같은 날짜의 기록을 헤더 아래 모아서 표시
// 헤더: 날짜 + 요일 + 그날의 총 횟수/세트 수 요약
// ----------------------------------------
function renderHistory() {
  const list = loadHistory();
  if (list.length === 0) {
    ui.historyList.innerHTML = '<div class="empty-state">아직 기록이 없습니다.</div>';
    return;
  }

  // 날짜(YYYY-MM-DD)별로 그룹핑 (list는 이미 최신순)
  const groups = [];       // [{ key, items: [...] }] 순서 유지
  const groupMap = {};
  list.forEach((item) => {
    const d = new Date(item.date);
    const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    if (!groupMap[key]) {
      groupMap[key] = { key, items: [] };
      groups.push(groupMap[key]);
    }
    groupMap[key].items.push(item);
  });

  const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];
  const today = new Date();
  const todayKey = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`;
  const yesterday = new Date(today.getTime() - 86400000);
  const yesterdayKey = `${yesterday.getFullYear()}-${String(yesterday.getMonth() + 1).padStart(2, '0')}-${String(yesterday.getDate()).padStart(2, '0')}`;

  ui.historyList.innerHTML = groups.map((group) => {
    const d = new Date(group.items[0].date);
    // 날짜 라벨: 오늘/어제는 이름으로, 그 외는 M월 D일 (요일)
    let dateLabel;
    if (group.key === todayKey) dateLabel = '오늘';
    else if (group.key === yesterdayKey) dateLabel = '어제';
    else dateLabel = `${d.getMonth() + 1}월 ${d.getDate()}일 (${WEEKDAYS[d.getDay()]})`;

    // 그날 요약: 총 세트 수 + 총 횟수
    const totalSets = group.items.length;
    const totalCount = group.items.reduce((sum, it) => sum + (it.count || 0), 0);

    const itemsHtml = group.items.map((item) => {
      const t = new Date(item.date);
      const timeStr = `${String(t.getHours()).padStart(2, '0')}:${String(t.getMinutes()).padStart(2, '0')}`;
      const sec = Math.floor((item.durationMs || 0) / 1000);
      const m = Math.floor(sec / 60), s = sec % 60;
      const completedTag = item.completed ? '✓ 완료' : '미완료';
      return `
        <div class="history-item">
          <div class="history-info">
            <div class="history-exercise">${escapeHtml(item.exercise)} · ${item.setNo}세트</div>
            <div class="history-meta">${timeStr} · 목표 ${item.target}회 · ${m}분 ${s}초 · ${completedTag}</div>
          </div>
          <div class="history-count">${item.count}</div>
        </div>
      `;
    }).join('');

    return `
      <div class="history-group">
        <div class="history-date-header">
          <span class="history-date-label">${dateLabel}</span>
          <span class="history-date-summary">${totalSets}세트 · 총 ${totalCount}회</span>
        </div>
        ${itemsHtml}
      </div>
    `;
  }).join('');
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  })[c]);
}

// ----------------------------------------
// 설정 UI 동기화
// ----------------------------------------
// 종목 세그먼트 버튼 활성 표시
function updateExerciseSegmentUI() {
  ui.exerciseSegment.querySelectorAll('.segment-btn').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.exercise === state.config.exercise);
  });
}

function applyConfigToUI() {
  // 구버전 종목(pushup/custom) 저장분 → squat으로 마이그레이션
  if (!['squat', 'lunge', 'calfraise'].includes(state.config.exercise)) {
    state.config.exercise = 'squat';
    saveConfig();
  }
  updateExerciseSegmentUI();
  ui.cfgSensitivity.value = state.config.sensitivity;
  ui.cfgSensitivityVal.textContent = state.config.sensitivity;
  ui.cfgCooldown.value = state.config.cooldown;
  ui.cfgCooldownVal.textContent = state.config.cooldown;
  ui.cfgSound.checked = state.config.sound;
  ui.cfgVibrate.checked = state.config.vibrate;
  ui.cfgDebug.checked = state.config.debug;

  ui.exerciseName.textContent = EXERCISE_PRESETS[state.config.exercise].name;
  ui.debugPanel.hidden = !state.config.debug;

  // 목표 슬라이더는 1세트 값으로 표시 (모든 세트 동일하지 않을 수 있으므로)
  ui.workTarget.value = state.sets[0].target;
  ui.workTargetVal.textContent = state.sets[0].target;
}

// ----------------------------------------
// 이벤트 핸들러
// ----------------------------------------
function bindEvents() {
  // 운동탭 상단: 운동종목
  ui.exerciseSegment.querySelectorAll('.segment-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      state.config.exercise = btn.dataset.exercise;
      state.currentSide = 'L';
      ui.exerciseName.textContent = EXERCISE_PRESETS[state.config.exercise].name;
      updateExerciseSegmentUI();
      saveConfig();
      renderSetsList();       // 런지↔기타 전환 시 목록 구조(1행↔2행) 즉시 반영
      updateCurrentSetInfo();
    });
  });

  // 운동탭 상단: 목표 회수 (1세트 기준, 2세트부터 1회씩 점진 증가)
  ui.workTarget.addEventListener('input', () => {
    const v = parseInt(ui.workTarget.value);
    ui.workTargetVal.textContent = v;
    applyProgressiveTargets(v);
    saveWorkState();
    renderSetsList();
    updateCurrentSetInfo();
  });

  // 시작/일시정지
  ui.btnStart.addEventListener('click', () => {
    if (!state.running) startWorkout(); else pauseWorkout();
  });

  // 세트저장
  ui.btnSaveSet.addEventListener('click', saveCurrentSet);

  // 횟수 초기화 (현재 세트의 카운트만 0으로) - 운동탭
  ui.btnCountReset.addEventListener('click', resetCurrentCount);

  // 횟수 초기화 - 터치탭 (confirm 후 실행, 터치존 카운트 전파 차단)
  ui.btnTouchCountReset.addEventListener('pointerdown', (e) => e.stopPropagation());
  ui.btnTouchCountReset.addEventListener('click', (e) => {
    e.stopPropagation();
    resetCurrentCount();
  });

  // 전체세트 초기화 - 터치탭 (운동탭과 동일 함수, confirm 내장)
  ui.btnResetAllTouch.addEventListener('click', resetAllSets);

  // ----------------------------------------
  // 터치 탭 - 터치 존 탭하면 카운트
  // 센서 불필요, 탭할 때마다 +1
  // 첫 탭 시 자동으로 세션 시작 (타이머 동작)
  // pointerdown 하나만 사용 (click과 중복 방지)
  // ----------------------------------------
  ui.touchZone.addEventListener('pointerdown', (e) => {
    e.preventDefault();
    handleTouchCount();
  });

  // 전체세트 초기화
  ui.btnResetAll.addEventListener('click', resetAllSets);

  // 탭 전환
  document.querySelectorAll('.tab-btn').forEach((btn) => {
    btn.addEventListener('click', () => switchScreen(btn.dataset.screen));
  });

  // 기록 삭제
  ui.btnClearHistory.addEventListener('click', () => {
    if (confirm('모든 운동 기록을 삭제할까요? 되돌릴 수 없습니다.')) clearHistory();
  });

  // 설정 항목들
  ui.cfgSensitivity.addEventListener('input', () => {
    state.config.sensitivity = parseInt(ui.cfgSensitivity.value);
    ui.cfgSensitivityVal.textContent = state.config.sensitivity;
    saveConfig();
  });
  ui.cfgCooldown.addEventListener('input', () => {
    state.config.cooldown = parseInt(ui.cfgCooldown.value);
    ui.cfgCooldownVal.textContent = state.config.cooldown;
    saveConfig();
  });
  ui.cfgSound.addEventListener('change', () => {
    state.config.sound = ui.cfgSound.checked; saveConfig();
  });
  ui.cfgVibrate.addEventListener('change', () => {
    state.config.vibrate = ui.cfgVibrate.checked; saveConfig();
  });
  ui.cfgDebug.addEventListener('change', () => {
    state.config.debug = ui.cfgDebug.checked;
    ui.debugPanel.hidden = !state.config.debug;
    saveConfig();
  });

  // 백그라운드 진입 시 일시정지 + Wake Lock 재요청
  document.addEventListener('visibilitychange', () => {
    if (document.hidden && state.running) pauseWorkout();
    else if (!document.hidden && state.running) requestWakeLock();
  });
}

// ----------------------------------------
// 현재 세트 횟수만 0으로 초기화 (다른 세트·기록 영향 없음)
// ----------------------------------------
function resetCurrentCount() {
  // 전체 삭제가 아니라 1회씩 감소 (오카운트 보정용)
  const set = state.sets[state.currentSetIndex];
  const target = Number(set.target) || 0;
  let now;
  if (isLunge()) {
    const sub = ensureSub(set)[state.currentSide];
    sub.count = Math.max(0, (sub.count || 0) - 1);
    now = sub.count;
    sub.completed = now >= target;
    const both = ensureSub(set);
    set.completed = both.L.completed && both.R.completed;
  } else {
    set.count = Math.max(0, (set.count || 0) - 1);
    now = set.count;
    set.completed = now >= target;
  }
  ui.counterNumber.textContent = String(now);
  if (ui.touchCounterNumber) ui.touchCounterNumber.textContent = String(now);
  saveWorkState();
  renderSetsList();
  hideNotice();
}

// 세트 행 높이 한계값 (CSS px)
// CSS 규격상 1px = 1/96inch ≒ 0.265mm
//  - MIN 36px ≒ 9.5mm  : 글자/입력칸이 잘리지 않는 최소 높이
//  - MAX 44px ≒ 11.6mm : 기존(최대 약 57px ≒ 15mm) 대비 약 3.4mm 축소
// 세로 해상도가 가장 짧은 기기(iPhone SE 568px)부터
// 대형 안드로이드(갤럭시 S26 Ultra 등 950~1000px+)까지
// 합계행 + 1~6세트가 항상 화면 안에 들어오도록 균등 분배 후 이 범위로 clamp.
const SET_ROW_MIN_H = 36;
const SET_ROW_MAX_H = 44;

// 세트 목록의 세로 공간을 1~6세트 행이 균등하게 나눠 갖도록 높이 보정
// (공간이 남으면 확대, 모자라면 축소 → 6세트까지 항상 노출)
function fitSetRows() {
  [ui.setsList, ui.setsListTouch].forEach((list) => {
    try {
      if (!list) return;
      const section = list.parentElement;
      const title = section && section.querySelector('.sets-title');
      if (!section || !title || !section.clientHeight) return;

      const rows = Array.from(list.querySelectorAll('.set-item'));
      if (!rows.length) return;
      rows.forEach((r) => { r.style.height = ''; });

      const GAP = 4;
      const totalRow = list.querySelector('.set-total');
      const totalH = totalRow ? totalRow.offsetHeight : 0;
      const gaps = GAP * (Math.max(list.children.length, 1) - 1);
      const avail = section.clientHeight - title.offsetHeight - 8;  // 제목 여백 + 하단 여백

      const per = Math.floor((avail - totalH - gaps) / rows.length);
      const h = Math.max(SET_ROW_MIN_H, Math.min(SET_ROW_MAX_H, per));
      rows.forEach((r) => { r.style.height = h + 'px'; });
    } catch (e) { /* 레이아웃 보정 실패 시 기본 높이 유지 */ }
  });
}

// ----------------------------------------
// 터치 카운트 처리
// 탭할 때마다 +1, 첫 탭 시 타이머 자동 시작 (센서 불필요)
// ----------------------------------------
function handleTouchCount() {
  // 현재 세트가 비활성/완료면 다음 활성 세트로
  if (!state.sets[state.currentSetIndex].active || state.sets[state.currentSetIndex].completed) {
    const next = findNextActiveSet(state.currentSetIndex);
    if (next === -1) {
      showNotice('진행 가능한 세트가 없습니다. 전체세트 초기화를 눌러주세요.');
      return;
    }
    state.currentSetIndex = next;
    renderSetsList();
    updateCurrentSetInfo();
  }
  // 첫 탭 시 세션 시작 (타이머만, 센서 미사용)
  if (!state.running) {
    state.running = true;
    state.startTime = Date.now() - state.elapsedMs;
    ui.btnStart.textContent = '일시정지';
    ui.btnStart.classList.add('running');
    ui.statusPill.textContent = '운동중';
    ui.statusPill.classList.add('active');
    ui.statusPill.classList.remove('paused');
    if (!state.timerId) state.timerId = setInterval(updateTimer, 200);
    requestWakeLock();
    hideNotice();
  }
  incrementCount();  // 소리/진동/목표도달/자동이동 기존 로직 그대로
}

// ----------------------------------------
// 운동탭 하단 padding 동적 조정
// .bottom-actions가 fixed라서 실제 높이만큼 padding 확보 필요
// 모든 화면 크기·세트 개수에서 마지막 세트가 가려지지 않게 보장
// ----------------------------------------
function adjustWorkoutBottomPadding() {
  const ba = document.querySelector('.bottom-actions');
  const screen = document.getElementById('screen-workout');
  if (!ba || !screen) return;
  // 탭바(안전영역 포함) + bottom-actions 실제 높이 + 여유 12px
  // .tab-bar 높이에 이미 safe-area-bottom이 포함되어 있으므로 중복 계산하지 않음
  const tabbar = document.querySelector('.tab-bar');
  const tabbarH = tabbar ? tabbar.offsetHeight : 64;
  const totalBottom = tabbarH + ba.offsetHeight + 12;
  screen.style.paddingBottom = `${totalBottom}px`;
  requestAnimationFrame(fitSetRows);   // 여백 변경 후 세트 행 높이 재보정
}

// ----------------------------------------
// 서비스 워커 등록
// ----------------------------------------
function registerServiceWorker() {
  if (!('serviceWorker' in navigator)) return;

  // 새 SW가 활성화(controller 교체)되면 1회만 자동 새로고침
  // (최초 설치는 controller가 없었으므로 새로고침하지 않음)
  const hadController = !!navigator.serviceWorker.controller;
  let reloading = false;
  navigator.serviceWorker.addEventListener('controllerchange', () => {
    if (!hadController || reloading) return;
    reloading = true;
    location.reload();
  });

  window.addEventListener('load', () => {
    navigator.serviceWorker.register('./sw.js')
      .then((reg) => {
        console.log('SW 등록 성공:', reg.scope);
        reg.update();
        // 앱이 다시 보일 때마다 업데이트 확인
        document.addEventListener('visibilitychange', () => {
          if (!document.hidden) reg.update();
        });
      })
      .catch((err) => console.warn('SW 등록 실패:', err));
  });
}

// ----------------------------------------
// 초기화
// ----------------------------------------
function init() {
  loadConfig();
  loadWorkState();
  applyConfigToUI();
  bindEvents();
  registerServiceWorker();

  renderSetsList();
  updateCurrentSetInfo();

  // 운동탭 하단 padding 동적 조정 (초기 + 변화 감지)
  adjustWorkoutBottomPadding();
  window.addEventListener('resize', adjustWorkoutBottomPadding);
  window.addEventListener('resize', () => requestAnimationFrame(fitSetRows));
  window.addEventListener('orientationchange', adjustWorkoutBottomPadding);
  // .bottom-actions 자체 크기 변화 감지 (안내문구 표시/숨김, 폰트 등)
  if ('ResizeObserver' in window) {
    const ba = document.querySelector('.bottom-actions');
    if (ba) new ResizeObserver(adjustWorkoutBottomPadding).observe(ba);
  }

  if (!checkSensorSupport()) {
    showNotice('이 기기/브라우저는 움직임 센서를 지원하지 않습니다. 모바일 기기에서 사용해주세요.');
  } else if (typeof DeviceMotionEvent !== 'undefined' &&
             typeof DeviceMotionEvent.requestPermission === 'function') {
    showNotice('시작 버튼을 누르면 iOS에서 센서 권한을 요청합니다.');
  }

  if (location.protocol !== 'https:' &&
      location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') {
    showNotice('센서는 HTTPS에서만 동작합니다. GitHub Pages 등에 배포 후 사용하세요.');
  }
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', init);
} else {
  init();
}
