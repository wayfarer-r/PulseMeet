/**
 * 麦克风预检与电平计算工具：
 * - 支持会前独立“测试麦克风”，实时显示输入电平与设备名称；
 * - 统一将浏览器媒体异常翻译为用户可执行的中文排查提示。
 */

export interface AudioInputDevice {
  deviceId: string
  label: string
}

/**
 * 计算音频电平（0-100）：
 * - 优先使用时域 RMS -> dB 映射，语音电平更灵敏、动态更明显；
 * - 环境不支持时回退到频域均值算法。
 */
export function computeAudioLevel(
  analyser: AnalyserNode,
  freqBuf: Uint8Array,
  timeBuf?: Float32Array
): number {
  if (timeBuf && typeof analyser.getFloatTimeDomainData === 'function') {
    ;(analyser.getFloatTimeDomainData as (array: Float32Array) => void)(timeBuf)
    let sumSquares = 0
    for (let i = 0; i < timeBuf.length; i++) {
      sumSquares += timeBuf[i] * timeBuf[i]
    }
    const rms = Math.sqrt(sumSquares / timeBuf.length)
    if (rms <= 0.0005) return 0
    const db = 20 * Math.log10(rms)
    // -60dB 映射为 0，-10dB 及以上映射为 100
    return Math.max(0, Math.min(100, Math.round(((db + 60) / 50) * 100)))
  }

  ;(analyser.getByteFrequencyData as (array: Uint8Array) => void)(freqBuf)
  let sum = 0
  for (let i = 0; i < freqBuf.length; i++) sum += freqBuf[i]
  const avg = sum / Math.max(1, freqBuf.length)
  return Math.min(100, Math.round((avg / 128) * 100))
}

/**
 * 将 getUserMedia / AudioContext 抛出的异常翻译为清晰可执行的排查提示
 */
export function describeMicError(err: unknown): string {
  const e = err as { name?: string; message?: string } | null
  const name = e?.name || ''
  const raw = e?.message ? String(e.message) : ''

  if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
    return '当前页面无法访问麦克风：请使用 http://localhost:3000 或 HTTPS 地址访问，不要使用局域网 IP 的 HTTP 地址'
  }

  switch (name) {
    case 'NotAllowedError':
    case 'PermissionDeniedError':
    case 'SecurityError':
      return '麦克风权限被拒绝：请点击浏览器地址栏左侧图标，将「麦克风」设为允许；并检查 Windows 设置 → 隐私和安全性 → 麦克风 是否已开启'
    case 'NotFoundError':
    case 'DevicesNotFoundError':
      return '未检测到可用麦克风设备：请确认麦克风已连接并在系统声音设置中启用'
    case 'NotReadableError':
    case 'TrackStartError':
      return '麦克风无法读取：可能被其他软件占用或系统未授权，请关闭占用麦克风的程序后重试'
    case 'OverconstrainedError':
    case 'ConstraintNotSatisfiedError':
      return '所选麦克风设备当前不可用，请更换输入设备后重试'
    case 'AbortError':
      return '麦克风启动被中断，请重新尝试'
    default:
      return raw ? `麦克风初始化失败：${raw}` : '麦克风初始化失败，请检查设备与浏览器权限'
  }
}

/**
 * 列出系统可用的音频输入设备（未授权前标签可能为空，授权后可获取真实名称）
 */
export async function listAudioInputDevices(): Promise<AudioInputDevice[]> {
  if (typeof navigator === 'undefined' || !navigator.mediaDevices?.enumerateDevices) {
    return []
  }
  try {
    const devices = await navigator.mediaDevices.enumerateDevices()
    return devices
      .filter((d) => d.kind === 'audioinput')
      .map((d, idx) => ({
        deviceId: d.deviceId,
        label: d.label || `麦克风 ${idx + 1}`
      }))
  } catch {
    return []
  }
}

/**
 * 会前麦克风试音会话：申请麦克风并输出实时电平，停止后彻底释放设备与音频上下文
 */
export class MicTester {
  private stream: MediaStream | null = null
  private audioCtx: AudioContext | null = null
  private source: MediaStreamAudioSourceNode | null = null
  private analyser: AnalyserNode | null = null
  private timer: number | null = null

  async start(
    deviceId: string | undefined,
    onLevel: (level: number) => void
  ): Promise<{ deviceLabel: string }> {
    this.stop()
    if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
      throw new Error(describeMicError(null))
    }

    const baseAudio: MediaTrackConstraints = {
      echoCancellation: true,
      noiseSuppression: true,
      autoGainControl: true
    }

    let stream: MediaStream
    try {
      const audio: MediaTrackConstraints = deviceId
        ? { ...baseAudio, deviceId: { exact: deviceId } }
        : baseAudio
      stream = await navigator.mediaDevices.getUserMedia({ audio, video: false })
    } catch (err: any) {
      if (deviceId && err?.name === 'OverconstrainedError') {
        try {
          stream = await navigator.mediaDevices.getUserMedia({ audio: baseAudio, video: false })
        } catch (fallbackErr) {
          throw new Error(describeMicError(fallbackErr))
        }
      } else {
        throw new Error(describeMicError(err))
      }
    }

    this.stream = stream
    const track = stream.getAudioTracks()[0]
    const deviceLabel = track?.label || '默认麦克风'

    try {
      const Ctx = window.AudioContext || (window as any).webkitAudioContext
      this.audioCtx = new Ctx()
      if (this.audioCtx.state === 'suspended') {
        await this.audioCtx.resume()
      }
      this.source = this.audioCtx.createMediaStreamSource(stream)
      this.analyser = this.audioCtx.createAnalyser()
      this.analyser.fftSize = 512
      this.source.connect(this.analyser)

      const freqBuf = new Uint8Array(this.analyser.frequencyBinCount)
      const timeBuf =
        typeof this.analyser.getFloatTimeDomainData === 'function'
          ? new Float32Array(this.analyser.fftSize)
          : undefined

      this.timer = window.setInterval(() => {
        if (!this.analyser) return
        onLevel(computeAudioLevel(this.analyser, freqBuf, timeBuf))
      }, 100)
      onLevel(0)
    } catch (err) {
      this.stop()
      throw new Error('音频分析上下文启动失败：' + describeMicError(err))
    }

    return { deviceLabel }
  }

  stop() {
    if (this.timer !== null) {
      clearInterval(this.timer)
      this.timer = null
    }
    if (this.source) {
      try {
        this.source.disconnect()
      } catch {
        // ignore
      }
      this.source = null
    }
    this.analyser = null
    if (this.stream) {
      this.stream.getTracks().forEach((t) => t.stop())
      this.stream = null
    }
    if (this.audioCtx && this.audioCtx.state !== 'closed') {
      this.audioCtx.close().catch(() => {})
    }
    this.audioCtx = null
  }
}
