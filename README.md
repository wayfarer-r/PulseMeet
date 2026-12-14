# PulseMeet AI —— 智能会议与 AI 纪要管理系统

面向桌面与办公场景的智能会议录制、FFmpeg 音视频标准化归档与 Whisper AI 会议纪要检索系统（面向对象课程综合实训项目）。

## 一、 核心业务闭环与架构设计

```mermaid
flowchart LR
    A["账号注册 / BCrypt 登录\nSa-Token 鉴权"] --> B["会员套餐充值\n30/90/120天策略计算"]
    B --> C["WebRTC 实时会议室\n屏幕共享 + 摄像头画中画 + 倒计时"]
    C --> D["Java FFmpegService\n封装 MP4(faststart) + 抽离 16kHz WAV"]
    D --> E["MeetingMediaReadyEvent\n异步事件驱动解耦"]
    E --> F["Whisper 双策略转写\nAPI 云端 / Local whisper.cpp"]
    F --> G["LLM 结构化摘要\n无 Key 优雅降级为规则摘要"]
    G --> H["SSE 实时进度推送\n+ MySQL & 本地 .md 双重持久化"]
    H --> I["ngram 全文检索高亮\n+ 点击时间戳联动视频 Range 跳转"]
```

### 面向对象设计模式与工程亮点

| 设计模式 / 工程规范 | 落地位置 | 设计意图 |
| :--- | :--- | :--- |
| **策略模式（Whisper 双引擎）** | `TranscriptionService` / `ApiWhisperStrategy` / `LocalWhisperStrategy` / `WhisperStrategyRouter` | 通过 `meeting.whisper.mode=api\|local` 一键切换云端 OpenAI 兼容 API 与本地 `whisper.cpp` 离线兜底 |
| **策略模式（会员有效期计算）** | `MembershipValidityStrategy` / `NewOrExpiredValidityStrategy` / `ActiveRenewalValidityStrategy` | 严格区分“首次开通/过期重置”与“未过期顺延累加”，逻辑纯净且全覆盖 JUnit 5 单元测试 |
| **策略降级（AI 纪要增强）** | `SummaryGenerator` / `LlmSummaryService` / `RuleBasedSummaryGenerator` | 配置大模型 API Key 自动提炼深度摘要；未配置或断网时自动降级本地规则摘要，绝不阻断主流程 |
| **观察者 / 事件驱动** | `MeetingMediaReadyEvent` + `@Async("transcribeTaskExecutor") @EventListener` | 彻底解耦“会议录制 FFmpeg 落盘”与“异步 Whisper 纪要流水线”，音视频与 AI 任务双线程池隔离 |
| **单一职责与防死锁进程封装** | `ProcessExecutor` | 独立双守护线程排空子进程 `stdout/stderr` 缓冲区、超时强制回收，避免 FFmpeg/Whisper 死锁 |
| **HTTP 206 Range 分片回放** | `MeetingController#streamVideo` (`ResourceRegion`) | 支持 HTML5 `<video>` 任意拖动进度条与纪要时间戳精准秒级跳转，配合 Sa-Token 鉴权防越权 |
| **XSS 免疫全文高亮** | `MeetingMinutesMapper` (`ngram` + `LIKE` 兜底) + `HighlightText.vue` | 解决 MySQL `ngram_token_size=2` 单字漏召回问题，前端结构化切分渲染 `<mark>` 杜绝 `v-html` 注入 |

---

## 二、 环境准备清单

| 组件 | 版本要求 | 说明 |
| :--- | :--- | :--- |
| **JDK** | Java 17 (LTS) | 后端启动脚本使用当前终端的 `JAVA_HOME` 或 `PATH`，不改系统级配置 |
| **Maven** | 3.8+ | 后端构建与运行 JUnit 5 测试 |
| **MySQL** | 8.0+ | 需开启 MySQL 服务，默认库名 `pulse_meet` |
| **FFmpeg** | 5.0+ | 录制归档需要；加入 `PATH` 或通过 `FFMPEG_PATH` 指定 |
| **Node.js / pnpm** | Node 18+ | 前端开发与打包 |
| **Whisper（二选一）** | 云端 API 或 `whisper.cpp` | 配置云端 `WHISPER_API_KEY`；或使用 `local` + `whisper-cli` + 模型文件 |

---

## 三、 一键初始化与启动命令

### 1. 初始化数据库（首次运行）

```powershell
Get-Content -Raw -Encoding UTF8 '.\backend\sql\schema.sql' | mysql -u root -p --default-character-set=utf8mb4
```

MySQL 会提示输入本机密码。后端默认连接 `localhost:3306`、数据库 `pulse_meet`、用户 `root`；按本机配置在启动后端的同一终端设置覆盖值，例如：

```powershell
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "你的本机MySQL密码"
# 如数据库不在本机或使用非默认端口，也可设置 DB_HOST、DB_PORT、DB_NAME
```

这些环境变量只对当前终端及其启动的进程生效，不会进入 Git 提交。也可在 `backend/src/main/resources/application-local.yml` 配置个人覆盖项；该文件已被 `.gitignore` 忽略，不要提交密码或 API Key。

### 2. 配置 Whisper 与可选大模型 Key（可选，不配置也可完整演示注册/会员/录制/手动编辑与检索）

```powershell
# 方式 A：云端 Whisper API（推荐极速模式，兼容 OpenAI / 中转站）
$env:WHISPER_MODE = "api"
$env:WHISPER_API_BASE_URL = "https://api.openai.com/v1"
$env:WHISPER_API_KEY = "sk-你的Key"

# 可选：开启大模型结构化摘要（支持 DeepSeek / 通义千问 / OpenAI 兼容接口）
$env:LLM_ENABLED = "true"
$env:LLM_BASE_URL = "https://api.deepseek.com/v1"
$env:LLM_API_KEY = "sk-你的大模型Key"
$env:LLM_MODEL = "deepseek-chat"

# 方式 B：离线本地兜底模式（断网答辩）
# $env:WHISPER_MODE = "local"
# $env:WHISPER_LOCAL_CMD = "whisper-cli"
# $env:WHISPER_LOCAL_MODEL = "D:/pulsemeet-storage/models/ggml-base.bin"
```

### 3. 一键启动后端（端口 `8080`）

```powershell
powershell -ExecutionPolicy Bypass -File .\backend\start-backend.ps1
```

- 健康检查探针：`http://localhost:8080/api/health`
- Knife4j 在线接口文档：`http://localhost:8080/doc.html`
- 基本功能不需要 Whisper 或 LLM Key；录制归档需要安装 FFmpeg，AI 转写需要配置 Whisper API 或本地 Whisper。

### 4. 一键启动前端（端口 `3000`）

```powershell
Set-Location .\frontend
pnpm install --frozen-lockfile
pnpm dev
```

- 前端访问地址：`http://localhost:3000`（已自动避开 Windows Hyper-V 保留端口段 `5147–5246`）

### Windows 双击一键启动

双击项目根目录的 `start-pulsemeet.bat`，脚本会启动前后端终端窗口；前端就绪后自动打开 `http://localhost:3000`。首次运行时，如果前端依赖尚未安装，会按 `pnpm-lock.yaml` 自动安装。

启动前请确保 MySQL 8 已运行，且已按上方步骤初始化 `pulse_meet` 数据库。默认数据库连接配置为 `localhost:3306`、用户 `root`；请在 `backend/src/main/resources/application-local.yml` 或环境变量中配置本机凭据。

### 5. 运行全部 JUnit 5 自动化单元测试

```powershell
Set-Location .\backend
mvn test
```

---

## 四、 10 分钟现场答辩演示脚本（按测试用例顺序）

建议严格配合 [docs/03-功能测试用例表.md](docs/03-功能测试用例表.md) 顺序操作与录屏：

1. **00:00–01:30｜架构概览与健康探针**
   - 展示系统启动后的 `/api/health` 探针与 Knife4j 接口文档，说明 Java 17 + Spring Boot 3 + MySQL 8.0 `ngram` + FFmpeg + Whisper 双策略架构。
2. **01:30–03:00｜注册、查重校验与登录鉴权（TC-01 ~ TC-05）**
   - 访问 `http://localhost:3000` 自动拦截跳转 `/auth`；演示格式校验、重复账号拦截、正常注册入库（BCrypt 加密、默认普通用户）并自动登录进入工作台。
3. **03:00–04:30｜会员套餐充值、有效期计算与权益联动（TC-06 ~ TC-09）**
   - 进入「会员时长中心」，展示普通用户单次会议上限为 `3 分钟`；
   - 选择「月度会员 30 天」弹出模拟支付二维码，核对预计新到期时间并点击「确认模拟支付」→ 立即升级尊享会员（单次会议上限解锁至 `60 分钟`）；
   - 再选择「年度会员 120 天」续费 → 核对**原开始时间不变、到期时间精确累加 `+120 天`**，底部流水表即时记录两笔 `#PM-...` 账单。
4. **04:30–06:30｜智能会议室、录制防误退出与 FFmpeg 归档（TC-10 ~ TC-14）**
   - 进入「实时会议室」，输入会议主题（如“Q4 预算审批与架构评审”），设置倒计时 `45 秒`，开启屏幕共享 + 摄像头画中画 + 麦克风；
   - 会中展示动态倒计时、实时麦克风声波条、静音/屏幕共享切换，并刻意点击左下角「安全退出登录」演示**录制中弹窗拦截保护**；
   - 观察倒计时进入 `≤30 秒` 红色警示，点击「结束并保存视频」（或等归零自动保存）→ 等待 Java `FFmpegService` 封装 MP4 与抽离 16kHz WAV，并在 `D:\pulsemeet-storage\` 展示真实落盘文件。
5. **06:30–08:30｜Whisper 异步转录、SSE 实时进度与双重持久化（TC-15 ~ TC-16）**
   - 观察录制完成页 / 录制库的 **SSE 实时进度条**（音频校验 → Whisper 转写 → 纪要生成 → 已完成），演示「重新转录」按钮与 `D:\pulsemeet-storage\minutes\*.md` 本地归档文件。
6. **08:30–10:00｜全文检索高亮、时间戳联动视频跳转与导出（TC-17 ~ TC-20）**
   - 进入「AI 纪要与检索」，输入中文词（如“预算审批”）及单字触发 `ngram + LIKE` 检索，展示命中次数统计与关键字高亮片段；结合日期范围筛选；
   - 点击纪要任意蓝色时间戳 `[00:12]` 段落，演示上方 **MP4 视频播放器通过 HTTP 206 Range 自动跳转至对应秒数播放**；
   - 演示在线编辑纪要并保存（同步更新数据库与本地 `.md`）、一键导出 `.md` / `.txt`，最后安全退出登录完成闭环。

---

## 五、 项目目录结构

```text
finalwork/
├── README.md                           # 项目说明、一键启动与 10 分钟答辩脚本
├── docs/
│   ├── 01-项目需求与技术栈选型.md
│   ├── 02-AI组长兼研发工程师开发提示词.md
│   └── 03-功能测试用例表.md             # 20 条按答辩顺序编排的功能测试用例
├── backend/                            # Java 17 + Spring Boot 3.3.5 后端
│   ├── pom.xml
│   ├── start-backend.ps1               # Windows 一键启动脚本（局部 JDK 17）
│   ├── sql/schema.sql                  # MySQL 8.0 4 张核心表 + ngram 全文索引
│   └── src/
│       ├── main/java/com/pulsemeet/
│       │   ├── common/                 # Result, ErrorCode, GlobalExceptionHandler, ProcessExecutor
│       │   ├── config/                 # StorageConfig, WebMvcConfig, AsyncConfig, OpenApiConfig
│       │   ├── controller/             # Auth, Membership, Meeting(Range), Minutes(SSE/Search), Health
│       │   ├── engine/                 # FFmpegService, Whisper(api/local), Summary(LLM/Rule)
│       │   ├── event/                  # MeetingMediaReadyEvent
│       │   ├── sse/                    # MinutesProgressSseManager
│       │   ├── service/                # Auth, Membership(+Strategies), Meeting, MinutesPipeline, MinutesSearch
│       │   ├── entity/ mapper/ dto/ vo/
│       └── test/java/com/pulsemeet/    # JUnit 5 单元与集成测试套件
└── frontend/                           # Vue 3 + TS + Vite + Element Plus + Tailwind CSS
    └── src/
        ├── api/                        # http, system, auth, membership, meeting, minutes(SSE)
        ├── components/                 # TranscribeProgressCard, HighlightText
        ├── layouts/                    # AppShell (Neo-Glass 侧栏与安全退出拦截)
        ├── router/                     # 登录守卫与路由配置
        ├── stores/                     # Pinia Auth & Recording 状态管理
        ├── styles/                     # theme.css (淡化晕染毛玻璃设计系统)
        ├── utils/                      # meetingRecorder (WebRTC Canvas PiP + Web Audio), highlight
        └── views/                      # Auth, Dashboard, MeetingRoom, Recordings, MinutesCenter, Membership
```
