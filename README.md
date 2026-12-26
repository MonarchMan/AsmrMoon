<p align="center">
  <img src="assets/logo.svg" width="96" height="96" alt="AsmrMoon 图标，紫色夜空中的月牙和薄荷青星芒">
</p>

<h1 align="center">AsmrMoon</h1>

<p align="center">
  <a href="https://github.com/MonarchMan/AsmrMoon/releases/latest"><img src="https://img.shields.io/github/v/release/MonarchMan/AsmrMoon.svg?display_name=tag&amp;logo=github&amp;label=Release&amp;labelColor=36344F&amp;color=7256BE" alt="查看最新正式版"></a>
  <a href="https://github.com/MonarchMan/AsmrMoon/releases/latest/download/AsmrMoon.apk"><img src="https://img.shields.io/badge/Android-%E4%B8%8B%E8%BD%BD%20APK-14796E?logo=android&amp;logoColor=white&amp;labelColor=36344F" alt="下载最新版 APK"></a>
</p>

<p align="center">
  在 Android 上浏览和播放 <a href="https://asmrmoon.com/">ASMR Moon</a> 的公开音视频。
</p>

[![观看 AsmrMoon 产品介绍，预览晨光和月夜两种主题](assets/preview.jpg)](assets/AsmrMoon-Preview-01.mp4)

<p align="center">
  <a href="assets/AsmrMoon-Preview-01.mp4">▶ 观看 APP 介绍</a> · 1080p/60 fps · <a href="assets/AsmrMoon-Preview-01.mp4?raw=true">下载 MP4</a>
</p>

## 1. Moonlight

- **听听** 展示最近听过的作者、最近播放和本地收藏。通过底部迷你条继续播放。点最近播放中的当前作品可展开播放器，保留原队列和进度。没有历史时可从「去世界逛逛」开始。
- **世界** 浏览站点目录、作者和作品，可搜索并筛选已加载的音频与视频。点右侧更多查看详情和评论。
- **我的** 点账号进入个人中心，游客进入独立登录页。右上角设置可切换跟随系统、月夜、晨光。
- **[本地媒体](docs/design/device-media.md)** 在「我的 → 本地媒体」选择手机中的音视频或文件夹，可与站点作品一起播放、加入歌单或存入本地收藏。下拉刷新已授权的位置，文件移动后可用「更多 → 重新定位」保留断点。应用只读取所选内容，移除索引不会删除原件。
- **浏览布局** 在「我的 → 设置」打开或关闭「网格视图」，统一控制子目录、搜索、收藏及历史。世界根目录始终使用列表。新安装默认网格，升级沿用原作者目录偏好。点目录顶栏排序图标，依次切换站点默认、名称升序、名称降序、最新优先和最早优先。列表右侧展示更新日期。点三点按钮打开条目菜单。
- **网格操作** 普通手机竖屏每行四格。「全部」「音频」「视频」使用相同大小的方形封面，视频居中裁切。单个作者的更多操作在作者页右上角。
- **作品多选** 在世界目录和搜索结果中长按作品或文件夹，直接选中该项。继续点选其他条目，可批量播放、加入队列、收藏或下载。返回退出多选。
- **刷新与缓存** 在内容顶部下拉即可刷新或重试。已有数据在网络失败时保留。「我的 → 设置 → 缓存管理」可查看占用并清理缓存，保留账号、收藏、历史、播放断点和布局偏好。
- **播放层** 点击或上滑迷你条展开，下滑或返回收起。队列移除操作可在当前面板撤销。视频可切换全屏或仅听声音。

[界面规范](docs/design/ui.md) · [架构设计](docs/design/arch.md)

## 2. 站点接口与登录

从「我的」进入账号登录，也可以继续使用游客模式。账号会话仅用于站点接口，播放器通过独立的客户端读取媒体。

- 按站点配置显示邮箱注册、找回密码与 Google 登录。Google 授权由系统浏览器完成，需要 Android 允许本应用打开 asmrmoon.com 链接。域名尚未自动验证，浏览器未交回授权时可改用站点密码登录。
- 在个人中心的「资料与安全」更换头像、更新用户名与密码或开启两步验证。「登录设备」显示在线状态和活动时间。旧版登录尚无本机标识时需重新登录才能退出其他设备。
- 浏览时锁定条目会标注原因，播放全部跳过未解锁作品。访问密码仅在当前会话中有效。

## 3. 封面、个人中心和收藏

- 作者用站点头像。子目录只尝试本目录专属图片，缺图显示文件夹。音频使用固定音符。视频优先使用自身缩略图和专属图片，缺失时按需尝试取帧。受保护、格式不支持或网络不可用时显示视频图标。
- 登录后点「我的」查看头像、用户名、站点等级和听音时长。个人中心提供「同步听音时长到站点」开关，默认开启。登录后仅对实际播放且有签名的媒体同步，游客和关闭同步时不发统计。不会上传历史列表。
- 等级图标取自 [ASMR Moon](https://asmrmoon.com/) 并转换为 Android 矢量资源，随应用离线提供。星舰图标使用 Fonticons, Inc. 的 [Font Awesome Free Rocket](https://fontawesome.com/icons/rocket)，按 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 署名。
- 爱心和条目菜单中的「收藏」默认保存到本机。在「我的 → 设置 → 收藏位置」可选本地收藏、站点收藏或全部。涉及站点账号的增删会先确认。
- 打开「我的 → 我的收藏」默认查看本地收藏，点顶部「站点收藏」切换到账号收藏。站点列表按游标分页，滑到末尾可点「加载更多」。两个列表互不覆盖。

## 4. 作品、历史和社区

- 点 ⋮ 查看文件大小、日期、站点提供的介绍和评论。作者入口采用「分类/作者」目录，点作者名可进入作品列表。未提供的简介不自行补写。
- 从「我的 → 播放历史」查看本机最近播放的 150 项，点选可续播。清空记录不清除断点。在「世界」点「标签」查看站点标签和绑定的文件。
- 站点收藏可按作者筛选。回到全部作品后，点击「排序」拖动或置顶。分页边界请先加载更多。
- 作品介绍支持常见 Markdown、图片及链接。可从更多菜单分享页面地址，也可以从浏览器将作品链接分享给 AsmrMoon 打开。
- 「我的 → 我的社区」提供个人评论搜索、原讨论定位、消息通知、屏蔽列表和提醒偏好。「最近评论」限管理员。评论按权限开放，支持图片、表情和提及。站点关闭评论时保留获准查看的历史内容。
- 点完整播放器底部的模式图标，依次切换顺序播放、单曲循环和随机播放。也可在「我的 → 播放模式」直接选择。播放器支持 0.5 到 4 倍速。模式和速度会保留到下次启动。

## 5. 网络连接

App 使用 Android 系统网络和 DNS。如果浏览器正常而客户端在连接阶段超时，请检查两者的分应用网络设置。客户端的包名是 `dev.asmrmoon`。恢复网络后刷新目录，客户端会重新尝试获取封面配置和已保存的登录身份。

## 6. 本地开发

最低支持 Android 8.0（API 26），编译及目标 SDK 为 37。应用 ID 为 `dev.asmrmoon`。

用 Android Studio 打开仓库根目录，安装 Android SDK Platform 37.2，选择内置 JDK，等待 Gradle 同步后运行 `app`。命令行构建使用 Gradle Wrapper，SDK 位置来自 `ANDROID_HOME` 或未提交的 `local.properties`。当前工程使用 Android Gradle Plugin 9.5.3 内置的 Kotlin 支持。

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
./gradlew :app:lintDebug
```

需要断点调试时选用 Debug，调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。单元测试使用 MockWebServer 模拟站点响应，不依赖线上资源。

### 6.1 真机测试（Staging）

在 Android Studio 的 Build Variants 中将 `:app` 切换到 `staging`，或只连接目标设备并授权 ADB 后运行：

```sh
adb devices
./gradlew :app:installStaging
```

仅打包时运行 `./gradlew :app:assembleStaging`，产物为 `app/build/outputs/apk/staging/app-staging.apk`。Staging 沿用 Release 的 R8 优化、混淆和资源缩减，使用本机 Debug 签名。与同一签名的 Debug 包共用 `dev.asmrmoon`，可覆盖安装并保留数据。测试包仅供本地验收。

若浏览器可访问站点而 App 超时，请检查分应用代理是否包含 AsmrMoon。更换构建后，使用自动排除规则的用户可能需要重新扫描应用并重连 VPN。

### 6.2 Release 构建

```sh
./gradlew :app:assembleRelease :app:lintRelease
```

Release 启用 R8 代码优化、混淆和资源缩减，Debug 保留调试能力。新增由 Gson 反射读写的响应或缓存模型时，检查 [保留规则](app/proguard-rules.pro)，并用压缩后的 APK 验证接口解析和旧缓存读取。

默认产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`。显式提供正式签名配置后生成 `app-release.apk`。覆盖安装需使用与已安装版本相同的签名。每次发布请单独保存该次构建的 `app/build/outputs/mapping/release/mapping.txt`，用于还原混淆后的崩溃堆栈。

### 6.3 GitHub Release

[Android Release 草稿](.github/workflows/android-release.yml) 支持从 `main` 手动运行，也可推送 `v主版本.次版本.修订号` 标签触发。流程会运行单元测试和 Lint，构建并签署 APK，核验版本及证书，然后上传 APK 和 SHA-256 校验文件。**只创建草稿**，维护者检查后在 GitHub 手动发布。签名配置和操作步骤见[发布指南](docs/release.md)。

## 7. 代码入口

源码位于 `app/src/main/java/dev/asmrmoon`。

- `MoonApp` 为进程提供共享的 OkHttpClient、资源仓库和本地收藏库。
- `data/remote` 定义站点和社区接口，`data/repository` 处理资源、账号、收藏、历史与评论。目录路径由上级和文件名构成，搜索结果取各自的 parent。
- `data/local` 保存 Room 数据库、加密会话与 DataStore 偏好。`data/cache` 管理目录快照和视频帧。数据库结构随代码保存在 `app/schemas`。
- `model` 定义媒体与业务模型，`domain` 集中管理作者、封面和筛选规则，`util` 提供路径、时间与媒体类型工具。
- `ui/navigation/AppShell` 管理三个导航栈和全局播放层。`MoonViewModel` 组装账号、资料库、设置与播放状态。每个浏览目的地有独立的 `ui/world/BrowseViewModel`。
- `playback/PlaybackService` 持有唯一的 ExoPlayer 和 MediaSession。`PlaybackController` 通过 MediaController 控制服务，`MediaUrlResolver` 在取流时解析临时地址。HLS 根据原始文件名显式设置媒体类型。

完整目录见[工程组织](docs/design/engineering.md#1-项目目录结构)，各模块职责和设计文档见[架构总览](docs/design/arch.md#1-模块职责)。

## 8. 设备验收

1. 确认手机能访问站点与媒体 CDN。打开根目录，进入子目录，搜索作者，从结果返回原目录。
2. 播放 MP3，拖动进度，收藏曲目。锁屏检查通知栏暂停与恢复，重新打开应用检查收藏。
3. 播放 MP4 和 M3U8，收起画面后检查声音，再展开画面。打开单曲循环并重启应用检查偏好。
4. 断网后刷新，恢复网络并重试。检查收藏重新播放时会请求新地址。

## 9. 队列与续播

- 点选媒体时，将当前目录、搜索结果或收藏中已加载的可播放项按显示顺序组成队列。打开队列可选曲或移除其他曲目。浏览新目录不会改变现有队列。
- Media3 按需解析逻辑路径。顺序播放时，最后一首播完会自动从第一首继续，手动切歌也能在队列首尾切换。设置「本首结束」后，播放器会优先暂停。
- 播放期间每 5 秒保存进度，暂停、跳转和换曲时立即记录。再次启动时恢复队列和位置，点播放才请求媒体。主动选曲从上次位置继续，播完的曲目重置到开头。
- 睡眠定时使用系统单调时钟，切到后台或切歌后倒计时仍继续。也可选择播完当前曲目后暂停。取消或结束后不会自动重启定时。

不要把带签名的媒体 URL 写进日志或测试样例。
