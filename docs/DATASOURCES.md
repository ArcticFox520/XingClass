# 数据源扩展指南

XingClass 的 Core/UI 不认识任何具体学校。新增一个数据源只需要新增一个模块并注册，
不需要修改课表 UI、通知计算器或缓存 UI。

## 1. 现有数据源

| id | 显示名 | 登录 | 课程来源 | 自动恢复 |
|---|---|---|---|---|
| `chaoxing` | 学习通 | 账号 + 密码（AES 加密提交） | 超星 JSON API | 支持（Keystore 密码） |
| `cquet` | 学校教务 | 账号 + 企业微信验证码（SSO API） | 教务 HTML 课表 | 不支持 |

默认数据源是 `chaoxing`。数据源选择器只出现在登录页。

## 2. 最小实现

```text
data/datasource/<your_source>/
  YourDataSource.kt        // 实现 CourseDataSource
  YourAuthProvider.kt      // 实现 AuthProvider（可选验证码登录）
  YourCourseProvider.kt    // 实现 CourseProvider，输出统一 CourseWeek
  YourApi.kt               // 网络 / 页面抓取
  YourParser.kt            // 只做纯解析，便于 JVM 测试
```

### 2.1 Descriptor

```kotlin
DataSourceDescriptor(
    id = "your_school",                  // 永久稳定；它是 credentials/session/cache 命名空间
    displayName = "学校教务",
    subtitle = "某某大学",
    isDefault = false,
    login = LoginUiSpec.AccountPassword,  // 或 LoginUiSpec.AccountSmsCode
    capabilities = DataSourceCapabilities(
        supportsPasswordLogin = true,
        supportsAutomaticRecovery = true, // 只有保存了可恢复的密码时才为 true
        refreshPolicy = RefreshPolicy.ON_OPEN,
    ),
)
```

### 2.2 AuthProvider

- `loginWithPassword`：只有 `supportsPasswordLogin = true` 时才会被调用；
- `checkSession` 必须区分 `VALID / INVALID / UNKNOWN / ABSENT`：
  网络异常、超时、DNS 失败必须返回 `UNKNOWN`，绝不能当作 `INVALID`；
- `logout` 清除 Session；`clearSession` 只清除无效 Session，保留凭据与缓存。

账号 + 短期验证码源（如学校企业微信动态码）实现：

```kotlin
override suspend fun requestLoginCode(username: String): AppResult<Unit>
override suspend fun loginWithSmsCode(username: String, code: String): AppResult<Unit>
```

并把 descriptor 的 `login` 设为 `LoginUiSpec.AccountSmsCode`、capability
`supportsSmsCodeLogin = true`。验证码不要持久化，也不要在登录成功后继续保留在内存。请求验证码可能返回频率限制；
应将 `retryAfterSeconds` 交给 UI 倒计时，而不是继续重发。

### 2.3 CourseProvider

把任意响应映射为统一的 `CourseWeek`：

```kotlin
CourseWeek(
    courses = List<Course>,       // day 0..6, start 1..10, span >= 1, title 必填
    week = 当前查看周,
    realCurrentWeek = 真实本周,
    maxWeek = 最大周,
    lessonTimes = 10 个 "HH:mm-HH:mm"（或空串）,
)
```

无法解析的条目应丢弃，不要塞进非法 day/start；缓存层还会再做一次 plausibility 校验。

### 2.4 注册

在 `di/AppContainer` 中：

1. 为源创建独立 `EncryptedCookieStore(storage, "session.<id>.cookies.v1")`；
2. 创建独立 `FileCourseCacheStore(File(filesDir, "cache/<id>/course-cache.json"), "<id>")`；
3. 把源加入 `DataSourceRegistry`；
4. 在 `caches` map 中加入 id；
5. 如使用验证码登录，实现 `requestLoginCode` / `loginWithSmsCode` 并把 descriptor 的
   `login` 设为 `LoginUiSpec.AccountSmsCode`。

不要在 `ScheduleViewModel`、`ScheduleScreen`、`CourseNotificationCoordinator` 中加入
`if (source == ...)`；所有差异由 descriptor / capability / LoginUiSpec 表达。

## 3. 测试要求

至少包含：

- `YourParserTest`：脱敏后的成功样本、空数据、坏数据、字段缺失、边界；
- `YourCourseProviderTest`：当前周、目标周、失败、空周（用假 API，不访问真实网络）；
- `YourAuthProviderTest`：有效/失效/未知 Session、验证码请求成功/失败、换取 Session 成功/失败；
- 若支持密码恢复：`AuthManagerTest` 的通用路径已覆盖，源只需要保证
  `loginWithPassword` 与 `supportsAutomaticRecovery` 正确。

不要把真实账号、密码、Cookie、Token 或课程数据复制进测试；只保留结构并替换值。

## 4. 数据隔离

每个源必须使用自己的命名空间：

```text
credential.<id>.v1
session.<id>.cookies.v1
filesDir/cache/<id>/course-cache.json
filesDir/cache/<id>/course-cache-current.json
```

切换数据源只改变 active id，不删除其他源的数据；退出登录只清除当前源的凭据、Session 与缓存。
