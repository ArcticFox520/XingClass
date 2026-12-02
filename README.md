# XingClass

XingClass 是一个面向学生的**课程表 Android 客户端**。整个界面由 Kotlin + Jetpack Compose
原生绘制，采用**一屏全览**的新拟物（Neumorphism）课表；课程数据由 App 直接访问数据源获取，
没有自建后端服务器。当前内置两个数据源：

- **学习通（超星）**：账号密码登录，默认数据源，支持本地凭据自动恢复；
- **学校教务（重庆电子科技职业大学）**：账号 + 企业微信验证码接口登录，
  服务端渲染 HTML 课表，无法自动恢复。

> 核心体验：打开 App，不滚动、不停顿地看到本周全部课程；登录状态、课程缓存都留在本机。

---

## 1. 功能范围

- **多数据源**：学习通 / 学校教务；登录页可切换，主课表 UI 不知道数据源的存在
- 学习通账号密码登录（AES/CBC + Base64 加密后提交）
- 会话 Cookie 由每个数据源独立的 `CookieJar` 管理，并在 Android Keystore 加密后持久化
- **账号密码本地持久化**（Keystore 加密）：Session 失效时最多自动重新登录一次
- **CachedOnly**：自动恢复失败不跳登录页，继续显示最后一次成功缓存，并显示一次约 5 秒提示
- 登录状态检查与失效处理：`Checking / Unauthenticated / Authenticated / Expired /
  Recovering / CachedOnly` 统一状态机
- 拉取课程 → 映射为统一 `Course` 模型 → 按数据源隔离的本地 JSON 缓存
- **Cache First + Remote Refresh**：先展示缓存，再后台刷新；刷新失败保留旧课表
- **课程通知**：当天持续显示“当前 / 下一节课”，固定通知 ID，课程切换只更新同一条通知；
  当天无课或课程全部结束后自动取消；点击回到课表并切回真实本周（关闭当天抽屉）
- **后台保活**：可选左上角极小透明悬浮窗、前台服务、忽略电池优化引导、开机自启恢复
- 一屏 7×10 课表：无主滚动、10 节均分、课程跨节、星期定位、今日高亮
- **周次切换**：上一周 / 下一周 / 回到本周；区分“正在查看的周”与“真实本周”
- 课程卡按实际可用高度自适应：标题优先，空间足够时楼栋与教室分两行
- 统一新拟物光影：外凸/内凹双阴影，按压 300ms 由外凸变内凹（无位移）
- **课程合并**：同一天、同标题/地点/教师且节次连续（间隔 ≤30 分钟）的课程合并为一个方块
  （学习通源；教务源按服务端 2 节一块展示）
- 单日课程抽屉：内部大凹槽 + 外凸课程卡；楼栋 · 教室 · 教师单行展示，
  左侧显示上课/下课时间
- 左侧节数栏：节数下方显示该节的上课/下课时间
- **诊断日志与导出**：持久化运行事件日志；设置页可导出运行日志与课程数据（JSON），
  通过系统分享面板保存/发送；日志不含密码、Cookie、Token 或响应体
- 自动 / 白天 / 黑夜三态主题（自动模式 08:00–22:00 为白天，每分钟检查一次）
- 登录页提供“登录诊断”：显示脱敏的 SSO/验证码/教务握手阶段日志，可复制或截图；失败时无需登录即可查看
- 验证码请求遵守学校的发送间隔，显示“请在 N 秒后再试”并倒计时
- 设置页：主题、数据源、账号（脱敏）、重新登录、登录加密密钥（学习通）、最近同步时间、
  关于（作者主页、交流反馈 QQ 群链接）、
  清除缓存、退出登录、通知与后台开关、悬浮窗/电池优化/自启动入口
- 登录页底部提供“登录密钥”入口（仅学习通）：内置密钥失效或填错时，可在登录前修改
- 空 / 加载 / 缓存 / 缓存模式 / 刷新中 / 成功 / 失败 / 离线页面状态
- 单元测试覆盖加密、解析、映射、布局、Cookie、Repository、AuthManager、缓存迁移、
  数据源注册表、通知计算器、教务 HTML 解析等
- GitHub Actions：Push/PR 自动 Debug 构建；仅手动触发的 Release workflow

明确**不做**：独立后端、注册、云同步、多账号、社交、成绩分析、二维码登录。

## 2. 技术栈

- Kotlin 2.0.21 / Jetpack Compose（BOM 2024.12.01）/ Material3（仅用 Text/Icon 语义与主题色）
- minSdk **26**，targetSdk / compileSdk **35**
- 仅 **arm64-v8a**；APK 内的原生库只有 AndroidX 的
  `lib/arm64-v8a/libandroidx.graphics.path.so`，没有其他 ABI
- OkHttp 4.12（网络 + CookieJar）、kotlinx.serialization（缓存 / JSON 解析）
- AndroidX Security Crypto（Keystore 支撑的加密存储）
- 手动依赖注入（`AppContainer`），无 Hilt/KSP
- 通知/保活只使用平台 API（NotificationCompat、AlarmManager、Foreground Service、
  WindowManager），没有新增第三方 UI/推送/统计依赖

## 3. 架构

依赖方向：

```text
UI (Compose) ──> ViewModel ──> domain（接口 / 纯逻辑）
                                   ▲
                                   │ 实现
                data.datasource（Chaoxing / Cquet） ──> remote（OkHttp / 教务 HTML）
                                   │                    └─> local（按数据源隔离的 JSON 缓存）
                                   └─> security（Keystore / AES）
```

- UI 不出现 OkHttp、JSON、AES、Cookie；ViewModel 不出现 HTTP/存储实现。
- `di/AppContainer` 是唯一装配点，`XingClassApp` 持有应用级实例。
- UI 通过 `viewModelFactory { initializer { … } }` 获取依赖，不直接访问 data 层。
- **Core/UI 不出现 `if (source == ...)`**：所有差异由 `DataSourceDescriptor` 与
  `LoginUiSpec` 描述；新增学校只需实现 `CourseDataSource` 并注册。

包结构（`com.xingclass.app`）：

```text
core/             AppResult / AppError / Logger / AppClock / DiagnosticsLog
domain/model/     Course、CourseCacheSnapshot、AuthState、DataSourceDescriptor、StoredCredential、
                  NotificationCourseState、CourseWeek、PeriodTime、GridSpec、CourseMerger…
domain/datasource/ CourseDataSource、AuthProvider、CourseProvider、
                   DataSourceRegistry、ActiveDataSourceStore
domain/auth/      AuthManager（状态机 + 单次恢复边界）、CredentialRepository
domain/notification/ CourseNotificationCalculator（纯 Kotlin）、NotificationScheduler
domain/repository/ CourseRepository、SettingsRepository、DiagnosticsRepository
data/datasource/  chaoxing/（Api、Auth、Course、DataSource）
                  cquet/（企业微信验证码登录、HTML 解析、Api、Auth、Course、DataSource）
data/remote/      ChaoxingApi、ChaoxingEndpoints、CookieJar、DTO/Parser、远端数据源
data/local/       CourseCacheStore、FileCourseCacheStore、LegacyDataMigration
data/repository/  Repository 的 data 层实现
security/         ChaoxingCrypto、KeystoreSecureStorage、CredentialStore
notification/     CourseNotificationManager/Service/Scheduler/Receiver/Coordinator
keepalive/        KeepAliveManager、OverlayKeepAlive、BatteryOptimizationManager、BootReceiver
ui/theme/         DesignTokens、XingClassTheme
ui/components/    neumorphic 基础组件、login（DataSourceSelector）、schedule 组件
ui/schedule/      ScheduleLayoutCalculator、ScheduleUiState（纯逻辑）
ui/screens/       login / schedule / settings
ui/root/          RootViewModel、XingClassRoot（目的地状态机）
ui/util/          UiText、日期/地点/账号/Activity 等格式化
```

设计取舍：

- **手动 DI**：依赖图小，避免 KSP/注解处理；对象增多时再评估框架。
- **DataSource 扩展点**：每个源拥有独立 credentials / session / cache 命名空间；
  切换数据源只改 active id，不删除其他源的数据。
- **JSON 文件缓存**：单份课表无需数据库；临时文件 + rename 原子写，坏文件按 cache miss 处理；
  每个源一个目录，另有 `*-current.json` 保存“真实本周”供通知使用。
- **security-crypto**：`EncryptedSharedPreferences` 管理 Keystore 主密钥；该库处于维护模式，
  已封装在 `KeystoreSecureStorage`，替换只影响一个类。
- **凭据持久化**：学习通账号密码由 Keystore 加密保存，用于一次有界的自动恢复；
  教务源只保存账号（验证码每次重新发送），不保存密码或验证码。
- **容错解析**：学习通以 `data.lessonArray` 真实结构优先；教务以服务端 HTML 表格
  （`title` 属性）为准；无法定位的条目丢弃而不是猜测。
- **三态鉴权**：`VALID / INVALID / UNKNOWN`，只有明确失效才清理会话并尝试恢复。
- **自定义 Layout**：7×10 固定网格，无 Lazy/Scroll；重叠课程按区间着色分列。
- **单 Activity 状态机**：检查 / 登录 / 课表 / 设置四个目的地，无 Navigation 依赖；当天抽屉是课表页内的覆盖层。
- **Material3 限量使用**：仅 Text/Icon 语义与主题色；可见表面全部由 `NeumorphicSurface` 绘制。
- **发布必须显式签名**：不提供 debug 签名回退，缺少 keystore 时 release 打包直接失败。

## 4. 会话与数据流

```text
App 启动
  └─ LegacyDataMigration（幂等：旧账号/旧 Cookie/旧缓存 → chaoxing 命名空间）
  └─ RootViewModel.bootstrap()
       └─ AuthManager.bootstrap()
            ├─ 有本地 Session → checkSession()
            │    ├─ VALID   ──────────────────────→ Authenticated → Schedule
            │    ├─ UNKNOWN（无法判断/断网）──────→ 有缓存：CachedOnly → Schedule
            │    │                                   无缓存：Authenticated → Schedule（可重试）
            │    ├─ INVALID → 清 Session → 有可恢复凭据？
            │    │              ├─ 是 → Recovering → 自动登录一次
            │    │              │        ├─ 成功 → Authenticated → Schedule
            │    │              │        └─ 失败 → 有缓存：CachedOnly + 5 秒提示
            │    │              │                  无缓存：Login
            │    │              └─ 否 → 有缓存：CachedOnly + 5 秒提示；无缓存：Login
            │    └─ ABSENT → 有密码凭据？→ 恢复；否则按缓存判断
            └─ 无 Session：有密码凭据 → 恢复；有缓存 → CachedOnly；否则 → Login

Session 在刷新课程时失效
  └─ CourseRepository 收到 SessionExpired
       ├─ AuthManager.recoverAfterExpiry()：单次自动登录
       ├─ 成功 → 重试课程请求一次
       └─ 失败 → 返回 SessionExpired，缓存保留，CachedOnly + 一次提示
```

- **关键约束**：`SessionExpired` 不再直接映射为 Login Destination；只有“无 Session、无缓存、
  无可恢复凭据”才进入登录页。手动刷新失败也不会跳登录页。
- **凭据**：学习通账号 + 密码使用 Keystore 加密保存；教务源只保存账号 + 会话 Cookie。
  自动恢复每个进程最多尝试一次，手动登录成功或会话确认有效后重新获得一次预算；不会无限循环。
  教务验证码每次登录重新发送，不落盘、不进入日志。
- **提示**：失效 + 恢复失败通过 `SharedFlow` / 一次性 tick 事件触发，UI 显示约 5 秒；
  不会在每次重组、Activity 重建或每次刷新时重复。
- **重新登录**：设置页提供“重新登录”（不删除缓存），登录页可切换数据源；
  “退出登录”按安全优先清除当前源的凭据、Session 与课表缓存。

缓存：

```text
filesDir/cache/chaoxing/course-cache.json          # 学习通（当前选中周）
filesDir/cache/chaoxing/course-cache-current.json  # 学习通（真实本周，供通知）
filesDir/cache/cquet/course-cache.json             # 学校教务
filesDir/cache/cquet/course-cache-current.json
```

- Schema version 4：`{version, sourceId, savedAtMillis, courses[], week, realCurrentWeek,
  maxWeek, lessonTimes[]}`；version 3 旧文件只在 `chaoxing` 命名空间可读，下一次写入自动升级。
- 远程失败不清空缓存；只有“成功且为空”才缓存空列表。
- 周次切换：`week` 为 1-based 参数；响应中的 `currentWeek` 始终是真实本周，
  客户端单独维护“选中周 / 真实本周 / 最大周”。通知优先读取 `*-current.json`，
  缺失时回退到主缓存（仅当主缓存就是真实本周），用户浏览其他周不会影响当天通知。
- 诊断：`AndroidLogger` 只写固定事件名、异常类名、周次/数量与脱敏后的服务端提示；
  导出由 `DiagnosticsRepository` 生成，经 FileProvider 交给系统分享面板。
- 线程：网络调用在 `Dispatchers.IO`（OkHttp `callTimeout` 30s）；只有会话恢复成功后会重试
  课程请求一次，没有其他业务重试。缓存 IO 同样在 `Dispatchers.IO`；自动主题与“今天”列
  每 60 秒检查一次；通知按课程边界休眠，不每秒轮询。
- ViewModel 按 `sessionKey` 隔离，登录/登出/重新登录后重建；状态通过 `StateFlow` +
  `collectAsStateWithLifecycle` 收集。
- 诊断日志上限 256KB、内存保留 500 条；导出文件写入 `cache/exports`，经 FileProvider
  临时授权给分享目标；下次导出时会清理超过 24 小时的旧文件。

错误模型：

| `AppError` | 触发 | UI 文案 |
|---|---|---|
| `Network` | IOException / 连接失败 / 超时 | 网络不可用，请检查网络连接 |
| `InvalidCredentials` | 登录响应含密码/账号错误 | 账号或密码错误 |
| `LoginFailed` | 其他登录失败（验证码错误、SSO 会话建立失败等） | 登录失败，请稍后重试 |
| `SessionExpired` | 401/403、登录页 HTML、鉴权失败文案 | 登录已失效，请重新登录 |
| `CourseFetch` | 响应无法解析出课程结构 | 课程获取失败，请稍后重试 |
| `Server` | 非 2xx | 服务暂时不可用，请稍后重试 |
| `NoData` | 导出时没有缓存课程 | 暂无可导出的课程数据 |
| `CredentialStoreError` | 预留（未接入）：当前 Keystore 失败只记日志并回退内存存储 | 凭据保存失败，请重试 |
| `AuthRecoveryFailed` | 预留（未接入）：自动恢复失败目前由 SessionExpired/CachedOnly 表达 | 登录已失效，请重新登录 |
| `InvalidLoginCode` | 学校验证码错误或过期 | 验证码错误或已过期，请重新获取 |
| `RateLimited` | 学校验证码发送速率限制 | 请在 N 秒后再试 |
| `LoginHandshakeFailed` | SSO 成功但 jw OAuth/会话建立失败 | 学校认证成功，但教务会话建立失败，请查看登录诊断 |
| `NotificationError` | 预留（未接入）：通知失败只记日志并降级，不阻塞 UI | 课程通知暂不可用 |
| `KeepAliveError` | 预留（未接入）：权限缺失只记录并降级 | 后台保活暂不可用 |
| `Unknown` | 兜底 | 出了点问题，请稍后重试 |

底层异常只记录类名，不进入 UI；Release 不输出 Logcat，但仍写入本地诊断日志。

## 5. UI 规范

优先级：

```text
信息架构 / 一屏可读性  >  新拟物空间感  >  动效
```

新拟物是补充，不允许为了“纯新拟物”破坏课表可读性。课程卡使用低饱和色底 + 高对比文字，
而不是和背景完全同色。

### 5.1 光源与阴影

固定光源：**左上亮、右下暗**，任何组件都不得反向。

| 状态 | 表现 | 实现 |
|---|---|---|
| Raised | 暗阴影 +offset/+offset，亮阴影 −offset/−offset | `setShadowLayer` 两次绘制轮廓 |
| Inset | 内凹环：暗偏移进入左上内缘，亮偏移进入右下内缘 | 外轮廓 − 内缩轮廓 = 环，带 shadow layer 并裁剪 |
| Pressed | Raised 阴影淡出、Inset 淡入，**无 translate** | `pressProgress` 0→1，300ms |

阴影档位：

| 档位 | offset | blur | inset depth |
|---|---|---|---|
| SMALL | 4dp | 9dp | 4dp |
| MEDIUM | 7dp | 14dp | 7dp |
| LARGE | 10dp | 22dp | 10dp |

统一入口：

- `Modifier.neumorphic(shape, style, backgroundColor, lightShadow, darkShadow, elevation, pressProgress, shadowScale)`
- `NeumorphicSurface`、`NeumorphicButton`、`NeumorphicIconButton`、`NeumorphicTab`、`NeumorphicBadge`
- 档位来自 `NeumorphicElevation`，颜色/间距/圆角来自 `DesignTokens.kt`

### 5.2 颜色

| Token | Light | Dark |
|---|---|---|
| background / surface | `#E0E5EC` | `#2B3038` |
| lightShadow | `#FFFFFF` | `#434D5A` |
| darkShadow | `#A6ADB8` | `#15191F` |
| textPrimary | `#39414F` | `#E3E8EF` |
| textSecondary | `#586172` | `#A3ADBB` |
| accent | `#5949D2` | `#9B90FF` |
| danger | `#9E3E3A` | `#E08580` |
| scrim | `#2A3040` @40% | `#0B0D10` @55% |

课程色 8 组（低饱和底色 + 高对比文字）：

| # | Light bg / text | Dark bg / text |
|---|---|---|
| 1 Lavender | `#DBD8EC` / `#564A96` | `#3A3550` / `#C0B8EE` |
| 2 Mint | `#D4E4DA` / `#356A4E` | `#2F3E37` / `#9CCFB1` |
| 3 Peach | `#EADBD2` / `#82452E` | `#43342E` / `#E0AF98` |
| 4 Sky | `#D5E1EB` / `#315D79` | `#2C3A45` / `#A3C6E0` |
| 5 Sand | `#E7E1D1` / `#6A582A` | `#3E392D` / `#D4C49B` |
| 6 Rose | `#EAD7DE` / `#82405A` | `#43313B` / `#E0ACBF` |
| 7 Teal | `#D1E3E3` / `#2C6060` | `#2D3F3F` / `#9BCCCC` |
| 8 Olive | `#E0E4CE` / `#545E2B` | `#3A3D2E` / `#C3CDA2` |

课程颜色由课程标题哈希决定，同一门课在刷新后保持同一颜色；正文对比度 ≥ 4.5:1。

### 5.3 圆角与字号

| Token | 值 |
|---|---|
| small | 12dp |
| medium | 16dp |
| large | 20dp |
| xlarge | 28dp（抽屉顶部） |
| pill | 100dp（胶囊/徽标） |

字号：wordmark 26sp、页面标题 20sp、正文 14sp、说明 11sp、网格课程名 10sp（紧凑 9sp）、
网格地点 9sp、节数 12sp、节次时间 8sp。主课表禁止滚动，网格字号必须小到能容纳 7×10。

### 5.4 三层嵌套

```text
左侧节数方块：独立 Raised
课表底座：整块 Inset
课程卡片：从底座中 Raised
单日抽屉：外壳同背景色（无阴影）→ 内部大 Inset 槽 → 课程 Raised
```

对应组件：

- `PeriodColumn`：10 个独立 Raised 方块
- `ScheduleGrid`：外层 `INSET` + `LARGE`，内部裁剪后放卡片
- `CourseCard`：Raised + SMALL
- `DayDrawer`：`background = colors.background`（无阴影），内部 inset 容器，行 Raised

### 5.5 主课表布局

- 根：`Column`，标题栏、周次栏、星期栏高度固定，网格行 `weight(1f)` 占满剩余高度
- 网格：**自定义 `Layout`**，高度均分 10 行、宽度均分 7 列
- 课程位置完全由 `day/start/span` 计算（`ScheduleLayoutCalculator`，纯 Kotlin，已单测）
- 左侧节数栏：节数下方显示上课/下课时间；极小高度下自动隐藏时间，只保留节数
- 课程抽屉：左侧时间列显示整段课程的上课/下课时间，不再显示“1-2 节”
- 相同内容且时间连贯（相邻节次、实际间隔 ≤30 分钟）的课程由数据层合并
- 不使用 `LazyColumn` / `LazyRow` / `verticalScroll` 作为主课表容器
- 重叠课程自动分列（贪心区间着色），不会互相覆盖
- 卡片高度由跨节数决定，文字行数根据实际测量高度动态限制
- 网格内边距 8dp，抽屉内凹槽内边距 12dp、行间距 10dp

### 5.6 文本截断

- 课程卡标题：`maxLines = 动态(1..5)`，`overflow = Ellipsis`
- 课程卡地点：按实际测量高度与实际行高（含 fontScale）决定显示：
  - 空间足够：楼栋一行 + 教室一行；
  - 只够一行：显示完整地点（省略号）；
  - 完全不够：隐藏地点，但至少保留 1 行标题。
- 抽屉课程：标题一行；第二行为“楼栋 · 教室 · 教师”单行（`maxLines = 1` + `Ellipsis`）；
  左列宽 54dp，显示上课/下课时间（无时间时显示“—”）
- 任何文字都不贴边：卡片内边距 4dp/3dp，抽屉行 12dp/11dp

### 5.7 按压与动效

- 所有可点击元素：Raised → Inset，300ms，ease-in-out
- 输入框聚焦：内凹**变浅**（`shadowScale 1.0 → 0.55`），表示“通道打开”
- 不可用的操作按钮：`insetWhenDisabled = true` 时直接呈内凹（文字用 `textTertiary`）
- 登录密钥弹窗外壳使用 `NeumorphicStyle.FLAT`（无外阴影），避免在 Dialog 遮罩上产生散光
- 抽屉从底部滑入并淡出遮罩；刷新图标仅刷新中旋转，900ms/圈
- 加载态：三个呼吸圆点，不使用 Material 转圈
- 动画不影响布局：阴影/透明度动画不改变尺寸

### 5.8 主题与状态

- 三态：自动 / 白天 / 黑夜，持久化在设置中
- 自动：08:00–22:00 白天，其余黑夜；`RootViewModel` 每 60 秒检查一次
- 深色不是简单反色：背景、亮/暗阴影、文字、课程色、accent 全部重新映射
- 主题切换后系统状态栏图标同步

| 页面 | 状态 |
|---|---|
| 登录 | Idle / Loading / Success / Error |
| 课表 | Loading / Cached / CachedOnly（需重新登录）/ Refreshing / Success / Empty / Error / Offline |
| 抽屉 | Open（选中 Tab 内凹）/ Closed（取消高亮）/ 空日 |
| 通知 | Upcoming（下一节课）/ Current（正在上课）/ None（取消） |
| 设置 | 同步时间 / 清除缓存反馈 / 密钥保存反馈 / 退出确认 / 权限状态 |

设置页分组：外观 → 账号（数据源、脱敏账号、重新登录、退出）→ 登录密钥（仅学习通）→
通知与后台 → 数据 → 诊断 → 关于（作者主页、交流反馈）。登录密钥输入必须是 trim 后恰好 16 个字符；
设置页与登录页弹窗共用同一套校验与按钮状态规则。登录页另外提供数据源选择器与登录诊断入口。

### 5.9 可访问性

- 图标按钮提供 content description；按钮/标签控件使用 `Role.Button` / `Role.Tab` 语义
- 文字对比度：正文与课程名按 WCAG AA（≥ 4.5:1）选取配色
- 点击区域：图标按钮 30–40dp，Tab 高 38dp，课程卡占满网格单元
- 不使用颜色作为唯一信息：今日列同时有圆点标记，离线同时有文字徽标

### 5.10 禁止清单

- 主课表不使用滚动容器
- 不使用直角卡片、粗边框、纯黑/纯白主体背景
- 不使用单层扁平阴影或位移模拟按压
- 阴影参数不散落在组件内，统一走 `NeumorphicElevation` 与 `DesignTokens`

## 6. 安全

### 6.1 威胁模型

XingClass 直接与超星通信，登录凭据和会话 Cookie 只存在于用户设备上。需要防的主要风险：

- 设备丢失/被他人短暂接触时，读取本地凭据或会话；
- 日志、崩溃信息、备份、截图泄露敏感数据；
- 通过明文 HTTP、自建代理或第三方 SDK 外泄账号；
- 仓库或 CI 中误提交真实账号、Cookie、签名密钥；
- 会话失效后无限重试或错误地保留失效凭据。

不覆盖：已 root 设备、系统级恶意软件、用户主动导出私有目录等超出常规应用边界的情况。

### 6.2 本地存储

| 数据 | 位置 | 加密 | 说明 |
|---|---|---|---|
| 学习通账号 + 密码 | `EncryptedSharedPreferences`，键 `credential.chaoxing.v1` | Android Keystore AES-256-GCM（值）/ AES-256-SIV（键） | 账号用于登录页预填；密码只用于最多一次自动恢复；不写日志、不导出 |
| 教务账号 | `credential.cquet.v1` | 同上 | 只保存 `loginMethod=sms` + 账号，无密码/验证码 |
| 会话 Cookie | 每个源独立键：`session.chaoxing.cookies.v1` / `session.cquet.cookies.v1` | 同上 | JSON 序列化后加密；每个源独立 `CookieJar` |
| 课程缓存 | `filesDir/cache/<sourceId>/course-cache*.json` | 否 | 仅为课程名、地点、教师，不是认证信息 |
| 当前数据源 id | 普通 SharedPreferences | 否 | 非敏感；只影响命名空间选择 |
| 主题/通知/保活开关 | 普通 SharedPreferences | 否 | 非敏感 |
| 登录加密密钥（可配置） | 普通 SharedPreferences | 否 | 超星前端公开 AES 混淆串，不是认证信息；默认值见 `ChaoxingKey.DEFAULT` |

**密码持久化是有意的安全取舍**：文档要求“账号密码登录后 Session 失效可自动恢复”，
因此学习通密码必须以 Keystore 加密保存；它不会进入日志、诊断、导出、Bundle 或测试源码。
教务源使用学校 SSO 的“账号 + 企业微信验证码”接口，不保存密码/验证码，因此不提供自动恢复，
失效后只走 CachedOnly。

登录加密密钥只影响登录表单的 AES 加密，不参与本地认证；它不写入日志，也不进入导出文件。
密钥非法（trim 后不是 16 个字符）时不会落盘，设置页/登录页回退显示当前有效值。

旧版本数据迁移（幂等，失败不删旧数据）：

```text
chaoxing.account            → credential.chaoxing.v1（username，无密码）
chaoxing.cookies.v1         → session.chaoxing.cookies.v1
filesDir/course-cache.json  → filesDir/cache/chaoxing/course-cache.json
```

禁止：

- 明文 SharedPreferences / JSON / 数据库保存账号、密码、Cookie、Token；
- 将密码写入 `SavedStateHandle`、Bundle 或日志；
- 将真实测试凭据写入源码、注释、测试、README、Issue。

Keystore 不可用或数据损坏时：

1. 记录 `SECURE_STORAGE_FAILED`（仅异常类名）；
2. 删除并重建加密文件；
3. 仍失败则退化为**进程内内存存储**（不落盘、退出即失），绝不回退到明文。

### 6.3 网络

- 学习通请求使用 HTTPS；`android:usesCleartextTraffic="false"`。
- 教务登录直接调用学校 SSO 的 HTTPS 接口：先建立 OAuth 会话，再请求企业微信验证码，
  最后用账号 + 验证码换取 SSO 会话，并完成 `jw-legal-web` OAuth 握手；App 不加载学校页面。
- 未集成任何第三方统计、广告、推送、崩溃上报 SDK。
- 不使用自建服务器/代理；学习通请求直接从设备发往超星域名。
- 不实现 SSL Pinning，也不提供“忽略证书错误”选项。
- 学习通登录使用 `FormBody` 提交 AES 加密后的账号密码；HTTP 层不缓存请求体。
- OkHttp 仅启用其内置的有限重试（`retryOnConnectionFailure`），业务层没有重试循环。

### 6.4 Cookie / Session 生命周期

```text
学习通登录成功
  → Set-Cookie 由 ChaoxingCookieJar 接收
  → 按 (domain, path, name) 合并、剔除过期项
  → 加密持久化（session.chaoxing.cookies.v1）
  → 后续请求按 OkHttp 匹配规则自动附加

教务验证码登录
  → 请求企业微信动态码（账号，不发送到 App）
  → 账号 + 动态码换取 SSO SESSION
  → 完成 jw-legal-web OAuth 握手，获得 jw JSESSIONID
  → 加密持久化（session.cquet.cookies.v1）
  → 验证码不落盘、不进入日志

启动
  → 有 Cookie：checkSession()
      VALID   → 课表
      INVALID → 清 Session → 最多一次自动恢复
                 成功 → 课表
                 失败 → 缓存课表 + 一次 5 秒提示（不跳登录）
      UNKNOWN → 有缓存则显示缓存；无缓存也留在课表并允许重试（断网不误登出）

请求课程返回 401/403 或登录页 HTML
  → SessionExpired → 单次恢复 → 成功重试一次；失败 CachedOnly
  → 不无限循环，不清缓存

退出登录
  → 清除当前源 Cookie + 凭据 + 课表缓存 → 登录页
  → 其他数据源的数据保持不变

重新登录
  → 进入登录页，保留当前缓存；可切换数据源
```

Cookie 日志策略：**任何级别都不输出 Cookie 名称、值、请求头**。

### 6.5 日志脱敏

实际写入的事件名白名单：

```text
LOGIN_REQUEST_STARTED / LOGIN_SUCCESS / LOGIN_FAILED
SESSION_CHECK_STARTED / SESSION_CHECK_VALID / SESSION_CHECK_INVALID / SESSION_CHECK_UNKNOWN
SESSION_CLEARED
COURSE_FETCH_STARTED / COURSE_FETCH_SUCCESS / COURSE_FETCH_FAILED
COURSE_CACHE_HIT / COURSE_CACHE_MISS / COURSE_CACHE_WRITTEN / COURSE_CACHE_CLEARED
SECURE_STORAGE_FAILED
APP_STARTED / EXPORT_LOGS / EXPORT_COURSES / EXPORT_FAILED
AUTH_RECOVERY_STARTED / AUTH_RECOVERY_SUCCESS / AUTH_RECOVERY_FAILED
AUTH_CODE_REQUEST_STARTED / AUTH_CODE_REQUEST_SUCCESS / AUTH_CODE_REQUEST_FAILED
AUTH_CODE_LOGIN_STARTED / AUTH_CODE_LOGIN_SUCCESS / AUTH_CODE_LOGIN_FAILED
CQUET_OAUTH_SESSION / CQUET_SMS_CODE / CQUET_DEVICE_CODE / CQUET_LOGIN_PROCESS
CQUET_JW_REDIRECT / CQUET_JW_SESSION / CQUET_SESSION_CHECK / CQUET_NETWORK
COURSE_NOTIFICATION_UPCOMING / COURSE_NOTIFICATION_CURRENT / COURSE_NOTIFICATION_CANCELLED
COURSE_NOTIFICATION_FAILED
KEEP_ALIVE_STARTED / KEEP_ALIVE_STOPPED / KEEP_ALIVE_PERMISSION_MISSING
BATTERY_OPTIMIZATION_REQUESTED
LEGACY_CREDENTIALS_MIGRATED / LEGACY_SESSION_MIGRATED / LEGACY_CACHE_MIGRATED
LEGACY_MIGRATION_FAILED
```

事件可附加安全细节，如 `week=10 count=14`（仅周次与数量，不含课程名）。

禁止：账号、密码、Cookie、Token、Authorization、完整 URL 敏感参数、完整响应体。
异常只记录 `Throwable` 的**类名**（如 `UnknownHostException`），不记录 message
（可能包含 URL 或响应片段）。Debug 构建同时输出 Logcat；所有构建都会把上述安全事件写入
本地诊断日志，Release 不输出 Logcat。

### 6.6 系统层保护

- `android:allowBackup="false"`，并额外提供 `data_extraction_rules.xml` 排除全部本地数据；
- 不导出除 `MainActivity` 与系统广播接收器以外的组件（Service/Boot/通知接收器均按需声明）；
- 权限仅包含：`INTERNET`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、
  `FOREGROUND_SERVICE_SPECIAL_USE`、`RECEIVE_BOOT_COMPLETED`、`SYSTEM_ALERT_WINDOW`（可选）、
  `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（可选）；不申请定位、通讯录、存储；
- 电池优化豁免只在用户主动开启保活时请求；拒绝不影响课表、缓存或通知；
  上架 Google Play 时需在 Play Console 声明该权限用途；
- 不开启 `android:debuggable`（release 默认 false）；
- 未添加 `FLAG_SECURE`：Compose 界面可能出现在最近任务/截图中。课表本身非敏感，
  但包含教师与教室；如学校有更高要求，可在 `MainActivity` 开启。

### 6.7 CI 与签名

- 仓库与 CI 日志中不得出现真实账号、密码、Cookie。
- Release 签名通过 GitHub Secrets 注入：

| Secret | 用途 |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | base64 后的 keystore 文件 |
| `RELEASE_KEYSTORE_PASSWORD` | keystore 密码 |
| `RELEASE_KEY_ALIAS` | key alias |
| `RELEASE_KEY_PASSWORD` | key 密码 |

- 四个 Secret 缺一不可；缺少时 Release workflow 在构建前失败。
- Release 构建不再回退 debug 签名；本地 `assembleRelease` 缺少 keystore 同样失败。
- `.gitignore` 排除 `*.jks`、`*.keystore`、`keystore.properties`、`local.properties`。
- Release workflow 只能手动触发，并使用 `environment: release` 作为审批卡点。

### 6.8 凭据泄露后的处置

1. 立即修改超星密码（会同时使旧会话失效）；
2. 在设备上退出登录，或在系统设置中清除应用数据；
3. 如泄露的是签名密钥：更换 keystore、更新 Secrets，并作废旧版本分发；
4. 检查 GitHub Actions 日志与仓库历史，确认没有凭据被提交；
5. 不要通过“隐藏日志”来处理已经泄露的凭据——密码必须重置。

### 6.9 已知限制

- 没有生物识别二次验证（当前产品范围外）。
- 没有 `FLAG_SECURE`，系统截图/录屏可捕获课表（含教师与教室）。
- 账号提示与 Keystore 加密后的学习通密码都保存在本机；设备被解锁且应用数据可读时，
  攻击者可能获得脱敏账号，或尝试解密密码。
- 超星接口的成功路径已验证；失败分支（错误密码、验证码、会话过期等）尚未捕获真实响应，
  代码按防御性逻辑处理。

## 7. 构建、运行与测试

前置条件：JDK 17、Android SDK Platform 35、Build-Tools 35.0.0。项目自带 Gradle Wrapper。

```bash
cd android
./gradlew lint            # Android Lint
./gradlew test            # JVM 单元测试
./gradlew assembleDebug   # Debug APK
./gradlew assembleRelease # Release APK（必须配置签名）
```

产物：

```text
android/app/build/outputs/apk/debug/XingClass-arm64-v8a-debug.apk
android/app/build/outputs/apk/release/XingClass-arm64-v8a-release.apk
```

运行：安装 APK（`adb install -r <apk>`）。登录页默认“学习通”，输入超星账号（手机号或学号）
与密码；或切换到“学校教务”，输入学号/职工号，获取企业微信验证码后完成登录。
登录成功后进入课表；之后再次打开会优先显示本地缓存并自动刷新。

测试：**239 个 JVM 测试（238 通过，1 个 opt-in 实网测试默认跳过）**。
`LiveChaoxingApiTest` 通过环境变量 `XINGCLASS_TEST_ACCOUNT` / `XINGCLASS_TEST_PASSWORD` 启用，
凭据不写入仓库或日志。

测试策略：纯逻辑（加密、解析、映射、布局、主题、脱敏、日期、地点）走快速 JVM 单测；
HTTP 行为用 MockWebServer 验证请求方法、表单、加密与 Cookie 回放；Repository 用假远端/假缓存
覆盖成功、失败、缓存回退、单次恢复与 CachedOnly；`AuthManagerTest` 覆盖无会话/有效/失效/
未知、有/无凭据、恢复成功/失败、只恢复一次、切换数据源、验证码登录账号标记；
`CourseNotificationCalculatorTest` 覆盖无课、课前、课中、边界、连续课、空档、最后一节、
跨节、重叠与非法时间；`CquetScheduleParserTest` 用脱敏 HTML 覆盖周次、块时间、多课程、
实体解码、登录跳转与 9-11 节裁剪；缓存用临时目录验证原子写、坏文件清理、v3→v4 迁移、
按数据源隔离与 current-week 副本。完整环境说明、签名与排错见 [docs/BUILD.md](docs/BUILD.md)。

## 8. GitHub Actions

| Workflow | 触发 | 行为 |
|---|---|---|
| `.github/workflows/debug.yml` | push（`main`/`master`）/ pull_request / 手动 | lint → test → assembleDebug → 校验 APK 只含 arm64-v8a → 上传 artifact；**不创建 Release** |
| `.github/workflows/release.yml` | **仅 `workflow_dispatch`** | 校验签名 Secrets 与版本 → lint / test / assembleRelease → 校验 APK → 创建 GitHub Release 并上传 APK + SHA-256 |

Release 规则：

1. 手动输入版本号，必须等于 `v` + `versionName`（当前 `versionName` 为 `1.3.0`，即 `v1.3.0`）。
2. `versionCode` 必须大于最近一个 `v*` tag 中的 `versionCode`；没有历史 tag 时跳过该检查。
3. 必须配置四个签名 Secrets，且仓库已创建 `release` environment（建议配置审批人）。
4. 缺少签名时 Release 直接失败，不会产出 debug 签名的发行包。

Debug 流程永远不会发布 Release；Release 只能由人工手动触发。

## 9. 目录结构

```text
XingClass/
├── android/
│   ├── app/                    # 单模块应用
│   ├── gradle/                 # 版本目录 + wrapper
│   ├── build.gradle.kts
│   └── settings.gradle.kts
├── docs/
│   ├── API.md                  # 学习通 + 教务接口契约
│   ├── DATASOURCES.md          # 数据源扩展指南
│   └── BUILD.md                # 构建、签名与 CI
├── .github/workflows/
│   ├── debug.yml
│   └── release.yml
├── README.md
├── LICENSE
└── .gitignore
```

## 10. 已知限制

- 未做国际化：当前仅简体中文。
- 未做 instrumented / Compose UI 测试，也未在真机上完成视觉验收；
  一屏布局、无滚动、文字截断由代码约束与单元测试保证布局数学。
- 超星接口的成功路径已验证；错误密码、验证码、双因子、会话过期等失败分支尚未捕获真实响应，
  代码采用防御性处理（详见 [docs/API.md](docs/API.md)）。
- 教务源基于学校 SSO + `main_index_loadkb.jsp` 的服务端 HTML（抓包样本脱敏后进入测试），
  页面结构变化时需要更新 `CquetScheduleParser`；没有学校官方 API 文档。
- 教务页面不提供教师字段，课程 `teacher` 为空；2 节一块的课程时间只能按块显示
  （1/2 节共享同一时间段），左侧节次栏会重复显示同一块时间。
- `xsMainV.jsp` / `xskb_list.do` 虽然能查到教师，但它是“学期理论课表”，不是实际课表，
  因此 App 不采用它，也不从中补教师；实际课表仍取 `main_index_loadkb.jsp?rq=日期`。
- 教务登录需要企业微信接收动态验证码，不能像学习通一样自动恢复；失效时走 CachedOnly。
- 后台保活受 Android/OEM 限制：Overlay + 前台服务 + 电池优化 + BOOT_COMPLETED 只能提高
  可靠性，**不能保证永久保活**；部分厂商仍需用户手动设置自启动。
- 通知使用非精确 `AlarmManager`（不申请“闹钟和提醒”特殊权限），进程被杀后可能延迟几分钟。
- 应用进程在后台跨过教学周后回到前台不会自动重新拉取课表（只在课表 ViewModel 首次创建或
  手动刷新时拉取），可能继续显示上一周的“本周”课表。
- 课程通知使用最近一次成功同步的真实本周快照；若跨周未刷新，上课日开始时可能短暂显示
  上一周同一时段的课程，直到下一次同步。
- 仅支持 arm64-v8a；无 x86 / x86_64 / armeabi-v7a 产物。
- 未在真机上完成端到端操作验证；`LiveChaoxingApiTest` 为 opt-in，本环境未执行。
  教务 OAuth 会话、`getCodeByUser`、`deviceCode` 与 `login_process` 已用公开接口验证可达，
  但未用真实账号完成企业微信验证码端到端登录。
- “导出课程数据”导出的是解析后的课表数据（周次、节次时间、课程/地点/教师），
  不是原始 HTTP 响应；原始 body 可能含身份字段，按安全规范不做保留。
- 不包含多账号、云同步、成绩分析、独立 QR 登录等需求范围外功能。

## 11. 免责声明

XingClass 是第三方客户端，与超星学习平台、重庆电子科技职业大学均无隶属关系。
课程数据来自超星接口与学校教务页面；请遵守学校与平台的使用条款。
