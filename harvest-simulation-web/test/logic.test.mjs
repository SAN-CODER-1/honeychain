import assert from 'node:assert/strict'
import test from 'node:test'
import {
  BASELINE_KG,
  INITIAL_WEIGHT_KG,
  TARGET_KG,
  calculateEstimate,
  dashboardMessage,
  stateForProgress,
} from '../logic.mjs'

test('initial example matches the requested figures', () => {
  assert.equal(BASELINE_KG, 25)
  assert.equal(TARGET_KG, 10)
  assert.equal(INITIAL_WEIGHT_KG, 34.6)
  assert.deepEqual(calculateEstimate(INITIAL_WEIGHT_KG), { increase: 9.6, progress: 96 })
  assert.equal(dashboardMessage(96), 'Harvest preparation recommended')
  assert.equal(stateForProgress(96).message, 'Prepare for harvesting — 95% threshold reached.')
})

test('95 percent threshold produces the prepare message', () => {
  const estimate = calculateEstimate(34.5)
  assert.equal(estimate.progress, 95)
  assert.equal(stateForProgress(estimate.progress).key, 'prepare')
})

test('100 percent produces goal reached', () => {
  const estimate = calculateEstimate(35)
  assert.equal(estimate.increase, 10)
  assert.equal(estimate.progress, 100)
  assert.match(stateForProgress(estimate.progress).message, /^Goal Reached/)
})

test('weight below baseline never becomes a negative estimate', () => {
  assert.deepEqual(calculateEstimate(24), { increase: 0, progress: 0 })
  assert.equal(stateForProgress(0).key, 'monitoring')
})

test('an invalid target never divides by zero', () => {
  assert.deepEqual(calculateEstimate(34.6, 25, 0), { increase: 9.6, progress: 0 })
})
