import {
  BASELINE_KG,
  INITIAL_WEIGHT_KG,
  TARGET_KG,
  calculateEstimate,
  dashboardMessage as dashboardMessageFor,
  round,
  stateForProgress,
} from './logic.mjs'

const state = {
  weight: INITIAL_WEIGHT_KG,
  baseline: BASELINE_KG,
  target: TARGET_KG,
  streaming: false,
  sessionStarted: false,
  timer: null,
}

const el = id => document.getElementById(id)

function text(id, value) {
  const node = el(id)
  if (node) node.textContent = value
}

function formatKg(value) {
  return Number.isInteger(value) ? String(value) : value.toFixed(1)
}

function currentEstimate() {
  return calculateEstimate(state.weight, state.baseline, state.target)
}

function render() {
  const { increase, progress } = currentEstimate()
  const status = stateForProgress(progress)
  const width = Math.max(0, Math.min(100, progress))

  text('latestWeight', `${state.weight.toFixed(1)} kg`)
  text('baselineLabel', `Baseline ${formatKg(state.baseline)} kg · Target ${formatKg(state.target)} kg`)
  text('increaseValue', `${increase.toFixed(1)} kg`)
  text('targetValue', `${formatKg(state.target)} kg`)
  text('progressValue', `${progress.toFixed(0)}%`)

  const progressBar = el('progressBar')
  progressBar.style.width = `${width}%`
  progressBar.className = `progress-fill ${status.key === 'reached' ? 'reached' : status.key === 'prepare' ? 'prepare' : ''}`
  el('progressTrack').setAttribute('aria-valuenow', String(progress.toFixed(0)))

  const stateMessage = el('stateMessage')
  stateMessage.textContent = status.message
  stateMessage.className = `state-box ${status.key === 'reached' ? 'reached' : status.key === 'monitoring' ? 'monitoring' : ''}`

  el('startSession').disabled = progress < 95 || state.sessionStarted
  el('startDashboard').disabled = progress < 95 || state.sessionStarted
  el('toggleStream').textContent = state.streaming ? 'Pause stream' : 'Stream every 3s'

  text('dashboardMessage', dashboardMessageFor(progress))
  text(
    'estimateFootnote',
    `*Estimate = latest simulated weight (${state.weight.toFixed(1)} kg in the example) − baseline (${formatKg(state.baseline)} kg) = ${increase.toFixed(1)} kg; ` +
      `${increase.toFixed(1)} / ${formatKg(state.target)} × 100 = ${progress.toFixed(0)}%. ` +
      'A real beekeeper must confirm the actual collected quantity.',
  )
}

function applyManualWeight() {
  const value = Number(el('weightInput').value)
  if (!Number.isFinite(value) || value < 0) {
    text('sessionNotice', 'Enter a weight of zero or greater.')
    return
  }
  state.weight = round(value)
  el('weightInput').value = state.weight.toFixed(1)
  state.sessionStarted = false
  text('sessionNotice', '')
  text('dashboardNotice', '')
  render()
}

function toggleStream() {
  if (state.streaming) {
    window.clearInterval(state.timer)
    state.streaming = false
    state.timer = null
  } else {
    state.streaming = true
    state.timer = window.setInterval(() => {
      state.weight = round(state.weight + 0.1)
      el('weightInput').value = state.weight.toFixed(1)
      state.sessionStarted = false
      render()
    }, 3000)
  }
  render()
}

function startSession(source) {
  if (currentEstimate().progress < 95) return
  state.sessionStarted = true
  render()
  if (source === 'dashboard') {
    text('dashboardNotice', 'Simulation only — no harvest or batch was created.')
  }
  text('sessionNotice', 'Simulated session started. No session, harvest, or batch was created.')
}

function openGoalEditor() {
  el('goalTargetInput').value = String(state.target)
  el('goalBaselineInput').value = String(state.baseline)
  el('goalEditor').hidden = false
  text('sessionNotice', '')
  text('dashboardNotice', '')
}

function saveGoal() {
  const target = Number(el('goalTargetInput').value)
  const baseline = Number(el('goalBaselineInput').value)
  if (!Number.isFinite(target) || target <= 0) {
    text('sessionNotice', 'Target must be greater than zero.')
    return
  }
  if (!Number.isFinite(baseline) || baseline < 0) {
    text('sessionNotice', 'Baseline must be zero or greater.')
    return
  }
  state.target = round(target)
  state.baseline = round(baseline)
  state.sessionStarted = false
  el('goalEditor').hidden = true
  render()
}

el('applyReading').addEventListener('click', applyManualWeight)
el('toggleStream').addEventListener('click', toggleStream)
el('startSession').addEventListener('click', () => startSession('phone'))
el('startDashboard').addEventListener('click', () => startSession('dashboard'))
el('editGoal').addEventListener('click', openGoalEditor)
el('editDashboard').addEventListener('click', openGoalEditor)
el('saveGoal').addEventListener('click', saveGoal)
el('cancelGoal').addEventListener('click', () => { el('goalEditor').hidden = true })

render()
