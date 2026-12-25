import { describe, expect, it } from 'vitest'
import {
  formatHumidity,
  formatOrDash,
  formatTemp,
  formatWeight,
  getStatusBg,
  getStatusColor,
  isActiveBatchStatus,
  isHarvestReadyStatus,
  truncateHash,
} from '../utils'

describe('utils', () => {
  it('truncates long hashes and leaves short ones unchanged', () => {
    expect(truncateHash('0x1234567890abcdef1234567890abcdef')).toBe('0x1234...abcdef')
    expect(truncateHash('short')).toBe('short')
    expect(truncateHash('')).toBe('')
  })

  it('formats measurements with units', () => {
    expect(formatWeight(12.5)).toBe('12.5 kg')
    expect(formatTemp(34.26)).toBe('34.3°C')
    expect(formatHumidity(61.4)).toBe('61%')
  })

  it('returns an em-dash for missing or non-finite values', () => {
    expect(formatOrDash(null, formatWeight)).toBe('—')
    expect(formatOrDash(undefined, formatTemp)).toBe('—')
    expect(formatOrDash(Number.NaN, formatHumidity)).toBe('—')
    expect(formatOrDash(8, formatWeight)).toBe('8 kg')
  })

  it('maps status names to text and background classes', () => {
    expect(getStatusColor('healthy')).toBe('text-sage-600')
    expect(getStatusColor('warning')).toBe('text-amber-600')
    expect(getStatusColor('critical')).toBe('text-red-600')
    expect(getStatusColor('unknown')).toBe('text-gray-500')

    expect(getStatusBg('verified')).toBe('bg-sage-50 border-sage-200')
    expect(getStatusBg('in_progress')).toBe('bg-amber-50 border-amber-200')
    expect(getStatusBg('failed')).toBe('bg-red-50 border-red-200')
    expect(getStatusBg('other')).toBe('bg-gray-50 border-gray-200')
  })

  it('classifies batch statuses correctly', () => {
    expect(isHarvestReadyStatus('curing')).toBe(true)
    expect(isHarvestReadyStatus('packaged')).toBe(false)
    expect(isHarvestReadyStatus('completed')).toBe(false)

    expect(isActiveBatchStatus('packaged')).toBe(true)
    expect(isActiveBatchStatus('dispatched')).toBe(false)
    expect(isActiveBatchStatus('archived')).toBe(false)
  })
})
