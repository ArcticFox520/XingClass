# 构建与验证

## 1. 工具链

| 组件 | 版本 |
|---|---|
| JDK | 17（Temurin 或 OpenJDK） |
| Android SDK Platform | 35 |
| Android Build-Tools | 35.0.0 |
| Gradle | 8.11.1（Wrapper） |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |

> 构建环境不提供 `/dev/kvm`，无法运行 Android 模拟器，因此没有执行 instrumented / Compose UI 测试。

## 2. 本地环境准备

1. 安装 JDK 17，设置 `JAVA_HOME`。
2. 安装 Android SDK（命令行工具即可）：

```bash
sdkmanager --sdk_root=$ANDROID_HOME \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0"
```

3. 设置 `ANDROID_HOME` / `ANDROID_SDK_ROOT`，或在 `android/local.properties` 写入：

```properties
sdk.dir=/path/to/android-sdk
```

`local.properties` 已被 `.gitignore` 排除。

## 3. 构建命令

```bash
cd android
./gradlew lint
./gradlew test
./gradlew assembleDebug
./gradlew assembleRelease   # 必须配置签名，见第 5 节

# 可选：实网验证（凭据只放在环境变量，测试默认跳过）
XINGCLASS_TEST_ACCOUNT=... XINGCLASS_TEST_PASSWORD=... \
  ./gradlew testDebugUnitTest --tests '*LiveChaoxingApiTest' --no-daemon
```

首次构建会下载 AGP、Compose、OkHttp 等依赖，需要网络。Gradle 配置已设置 `-Xmx2560m`，
若 CI 内存更小，可在 `gradle.properties` 中降低。

Gradle 已启用 parallel、build cache 与 configuration cache；如遇第三方插件不兼容，
可用 `--no-configuration-cache` 单次排查，而不是直接关闭全局配置。

### 产物位置

```text
app/build/outputs/apk/debug/XingClass-arm64-v8a-debug.apk
app/build/outputs/apk/release/XingClass-arm64-v8a-release.apk
```

文件名由 `applicationVariants` 统一设置，避免出现 `app-release.apk` 这类不合规名称。

## 4. 产物与 ABI 校验

```bash
# APK 是否存在、是否是合法 APK
ls -l app/build/outputs/apk/release/XingClass-arm64-v8a-release.apk
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging \
  app/build/outputs/apk/release/XingClass-arm64-v8a-release.apk | sed -n '1,5p'

# 列出所有原生库（当前应只有 lib/arm64-v8a/libandroidx.graphics.path.so）
unzip -l app/build/outputs/apk/release/XingClass-arm64-v8a-release.apk \
  | awk '$4 ~ /^lib\// { print $4 }'

# 非 arm64-v8a 的原生库必须为空
unzip -l app/build/outputs/apk/release/XingClass-arm64-v8a-release.apk \
  | awk '$4 ~ /^lib\// && $4 !~ /^lib\/arm64-v8a\// { print $4 }'
```

当前 APK 携带的原生库只有 AndroidX 的 `lib/arm64-v8a/libandroidx.graphics.path.so`，
没有其他 ABI。`abiFilters += "arm64-v8a"` 作为未来依赖引入其他 ABI 时的护栏；
CI 会对非 `lib/arm64-v8a/` 的原生库直接失败。

## 5. 签名

Release 签名不写死在仓库中。

本地（`android/keystore.properties`，已 git 忽略）：

```properties
storeFile=/absolute/path/xingclass-release.jks
storePassword=...
keyAlias=xingclass
keyPassword=...
```

CI（GitHub Secrets）：

```text
RELEASE_KEYSTORE_BASE64     # base64 < xingclass-release.jks
RELEASE_KEYSTORE_PASSWORD
RELEASE_KEY_ALIAS
RELEASE_KEY_PASSWORD
```

四个值缺一不可。缺少任一配置时，`assembleRelease` **直接失败**，不会回退到 debug 签名，
也不会产出可被误认为正式发行包的 APK。Release workflow 在构建前同样会检查四个 Secrets。

签名相关环境变量：

```text
XINGCLASS_KEYSTORE_PATH
XINGCLASS_KEYSTORE_PASSWORD
XINGCLASS_KEY_ALIAS
XINGCLASS_KEY_PASSWORD
```

`android/keystore.properties` 与 `XINGCLASS_*` 环境变量二选一即可；环境变量优先。

## 6. GitHub Actions

- `debug.yml`：push / PR / 手动触发；lint → test → assembleDebug → ABI 校验 → 上传 artifact；
  不创建 Release。
- `release.yml`：**仅 `workflow_dispatch`**；输入版本号；校验签名 Secrets 与版本规则；
  lint → test → assembleRelease → APK 校验 → 创建 GitHub Release，上传 APK + SHA-256。

Release 规则：

1. 输入版本必须等于 `v` + `android/app/build.gradle.kts` 中的 `versionName`。
2. `versionCode` 必须大于最近一个 `v*` tag 中记录的 `versionCode`；没有历史 tag 时跳过。
3. 必须配置四个签名 Secrets；缺少任一配置时在构建前失败。
4. job 使用 `environment: release` 作为审批卡点；需要在仓库 Settings → Environments
   创建该环境并配置审批人。
5. 两个 workflow 都设置了 `timeout-minutes`，避免 Gradle 挂起占满 runner。

## 7. 常见问题

| 现象 | 处理 |
|---|---|
| `SDK location not found` | 设置 `ANDROID_HOME` 或 `local.properties` |
| `Unsupported class file major version` | 使用 JDK 17 |
| Gradle 下载失败 | 配置镜像或代理；不要伪造构建成功 |
| 内存不足 | 降低 `org.gradle.jvmargs` / `org.gradle.workers.max` |
| `Release signing is required` | 配置 `XINGCLASS_*` 或 `android/keystore.properties` |
| Lint 失败 | 先看报告 `app/build/reports/lint-results-debug.html`；不要直接关闭检查 |
| ABI 校验失败 | 检查新依赖是否带入非 arm64-v8a 的 `lib/` |

## 8. 构建失败的处理原则

如果依赖无法下载或 SDK 缺失：

- 不得声称构建成功；
- 明确报告阻塞原因；
- 保留完整构建配置；
- 不生成伪造 APK。

## 9. 手工验收清单（无模拟器环境）

当前构建环境没有 `/dev/kvm`，因此 `androidTest` / Compose UI 测试无法运行。
以下项目需要在真机或模拟器上人工验收；它们不阻塞 JVM 测试与 APK 构建：

### 9.1 通知

- [ ] 当天有课：打开 App 后关闭，通知显示“下一节课”；
- [ ] 到达上课时间：同一条通知变为“正在上课”（固定 ID，不新增第二条）；
- [ ] 课程结束：同一条通知变为下一节课；
- [ ] 当天最后一节结束：通知被取消，不留下空白通知；
- [ ] 当天无课：不产生课程通知；
- [ ] 点击通知：复用/打开 `MainActivity`，课表回到真实本周并关闭抽屉；
- [ ] 通知 Channel 为“课程提醒”，默认无声、无震动，可在系统设置中管理；
- [ ] 拒绝 `POST_NOTIFICATIONS`：App 不崩溃，设置页显示权限缺失。

### 9.2 后台保活

- [ ] 授予悬浮窗权限：左上角出现不可见 1px 悬浮窗，不遮挡/不拦截触摸；
- [ ] 拒绝/撤销悬浮窗权限：App 正常显示课表，设置页提示保活降级；
- [ ] 打开“忽略电池优化”：状态更新；拒绝后 App 仍正常运行；
- [ ] 前台服务启动/停止：有课程时运行，当天课程全部结束后停止；
- [ ] `BOOT_COMPLETED`：重启后不打开 UI、不强制登录，使用缓存恢复调度；
- [ ] 无凭据/失效凭据/CachedOnly：通知只使用缓存，不尝试登录。

### 9.3 数据源

- [ ] 登录页默认“学习通”，可切换到“学校教务”；
- [ ] 学习通登录成功；Session 失效后自动恢复一次；
- [ ] 教务账号 + 企业微信验证码完成登录，自动完成 jw OAuth 并回到课表；
- [ ] 连续点“获取验证码”触发频率限制时，显示“请在 N 秒后再试”并倒计时；
- [ ] 登录失败时点“登录诊断”，能看到脱敏的阶段日志（无账号/验证码/Cookie）；
- [ ] 教务 Session 失效：不跳登录页，显示缓存 + 5 秒提示，可在设置页重新登录；
- [ ] 切换数据源后通知使用当前数据源的课表；
- [ ] 旧版本升级：账号提示、Cookie、课表缓存迁移到 `chaoxing` 命名空间，
      旧数据在迁移成功后才删除。
