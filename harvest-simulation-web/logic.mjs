export const BASELINE_KG = 25
export const TARGET_KG = 10
export const INITIAL_WEIGHT_KG = 34.6

export function round(value, digits = 1) {
  const factor = 10 ** digits
  return Math.round(value * factor) / factor
}

/**
 * Local-only estimate. A real ESP32 load cell measures total hive weight,
 * so this figure is advisory and is never used as a harvested quantity.
 */
export function calculateEstimate(weightKg, baselineKg = BASELINE_KG, targetKg = TARGET_KG) {
  const increase = round(Math.max(0, weightKg - baselineKg))
  const progress = targetKg > 0 ? round((increase / targetKg) * 100) : 0
  return { increase, progress }
}

export function stateForProgress(progress) {
  if (progress >= 100) {
    return {
      key: 'goal_reached',
      message: 'Goal Reached — inspect the hive, then start the harvest.',
    }
  }
  if (progress >= 95) {
    return {
      key: 'prepare',
      message: 'Prepare for harvesting — 95% threshold reached.',
    }
  }
  return {
    key: 'monitoring',
    message: 'Monitoring estimated honey accumulation.',
  }
}

export function dashboardMessage(progress) {
  return progress >= 95 ? 'Harvest preparation recommended' : 'Monitoring estimated accumulation'
}
