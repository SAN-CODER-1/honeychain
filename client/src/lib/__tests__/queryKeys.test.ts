import { describe, expect, it } from 'vitest'
import { queryKeys } from '../queryKeys'

describe('queryKeys', () => {
  it('groups every hive query under the hives prefix for invalidation', () => {
    const hiveId = '094a7c6f-fb40-47bc-ba89-3a30f993ba53'
    expect(queryKeys.hives()[0]).toBe('hives')
    expect(queryKeys.hive(hiveId).slice(0, 1)).toEqual(['hives'])
    expect(queryKeys.hiveWeight(hiveId).slice(0, 1)).toEqual(['hives'])
    expect(queryKeys.hiveTelemetry(hiveId, 7).slice(0, 1)).toEqual(['hives'])
    expect(queryKeys.hiveOpenings(hiveId).slice(0, 1)).toEqual(['hives'])
    expect(queryKeys.hiveObservations(hiveId).slice(0, 1)).toEqual(['hives'])
    expect(queryKeys.harvestGoal(hiveId).slice(0, 1)).toEqual(['hives'])
    expect(queryKeys.hivesSummary().slice(0, 1)).toEqual(['hives'])
  })

  it('groups batch list and detail under the batches prefix', () => {
    expect(queryKeys.batches()).toEqual(['batches'])
    expect(queryKeys.batch('batch-1').slice(0, 1)).toEqual(['batches'])
  })

  it('keeps public verification, profile, and notification keys separate', () => {
    expect(queryKeys.publicVerification('HNY-1')).toEqual(['public-verify', 'HNY-1'])
    expect(queryKeys.profile()).toEqual(['me'])
    expect(queryKeys.notifications()).toEqual(['notifications'])
  })
})
