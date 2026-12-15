import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MeetingMediaController } from '@/utils/meetingRecorder'

describe('M3 浏览器录制引擎与资源释放', () => {
  let lastRecorderOptions: MediaRecorderOptions | undefined
  let stoppedTracksCount = 0
  let audioContextsClosed = 0

  beforeEach(() => {
    vi.clearAllMocks()
    lastRecorderOptions = undefined
    stoppedTracksCount = 0
    audioContextsClosed = 0

    // Mock Canvas 2D Context & captureStream
    HTMLCanvasElement.prototype.getContext = vi.fn().mockReturnValue({
      createLinearGradient: () => ({ addColorStop: vi.fn() }),
      fillRect: vi.fn(),
      fillText: vi.fn(),
      drawImage: vi.fn(),
      save: vi.fn(),
      restore: vi.fn(),
      beginPath: vi.fn(),
      moveTo: vi.fn(),
      arcTo: vi.fn(),
      closePath: vi.fn(),
      clip: vi.fn(),
      stroke: vi.fn()
    }) as any

    ;(HTMLCanvasElement.prototype as any).captureStream = vi.fn().mockImplementation(() =>
      createMockMediaStream('canvas-video', true, false)
    )
    HTMLMediaElement.prototype.play = vi.fn().mockResolvedValue(undefined)
    HTMLMediaElement.prototype.load = vi.fn()
    Object.defineProperty(HTMLMediaElement.prototype, 'srcObject', {
      configurable: true,
      writable: true,
      value: null
    })

    // Mock Web Audio API
    ;(globalThis as any).AudioContext = class MockAudioContext {
      state = 'running'
      currentTime = 0
      createMediaStreamDestination() {
        return { stream: createMockMediaStream('mixed-audio', false, true) }
      }
      createAnalyser() {
        return {
          fftSize: 256,
          frequencyBinCount: 128,
          getByteFrequencyData: (arr: Uint8Array) => arr.fill(64)
        }
      }
      createOscillator() {
        return { connect: vi.fn(), start: vi.fn() }
      }
      createGain() {
        return {
          gain: { value: 1, setValueAtTime: vi.fn() },
          connect: vi.fn()
        }
      }
      createMediaStreamSource() {
        return { connect: vi.fn(), disconnect: vi.fn() }
      }
      resume() {
        return Promise.resolve()
      }
      close() {
        audioContextsClosed++
        this.state = 'closed'
        return Promise.resolve()
      }
    }

    // Mock MediaStream & MediaRecorder
    ;(globalThis as any).MediaStream = class MockMediaStream {
      private tracks: any[]
      constructor(tracks: any[] = []) {
        this.tracks = tracks
      }
      getTracks() {
        return this.tracks
      }
      getVideoTracks() {
        return this.tracks.filter((t) => t.kind === 'video')
      }
      getAudioTracks() {
        return this.tracks.filter((t) => t.kind === 'audio')
      }
    }

    ;(globalThis as any).MediaRecorder = class MockMediaRecorder {
      static isTypeSupported = vi.fn((mime: string) => mime.includes('vp8'))
      state = 'inactive'
      mimeType: string
      ondataavailable: ((e: any) => void) | null = null
      onstop: (() => void) | null = null

      constructor(_stream: any, options?: MediaRecorderOptions) {
        lastRecorderOptions = options
        this.mimeType = options?.mimeType || 'video/webm'
      }
      start() {
        this.state = 'recording'
        this.ondataavailable?.({ data: new Blob(['webm-chunk'], { type: this.mimeType }) })
      }
      stop() {
        this.state = 'inactive'
        this.onstop?.()
      }
    }
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  function createMockTrack(kind: 'video' | 'audio', label: string) {
    return {
      kind,
      label,
      enabled: true,
      onended: null as (() => void) | null,
      stop: vi.fn(() => {
        stoppedTracksCount += 1
      })
    }
  }

  function createMockMediaStream(label: string, hasVideo: boolean, hasAudio: boolean) {
    const tracks: any[] = []
    if (hasVideo) tracks.push(createMockTrack('video', `${label}-v`))
    if (hasAudio) tracks.push(createMockTrack('audio', `${label}-a`))
    return new (globalThis as any).MediaStream(tracks)
  }

  it('M3-TC-02 ~ M3-TC-04: 多源采集、无摄像头优雅降级、会中静音切换及 dispose 硬件资源彻底释放', async () => {
    const screenStream = createMockMediaStream('screen', true, true)
    const micStream = createMockMediaStream('mic', false, true)

    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getDisplayMedia: vi.fn().mockResolvedValue(screenStream),
        // 模拟无摄像头硬件（拒绝/不存在）但麦克风可用
        getUserMedia: vi.fn().mockImplementation((constraints: any) => {
          if (constraints?.video) {
            return Promise.reject(new Error('NotFoundError: Requested camera device not found'))
          }
          return Promise.resolve(micStream)
        })
      }
    })

    const controller = new MeetingMediaController(1280, 720)
    const levels: number[] = []
    let screenEndedNotified = false

    const res = await controller.start({
      enableScreen: true,
      enableCamera: true,
      enableMic: true,
      onAudioLevel: (lvl) => levels.push(lvl),
      onScreenEnded: () => {
        screenEndedNotified = true
      }
    })

    // M3-TC-03: 无摄像头优雅降级并产生警告，屏幕与麦克风正常激活
    expect(res.screenActive).toBe(true)
    expect(res.cameraActive).toBe(false)
    expect(res.micActive).toBe(true)
    expect(res.warnings.some((w) => w.includes('摄像头'))).toBe(true)

    // M3-TC-04: 会中静音切换与浏览器原生停止共享回调不断流
    const afterMute = await controller.toggleMic()
    expect(afterMute).toBe(false)
    const afterUnmute = await controller.toggleMic()
    expect(afterUnmute).toBe(true)

    screenStream.getVideoTracks()[0].onended()
    expect(screenEndedNotified).toBe(true)

    // ADV-12: 停止并构建录制 Blob 后，所有轨道与 AudioContext 均被彻底关闭释放
    const blob = await controller.stopAndBuildBlob()
    expect(blob.size).toBeGreaterThan(0)
    expect(audioContextsClosed).toBe(1)
    expect(stoppedTracksCount).toBeGreaterThanOrEqual(3)
  })

  it('ADV-09: 会员 60 分钟长录制码率体积上限应与后端 500MB Multipart 上传限制相匹配', async () => {
    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getDisplayMedia: vi.fn().mockResolvedValue(createMockMediaStream('scr', true, false)),
        getUserMedia: vi.fn().mockResolvedValue(createMockMediaStream('mic', false, true))
      }
    })

    const controller = new MeetingMediaController(1280, 720)
    await controller.start({ enableScreen: true, enableCamera: false, enableMic: true })
    await controller.stopAndBuildBlob()

    expect(lastRecorderOptions?.videoBitsPerSecond).toBeGreaterThan(0)
    const configuredBps = lastRecorderOptions!.videoBitsPerSecond!
    const maxMemberDurationSec = 3600 // 会员最长 60 分钟
    const maxEstimatedSizeMB = (configuredBps * maxMemberDurationSec) / 8 / (1024 * 1024)
    const backendMultipartMaxMB = 500

    // 高标准预期：60 分钟满码率录制体积必须控制在后端 500MB 上传限制以内，避免录满 1 小时上传触发 413 失败
    expect(maxEstimatedSizeMB).toBeLessThanOrEqual(backendMultipartMaxMB)
  })

  it.each(['video/webm;codecs=vp8,opus', 'video/webm;codecs=vp9,opus', 'video/webm'])(
    'ADV-15 浏览器只支持 %s 时录制器与输出 Blob 使用协商后的类型',
    async supported => {
      vi.mocked(MediaRecorder.isTypeSupported).mockImplementation(type => type === supported)
      const controller = new MeetingMediaController()
      await controller.start({ enableScreen: false, enableCamera: false, enableMic: false })
      const blob = await controller.stopAndBuildBlob()
      expect(lastRecorderOptions?.mimeType).toBe(supported)
      expect(blob.type).toBe(supported)
      expect(blob.size).toBeGreaterThan(0)
    }
  )

  it('ADV-12 五次录制与停止都应释放屏幕、摄像头、麦克风、预览轨道、混音和计时器', async () => {
    vi.useFakeTimers()
    const timersAtStart = vi.getTimerCount()
    for (let cycle = 1; cycle <= 5; cycle++) {
      const screen = createMockMediaStream('screen', true, true)
      const camera = createMockMediaStream('camera', true, false)
      const mic = createMockMediaStream('mic', false, true)
      Object.defineProperty(navigator, 'mediaDevices', {
        configurable: true,
        value: {
          getDisplayMedia: vi.fn().mockResolvedValue(screen),
          getUserMedia: vi.fn().mockResolvedValueOnce(camera).mockResolvedValueOnce(mic)
        }
      })
      const controller = new MeetingMediaController()
      const level = vi.fn()
      const state = await controller.start({
        enableScreen: true, enableCamera: true, enableMic: true, onAudioLevel: level
      })
      expect(state.warnings).toEqual([])
      expect(HTMLCanvasElement.prototype.captureStream).toHaveBeenCalledWith(24)
      vi.advanceTimersByTime(125)
      expect(level).toHaveBeenCalledWith(50)
      await controller.stopAndBuildBlob()
      for (const stream of [screen, camera, mic, state.previewStream]) {
        for (const track of stream.getTracks()) expect(track.stop).toHaveBeenCalledTimes(1)
      }
      expect(stoppedTracksCount).toBe(6 * cycle)
      expect(audioContextsClosed).toBe(cycle)
      expect(vi.getTimerCount()).toBe(timersAtStart)
    }
  })
})
