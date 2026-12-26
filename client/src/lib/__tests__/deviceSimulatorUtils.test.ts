import { describe, expect, it } from 'vitest'
import {
  describeDeviceError,
  formatLogBody,
  redactBody,
  redactHeaders,
  type SimFetchResult,
} from '../deviceSimulatorUtils'

describe('device simulator redaction', () => {
  it('redacts tokens and secrets from response bodies recursively', () => {
    const result = redactBody({
      status: 'provisioned',
      device_token: 'secret-device-token',
      nested: { setup_token: 'secret-setup-token', pin: '638291', label: 'HC-SIM-1' },
    })
    expect(result).toEqual({
      status: 'provisioned',
      device_token: '[redacted]',
      nested: { setup_token: '[redacted]', pin: '[redacted]', label: 'HC-SIM-1' },
    })
  })

  it('redacts authentication headers but preserves content type', () => {
    expect(redactHeaders({
      'Content-Type': 'application/json',
      'X-Device-Token': 'abc',
      'X-Device-Setup-Token': 'def',
      Authorization: 'Bearer xyz',
    })).toEqual({
      'Content-Type': 'application/json',
      'X-Device-Token': '[redacted]',
      'X-Device-Setup-Token': '[redacted]',
      Authorization: '[redacted]',
    })
  })

  it('formats request and response bodies for the log panel', () => {
    expect(formatLogBody({ status: 'ok' })).toBe('{\n  "status": "ok"\n}')
    expect(formatLogBody('plain text')).toBe('plain text')
    expect(formatLogBody(null)).toBe('')
  })
})

describe('device simulator error guidance', () => {
  const base: SimFetchResult = { status: 0, ok: false, body: null, text: '' }

  it('explains consumed setup tokens on status polls', () => {
    const message = describeDeviceError(
      { ...base, status: 401, body: { error: 'Invalid setup token' } },
      'status',
    )
    expect(message).toContain('single-use')
  })

  it('explains duplicate or already-connected devices on 409', () => {
    const message = describeDeviceError(
      { ...base, status: 409, body: { error: 'Device is already waiting to be connected' } },
      'bootstrap',
    )
    expect(message).toContain('already waiting to be connected')
    expect(message).toContain('Generate a fresh device')
  })

  it('explains rate limiting and device token rejection', () => {
    expect(describeDeviceError({ ...base, status: 429 }, 'ingest')).toContain('Retry-After')
    expect(describeDeviceError({ ...base, status: 401, body: { error: 'Invalid device' } }, 'ingest'))
      .toContain('Device token rejected')
  })

  it('surfaces network failures without inventing a status', () => {
    expect(describeDeviceError({ ...base, networkError: 'Unable to reach the Honey Chain server.' }, 'bootstrap'))
      .toBe('Unable to reach the Honey Chain server.')
  })
})
