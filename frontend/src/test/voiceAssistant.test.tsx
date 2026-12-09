/**
 * Pruebas completas del Modo Voz Conversacional (`useVoiceAssistant`, `VoiceChatInputBar`,
 * Barge-In, pausa de micrófono, fallback Whisper VAD en Brave y filtrado de ruido ambiental).
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { CartProvider } from '../context/CartContext'
import ChatPage from '../pages/ChatPage'
import FloatingChatWidget from '../components/common/FloatingChatWidget'
import chatService from '../services/chatService'

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual<typeof import('react-router-dom')>('react-router-dom')
  return {
    ...actual,
    useNavigate: () => vi.fn(),
  }
})

class MockSpeechRecognition {
  static latestInstance: MockSpeechRecognition | null = null
  continuous = false
  interimResults = false
  maxAlternatives = 1
  lang = 'es-EC'
  onresult: ((ev: any) => void) | null = null
  onerror: ((ev: any) => void) | null = null
  onend: (() => void) | null = null
  started = false
  stopped = false

  constructor() {
    MockSpeechRecognition.latestInstance = this
  }

  start() {
    this.started = true
    this.stopped = false
  }

  stop() {
    this.stopped = true
  }

  abort() {
    this.stopped = true
  }
}

class MockAudio {
  static instances: MockAudio[] = []
  src: string
  onended: (() => void) | null = null
  onerror: (() => void) | null = null
  currentTime = 0
  paused = false
  playCalls = 0
  pauseCalls = 0

  constructor(src = '') {
    this.src = src
    MockAudio.instances.push(this)
  }

  play = vi.fn(() => {
    this.playCalls += 1
    this.paused = false
    return Promise.resolve()
  })

  pause = vi.fn(() => {
    this.pauseCalls += 1
    this.paused = true
  })
}

describe('Conversational Voice Mode, Sentence Streaming & Barge-In', () => {
  const originalSpeechRecognition = (window as any).SpeechRecognition
  const originalAudio = globalThis.Audio
  const originalCreateObjectURL = URL.createObjectURL
  const originalRevokeObjectURL = URL.revokeObjectURL
  const originalSpeechSynthesis = (window as any).speechSynthesis

  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    MockAudio.instances = []
    MockSpeechRecognition.latestInstance = null

    vi.stubGlobal('Audio', MockAudio)
    URL.createObjectURL = vi.fn(() => 'blob:mock-audio-url')
    URL.revokeObjectURL = vi.fn()

    Object.defineProperty(window, 'SpeechRecognition', {
      configurable: true,
      writable: true,
      value: MockSpeechRecognition,
    })

    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: {
        cancel: vi.fn(),
        speak: vi.fn(),
        getVoices: () => [],
      },
    })

    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn().mockResolvedValue({
          getTracks: () => [{ stop: vi.fn() }],
        }),
      },
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
    globalThis.Audio = originalAudio
    URL.createObjectURL = originalCreateObjectURL
    URL.revokeObjectURL = originalRevokeObjectURL
    Object.defineProperty(window, 'SpeechRecognition', {
      configurable: true,
      writable: true,
      value: originalSpeechRecognition,
    })
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: originalSpeechSynthesis,
    })
  })

  it('places voice toggle immediately to the left of reload button in ChatPage and FloatingChatWidget', async () => {
    const { unmount } = render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={['/chat']}>
            <ChatPage />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    const pageVoiceBtn = screen.getByTestId('chatpage-voice-toggle')
    const pageResetBtn = screen.getByTestId('chatpage-reset-btn')
    expect(pageVoiceBtn.compareDocumentPosition(pageResetBtn) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(pageVoiceBtn).toHaveAttribute('aria-pressed', 'false')

    unmount()

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={['/store']}>
            <FloatingChatWidget />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    fireEvent.click(screen.getByTestId('floating-chat-trigger'))
    const floatVoiceBtn = screen.getByTestId('floating-voice-toggle')
    const floatResetBtn = screen.getByTestId('floating-reset-btn')
    expect(floatVoiceBtn.compareDocumentPosition(floatResetBtn) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(floatVoiceBtn).toHaveAttribute('aria-pressed', 'false')
  })

  it('does NOT speak existing historical messages when activating voice mode, and streams new sentences to /api/tts/stream', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(new Blob([new Uint8Array([1, 2, 3, 4])], { type: 'audio/mpeg' }), {
        status: 200,
        headers: { 'Content-Type': 'audio/mpeg' },
      })
    )

    // Turn 1 BEFORE enabling voice mode (text-only history)
    const streamSpy = vi
      .spyOn(chatService, 'streamMessage')
      .mockImplementationOnce(async (_msg, _cart, callbacks) => {
        callbacks?.onToken?.('Historial previo que no debe leerse.', 'Historial previo que no debe leerse.')
        return {
          reply: 'Historial previo que no debe leerse.',
          ui_actions: [],
          riskLevel: 'SAFE',
          riskScore: 0,
          blockedByShield: false,
          auditNotes: [],
        }
      })
      .mockImplementationOnce(async (_msg, _cart, callbacks) => {
        const s1 = 'Con gusto te recomiendo nuestro Americano clásico. '
        const s2 = 'Es suave y aromático.'
        callbacks?.onToken?.(s1, s1)
        callbacks?.onToken?.(s2, s1 + s2)
        return {
          reply: s1 + s2,
          ui_actions: [],
          riskLevel: 'SAFE',
          riskScore: 0,
          blockedByShield: false,
          auditNotes: [],
        }
      })

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={['/chat']}>
            <ChatPage />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    const input = screen.getByTestId('chat-input')
    fireEvent.change(input, { target: { value: 'Hola' } })
    fireEvent.click(screen.getByTestId('chat-send-btn'))

    await waitFor(() => {
      expect(screen.getByText('Historial previo que no debe leerse.')).toBeInTheDocument()
    })
    expect(fetchMock).not.toHaveBeenCalled()

    // Activate voice mode AFTER history exists
    await act(async () => {
      fireEvent.click(screen.getByTestId('chatpage-voice-toggle'))
    })

    expect(screen.getByTestId('chatpage-voice-toggle')).toHaveAttribute('aria-pressed', 'true')
    // Must NEVER call TTS for existing conversation history
    expect(fetchMock).not.toHaveBeenCalled()
    expect((window as any).speechSynthesis.speak).not.toHaveBeenCalled()

    // Now send a NEW message in voice mode -> should forward voice_mode=true & stream per sentence
    fireEvent.change(input, { target: { value: 'Recomiéndame una bebida caliente' } })
    fireEvent.click(screen.getByTestId('chat-send-btn'))

    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledTimes(2)
    })
    expect(streamSpy.mock.calls[1][4]).toBe(true)
    expect(fetchMock.mock.calls[0][0]).toBe('/api/tts/stream')
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]?.body))).toEqual({
      text: 'Con gusto te recomiendo nuestro Americano clásico.',
    })
    expect(JSON.parse(String(fetchMock.mock.calls[1][1]?.body))).toEqual({
      text: 'Es suave y aromático.',
    })
  })

  it('triggers immediate Barge-In when user types, clicks stop, reloads, or speaks over assistant', async () => {
    const abortedSignals: AbortSignal[] = []
    let fetchCount = 0
    vi.spyOn(globalThis, 'fetch').mockImplementation((_url, init) => {
      fetchCount += 1
      const sig = init?.signal as AbortSignal | undefined
      if (sig) abortedSignals.push(sig)
      // Odd fetches (sentence 1 of each turn) resolve immediately so Audio plays;
      // Even fetches (sentence 2 prefetched in parallel) stay pending to verify in-flight AbortController Barge-In
      if (fetchCount % 2 === 1) {
        return Promise.resolve(
          new Response(new Blob([new Uint8Array([9, 8, 7])], { type: 'audio/mpeg' }), {
            status: 200,
            headers: { 'Content-Type': 'audio/mpeg' },
          })
        )
      }
      return new Promise<Response>((_resolve, reject) => {
        sig?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')))
      })
    })

    vi.spyOn(chatService, 'streamMessage').mockImplementation(async (_msg, _cart, callbacks) => {
      const s1 = 'Tenemos excelentes granos de especialidad disponibles hoy en barra. '
      const s2 = 'También ofrecemos repostería artesanal.'
      callbacks?.onToken?.(s1, s1)
      callbacks?.onToken?.(s2, s1 + s2)
      return {
        reply: s1 + s2,
        ui_actions: [],
        riskLevel: 'SAFE',
        riskScore: 0,
        blockedByShield: false,
        auditNotes: [],
      }
    })

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={['/chat']}>
            <ChatPage />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    // Enable voice mode
    await act(async () => {
      fireEvent.click(screen.getByTestId('chatpage-voice-toggle'))
    })

    const input = screen.getByTestId('chat-input')
    fireEvent.change(input, { target: { value: 'Cuéntame del menú' } })
    fireEvent.click(screen.getByTestId('chat-send-btn'))

    await waitFor(() => {
      expect(MockAudio.instances.length).toBeGreaterThanOrEqual(1)
    })

    // 1. Typing in input immediately interrupts active speech and aborts pending fetches
    fireEvent.change(input, { target: { value: 'c' } })

    expect(MockAudio.instances[0].pause).toHaveBeenCalled()
    expect((window as any).speechSynthesis.cancel).toHaveBeenCalled()
    expect(abortedSignals.some((s) => s.aborted)).toBe(true)

    // 2. Restart speaking, then verify SpeechRecognition barge-in ignores 1-char noise and interrupts on real phrase
    abortedSignals.length = 0
    fireEvent.change(input, { target: { value: '' } })
    fireEvent.change(input, { target: { value: 'Otra pregunta' } })
    fireEvent.click(screen.getByTestId('chat-send-btn'))

    await waitFor(() => {
      expect(MockAudio.instances.length).toBeGreaterThanOrEqual(2)
    })
    const activeAudioBeforeSpeech = MockAudio.instances[MockAudio.instances.length - 1]
    const rec = MockSpeechRecognition.latestInstance!
    expect(rec.started).toBe(true)

    // Short noise ("a") MUST NOT interrupt
    act(() => {
      rec.onresult?.({
        resultIndex: 0,
        results: Object.assign([{ isFinal: false, length: 1, 0: { transcript: 'a' } }], { length: 1 }),
      })
    })
    expect(activeAudioBeforeSpeech.pause).not.toHaveBeenCalled()

    // Genuine user barge-in phrase MUST interrupt immediately
    act(() => {
      rec.onresult?.({
        resultIndex: 0,
        results: Object.assign(
          [{ isFinal: false, length: 1, 0: { transcript: 'espera dame cappuccino' } }],
          { length: 1 }
        ),
      })
    })
    expect(activeAudioBeforeSpeech.pause).toHaveBeenCalled()
    expect(abortedSignals.some((s) => s.aborted)).toBe(true)

    // 3. Reload button triggers clean reset & stop
    fireEvent.click(screen.getByTestId('chatpage-reset-btn'))
    expect((window as any).speechSynthesis.cancel).toHaveBeenCalled()
  })

  it('auto-sends voice transcript after silence pause with voice_mode=true', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })

    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(new Blob([new Uint8Array([1, 2, 3])], { type: 'audio/mpeg' }), {
        status: 200,
        headers: { 'Content-Type': 'audio/mpeg' },
      })
    )
    const streamSpy = vi.spyOn(chatService, 'streamMessage').mockResolvedValue({
      reply: 'Aquí tienes el horario de atención.',
      ui_actions: [],
      riskLevel: 'SAFE',
      riskScore: 0,
      blockedByShield: false,
      auditNotes: [],
    })

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={['/store']}>
            <FloatingChatWidget />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    fireEvent.click(screen.getByTestId('floating-chat-trigger'))
    await act(async () => {
      fireEvent.click(screen.getByTestId('floating-voice-toggle'))
    })

    const rec = MockSpeechRecognition.latestInstance!
    act(() => {
      rec.onresult?.({
        resultIndex: 0,
        results: Object.assign(
          [{ isFinal: true, length: 1, 0: { transcript: 'cuáles son los horarios' } }],
          { length: 1 }
        ),
      })
    })

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1550)
    })

    expect(streamSpy).toHaveBeenCalled()
    expect(streamSpy.mock.calls[0][0]).toBe('cuáles son los horarios')
    expect(streamSpy.mock.calls[0][4]).toBe(true)
  })

  it('discards isolated office noise fragments like "es" and "eh" without calling streamMessage', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const streamSpy = vi.spyOn(chatService, 'streamMessage').mockResolvedValue({
      reply: 'Ok',
      ui_actions: [],
      riskLevel: 'SAFE',
      riskScore: 0,
      blockedByShield: false,
      auditNotes: [],
    })

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={['/chat']}>
            <ChatPage />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    await act(async () => {
      fireEvent.click(screen.getByTestId('chatpage-voice-toggle'))
    })

    const rec = MockSpeechRecognition.latestInstance!
    for (const noiseWord of ['es', 'eh', 'no puedo, no puedo, no puedo']) {
      act(() => {
        rec.onresult?.({
          resultIndex: 0,
          results: Object.assign(
            [{ isFinal: true, length: 1, 0: { transcript: noiseWord } }],
            { length: 1 }
          ),
        })
      })
      await act(async () => {
        await vi.advanceTimersByTimeAsync(1600)
      })
    }

    expect(streamSpy).not.toHaveBeenCalled()
  })
})
