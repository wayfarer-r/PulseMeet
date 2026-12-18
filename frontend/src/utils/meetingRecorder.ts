/**
 * WebRTC 多源音视频采集 + Canvas 2D 画中画合成 + Web Audio 混音 + MediaRecorder 录制引擎
 *
 * 特性：
 * - 屏幕共享（getDisplayMedia）为主画面，摄像头（getUserMedia）自动叠加右下角圆角画中画；
 * - 无摄像头或权限拒绝时自动优雅降级为“仅屏幕 + 麦克风”模式；
 * - Web Audio API 混合系统音与麦克风音，支持无爆音静音切换并输出实时音量电平；
 * - 使用 24fps setInterval 驱动 Canvas 绘制（即使切屏/切标签页也能持续稳定录制）。
 */

import { computeAudioLevel, describeMicError } from './micTester'

export interface MediaStartOptions {
  enableScreen: boolean
  enableCamera: boolean
  enableMic: boolean
  /** 用户会前选定的麦克风设备 ID；为空时使用系统默认输入设备 */
  micDeviceId?: string
  onScreenEnded?: () => void
  onAudioLevel?: (level: number) => void
}

export interface MediaStartResult {
  screenActive: boolean
  cameraActive: boolean
  micActive: boolean
  micDeviceLabel?: string
  warnings: string[]
  previewStream: MediaStream
}

export class MeetingMediaController {
  private canvas: HTMLCanvasElement
  private ctx: CanvasRenderingContext2D
  private drawTimer: number | null = null
  private levelTimer: number | null = null

  private screenStream: MediaStream | null = null
  private cameraStream: MediaStream | null = null
  private micStream: MediaStream | null = null

  private screenVideo: HTMLVideoElement
  private cameraVideo: HTMLVideoElement

  private audioCtx: AudioContext | null = null
  private audioDestination: MediaStreamAudioDestinationNode | null = null
  private outboundAudioDestination: MediaStreamAudioDestinationNode | null = null
  private micSource: MediaStreamAudioSourceNode | null = null
  private micGain: GainNode | null = null
  private screenAudioSource: MediaStreamAudioSourceNode | null = null
  private remoteAudioSources = new Map<string, MediaStreamAudioSourceNode>()
  private analyser: AnalyserNode | null = null

  private composedStream: MediaStream | null = null
  private outboundStream: MediaStream | null = null
  private canvasVideoTrack: MediaStreamTrack | null = null
  private keepAliveGain: GainNode | null = null
  private recorder: MediaRecorder | null = null
  private recordedChunks: Blob[] = []
  private onScreenEndedCb?: () => void

  private micMuted = false
  private cameraEnabled = false
  private screenEnabled = false
  private micDeviceId?: string
  private micDeviceLabel = ''
  private micGraphConnected = false

  constructor(width = 1280, height = 720) {
    this.canvas = document.createElement('canvas')
    this.canvas.width = width
    this.canvas.height = height
    const ctx = this.canvas.getContext('2d')
    if (!ctx) {
      throw new Error('浏览器不支持 Canvas 2D 渲染上下文')
    }
    this.ctx = ctx

    this.screenVideo = this.createHiddenVideo()
    this.cameraVideo = this.createHiddenVideo()
  }

  private createHiddenVideo(): HTMLVideoElement {
    const video = document.createElement('video')
    video.muted = true
    video.playsInline = true
    video.autoplay = true
    return video
  }

  async start(options: MediaStartOptions): Promise<MediaStartResult> {
    this.onScreenEndedCb = options.onScreenEnded
    this.micDeviceId = options.micDeviceId
    this.micDeviceLabel = ''
    this.micGraphConnected = false
    const warnings: string[] = []

    // 1. 初始化 Web Audio 混音上下文（含静音底噪载波兜底，确保始终有有效音轨）
    this.audioCtx = new AudioContext()
    if (this.audioCtx.state === 'suspended') {
      // 尽早尝试恢复，避免浏览器自动播放策略导致上下文长期挂起而录到静音
      this.audioCtx.resume().catch(() => {})
    }
    this.audioDestination = this.audioCtx.createMediaStreamDestination()
    this.analyser = this.audioCtx.createAnalyser()
    this.analyser.fftSize = 256

    const keepAliveOsc = this.audioCtx.createOscillator()
    const zeroGain = this.audioCtx.createGain()
    zeroGain.gain.value = 0.00001
    keepAliveOsc.connect(zeroGain)
    zeroGain.connect(this.audioDestination)
    keepAliveOsc.start()
    this.keepAliveGain = zeroGain

    // 2. 采集屏幕共享（可选）
    if (options.enableScreen) {
      try {
        await this.attachScreenStream()
      } catch (err: any) {
        warnings.push('未开启屏幕共享（已取消或浏览器拒绝），将以摄像头/音频模式继续录制')
      }
    }

    // 3. 采集摄像头（无设备或被拒绝时自动优雅降级）
    if (options.enableCamera) {
      try {
        await this.attachCameraStream()
      } catch (err: any) {
        warnings.push('未检测到可用摄像头或权限受限，已自动降级为仅屏幕/音频模式')
      }
    }

    // 4. 采集麦克风（可选）
    if (options.enableMic) {
      try {
        await this.attachMicStream(options.micDeviceId)
        if (!this.micGraphConnected) {
          warnings.push('音频混音上下文未能启动，已切换为麦克风直录模式（仅保留麦克风语音）')
        }
      } catch (err: any) {
        warnings.push(err?.message || '未检测到可用麦克风或权限受限，本次录制将不包含麦克风语音')
      }
    }

    // 5. 启动 24fps Canvas 画面合成循环
    this.drawFrame()
    this.drawTimer = window.setInterval(() => this.drawFrame(), 42)

    if (options.onAudioLevel && this.analyser) {
      const dataArray = new Uint8Array(this.analyser.frequencyBinCount)
      const timeArray =
        typeof this.analyser.getFloatTimeDomainData === 'function'
          ? new Float32Array(this.analyser.fftSize)
          : undefined
      this.levelTimer = window.setInterval(() => {
        if (!this.analyser || this.micMuted || !this.micStream) {
          options.onAudioLevel?.(0)
          return
        }
        options.onAudioLevel?.(computeAudioLevel(this.analyser, dataArray, timeArray))
      }, 120)
    }

    // 6. 合成最终音视频流并启动 MediaRecorder
    const canvasVideoStream = this.canvas.captureStream(24)
    this.canvasVideoTrack = canvasVideoStream.getVideoTracks()[0] ?? null
    // 若 Web Audio 混音链路异常但麦克风流已获取，退回直接录制麦克风原始音轨，避免录出静音
    const mixedAudioTracks =
      this.micStream && !this.micGraphConnected
        ? this.micStream.getAudioTracks()
        : this.audioDestination.stream.getAudioTracks()
    const tracks: MediaStreamTrack[] = [
      ...canvasVideoStream.getVideoTracks(),
      ...mixedAudioTracks
    ]
    this.composedStream = new MediaStream(tracks)

    this.recordedChunks = []
    const mimeType = this.pickSupportedMimeType()
    this.recorder = mimeType
      ? new MediaRecorder(this.composedStream, { mimeType, videoBitsPerSecond: 900_000 })
      : new MediaRecorder(this.composedStream)

    this.recorder.ondataavailable = (evt) => {
      if (evt.data && evt.data.size > 0) {
        this.recordedChunks.push(evt.data)
      }
    }
    this.recorder.start(1000)

    return {
      screenActive: this.screenEnabled,
      cameraActive: this.cameraEnabled,
      micActive: Boolean(this.micStream) && !this.micMuted,
      micDeviceLabel: this.micDeviceLabel || undefined,
      warnings,
      previewStream: canvasVideoStream
    }
  }

  async toggleScreenShare(): Promise<boolean> {
    if (this.screenEnabled) {
      this.stopScreenStream()
      return false
    }
    await this.attachScreenStream()
    return true
  }

  async toggleCamera(): Promise<boolean> {
    if (this.cameraEnabled) {
      this.stopCameraStream()
      return false
    }
    await this.attachCameraStream()
    return true
  }

  async toggleMic(): Promise<boolean> {
    if (!this.micStream) {
      await this.attachMicStream(this.micDeviceId)
      this.micMuted = false
      return true
    }
    this.micMuted = !this.micMuted
    this.micStream.getAudioTracks().forEach((t) => {
      t.enabled = !this.micMuted
    })
    if (this.micGain && this.audioCtx) {
      this.micGain.gain.setValueAtTime(this.micMuted ? 0 : 1, this.audioCtx.currentTime)
    }
    return !this.micMuted
  }

  async stopAndBuildBlob(): Promise<Blob> {
    const recorder = this.recorder
    let blob: Blob

    if (recorder && recorder.state !== 'inactive') {
      blob = await new Promise<Blob>((resolve) => {
        recorder.onstop = () => {
          resolve(new Blob(this.recordedChunks, { type: recorder.mimeType || 'video/webm' }))
        }
        recorder.stop()
      })
    } else {
      blob = new Blob(this.recordedChunks, { type: 'video/webm' })
    }

    this.dispose()
    return blob
  }

  getLiveStream(): MediaStream | null {
    return this.composedStream
  }

  /**
   * 懒创建并导出供 LiveKit 外发的主持人音视频流（仅含主持人麦克风与屏幕系统音，不含远端参会者声音以免回声）
   */
  getHostOutboundStream(): MediaStream | null {
    if (this.outboundStream) {
      return this.outboundStream
    }
    if (!this.composedStream) {
      return null
    }
    if (!this.audioCtx || (this.micStream && !this.micGraphConnected)) {
      return this.composedStream
    }

    this.outboundAudioDestination = this.audioCtx.createMediaStreamDestination()
    if (this.keepAliveGain) {
      this.keepAliveGain.connect(this.outboundAudioDestination)
    }
    if (this.micGain) {
      this.micGain.connect(this.outboundAudioDestination)
    }
    if (this.screenAudioSource) {
      this.screenAudioSource.connect(this.outboundAudioDestination)
    }

    const outTracks: MediaStreamTrack[] = []
    if (this.canvasVideoTrack) {
      outTracks.push(this.canvasVideoTrack)
    }
    outTracks.push(...this.outboundAudioDestination.stream.getAudioTracks())
    this.outboundStream = new MediaStream(outTracks)
    return this.outboundStream
  }

  /**
   * 将远端参会者开麦说话的音轨接入本地录制混音器（只连录制端，不连扬声器以免主持人听到回声）
   */
  attachRemoteAudioTrack(trackId: string, track: MediaStreamTrack) {
    if (!this.audioCtx || !this.audioDestination || this.remoteAudioSources.has(trackId)) {
      return
    }
    try {
      if (this.audioCtx.state === 'suspended') {
        this.audioCtx.resume().catch(() => {})
      }
      const remoteStream = new MediaStream([track])
      const sourceNode = this.audioCtx.createMediaStreamSource(remoteStream)
      sourceNode.connect(this.audioDestination)
      this.remoteAudioSources.set(trackId, sourceNode)
    } catch {
      // 忽略异常远端轨道，不影响主录制
    }
  }

  detachRemoteAudioTrack(trackId: string) {
    const node = this.remoteAudioSources.get(trackId)
    if (node) {
      try {
        node.disconnect()
      } catch {
        // ignore
      }
      this.remoteAudioSources.delete(trackId)
    }
  }

  dispose() {
    if (this.drawTimer !== null) {
      clearInterval(this.drawTimer)
      this.drawTimer = null
    }
    if (this.levelTimer !== null) {
      clearInterval(this.levelTimer)
      this.levelTimer = null
    }
    this.remoteAudioSources.forEach((node) => {
      try {
        node.disconnect()
      } catch {
        // ignore
      }
    })
    this.remoteAudioSources.clear()
    this.stopScreenStream()
    this.stopCameraStream()
    this.stopMicStream()
    if (this.composedStream) {
      this.composedStream.getTracks().forEach((t) => t.stop())
      this.composedStream = null
    }
    if (this.outboundAudioDestination) {
      this.outboundAudioDestination.stream.getAudioTracks().forEach((t) => t.stop())
      this.outboundAudioDestination = null
    }
    this.outboundStream = null
    this.canvasVideoTrack = null
    this.keepAliveGain = null
    if (this.audioCtx && this.audioCtx.state !== 'closed') {
      this.audioCtx.close().catch(() => {})
      this.audioCtx = null
    }
    this.recorder = null
  }

  private async attachScreenStream() {
    const stream = await navigator.mediaDevices.getDisplayMedia({
      video: { frameRate: { ideal: 24, max: 30 } },
      audio: true
    })
    this.stopScreenStream()
    this.screenStream = stream
    this.screenEnabled = true
    this.screenVideo.srcObject = stream
    await this.screenVideo.play().catch(() => {})

    const videoTrack = stream.getVideoTracks()[0]
    if (videoTrack) {
      videoTrack.onended = () => {
        this.stopScreenStream()
        this.onScreenEndedCb?.()
      }
    }

    if (this.audioCtx && this.audioDestination && stream.getAudioTracks().length > 0) {
      this.screenAudioSource = this.audioCtx.createMediaStreamSource(stream)
      this.screenAudioSource.connect(this.audioDestination)
      if (this.outboundAudioDestination) {
        this.screenAudioSource.connect(this.outboundAudioDestination)
      }
    }
  }

  private stopScreenStream() {
    if (this.screenAudioSource) {
      try {
        this.screenAudioSource.disconnect()
      } catch {
        // ignore
      }
      this.screenAudioSource = null
    }
    if (this.screenStream) {
      this.screenStream.getTracks().forEach((t) => t.stop())
      this.screenStream = null
    }
    this.screenVideo.srcObject = null
    this.screenEnabled = false
  }

  private async attachCameraStream() {
    const stream = await navigator.mediaDevices.getUserMedia({
      video: { width: { ideal: 640 }, height: { ideal: 360 }, facingMode: 'user' },
      audio: false
    })
    this.stopCameraStream()
    this.cameraStream = stream
    this.cameraEnabled = true
    this.cameraVideo.srcObject = stream
    await this.cameraVideo.play().catch(() => {})
  }

  private stopCameraStream() {
    if (this.cameraStream) {
      this.cameraStream.getTracks().forEach((t) => t.stop())
      this.cameraStream = null
    }
    this.cameraVideo.srcObject = null
    this.cameraEnabled = false
  }

  private async attachMicStream(deviceId?: string) {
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

    this.stopMicStream()
    this.micStream = stream
    this.micMuted = false
    this.micGraphConnected = false
    const track = stream.getAudioTracks()[0]
    this.micDeviceLabel = track?.label || '默认麦克风'

    if (this.audioCtx && this.audioDestination) {
      try {
        if (this.audioCtx.state === 'suspended') {
          await this.audioCtx.resume()
        }
        if (this.audioCtx.state !== 'running') {
          // 浏览器自动播放策略可能使音频上下文保持挂起，此时由 start() 回退为原始麦克风音轨直录
          return
        }
        this.micSource = this.audioCtx.createMediaStreamSource(stream)
        this.micGain = this.audioCtx.createGain()
        this.micGain.gain.value = 1
        this.micSource.connect(this.micGain)
        this.micGain.connect(this.audioDestination)
        if (this.outboundAudioDestination) {
          this.micGain.connect(this.outboundAudioDestination)
        }
        if (this.analyser) {
          this.micGain.connect(this.analyser)
        }
        this.micGraphConnected = true
      } catch {
        this.micGraphConnected = false
      }
    }
  }

  private stopMicStream() {
    if (this.micSource) {
      try {
        this.micSource.disconnect()
      } catch {
        // ignore
      }
      this.micSource = null
    }
    if (this.micGain) {
      try {
        this.micGain.disconnect()
      } catch {
        // ignore
      }
      this.micGain = null
    }
    if (this.micStream) {
      this.micStream.getTracks().forEach((t) => t.stop())
      this.micStream = null
    }
    this.micGraphConnected = false
  }

  private drawFrame() {
    const { width, height } = this.canvas
    const ctx = this.ctx

    // 柔和深石板蓝底色，防止切换源时出现纯黑闪屏
    const bgGrad = ctx.createLinearGradient(0, 0, width, height)
    bgGrad.addColorStop(0, '#0f172a')
    bgGrad.addColorStop(1, '#1e293b')
    ctx.fillStyle = bgGrad
    ctx.fillRect(0, 0, width, height)

    const hasScreenFrame = this.screenEnabled && this.screenVideo.readyState >= 2
    const hasCameraFrame = this.cameraEnabled && this.cameraVideo.readyState >= 2

    if (hasScreenFrame) {
      this.drawAspectFit(this.screenVideo, 0, 0, width, height)
      if (hasCameraFrame) {
        // 右下角圆角摄像头画中画
        const pipW = 280
        const pipH = 166
        const pipX = width - pipW - 24
        const pipY = height - pipH - 24
        this.drawRoundedPip(this.cameraVideo, pipX, pipY, pipW, pipH, 16)
      }
    } else if (hasCameraFrame) {
      this.drawAspectFit(this.cameraVideo, 0, 0, width, height)
    } else {
      // 仅音频模式下的优雅待机画面
      ctx.fillStyle = 'rgba(255, 255, 255, 0.92)'
      ctx.font = '600 32px "Plus Jakarta Sans", "Microsoft YaHei", sans-serif'
      ctx.textAlign = 'center'
      ctx.fillText('PulseMeet AI · 会议音频录制中', width / 2, height / 2 - 12)
      ctx.fillStyle = 'rgba(148, 163, 184, 0.9)'
      ctx.font = '400 18px "Plus Jakarta Sans", "Microsoft YaHei", sans-serif'
      ctx.fillText('可随时通过底部控制栏开启屏幕共享或摄像头画中画', width / 2, height / 2 + 28)
    }
  }

  private drawAspectFit(video: HTMLVideoElement, dx: number, dy: number, dw: number, dh: number) {
    const vw = video.videoWidth || dw
    const vh = video.videoHeight || dh
    const scale = Math.min(dw / vw, dh / vh)
    const rw = vw * scale
    const rh = vh * scale
    const rx = dx + (dw - rw) / 2
    const ry = dy + (dh - rh) / 2
    this.ctx.drawImage(video, rx, ry, rw, rh)
  }

  private drawRoundedPip(video: HTMLVideoElement, x: number, y: number, w: number, h: number, radius: number) {
    const ctx = this.ctx
    ctx.save()
    ctx.shadowColor = 'rgba(15, 23, 42, 0.45)'
    ctx.shadowBlur = 18
    ctx.shadowOffsetY = 6

    this.roundedRectPath(ctx, x, y, w, h, radius)
    ctx.clip()
    this.drawAspectCover(video, x, y, w, h)
    ctx.restore()

    ctx.save()
    this.roundedRectPath(ctx, x, y, w, h, radius)
    ctx.strokeStyle = 'rgba(255, 255, 255, 0.85)'
    ctx.lineWidth = 3
    ctx.stroke()
    ctx.restore()
  }

  private drawAspectCover(video: HTMLVideoElement, x: number, y: number, w: number, h: number) {
    const vw = video.videoWidth || w
    const vh = video.videoHeight || h
    const scale = Math.max(w / vw, h / vh)
    const rw = vw * scale
    const rh = vh * scale
    const rx = x + (w - rw) / 2
    const ry = y + (h - rh) / 2
    this.ctx.drawImage(video, rx, ry, rw, rh)
  }

  private roundedRectPath(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
    ctx.beginPath()
    ctx.moveTo(x + r, y)
    ctx.arcTo(x + w, y, x + w, y + h, r)
    ctx.arcTo(x + w, y + h, x, y + h, r)
    ctx.arcTo(x, y + h, x, y, r)
    ctx.arcTo(x, y, x + w, y, r)
    ctx.closePath()
  }

  private pickSupportedMimeType(): string {
    const candidates = [
      'video/webm;codecs=vp8,opus',
      'video/webm;codecs=vp9,opus',
      'video/webm'
    ]
    for (const mime of candidates) {
      if (typeof MediaRecorder !== 'undefined' && MediaRecorder.isTypeSupported(mime)) {
        return mime
      }
    }
    return ''
  }
}
