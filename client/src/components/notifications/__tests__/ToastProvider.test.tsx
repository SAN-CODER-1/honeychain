import { describe, expect, it } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ToastProvider } from '../ToastProvider'
import { useToast } from '../toast-context'

function ToastHarness() {
  const toast = useToast()
  return (
    <div>
      <button type="button" onClick={() => toast.success('Profile saved', 'Your contact details were updated.')}>
        push success
      </button>
      <button type="button" onClick={() => toast.error('Harvest action failed', 'Quantity must be positive.')}>
        push error
      </button>
    </div>
  )
}

describe('ToastProvider', () => {
  it('renders success and error toasts with accessible dismissal', async () => {
    const user = userEvent.setup()
    render(
      <ToastProvider>
        <ToastHarness />
      </ToastProvider>,
    )

    await user.click(screen.getByRole('button', { name: 'push success' }))
    expect(await screen.findByText('Profile saved')).toBeInTheDocument()
    expect(screen.getByText('Your contact details were updated.')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'push error' }))
    expect(await screen.findByText('Harvest action failed')).toBeInTheDocument()
    expect(screen.getByText('Quantity must be positive.')).toBeInTheDocument()

    await user.click(screen.getAllByRole('button', { name: 'Dismiss notification' })[0])
    await waitFor(() => {
      expect(screen.queryByText('Profile saved')).not.toBeInTheDocument()
    })
    expect(screen.getByText('Harvest action failed')).toBeInTheDocument()
  })

  it('throws when useToast is called outside the provider', () => {
    // Silence React's error boundary logging for the expected throw.
    const consoleError = console.error
    console.error = () => {}
    try {
      expect(() => render(<ToastHarness />)).toThrow('useToast must be used within a ToastProvider')
    } finally {
      console.error = consoleError
    }
  })
})
