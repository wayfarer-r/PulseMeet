import {
  DisconnectReason,
  LocalTrackPublication,
  Participant,
  RemoteParticipant,
  RemoteTrack,
  RemoteTrackPublication,
  Room,
  RoomEvent,
  Track
} from 'livekit-client'

export interface ChatMessageItem {
  id: string
  senderIdentity: string
  senderName: string
  isHost: boolean
  text: string
  timestamp: number
}

export interface RoomParticipantItem {
  identity: string
  name: string
  isHost: boolean
  isLocal: boolean
  micEnabled: boolean
  micTrackSid?: string
  cameraEnabled: boolean
  canPublishMic: boolean
  canPublishCamera: boolean
  isSpeaking: boolean
  handRaised: boolean
}

export interface RemoteCameraTile {
  trackSid: string
  identity: string
  name: string
  element: HTMLVideoElement
}

export interface LiveMeetingCallbacks {
  onParticipantsChanged?: (list: RoomParticipantItem[]) => void
  onMainVideoTrackChanged?: (el: HTMLVideoElement | null) => void
  onRemoteCameraTrackAdded?: (tile: RemoteCameraTile) => void
  onRemoteCameraTrackRemoved?: (trackSid: string) => void
  onLocalCameraChanged?: (el: HTMLVideoElement | null) => void
  onRemoteAudioSubscribed?: (trackSid: string, mediaStreamTrack: MediaStreamTrack) => void
  onRemoteAudioUnsubscribed?: (trackSid: string) => void
  onChatMessage?: (msg: ChatMessageItem) => void
  onPermissionsChanged?: (canPublishMic: boolean, canPublishCamera: boolean) => void
  onAudioPlaybackBlocked?: (blocked: boolean) => void
  onDisconnected?: (reason?: DisconnectReason) => void
}

const DATA_TOPIC = 'pm-interactive'

function isPrivateLanWsUrl(serverUrl: string): boolean {
  try {
    const parsed = new URL(serverUrl)
    const host = parsed.hostname.toLowerCase()
    if (host === 'localhost' || host === '127.0.0.1' || host === '::1' || host.endsWith('.local')) {
      return true
    }
    if (/^10\.\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(host)) return true
    if (/^192\.168\.\d{1,3}\.\d{1,3}$/.test(host)) return true
    const m172 = host.match(/^172\.(\d{1,3})\.\d{1,3}\.\d{1,3}$/)
    if (m172) {
      const second = Number(m172[1])
      if (second >= 16 && second <= 31) return true
    }
    return false
  } catch {
    return false
  }
}

/**
 * 封装 LiveKit SFU 多方实时会议客户端（主持人推流、参会者开麦/摄像头、举手与聊天）
 */
export class LiveMeetingClient {
  private room: Room | null = null
  private callbacks: LiveMeetingCallbacks
  private raisedHands = new Set<string>()
  private remoteAudioElements = new Map<string, HTMLMediaElement>()
  private suppressDisconnectCallback = false

  constructor(callbacks: LiveMeetingCallbacks = {}) {
    this.callbacks = callbacks
  }

  async connect(serverUrl: string, token: string): Promise<void> {
    await this.disconnect()
    const lanRtcConfig: RTCConfiguration | undefined = isPrivateLanWsUrl(serverUrl)
      ? { iceServers: [] }
      : undefined

    this.suppressDisconnectCallback = true
    try {
      await this.connectOnce(serverUrl, token, true, 8000, lanRtcConfig)
    } catch (firstErr) {
      const msg = firstErr instanceof Error ? firstErr.message : String(firstErr)
      const isIceFailure = /could not establish|pc connection|ice|timeout/i.test(msg)
      if (!isIceFailure) {
        this.suppressDisconnectCallback = false
        throw firstErr
      }

      // 局域网/热点下部分手机或跨浏览器在 SinglePeerConnection 模式无法完成 Full ICE 协商，
      // 自动切换为双 PeerConnection 模式（Subscriber 启用 ICE-Lite）并延长超时重试一次
      this.suppressDisconnectCallback = true
      await this.disconnect().catch(() => {})
      try {
        await this.connectOnce(serverUrl, token, false, 12000, lanRtcConfig)
      } catch (retryErr) {
        const retryMsg = retryErr instanceof Error ? retryErr.message : String(retryErr)
        this.suppressDisconnectCallback = true
        await this.disconnect().catch(() => {})
        this.suppressDisconnectCallback = false
        throw new Error(
          `WebRTC 媒体通道建立失败 (${retryMsg})：请确认双方处于同一局域网/热点、已放行 7881(TCP)/7882(UDP) 防火墙，且网络切换后已刷新 LiveKit IP`
        )
      } finally {
        this.suppressDisconnectCallback = false
      }
    } finally {
      this.suppressDisconnectCallback = false
    }
  }

  private async connectOnce(
    serverUrl: string,
    token: string,
    singlePeerConnection: boolean,
    peerConnectionTimeout: number,
    rtcConfig?: RTCConfiguration
  ): Promise<void> {
    const room = new Room({
      adaptiveStream: true,
      dynacast: true,
      singlePeerConnection
    })
    this.room = room
    this.bindRoomEvents(room)
    await room.connect(serverUrl, token, {
      autoSubscribe: true,
      peerConnectionTimeout,
      rtcConfig
    })
    this.suppressDisconnectCallback = false
    this.emitParticipants()
    this.emitLocalPermissions()
    this.callbacks.onAudioPlaybackBlocked?.(!room.canPlaybackAudio)
  }

  /**
   * 主持人调用：发布画中画合成主讲画面 + 主持人外发音频（复用 MediaController 采集流）
   */
  async publishHostCompositeStream(stream: MediaStream): Promise<void> {
    if (!this.room) return
    const videoTrack = stream.getVideoTracks()[0]
    if (videoTrack) {
      await this.room.localParticipant.publishTrack(videoTrack, {
        name: 'host-stage',
        source: Track.Source.ScreenShare,
        simulcast: false
      })
    }
    const audioTrack = stream.getAudioTracks()[0]
    if (audioTrack) {
      await this.room.localParticipant.publishTrack(audioTrack, {
        name: 'host-audio',
        source: Track.Source.Microphone
      })
    }
    this.emitParticipants()
  }

  /**
   * 参会者调用：开关麦克风
   */
  async setMicrophoneEnabled(enabled: boolean): Promise<boolean> {
    if (!this.room) return false
    await this.room.localParticipant.setMicrophoneEnabled(enabled)
    this.emitParticipants()
    return this.room.localParticipant.isMicrophoneEnabled
  }

  /**
   * 参会者调用：开关摄像头，并同步更新本地自拍预览视频元素
   */
  async setCameraEnabled(enabled: boolean): Promise<boolean> {
    if (!this.room) return false
    await this.room.localParticipant.setCameraEnabled(enabled)
    this.syncLocalCameraPreview()
    this.emitParticipants()
    return this.room.localParticipant.isCameraEnabled
  }

  /**
   * 发送实时文字聊天消息（纯文本 JSON，最长 500 字）
   */
  async sendChat(text: string): Promise<ChatMessageItem | null> {
    if (!this.room) return null
    const clean = text.trim().slice(0, 500)
    if (!clean) return null

    const lp = this.room.localParticipant
    const msg: ChatMessageItem = {
      id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      senderIdentity: lp.identity,
      senderName: lp.name || lp.identity,
      isHost: lp.identity.startsWith('host-'),
      text: clean,
      timestamp: Date.now()
    }
    const payload = new TextEncoder().encode(
      JSON.stringify({ type: 'chat', id: msg.id, text: clean, ts: msg.timestamp })
    )
    await lp.publishData(payload, { reliable: true, topic: DATA_TOPIC })
    return msg
  }

  /**
   * 参会者举手 / 放下手
   */
  async setHandRaised(raised: boolean): Promise<void> {
    if (!this.room) return
    const lp = this.room.localParticipant
    if (raised) {
      this.raisedHands.add(lp.identity)
    } else {
      this.raisedHands.delete(lp.identity)
    }
    const payload = new TextEncoder().encode(JSON.stringify({ type: 'hand', raised }))
    await lp.publishData(payload, { reliable: true, topic: DATA_TOPIC })
    this.emitParticipants()
  }

  /**
   * 解锁浏览器音频自动播放限制
   */
  async unlockAudioPlayback(): Promise<void> {
    if (!this.room) return
    await this.room.startAudio()
    this.callbacks.onAudioPlaybackBlocked?.(!this.room.canPlaybackAudio)
  }

  async disconnect(): Promise<void> {
    this.remoteAudioElements.forEach((el) => el.remove())
    this.remoteAudioElements.clear()
    this.raisedHands.clear()
    if (this.room) {
      const target = this.room
      this.room = null
      await target.disconnect().catch(() => {})
    }
  }

  private bindRoomEvents(room: Room) {
    room.on(
      RoomEvent.TrackSubscribed,
      (track: RemoteTrack, pub: RemoteTrackPublication, participant: RemoteParticipant) => {
        const sid = track.sid || pub.trackSid
        if (track.kind === Track.Kind.Video) {
          const videoEl = track.attach() as HTMLVideoElement
          videoEl.autoplay = true
          videoEl.playsInline = true
          videoEl.muted = true
          void videoEl.play().catch(() => {})
          if (pub.source === Track.Source.ScreenShare || participant.identity.startsWith('host-')) {
            videoEl.className = 'w-full h-full object-contain'
            this.callbacks.onMainVideoTrackChanged?.(videoEl)
          } else {
            videoEl.className = 'w-full h-full object-cover'
            this.callbacks.onRemoteCameraTrackAdded?.({
              trackSid: sid,
              identity: participant.identity,
              name: participant.name || participant.identity,
              element: videoEl
            })
          }
        } else if (track.kind === Track.Kind.Audio) {
          const audioEl = track.attach()
          audioEl.style.display = 'none'
          document.body.appendChild(audioEl)
          this.remoteAudioElements.set(sid, audioEl)
          if (track.mediaStreamTrack) {
            this.callbacks.onRemoteAudioSubscribed?.(sid, track.mediaStreamTrack)
          }
        }
        this.emitParticipants()
      }
    )

    room.on(
      RoomEvent.TrackUnsubscribed,
      (track: RemoteTrack, pub: RemoteTrackPublication, participant: RemoteParticipant) => {
        track.detach().forEach((el) => el.remove())
        const sid = track.sid || pub.trackSid
        if (track.kind === Track.Kind.Video) {
          if (pub.source === Track.Source.ScreenShare || participant.identity.startsWith('host-')) {
            this.callbacks.onMainVideoTrackChanged?.(null)
          } else {
            this.callbacks.onRemoteCameraTrackRemoved?.(sid)
          }
        } else if (track.kind === Track.Kind.Audio) {
          this.remoteAudioElements.get(sid)?.remove()
          this.remoteAudioElements.delete(sid)
          this.callbacks.onRemoteAudioUnsubscribed?.(sid)
        }
        this.emitParticipants()
      }
    )

    room.on(
      RoomEvent.DataReceived,
      (payload: Uint8Array, participant?: RemoteParticipant, _kind?: unknown, topic?: string) => {
        if (topic && topic !== DATA_TOPIC) return
        if (!participant) return
        try {
          const parsed = JSON.parse(new TextDecoder().decode(payload))
          if (parsed?.type === 'chat' && typeof parsed.text === 'string') {
            this.callbacks.onChatMessage?.({
              id: String(parsed.id || Date.now()),
              senderIdentity: participant.identity,
              senderName: participant.name || participant.identity,
              isHost: participant.identity.startsWith('host-'),
              text: parsed.text.slice(0, 500),
              timestamp: Number(parsed.ts) || Date.now()
            })
          } else if (parsed?.type === 'hand') {
            if (parsed.raised) this.raisedHands.add(participant.identity)
            else this.raisedHands.delete(participant.identity)
            this.emitParticipants()
          }
        } catch {
          // 忽略格式异常的数据包
        }
      }
    )

    const syncEvents = [
      RoomEvent.ParticipantConnected,
      RoomEvent.TrackMuted,
      RoomEvent.TrackUnmuted,
      RoomEvent.TrackPublished,
      RoomEvent.TrackUnpublished,
      RoomEvent.LocalTrackPublished,
      RoomEvent.LocalTrackUnpublished,
      RoomEvent.ActiveSpeakersChanged,
      RoomEvent.ParticipantPermissionsChanged
    ] as const

    syncEvents.forEach((evt) => {
      room.on(evt as any, () => {
        this.emitParticipants()
        this.emitLocalPermissions()
      })
    })

    room.on(RoomEvent.LocalTrackPublished, (pub: LocalTrackPublication) => {
      if (pub.source === Track.Source.Camera) {
        this.syncLocalCameraPreview()
      }
    })
    room.on(RoomEvent.LocalTrackUnpublished, (pub: LocalTrackPublication) => {
      if (pub.source === Track.Source.Camera) {
        this.callbacks.onLocalCameraChanged?.(null)
      }
    })

    room.on(RoomEvent.ParticipantDisconnected, (p: RemoteParticipant) => {
      this.raisedHands.delete(p.identity)
      this.emitParticipants()
    })

    room.on(RoomEvent.AudioPlaybackStatusChanged, () => {
      this.callbacks.onAudioPlaybackBlocked?.(!room.canPlaybackAudio)
    })

    room.on(RoomEvent.Disconnected, (reason?: DisconnectReason) => {
      if (this.room !== room || this.suppressDisconnectCallback) return
      this.callbacks.onDisconnected?.(reason)
    })
  }

  private syncLocalCameraPreview() {
    if (!this.room) {
      this.callbacks.onLocalCameraChanged?.(null)
      return
    }
    const camPub = this.room.localParticipant.getTrackPublication(Track.Source.Camera)
    const track = camPub?.track
    if (track && this.room.localParticipant.isCameraEnabled) {
      const el = track.attach() as HTMLVideoElement
      el.muted = true
      el.autoplay = true
      el.playsInline = true
      el.className = 'w-full h-full object-cover'
      this.callbacks.onLocalCameraChanged?.(el)
    } else {
      this.callbacks.onLocalCameraChanged?.(null)
    }
  }

  private emitLocalPermissions() {
    if (!this.room) return
    const perms = this.room.localParticipant.permissions
    const canPub = Boolean(perms?.canPublish)
    const sources = perms?.canPublishSources ?? []
    const canMic = canPub && (sources.length === 0 || sources.includes(Track.Source.Microphone as any))
    const canCam = canPub && (sources.length === 0 || sources.includes(Track.Source.Camera as any))
    this.callbacks.onPermissionsChanged?.(canMic, canCam)
  }

  private emitParticipants() {
    if (!this.room) return
    const all: Participant[] = [
      this.room.localParticipant,
      ...Array.from(this.room.remoteParticipants.values())
    ]
    const list: RoomParticipantItem[] = all.map((p) => {
      const micPub = p.getTrackPublication(Track.Source.Microphone)
      const perms = p.permissions
      const canPub = Boolean(perms?.canPublish)
      const sources = perms?.canPublishSources ?? []
      return {
        identity: p.identity,
        name: p.name || p.identity,
        isHost: p.identity.startsWith('host-'),
        isLocal: p === this.room?.localParticipant,
        micEnabled: p.isMicrophoneEnabled,
        micTrackSid: micPub?.trackSid,
        cameraEnabled: p.isCameraEnabled,
        canPublishMic: canPub && (sources.length === 0 || sources.includes(Track.Source.Microphone as any)),
        canPublishCamera: canPub && (sources.length === 0 || sources.includes(Track.Source.Camera as any)),
        isSpeaking: p.isSpeaking,
        handRaised: this.raisedHands.has(p.identity)
      }
    })
    this.callbacks.onParticipantsChanged?.(list)
  }
}
