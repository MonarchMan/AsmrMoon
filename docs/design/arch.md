# AsmrMoon · Moonlight 软件架构设计

![三个根页面共享应用外壳。页面经仓库访问设备存储和站点，全局播放器经 MediaController 控制唯一播放服务。](figures/01-system.png)

**图 1　系统运行时调用**　[编辑源图](figures/01-system.drawio) · [界面规范](ui.md)

从图上方进入，左侧回答“用户能看到哪些内容”，右侧回答“当前正在播放什么”。两条路径在**媒体标识**上汇合。站点作品使用逻辑路径，用户导入的本机文件使用独立 ID。页面把标识交给队列，服务在需要读取字节时才解析临时地址。用户切换听听、世界和我的时，页面可以销毁或重建，播放会话仍由服务持有。

## 1. 模块职责

### 1.1 [应用启动与导航](navigation.md)

`MoonApp` 组装进程级依赖，`MainActivity` 保留桌面和最近任务入口，`MoonActivity` 承载 Compose 与画中画。听听、世界、我的分别保存导航栈，`AppShell` 协调返回、弹层和播放器。`NavigationCoordinator` 将站内链接压入发起页面所在的栈，按目标条目计算底栏高亮。返回沿实际访问路径逐层退出，手动切换底栏才选择其他常驻栈。

### 1.2 [资源浏览与资料库](resources.md)

`BrowseViewModel` 按导航条目管理目录、搜索与分页。领域层用逻辑路径识别作者、筛选作品和选择封面。`LibraryState` 管理历史与收藏，`PlaylistState` 管理本机歌单，批量操作按显示顺序处理。公开分享与普通目录独立校验，附件按需读取。

「听听」首页使用本地资源展示分类入口。[最近更新](resources.md#8-最近更新)由子页按需启动，`UpdateRepository` 读取目录和分类快照，`UpdateCalendar` 按北京时间确定最近有效更新日。每种筛选最多预览 10 位作者，每位 3 部作品。列表、播放与多选共享同一份预览，完整目录由「世界」承接。

[ResourceHierarchy](../../app/src/main/java/dev/asmrmoon/domain/ResourceHierarchy.kt) 按完整路径段组织同一来源的资源。收藏按层浏览，批量下载选取最外层条目。收藏只在展示时归组，下载归档仍由离线仓库负责。

[本地媒体](device-media.md) 由 `DeviceMediaRepository` 管理用户选择的设备文档和文件夹，`DeviceMediaState` 提供索引与导入状态。`DeviceMetadataReader` 按修订号补全本机资料和封面。收藏、歌单、历史与播放会话共享文件标识，重新定位时由仓库替换授权引用。文档原件由用户管理，下载仓库不拥有它们。

### 1.3 [音视频播放](playback.md)

`PlaybackService` 持有唯一的 ExoPlayer 和 MediaSession。界面与系统控件共享同一队列。`QueueManager` 维护来源顺序、当前位置、手动插入和分页位置，只将当前项与最多 30 条待播项交给 Media3。取流优先检查离线索引，需要联网时再解析地址。服务负责顺序、失败恢复、听音统计和睡眠渐弱。分享预览临时接管会话，退出后恢复原队列。字幕跟随当前作品与播放位置。

播放服务在实际起播时写入 `HistoryRepository`。「我的」按起播时间展示去重后的历史。队列直接读取播放计划中的前后位置，切歌、清空历史或跳过尚未起播的作品都不改变其他作品的相对顺序。位置维护和待播调序见[播放队列与自动切歌](playback.md#6-播放队列与自动切歌)。

### 1.4 [下载与离线播放](downloads.md)

`OfflineLibrary` 管理离线索引和文件发布，`DownloadQueue` 调度手动任务与订阅任务。前台服务执行传输，重启时按磁盘内容校正断点。网络异常的文件让出并发名额，按文件限次重试。播放缓存、下载断点和已发布作品分开管理。播放器按媒体源引用离线副本，增量更新后等最后一个读者释放再回收旧版。

### 1.5 [账号与会话](account.md)

`AccountRepository` 负责登录、身份核验、会话恢复与令牌轮换。登录页通过[系统密码管理器](account.md#31-系统密码管理器)填入账号，仅在身份核验通过后请求保存或更新密码。切换账号要清除旧身份的访问凭据和短期缓存，保留设备上的收藏、下载与历史。

### 1.6 [评论与消息通知](community.md)

`CommentRepository` 分别管理作品讨论和个人社区票据。`Discussion` 按实际父评论与游标缓存分页。领域层按父子关系将多级回复平铺去重，`ReplyWindow` 按主楼控制可见条数。`ReplyThreads` 优先使用已有回复，按需补齐首批 5 条和后续每批 10 条。页面按站点开关、用户身份及单条评论权限决定可用操作。`InboxState` 同步未读数，后台提醒按账号启用。

### 1.7 [网络与外部接口](network.md)

网络层将站点、社区、媒体和图片请求分开，凭据只发往对应服务。仓库校验 HTTP 状态、业务码和响应结构，再向界面提供数据或可处理的错误。

### 1.8 [数据模型与存储](storage.md)

Room 保存结构化数据，DataStore 保存偏好、搜索记录和歌单，播放记忆按路径保存队列和断点。账号凭据由 Keystore 保护。数据库迁移规则、缓存预算和清理范围在此维护。

### 1.9 [工程组织与回归测试](engineering.md)

工程只有一个 `:app` 构建模块。Kotlin 包划分职责，`MoonApp` 组装依赖。离线界面测试使用独立的应用标识和预置样本。目录结构、仓库职责、性能约束与测试入口见工程说明。

## 2. 跨模块流程

| 从哪里开始 | 关键交接 |
| --- | --- |
| 打开应用 | [冷启动](navigation.md#7-应用冷启动与状态恢复)并行恢复会话和本机内容。播放器恢复队列后等待操作，下载服务只恢复可运行的任务。 |
| 从目录播放 | [浏览与搜索](resources.md#2-资源浏览与搜索)提供可见条目和顺序。[播放队列](playback.md#6-播放队列与自动切歌)按路径去重，[播放数据源](playback.md#5-音视频播放)选择本地文件或在线资源。 |
| 下载后离线播放 | [下载与恢复](downloads.md#4-下载恢复与离线播放)在文件校验通过后发布索引。播放器通过原路径找到副本，沿用同一个播放断点。 |
| 切换账号 | [会话切换](account.md#6-用户退出与账号切换)使旧凭据失效。[社区提醒](community.md#2-个人社区与消息通知)跟随身份变化，设备上的历史与收藏独立保留。 |

## 3. 分层与依赖

当前采用 MVVM 和单向数据流。下图列出主要编译期依赖。页面通过状态持有者提交操作，目录和详情经仓库访问站点。领域规则只依赖 Kotlin 模型和路径、URL 工具。

```mermaid
flowchart LR
    U["Compose 页面"] --> V["ViewModel 与功能状态"]
    U --> D["领域规则"]
    D --> Model["媒体模型"]
    V --> R["数据仓库"]
    V --> C["PlaybackController"]
    R --> N["Retrofit、Room 与本地存储"]
    C --> M["Media3"]
    P["PlaybackService"] --> M
    P --> A["MediaUrlResolver"]
    A --> API["AsmrMoonApi"]
```

MoonApp 负责进程级组装。播放服务无须依赖页面即可取流。部分播放控件仍直接使用 Media3 Player，领域层暂未引入统一仓库接口。

## 4. 技术选型

| 领域 | 当前基线 | 目标与理由 |
| --- | --- | --- |
| 平台 | Kotlin、Android 8.0 起，编译 SDK 37.2、目标 SDK 37 | 保持应用 ID `dev.asmrmoon` 与覆盖升级能力 |
| 界面 | Compose、Material 3、AndroidView | 统一 Moonlight 主题，视频复用 Media3 的画面输出 |
| 导航 | Navigation Compose、三个 NavHostController | 每个入口独立保存目录导航与页内搜索状态，详情和讨论使用全屏弹层 |
| 状态 | ViewModel、StateFlow、协程 | 页面作用域独立，播放器连接跨页面共享 |
| 音视频 | Media3、ExoPlayer、MediaSessionService | 播放独立于界面可见性，复用系统媒体控制 |
| 网络与封面 | Retrofit、OkHttp、Gson、Coil | 按服务划分客户端，图片异步加载，媒体地址按需解析 |
| 持久化 | Room、Preferences DataStore、SharedPreferences、Android Keystore | 按数据形态与安全需求分配，避免迁移期间产生两个写入源 |

版本和构建参数以 [app/build.gradle.kts](../../app/build.gradle.kts) 为准。

## 5. 设计文档维护

总览记录模块职责、依赖方向和跨模块协作。状态机、时序图、异常处理、接口契约与数据格式放在对应的模块文档中。新增模块时在本页补充入口。跨模块引用链接到具体小节，避免多处维护同一规则。

大型架构图的 draw.io 源文件与预览保存在 [figures](figures/)。模块文档使用 Mermaid 描述局部流程，时序图后的编号说明对应图中的消息。界面布局、动效和交互规则统一维护在 [UI 设计文档](ui.md)。
