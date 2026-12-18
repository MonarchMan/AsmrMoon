# AsmrMoon · Moonlight 软件架构设计

## 1. 整体架构

### 1.1 系统架构总览

![三个根页面共享应用外壳。页面经仓库访问设备存储和站点，全局播放器经 MediaController 控制唯一播放服务。](figures/01-system.png)

**图 1　目标架构的运行时调用**　[编辑源图](figures/01-system.drawio) · [界面规范](ui.md)

从图上方进入，左侧回答“用户能看到哪些内容”，右侧回答“当前正在播放什么”。两条路径在**逻辑媒体路径**上汇合。页面把路径交给队列，服务在需要读取字节时才解析临时地址。用户切换听听、世界和我的时，页面可以销毁或重建，播放会话仍由服务持有。

**阅读约定**　设计基线为 2026-12-11 的 Android 工程。第 1、2 章描述目标结构，第 3 章按现有代码解释流程，新增或待补能力标为“目标”。第 4 至 8 章给出数据、状态、接口和工程约束，第 9 章列出差距与交付顺序。图中箭头表示运行时调用或消息传递，源代码的依赖方向见 1.4。图中的模块均为职责边界，当前只有一个 `:app` 构建模块。

### 1.2 架构设计原则

1. **一个播放会话。** 服务持有唯一 ExoPlayer。页面、视频窗口、耳机、通知和锁屏都控制同一条时间线。
2. **每类数据有明确归属。** 播放位置以服务为准，持久化断点用于恢复。本地收藏与站点收藏分开写入，听音统计以站点结果为准。
3. **页面按用户任务划分。** 听听组合本机内容，世界浏览真实目录，我的管理个人内容和账号。不接入网站首页，不因某个分区失败阻塞整页。
4. **先显示本地数据，再请求必要的远端数据。** 页面只持有可恢复的标识和展示状态。可查看历史不等于已缓存媒体。
5. **网络边界即凭据边界。** 站点令牌、社区票据与媒体签名各有用途。账号切换必须清空旧账号的短期状态。
6. **渐进迁移。** 保留服务、逻辑路径和已有存储格式。只有存在复用、组合或独立测试需求时才抽取用例。

### 1.3 技术选型

| 领域 | 当前基线 | 目标与理由 |
| --- | --- | --- |
| 平台 | Kotlin、单 Activity、Android 8.0 起，编译 SDK 37.2、目标 SDK 37 | 保持应用 ID `dev.asmrmoon` 与覆盖升级能力 |
| 界面 | Compose、Material 3、AndroidView | 统一 Moonlight 主题，视频复用 Media3 的画面输出 |
| 导航 | Navigation Compose、三个 NavHostController | 每个入口独立保存目录导航与页内搜索状态，详情和讨论使用全屏弹层 |
| 状态 | ViewModel、StateFlow、协程 | 页面作用域独立，播放器连接跨页面共享 |
| 音视频 | Media3、ExoPlayer、MediaSessionService | 播放独立于界面可见性，复用系统媒体控制 |
| 网络与封面 | Retrofit、OkHttp、Gson、Coil | 按服务划分客户端，图片异步加载，媒体地址按需解析 |
| 持久化 | Room、Preferences DataStore、SharedPreferences、Android Keystore | 按数据形态与安全需求分配，避免迁移期间产生两个写入源 |

版本和构建参数以 [app/build.gradle.kts](../../app/build.gradle.kts) 为准。

### 1.4 分层与依赖规则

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

## 2. 模块设计

### 2.1 应用容器模块

**身份入口**　邮箱注册和找回按用途请求验证码，提交前复核站点开关。Google 授权通过系统浏览器进行，回调域名为 asmrmoon.com，需用户允许 Android 链接关联。账号仓库仅接受本次授权、原身份、原方法与有效期内的一次性 state。仅向固定站点回调交付授权码，解析 AList 返回的结构化消息，不执行脚本。校验 /me 后才更新登录状态。绑定使用独立方法，不能将绑定结果用作登录。

**资料和安全**　登录时在写入加密令牌的同一个偏好事务中写入设备标识摘要。轮换令牌保留摘要，注销时同步清除。恢复旧会话时允许读设备列表，找不到本机时禁止远程退出。退出设备前仓库重新获取会话列表核对目标。用户名和密码修改保留已有第三方绑定，成功后清除本地会话。图片选择器的 URI 在本机采样、转正并重新编码，用户确认后才上传。

[MoonApp](../../app/src/main/java/dev/asmrmoon/MoonApp.kt) 在进程内延迟提供基础 HTTP 客户端、账号会话、媒体仓库、本地库和播放记忆。[MainActivity](../../app/src/main/java/dev/asmrmoon/MainActivity.kt) 保留桌面和最近任务入口，仅转交支持的链接、分享和通知动作。[MoonActivity](../../app/src/main/java/dev/asmrmoon/MoonActivity.kt) 是应用内的 Compose 宿主，负责边到边显示和画中画。AppShell 接管导航、窗口适配、返回和覆盖层，服务可在没有前台页面时独立运行。

| 生命周期 | 创建与持有 | 结束时的处理 |
| --- | --- | --- |
| 进程 | 共享基础设施、账号和设备存储 | 不依赖进程退出回调保存关键数据 |
| Activity 范围的 ViewModel | 一条 PlaybackController、全局播放展示状态 | 清理监听器并释放控制器连接，不能据此停止服务 |
| 导航目的地 | 查询词、分页、局部错误、详情加载 | 出栈取消查询，恢复时用标识重取 |
| 播放服务 | 播放器、会话、事件监听、统计与定时执行 | 保存快照、收尾统计、释放会话和播放器 |

### 2.2 用户界面模块

**链接与分享**　Activity 接收浏览器 VIEW 和系统纯文本分享，校验协议、域名和路径分量。ViewModel 暂存一次打开请求，等待身份恢复和「世界」导航就绪后消费。目录进入浏览栈，音视频只展开详情。拒绝 API、管理页和原始下载路径，分享只生成站点页面 URL。网站尚未发布对应的域名验证文件，系统分享是独立的可用入口。

**站点收藏与社区**　作者筛选使用服务端统计。收藏排序仅提交相邻路径，发生冲突回滚至原顺序。打开收藏时检查真实资源，失效和权限受限分别显示。社区设置按单个类别写入，站内使用 MoonChat 个人票据，邮件使用站点会话。我的评论按查询词与游标分页，跳转沿用消息的上下文定位流程。

**资源访问边界**　`AccountRepository` 持有会话级 `DirectoryAccess`。浏览、搜索、详情、播放解析、下载、收藏和页面票据均经同一个站点客户端。先对目标路径执行 `fs/get` 验证，再按完整目录段选择最近的已验证密码。切换身份或服务端撤销权限后丢弃对应凭据。密码不进入 Room、队列、媒体 URL 和日志，已解锁目录跳过目录快照和缩略帧缓存。会员等级由站点判定，公开等级表仅用于显示名称。

页面收集状态，向上提交用户意图。列表行只认识作品、选中状态和回调。屏幕布局、颜色、手势与动画时长统一见 [ui.md](ui.md)，此处定义内容来源和操作边界。

| 入口 | 读取 | 发出的动作 | 独立失败范围 |
| --- | --- | --- | --- |
| 听听 | 活动会话、队列快照、最近 150 项、本地收藏 | 继续听、进入作者或历史 | 封面失败仍可续播 |
| 世界 | 目录、搜索、标签、详情 | 打开路径、筛选、播放选中项 | 下一页失败保留已加载结果 |
| 我的 | 本地与站点收藏、账号、听音统计、个人社区 | 登录、管理收藏、修改偏好 | 个人社区不可用时仍能查看本地内容 |
| 全局播放器 | 播放状态、模式、倍速、定时 | 播放、暂停、定位、选曲、切换画面 | 缓冲或播放失败不阻断导航 |

听听从上到下展示单行作者、最近播放和本地收藏。没有历史且队列有多项时展示队列预览。底部迷你条由应用外壳统一展示，点最近播放中的当前项只展开播放器，保留队列和断点。当前历史按路径去重，无法推算收听次数或收听时段，因此只展示“最近听过的作者”。无时长时只显示已听位置，无完成标记时不能从零断点推断“已听完”。

### 2.3 导航模块

![听听、世界和我的分别保存返回栈，共享详情目的地与播放层。](figures/02-navigation.png)

**图 2　页面归属与播放层**　[编辑源图](figures/02-navigation.drawio)

- **根栈。** 首次启动进入听听。切换根栈保留原查询、筛选、目录层级、首个可见条目的路径和偏移。复点当前入口先回根，再点回顶，不重发全量请求。
- **共享目的地。** 作者、历史与设置由发起方入栈。作品详情和评论使用全屏弹层。不同目录路径分别入栈，只有重复打开当前目录时跳过导航。播放器点作者先收起，再在原栈打开作者。通知点击目标为展开当前作品，重复点击不重复入栈。通知通过 MainActivity 的 SHOW_PLAYER 动作请求展开。
- **返回次序。** 输入法、临时确认或面板、视频全屏、完整播放器、栈内子页、非听听根页回听听根页，最后交给系统。草稿未提交时先确认。面板不相互堆叠，危险动作确认除外。
- **恢复。** 仅保存路径、ID、查询与来源。中文、空格、井号和百分号按单独路由参数编码一次。不可访问的目的地退回最近可用上级。窗口变化只调整布局，不创建新队列。

目录 NavHost 使用子返回分发器。播放器或独立详情覆盖目录时暂停该分发器，退场完成后恢复。播放器内的作品详情与播控由同一个 HorizontalPager 承载，切换标签不会压入目录栈。`PlayerLayout` 先测量底部控制区，再把剩余空间分给作品信息与画面。画幅变化只调整画面尺寸，只有作品信息超出可用高度时才启用局部滚动。

每个目录导航条目分别持有浏览和搜索的 BrowseViewModel，两组列表独立保留分页与位置。点击搜索区外的空白和系统返回共用收起动作，恢复当前目录的列表位置。页内搜索以 `parent` 指定搜索起点，`scope` 指定条目类型。搜索缓存按账号、起点、类型和关键词隔离，仅驻留内存。

### 2.4 业务领域模块

[MediaEntry](../../app/src/main/java/dev/asmrmoon/model/MediaEntry.kt)、MediaType 和 Page 统一表达目录与媒体。[AuthorResolver](../../app/src/main/java/dev/asmrmoon/domain/AuthorResolver.kt) 提取作者路径，[MediaFilter](../../app/src/main/java/dev/asmrmoon/domain/MediaFilter.kt) 在当前结果中排除不匹配的文件，音频和视频筛选均不遍历子目录。[ArtworkResolver](../../app/src/main/java/dev/asmrmoon/domain/ArtworkResolver.kt) 决定候选图片。以下列出后续可提取的用例。

| 用例 | 输入与输出 | 不变量 |
| --- | --- | --- |
| BuildListenHome | 会话、断点、历史、收藏 → 作者、最近播放和收藏分区 | 不发起播放，不按行拉取临时地址 |
| BuildQueue | 点选路径、可见列表、来源 → 有序路径与起始索引 | 排除目录，按路径去重，找不到点选项时保留原队列 |
| ResolveCommentAccess | 身份、站点配置、页面权限、单条权限 → 可见动作 | 读取与写入分离，未知权限默认不写 |

简单查询可直接调用仓库。建议只把复用的策略做成纯 Kotlin 函数，单测使用固定样本与可控时钟。

### 2.5 数据仓库模块

| 当前组件 | 对外能力 | 约束 |
| --- | --- | --- |
| [MediaRepository](../../app/src/main/java/dev/asmrmoon/data/repository/MediaRepository.kt) | 目录与搜索分页 | 保留站点顺序，按原始行数判断下一页 |
| [CatalogRepository](../../app/src/main/java/dev/asmrmoon/data/repository/CatalogRepository.kt) | 详情、标签、作者与封面配置 | 详情缓存剔除临时地址和签名 |
| [FavoriteRepository](../../app/src/main/java/dev/asmrmoon/data/repository/FavoriteRepository.kt) | 本地收藏流与增删 | 写入 Room，不触发站点收藏 |
| [HistoryRepository](../../app/src/main/java/dev/asmrmoon/data/repository/HistoryRepository.kt) | 最近播放、去重与清空 | 复用原有最近 150 条记录 |
| [AppPreferences](../../app/src/main/java/dev/asmrmoon/data/local/preferences/AppPreferences.kt) | 外观、全局网格、模式与倍速 | 复用 playback DataStore |
| [SiteFavoriteRepository](../../app/src/main/java/dev/asmrmoon/data/repository/SiteFavoriteRepository.kt) | `page`、`contains`、`change`、`move` | 游标来自服务器原始末行，按作者筛选时不能改全局顺序 |
| [AccountRepository](../../app/src/main/java/dev/asmrmoon/data/repository/AccountRepository.kt) | 恢复、认证、身份验证、退出 | 唯一站点令牌写入者 |
| [CommentRepository](../../app/src/main/java/dev/asmrmoon/data/repository/CommentRepository.kt) | 页面讨论、个人信息流、未读数、清理票据 | 页面凭据和个人凭据按用途隔离 |

目录、标签文件和站点收藏需要不同的 DTO 适配器。目标统一向页面提供领域条目和可继续加载的标记，保留各自原始页码或游标。不能用展示行数猜测服务端还有多少项。站点收藏操作状态当前由 [SiteState](../../app/src/main/java/dev/asmrmoon/ui/library/SiteState.kt) 持有。

### 2.6 网络通信模块

![站点客户端传原始登录令牌，社区使用独立 Bearer 票据，媒体数据源只使用临时地址。](figures/03-network.png)

**图 3　请求通道与凭据边界**　[编辑源图](figures/03-network.drawio)

[AsmrMoonApi](../../app/src/main/java/dev/asmrmoon/data/remote/AsmrMoonApi.kt) 声明站点接口。AccountRepository 派生带拦截器的客户端，[NetworkClient](../../app/src/main/java/dev/asmrmoon/data/remote/NetworkClient.kt) 为 [ChatApi](../../app/src/main/java/dev/asmrmoon/data/remote/ChatApi.kt) 从无站点凭据的基础客户端独立派生连接，均关闭自动重定向。媒体数据源使用基础客户端，Coil 独立取图。目标确保任意第三方域均不收到站点 Authorization。

响应先判断传输与 HTTP 状态，再检查业务码和数据形态。读取详情要求非空 data，写操作成功时可能没有 data。世界根目录复用标签缓存，取前四个有效标签作为快捷入口。LibraryTarget 记录是否直接选中标签，LibraryPanel 据此将返回目标设为目录或标签全集。标签查询的合法空结果按接口处理。错误保留所属服务、操作和可恢复性，禁止把解析失败显示成“暂无数据”。

### 2.7 用户认证模块

[SecureSessionStore](../../app/src/main/java/dev/asmrmoon/data/local/SecureSessionStore.kt) 使用 Keystore 中的 AES 密钥和 GCM 加密令牌。安装级 Client-Id 与用户身份分离。只在内存处理密码和动态验证码。登录使用站点约定的摘要，仍须 HTTPS。

登录返回的令牌先用于身份核验，通过 `me` 才发布有效用户名。响应头轮换令牌时比较请求发出时的令牌与当前值，过期响应不得覆盖更新。已有实现用“已保存的账号”表示断网等待核验，目标替换为独立状态，避免把占位文字误认为真实身份。恢复与新登录的失败语义见 3.1–3.3。

### 2.8 媒体播放模块

![控制器与系统媒体控制汇入 MediaSession，ExoPlayer 经数据源取流，服务处理播控和统计。](figures/04-playback.png)

**图 4　播放子系统**　[编辑源图](figures/04-playback.drawio)

| 组件 | 关键职责 | 运行边界 |
| --- | --- | --- |
| [PlaybackController](../../app/src/main/java/dev/asmrmoon/playback/PlaybackController.kt) | 异步连接、`start` 和 `jump`、监听会话回调 | 由 PlayerState 持有，随 MoonViewModel 释放 |
| [PlaybackService](../../app/src/main/java/dev/asmrmoon/playback/PlaybackService.kt) | 创建会话和播放器，应用音频焦点、切歌、定时、断点和统计策略 | 不持有页面或视频窗口引用 |
| MediaSession / ExoPlayer | 分派控制命令、管理时间线、缓冲和解码 | 播放器线程执行控制，页面只附着画面输出 |
| [MediaUrlResolver](../../app/src/main/java/dev/asmrmoon/playback/MediaUrlResolver.kt) | 首次打开时按逻辑路径请求 HTTPS 地址，短时间重开由数据源决定是否复用，并向统计器提供签名 | 最多暂存 12 个签名，不落盘 |
| ResolvingDataSource | 将 `moon://track/…` 的路径换成临时 HTTPS 地址 | Media3 加载线程。HLS 后续分段和密钥 URL 原样通过 |
| [PlaybackMemory](../../app/src/main/java/dev/asmrmoon/playback/PlaybackMemory.kt) | 断点、队列、同步偏好、定时状态 | 进程共享，只有定时保留在内存 |
| [ListeningTracker](../../app/src/main/java/dev/asmrmoon/playback/ListeningTracker.kt) | 计量真实播放、串行发送会话事件 | 统计错误不阻断解码 |

[PlaybackQueue](../../app/src/main/java/dev/asmrmoon/playback/PlaybackQueue.kt) 提供队列筛选和完成位置规则，[SleepTimer](../../app/src/main/java/dev/asmrmoon/playback/SleepTimer.kt) 定义定时状态。播放顺序由 Media3 时间线管理，不另建并行队列。唱片外框与中心轴在绘制层缓存，只有封面图层随播放状态旋转。完整播放器点击模式按钮时，AppPreferences 在一次 DataStore 事务内切换到下一个模式。播放服务订阅同一份设置，不重建队列。目标将 PlayerBar 中分散的播放调用收敛到控制入口，保留视频渲染所需的 Player 绑定。

播放器的普通视频、全屏和系统画中画共用一个 MediaController。AppShell 切换视频输出位置，Activity 管理画中画参数，全屏展示层管理系统栏和方向。PlaybackMemory 按逻辑路径保存画面偏好。PlaybackService 在存在受支持的音轨时按偏好停用视频轨道，恢复画面时重新启用。服务保留约 30 秒的回退缓冲，按关键帧边界回收。解码器初始化失败时 Media3 尝试后备解码器，运行中失败且存在候选时，每种 MIME 在同一服务内最多自动重新准备一次。PlaybackService 使用本地缓存帧生成带月亮角标的媒体元数据封面。

[StreamLoadControl](../../app/src/main/java/dev/asmrmoon/playback/StreamLoadControl.kt) 根据实际选中的轨道与系统网络计费状态管理向前缓冲。非计费网络的视频目标为 90 秒，低于 60 秒时恢复补充，倍速播放时由 Media3 调整补充阈值。计费状态未知、计费网络、音频及仅听模式沿用 50 秒目标。达到内存阈值可提前停载，分片边界会带来少量偏差。切换网络时保留已读内容，起播和重新缓冲沿用 Media3 的门槛。

**视频画幅恢复**

1. `PlaybackController` 只采纳当前视频轨的显示尺寸。Media3 已处理旋转，按像素宽高比修正后直接用于展示。`PlaybackService` 在首帧或尺寸变化时异步记录真实比例，后台切歌也能更新。
2. 迷你条恢复队列时优先读本地画幅索引。旧版未建立索引的作品可以从未裁切的本地缩略帧头部取得比例。站点封面可能经过裁切，不作为尺寸来源。
3. 展开暂停视频且仍无画幅时，等待 500 ms 让已有取帧任务先行，再按需读取元数据。探测复用缩略帧的路径锁、鉴权和分段读取预算，得到尺寸即停止，不调用播放器的准备、播放或定位操作。收起、切歌或开始播放时取消等待。
4. 播放详情、全屏与画中画共用解析结果。尺寸未知时，16∶9 只用于布局占位，保持当前全屏方向。媒体就绪后实测比例优先，退出全屏或进入画中画时恢复原方向策略。

迷你条、播放详情和全屏通过 MediaController 的 `bufferedPosition` 读取当前作品的实际缓冲终点。播放或仍在加载时定期采样，暂停且预读停止后由会话事件唤醒。切换作品、拖动定位及总时长未知时，时间轴不推测已读范围，也不计入队列下一首的缓冲。

进入画中画时，系统将栈顶 MoonActivity 移入小窗，主任务保留 MainActivity。从最近任务返回时，入口优先找回原有宿主，避免创建第二个播放器界面或重新准备媒体。根页返回将主任务移到后台，避免再次触发入口。

1. 视频可见时，MoonActivity 将作品显示名交给入口绘制 [PlayerTaskPreview](../../app/src/main/java/dev/asmrmoon/ui/player/PlayerTaskPreview.kt)。Android 11 及以上允许下层预绘制，前景播放器仍完整覆盖底层。离开视频后关闭预绘制。
2. 手动进入时，入口等待静态预览完成一帧再将主任务移到后台，避免桌面保存空窗口。预览只绘制本地山水图和作品信息，无需播放地址或第二个视频输出。
3. 仅在点击「小窗播放」时，MoonActivity 根据画幅和当前视频区域请求进入画中画。Home 手势和切换应用不触发小窗，后台播放由 PlaybackService 维持。

### 2.9 本地存储模块

目录缓存保存服务端原序。DirectorySort 把站点默认、名称和修改时间的双向排序组成一个循环。用户切换到名称或修改时间排序后，浏览页顺次加载当前目录其余分页，在后台排序直接条目，播放队列采用屏幕上的顺序。搜索、历史与站点收藏保留各自的顺序。

Room 保存可查询的本地收藏，DataStore 保存收藏位置、模式与速度，SharedPreferences 保存轻量恢复快照和加密凭据。每份数据只经负责组件写入。页面可订阅变化，不直接拼接存储键。既有格式、清除范围和升级规则见第 4 章。

### 2.10 图片加载与缓存模块

[Cover](../../app/src/main/java/dev/asmrmoon/ui/components/Cover.kt) 按条目类型选图。作者和子目录只尝试自身 WebP，缺图分别显示人物或文件夹。音频不发图片请求。Coil 复用公开客户端的连接池，使用独立的调度队列，同一主机至多并行加载 8 张图片。图片请求不附加站点凭据。受限条目、密码目录和失效条目不取帧。

视频由 [VideoFrameCache](../../app/src/main/java/dev/asmrmoon/data/cache/VideoFrameCache.kt) 提供按账号与路径隔离的缩略帧。列表与网格共享同一份未裁切的画面。

1. 先查本地帧。没有命中时尝试 HTTPS 缩略图和专属 WebP。站点未给出缩略图时，条目停留 90 ms 后即可并行取帧。有缩略图时给它 450 ms 的优先时间。图片先到或条目离屏会取消取帧任务。
2. 相同路径复用结果。最多 4 项同时准备媒体地址与首块数据，最多 2 个解码器同时工作。HLS 从主清单和媒体清单各读最多 8 KiB 的开头，丢弃被截断的行，跳过加密、分片初始化段和字节范围清单。
3. MPEG-TS 先用 256 KiB 的首块提取关键帧，失败时复用首块继续按需读取。MP4 可跳读尾部索引。每项媒体合计读取最多 1 MiB，失败保留视频图标。画面裁切仅在展示时进行。
4. 取帧时先读取编码宽高与旋转标记，90° 和 270° 交换宽高。即使关键帧全黑，也可保留有效尺寸。[VideoAspectCache](../../app/src/main/java/dev/asmrmoon/data/cache/VideoAspectCache.kt) 使用会话与逻辑路径的组合摘要，最多保存 512 条，30 天内有效。播放器实测记录优先于取帧估算。密码目录不落盘，索引随视频缩略帧一起统计和清理。

目标按控件显示尺寸解码，列表复用按逻辑路径绑定；旧请求晚到不得覆盖新作品。动态取色只对完整播放器进行，失败保留主题色。图片缓存可清理，不能影响收藏或断点。

### 2.11 评论与社区模块

每层评论独立保存列表、分页游标与滚动位置。返回已加载的父层时直接恢复，下拉刷新可重新获取当前层。

个人中心使用 `GET /api/me/listening` 返回的等级、门槛与计入时长。Listening.levelInfo 将相邻等级之间的每一段映射到等长圆弧，段内比例为（计入秒数 − 本级门槛）÷（下级门槛 − 本级门槛）。计算只使用 played_seconds，不重复加奖励或结转。剩余时长向上取整至分钟。等级不参与社区权限判断。

站内消息共用个人社区票据。InboxState 在前台恢复后及可见期间每分钟读取未读数，串行处理角标刷新和已读写入。InboxScreen 按游标拉取全部或未读消息。单条已读发送 ids，全部已读发送 all，操作成功后使用返回的 unread.notifications 更新角标。站内路径只交给应用内作品或评论页面处理。

系统提醒由用户按账号开启。InboxJob 使用 JobScheduler 在联网时约每 30 分钟检查一次，实际时间由系统调度。任务仅保留账号摘要，消息按最新未读 ID 去重，系统通知仅展示条数。点击通知通过 SHOW_INBOX 打开消息页，退出或切换账号后取消旧任务和通知。

页面讨论由路径取得页面票据，个人社区使用个人票据。当前 CommentRepository 用互斥锁保护一个可替换的票据槽，路径为空表示个人票据，有效期剩余超过 60 秒才复用。切换人或路径时不得沿用不匹配的凭据。

Discussion 封装顶层列表、回复、上下文、资料卡和写操作。页面权限、站点开关和账号状态共同决定可用动作。个人社区通过个人票据请求 MoonChat 的 `GET /api/v1/me`，仅当 `user.is_admin` 为布尔值 `true` 时开放「最近评论」。社区资料页复用该响应。身份状态按账号隔离，进入社区和下拉刷新时重新核验。普通分区独立加载。具体请求映射见 6.2。

### 2.12 手动下载与订阅下载

[OfflineLibrary](../../app/src/main/java/dev/asmrmoon/data/repository/OfflineLibrary.kt) 协调 Room 索引、文件发布和任务控制。MoonViewModel 先提交逻辑路径、类型与发起账号，再启动 [DownloadService](../../app/src/main/java/dev/asmrmoon/download/DownloadService.kt)。[DownloadQueue](../../app/src/main/java/dev/asmrmoon/data/repository/DownloadQueue.kt) 在 IO 调度器上按可用名额领取文件。数据库事务不包含网络调用。

- **调度与恢复**　目录扫描成功后批量存入明细。置顶优先，其次为单项和目录，目录内也可置顶。默认同时处理 2 个文件，可设为 1 至 3 个。同一路径只有一个写入者。队列观察默认网络、下载偏好与播放器状态，网络不满足条件时撤回领取并保留断点。前台服务存活期间自动恢复，进程退出或系统限制服务后在下次启动恢复。
- **订阅调度**　[Subscriptions](../../app/src/main/java/dev/asmrmoon/data/repository/Subscriptions.kt) 协调规则和版本记录。手动检查与 [SubscriptionJob](../../app/src/main/java/dev/asmrmoon/download/SubscriptionJob.kt) 共享扫描锁。JobScheduler 约每 6 小时在有网络、电量和存储充足时唤醒。自动扫描和传输另行要求 Wi-Fi。后台只消费订阅队列，前台同优先级时手动任务先行。停用检查保留已派发的任务，退订撤销对应的未完成任务。通知沿用下载结果开关。
- **播放优先**　PlaybackService 只传递空闲、在线播放、在线缓冲三种状态。在线播放期间新领取上限降为 1，已有传输每条读取流按约 512 KiB/s 节流。在线缓冲时暂停领取和媒体正文读取。本地播放不触发限速。
- **容错**　[DownloadPolicy](../../app/src/main/java/dev/asmrmoon/data/repository/DownloadPolicy.kt) 对暂时性 I/O、408、429、5xx 依次等待 1、2、4 秒重试。媒体地址遇 401、403 时额外重新解析一次。站点权限、清单格式和空间问题直接提示。文件失败只标记该项，其余文件继续。目录扫描失败保留父任务，下次重新扫描。

- 普通文件由 [DownloadDestination](../../app/src/main/java/dev/asmrmoon/data/local/DownloadDestination.kt) 发布。Android 10 及以上使用公共 Download/AsmrMoon，旧系统使用应用专属下载目录。新单项直接写入 MediaStore 待发布文件，按包名、目录和待发布状态核对系统 ID。仅旧断点和低版本系统需要复制。写入前及写入期间检查剩余空间，预留 32 MiB。普通文件在站点提供有效 hash_info 时校验 SHA-256、SHA-1 或 MD5。
- 目录分页遍历，逐文件提交。新下载的目录内容和点播 HLS 存在应用私有的 `files/offline/`，清理缓存不会移除，卸载会移除。HLS 清单改为相对引用，验证完整后仅发布入口。
- [DownloadFolders](../../app/src/main/java/dev/asmrmoon/data/repository/DownloadPlan.kt) 根据站点路径和相对目录恢复已有下载根。按路径段选取覆盖目标的最外层根，单项归入合集，合集归入上级。重下子目录时保留已有父级。分组只改变 `folder` 和来源信息，普通单项仍可保留原公开 URI。界面以完整站点路径区分不同作者的同名目录。
- 下载索引只接收带站点逻辑路径的文件。刷新时核对系统 URI 与私有文件是否存在，移除已失效的索引，不导入目录里未登记的文件。

## 3. 核心业务流程

图中使用业务角色缩写，参与者与第 2 章组件一一对应。每个序号对应一条消息，包含返回与异常消息。`alt` 表示互斥分支，`opt` 表示条件动作，`par` 表示并行，序号不限定并行任务的完成顺序。

### 3.1 应用冷启动与状态恢复

用户打开应用。身份、页面内容和播放会话彼此独立，先恢复可用状态。

```mermaid
sequenceDiagram
    autonumber
    participant U as 应用外壳
    participant V as 页面状态
    participant A as 账号会话
    participant P as 播放服务
    participant L as 设备存储
    U->>V: 创建状态持有者
    par 身份恢复
    V->>A: restore
    A->>L: 读取加密令牌
    A-->>V: 发布身份
    and 页面加载
    V->>V: 收集本地流与加载资源
    and 播放恢复
    V->>P: 异步连接控制器
    opt 服务新建
    P->>L: 读取队列与断点
    P->>P: 设置时间线并保持静默
    end
    P-->>V: 回传当前快照
    end
    V-->>U: 按分区更新
```

1. Activity 创建入口 ViewModel。先展示听听的本机内容。
2. 账号恢复在后台运行，不阻塞其他分支。
3. 仅在存在令牌时执行 `me`，恢复身份或进入待核验状态。
4. 游客、已核验和暂时离线的功能范围不同。
5. 订阅收藏、历史和播放选项。同时请求公开配置，目录在进入世界后加载。
6. 已有服务直接重连，首次创建时由服务初始化播放器。
7. 根据保存的当前路径在路径数组中定位索引，不从临时 URL 恢复。
8. 找到有效当前项才设置媒体项，不执行 prepare 或 play。
9. 连接成功后注册监听器，读取可用的真实会话状态。
10. 各流到达即可更新，界面无需等待全部远端请求完成。

**边界与恢复**　没有令牌直接进入游客态。目录恢复成功时可重取缺失的图片配置、核验暂存身份。恢复队列失败不能阻断首屏。损坏的队列 JSON 需要在迁移时补充容错。

### 3.2 用户登录与身份认证

用户主动提交用户名、密码及可选动态验证码。只有身份验证通过才显示登录成功。

```mermaid
sequenceDiagram
    autonumber
    participant U as 登录页
    participant A as AccountRepository
    participant S as 站点
    participant L as 安全存储
    U->>A: 提交登录
    A->>S: login
    alt 需要补充验证码或请求失败
    S-->>A: 返回错误码和原因
    A-->>U: 提示修正或稍后再试
    else 令牌可用
    S-->>A: 返回站点令牌
    A->>L: 加密写入候选令牌
    A->>S: me
    S-->>A: 返回身份
    alt 验证通过
    A-->>U: 发布已登录身份
    else 身份校验失败
    A->>L: 清除候选令牌
    A-->>U: 提示未能核验
    end
    end
```

1. 校验必填值并禁用重复提交，验证码作为字符串保留开头的零。
2. 按站点约定计算摘要，携带 Client-Id，不附带旧令牌。
3. 区分业务码 402、400、429 和 HTTP 错误。
4. 拒绝空令牌，不创建新登录态。
5. 令牌只交给会话对象，不进入页面状态。
6. 让随后的站点身份请求使用该令牌。
7. 读取当前用户名和禁用标记。
8. 要求业务成功、非空用户名、非 guest、账号未禁用。
9. 目标返回触发登录的页面，不自动重放收藏或发言动作。
10. 当前新登录流程在身份校验抛错时回滚候选令牌。
11. 保留可修正的输入，不把令牌写入错误提示。

**边界与恢复**　登录后核验失败与离线恢复旧会话分开处理。登录后继续原入口，站点收藏的登录请求在成功后进入相应列表。

### 3.3 令牌轮换与会话失效

普通站点 API 响应可带回新令牌。轮换由响应头驱动，无须额外刷新端点。

```mermaid
sequenceDiagram
    autonumber
    participant C as 站点调用方
    participant A as 认证拦截器
    participant S as 站点
    participant L as 安全存储
    C->>A: 发出站点请求
    A->>S: Client-Id 与可选令牌
    S-->>A: HTTP 状态与响应头
    alt 发送令牌已变化
    A->>A: 忽略旧响应的会话副作用
    else 明确失效
    A->>L: 清空本机令牌
    else 成功且令牌轮换
    A->>L: 加密保存新令牌
    end
    A-->>C: 交还原响应
```

1. 读取当前令牌快照 T，登录请求除外。
2. Authorization 直接使用站点令牌。
3. 读取 x-auth-token。必要时检查会话失效标志。
4. 在锁内比较 T 与当前令牌。迟到结果不能覆盖新登录或清除新令牌。
5. HTTP 401 或 HTTP 403 且标明 session inactive 时清理匹配会话。
6. 仅接受非空、有变化且所属会话仍匹配的响应头。
7. 调用方仍须检查业务码。普通资源 403 不使账号整体退出。

**边界与恢复**　令牌轮换只保护凭据写入。页面还需按账号和请求标识丢弃过期数据。无令牌请求不接受意外返回的轮换头。

### 3.4 资源浏览与搜索

用户进目录、提交搜索或加载下一页。单次流程对应一次有效查询。

```mermaid
sequenceDiagram
    autonumber
    participant U as 世界
    participant V as 页面状态
    participant R as MediaRepository
    participant S as 站点
    U->>V: 路径、搜索条件或翻页
    V->>R: browse
    alt 关键词为空
    R->>S: list
    else 有搜索词
    R->>S: search
    end
    S-->>R: 原始条目与总数
    R->>R: 拼路径并过滤
    R-->>V: Page 与后续页标记
    V-->>U: 合并仍有效的结果
```

1. 切换路径或查询时取消旧请求，下一页保持当前内容。
2. 传入逻辑路径、修剪后的关键词和目标页码。
3. 传目录路径和分页参数。
4. 全站搜索传根路径，当前目录搜索传当前路径。条目类型随每一页请求发送，全部、文件夹、文件对应 `scope` 0、1、2。
5. 区分成功空结果、业务错误和网络异常。
6. 目录使用当前路径，搜索取每行 parent。保留目录和已支持的媒体。
7. 分页依据原始行数和总数判断，不能用过滤后的条数代替。
8. 按路径去重并恢复列表状态，过期任务不能写回。

**边界与恢复**　某一页全是封面或说明文件时仍可能有下一页。标签经 `labels` 与 `tagged` 单独读取，不能把标签 ID 当作文件路径。

### 3.5 音视频播放

从列表点选一项。图中会话包含控制器与 MediaSession，数据源包含 MediaUrlResolver。

```mermaid
sequenceDiagram
    autonumber
    participant U as 页面
    participant C as 播放连接
    participant P as 会话与播放器
    participant R as 数据源
    participant S as 站点或CDN
    U->>C: 播放目标与来源列表
    C->>C: 比较队列并选择断点
    C->>P: 复用或设置时间线后开始
    P->>R: 打开逻辑媒体源
    R->>S: get
    alt 地址有效
    S-->>R: 返回临时地址与签名
    R->>S: 向 CDN 请求字节
    S-->>P: 经数据源返回媒体流
    P-->>C: 事件和当前时间线
    C-->>U: 展示真实播放状态
    else 站点拒绝或解析失败
    S-->>R: 无权限或无效地址
    R-->>P: 传播加载异常
    P-->>C: 发布播放错误
    C-->>U: 显示重试或下一首
    end
```

1. 页面交付目标 MediaEntry 和同一来源的已加载条目。
2. 筛选路径、定位目标。当前同曲且未结束时采用实时位置，其他情况读取保存值。
3. 同一队列内点播时直接定位或恢复；来源队列变化才通过 MediaController 重建时间线。每次事件只更新变化的状态，持久化队列时跳过相同的路径快照。
4. 仅解析 moon 协议，HLS 按原始文件扩展名设置类型。
5. 用逻辑路径请求文件详情，站点凭据留在站点请求中。
6. 检查 HTTPS，必要的签名仅短期保存在内存。
7. 用替换 URI 后的数据请求保留范围信息，后续 HLS 分段和密钥不重复解析。
8. ExoPlayer 缓冲、解码并在允许播放时输出。
9. 连接监听变更，更新缓冲、当前路径、索引及播放状态。
10. 迷你条、完整页和视频共用同一状态。实际播放后才记录最近项。
11. 区分业务 401、403、缺少地址和不安全协议。
12. 保留可识别异常原因，不能将签名 URL 带入日志。
13. 停止本次准备，保持目标项可重试。
14. 错误在播放层处理，页面仍可浏览。

**边界与恢复**　控制器未连接时目标 UI 禁用播放入口并显示连接状态。媒体读取失败由用户主动重试并重新解析，避免连续跳过整列。仅展开播放器不重建队列。

### 3.6 播放队列与自动切歌

用户手动换曲或当前项自然结束。只有一个 Media3 时间线。

```mermaid
sequenceDiagram
    autonumber
    participant U as 播放页
    participant C as 播放连接
    participant P as 播放器
    participant L as 播放记忆
    alt 手动选曲
    U->>C: 选择队列项
    C->>L: 查询目标断点
    C->>P: seekTo 并播放
    else 自然到达边界
    P->>P: 应用定时与播放模式
    end
    opt 发生位置切换
    P->>L: 保存上一项
    P-->>C: 时间线与索引变化
    C-->>U: 刷新标题与队列
    end
```

1. 上一首和下一首采用播放器提供的真实索引，不能在随机模式下简单加减一。
2. 定位其他曲目时读取其保存进度。
3. 越界忽略。同曲已结束时从默认位置重新播放。
4. 「本首结束」定时优先暂停。顺序播放使用 Media3 的 `REPEAT_MODE_ALL`，播放到队尾后自动回到第一首，手动切歌也沿用时间线的首尾索引。仅有一首时仍自动重播，控制器禁用手动切歌。单曲循环使用 `REPEAT_MODE_ONE`，随机播放仅开启乱序。
5. 手动换曲保留旧进度，自动完成时旧断点清零。
6. 同路径自动重播由统计器识别为 replay，不重复新增历史行。
7. 切换封面时按路径校验迟到结果。

**边界与恢复**　自动进入下一首沿用 Media3 的默认起点，当前代码没有对每次自动切歌另行读断点。手动选曲、恢复队列才明确读断点。列表翻页和切换页面不会自动追加曲目。

### 3.7 后台播放与系统媒体控制

应用退到后台后，耳机或系统媒体控件仍可发出命令。

```mermaid
sequenceDiagram
    autonumber
    participant U as 应用界面
    participant A as Android
    participant M as MediaSession
    participant P as 播放器
    U->>U: 停止前台展示
    A->>M: 耳机或通知操作
    M->>P: 执行允许的命令
    P-->>M: 回传播放状态
    M-->>A: 更新系统媒体控件
    U->>M: 返回前台并连接
    M-->>U: 同步当前快照
```

1. 页面停止高频位置刷新或卸载视频画面，不释放服务持有的播放器。
2. 系统控制通过媒体会话进入，与应用内控件共享命令通道。
3. 播放器处理播放、暂停或切曲，遵循音频焦点和设备断开策略。
4. 会话保持与实际播放一致，暂停触发断点保存。
5. 锁屏和通知读取同一会话信息。
6. 复用仍在的连接，界面重建才重新绑定。
7. 按当前项恢复画面与按钮，不重放进入后台之前的命令。

**边界与恢复**　系统回收进程后走 3.1。主动结束服务时先保存快照，再释放 MediaSession 和 ExoPlayer。不能仅凭页面不可见判定播放完成。


### 3.8 播放进度保存与断点续播

播放器用逻辑路径找回断点。队列内容、当前项和单曲位置有不同的更新频率。

```mermaid
sequenceDiagram
    autonumber
    participant P as ExoPlayer
    participant S as 播放服务
    participant M as PlaybackMemory
    participant C as 控制器
    P-->>S: 播放事件或进度采样
    opt 队列已变
    S->>M: 保存有序路径
    end
    S->>M: 更新当前路径和毫秒位置
    S->>M: 新服务读取快照
    M-->>S: 有效队列、索引与断点
    S->>P: 设置媒体项和起点
    C->>P: 用户请求继续播放
```

1. 播放中每 5 秒采样，暂停、跳转、队列变化和销毁前也保存快照。
2. 仅在队列变化时重写 `paths`，保留当时的播放顺序。
3. 按路径保存位置。自然结束的曲目清零，避免下一次从结尾开始。
4. 重建时读取当前路径，在已保存的队列中查找索引。
5. 校验路径和索引，舍弃无效项，避免将旧索引套到新列表上。
6. 只重建时间线。冷启动不会主动出声。
7. 经会话准备并播放，实际读取时重新解析媒体地址。

**边界与恢复**　已有活动会话时直接连接。异常终止可能丢失最后一次采样后的进度，队列无法恢复时保留可浏览的历史入口。

### 3.9 听音时长统计与上报

进度表示“听到哪里”，听音时长表示“实际听了多久”。两者独立计算，站点统计失败时本地断点仍然可用。

```mermaid
sequenceDiagram
    autonumber
    participant S as 播放服务
    participant T as ListeningTracker
    participant W as 串行任务
    participant A as 站点
    S->>T: 当前路径、签名、位置和播放状态
    T->>W: 建立本次统计上下文
    W->>A: playStart
    loop 同一曲目
    S->>T: 更新采样
    opt 累计达到 30 秒或暂停
    W->>A: playHeartbeat
    opt 会话过期 410
    W->>A: playStart 重新建会话
    end
    end
    end
    alt 同曲自动重播
    W->>A: playReplay
    else 切曲、结束或空闲
    W->>A: playEnd
    end
```

1. 检查登录身份、同步开关和媒体签名，只有实际播放才累计。
2. 记录所属账号、单调时钟和媒体位置基线。
3. 开始统计会话，后续事件沿用该会话。
4. 取非负单调时钟时间增量与媒体前进量的较小值。跳转时重置基线，暂停与缓冲不计时。
5. 串行发送增量，发送前核对账号，避免跨账号归属。
6. 恢复后续采样，不在界面线程等待网络。
7. 单曲自动重播走专用事件，区分普通拖动。
8. 用秒提交最终位置、最大位置、有效增量和曲目总长。

**边界与恢复**　统计按尽力送达处理。进程被杀可能缺少结束包，不能据此回滚本地播放或补报整段进度。

### 3.10 睡眠定时

定时状态在进程内共享，执行权属于服务。用户退出播放页后，规则仍然生效。

```mermaid
sequenceDiagram
    autonumber
    participant U as 定时面板
    participant M as PlaybackMemory
    participant S as 播放服务
    participant P as ExoPlayer
    U->>M: 选择倒计时、本首结束或关闭
    M-->>S: 发布最新规则
    alt 指定时长
    S->>S: 按剩余时间等待
    S->>M: 比较并清除原规则
    opt 清除成功
    S->>P: 暂停
    end
    else 本首结束
    S->>P: 启用曲末暂停
    P-->>S: 曲末暂停回调
    S->>M: 清除已命中的规则
    else 关闭
    S->>P: 取消曲末暂停
    end
```

1. 倒计时转换为单调时钟截止值，避免系统时间校准改变期限。
2. `collectLatest` 取消旧任务，切换规则时同步更新曲末暂停设置。
3. 每次最多等待一秒，再按截止值重算。暂停播放不会冻结倒计时。
4. 只有原规则仍有效才执行到期动作，避免旧任务覆盖新设置。
5. 保留队列和进度，用户可以继续播放。
6. 在自动切歌前暂停。手动切曲后规则跟随新曲目。
7. 检查暂停原因，手动暂停不消耗本首结束规则。
8. 仅清除匹配的规则，让下一次播放恢复原有循环行为。
9. 保持当前播放状态。

**边界与恢复**　进程重建后默认关闭。面板重新打开时读取服务共享状态，不另起一个控制播放的计时器。

### 3.11 本地收藏与站点收藏

两种收藏共享作品路径。DataStore 保存收藏位置，默认本地。通用入口按偏好路由，站点状态按可见路径批量检查，按账号清空。选择「全部」时先核实并写入站点，再补齐本地。重试保留原操作目标，即使上次站点已经写入也能继续完成。

```mermaid
sequenceDiagram
    autonumber
    participant U as 作品页
    participant R as 仓库
    participant D as Room
    participant A as 站点
    alt 本地收藏
    U->>R: 切换本地收藏
    R->>D: 按路径插入或删除
    D-->>U: 更新收藏流
    else 站点收藏或全部
    U->>R: 获取站点收藏状态
    R->>A: favoriteStatus
    alt 添加
    R->>A: get 获取最新资源信息
    R->>A: addFavorite
    else 移除或排序
    R->>A: removeFavorite 或 moveFavorite
    end
    A-->>R: 写入结果
    opt 选择全部且站点已达到目标状态
    R->>D: 补齐本地状态
    end
    R-->>U: 展示结果或重新查询
    end
```

1. 游客也能操作，不依赖网络。
2. 插入冲突忽略，同一路径只保留一行。
3. 通过仓库和页面状态回显，重启后仍从数据库读取。
4. 先确认账号，再按路径查询。
5. 以站点返回为准，查询失败显示未知。
6. 重新取得签名、大小、缩略图和类型。
7. 在用户明确操作后提交，不把临时签名当作收藏主键。
8. 移除按路径定位，移动使用相邻路径描述目标位置。
9. 成功后更新站点状态，排序冲突时刷新服务端顺序。
10. 失败时保留本地收藏，对不确定的远端结果重新读取。

**边界与恢复**　断网时仍可改本地收藏。站点返回 409 时先恢复最新列表，禁止用过时的相邻关系重复提交。

### 3.12 评论区加载与权限判断

站点决定是否签发票据，MoonChat 决定页面及用户权限。阅读与发布分别判断。

```mermaid
sequenceDiagram
    autonumber
    participant U as 评论区
    participant R as 社区仓库
    participant A as 站点
    participant C as MoonChat
    U->>R: 打开作品评论
    opt 票据缺失或剩余不超过 60 秒
    R->>A: 请求对应范围票据
    A-->>R: 返回短期凭证
    end
    R->>C: Bearer 票据查询页面
    R->>C: 查询主评论及按需展开的回复
    C-->>R: 返回讨论内容
    R-->>U: 合并站点开关和页面权限
    opt 用户提交且重新校验通过
    U->>R: 提交评论或回复
    R->>C: publish
    end
```

1. 按作品路径选择票据，个人社区接口使用独立的用户范围。
2. 在互斥区内复查缓存，避免多个并发调用重复换票。
3. 只在内存保存，身份变更时清空。
4. 读取页面标识、关闭状态及当前用户权限。
5. 主评论支持最新或热门，回复按接口支持的排序单独分页。
6. 列表、回复和个人社区数据分别处理加载错误。
7. 站点禁用、游客、页面关闭或无评论权限时保留可读内容，隐藏或禁用发布入口。
8. 再次核对账号、页面和权限。删除还需对应的删除权限。
9. 仅发送一次，成功后刷新相关讨论，失败保留草稿供用户处理。

**边界与恢复**　只读时不发送测试评论。个人最近动态返回 403 只影响该区域，不能据此清除站点会话。票据获取失败与评论列表为空要分别显示。

### 3.13 用户退出与账号切换

退出先结束当前身份，再允许建立下一段会话。设备资料与账号资料分开清理。

```mermaid
sequenceDiagram
    autonumber
    participant U as 我的
    participant V as 页面状态持有者
    participant A as 站点
    participant S as 账号存储
    participant P as 播放控制器
    U->>V: 确认退出
    V->>A: logout
    A-->>V: 成功或请求失败
    V->>S: 清除本地会话
    S-->>V: 身份变为游客
    V->>P: 停止当前播放
    V-->>U: 返回游客根页面
    opt 切换账号
    U->>V: 重新登录
    end
```

1. 冻结依赖当前身份的新操作。
2. 尝试注销远端会话，使用当前凭证。
3. 网络失败时无法保证服务器已撤销令牌。
4. 在清理路径中执行 `save(null)`，不因远端失败保留本机登录。
5. 清空站点资料和社区票据，丢弃旧账号迟到的结果。
6. 停止旧账号的播放和统计，不自动为下一账号继续。
7. 清理目录返回栈及私有页面，保留设备收藏和本机播放历史。
8. 按 3.2 验证新身份，按需重新加载个人资料。

**边界与恢复**　目录导航历史与播放历史使用不同的数据结构。共享设备上退出后仍可能看到本机历史，应在界面说明其作用范围。


### 3.14 下载、恢复与离线播放

```mermaid
sequenceDiagram
    autonumber
    participant U as 页面与 ViewModel
    participant D as Room
    participant S as 下载服务与仓库
    participant A as 站点与媒体服务器
    participant F as 本地文件
    participant P as 播放数据源
    U->>D: 保存排队任务
    U->>S: 启动前台服务
    S->>D: 查找符合条件的任务
    opt 首次扫描
        S->>A: 分页读取目录、大小和修改时间
        S->>D: 保存子任务快照
    end
    loop 按优先级及空位领取文件
        S->>D: 按站点完整路径查询记录
        S->>F: 校验实际长度或清单及分片
        alt 文件完整且来源未变化
            S->>D: 必要时更新分组和来源信息，复用 URI
        else 新增、缺失、损坏或已更新
            S->>A: 核对身份并请求新地址
            S->>F: 读取暂存长度及强 ETag
            S->>A: 请求完整内容或条件范围
            A-->>S: 200 或匹配的 206
            S->>F: 写入独立文件并校验
            S->>D: 同一事务写入索引并标记子项完成
            S->>F: 清理被替换的旧副本
        end
    end
    S->>D: 完成移除或保留暂停及失败状态
    U->>P: 以逻辑路径加入原有会话
    P->>D: 查询离线索引
    alt 可用
        P->>F: 打开文件或本地清单
    else 在线入口且本地不可用
        P->>A: 重新鉴权并打开媒体
    else 仅限本地
        P-->>U: 提示刷新或重新下载
    end
```

1. 同账号已排队或运行的父目录覆盖子任务。先提交单项或下级再提交上级时，相同文件按路径串行领取，后一个任务复核前一个任务发布的内容。暂停保留暂存内容，取消保留已发布的子项。
   - 比较有效的来源大小与修改时间。普通文件校验实际长度，HLS 验证入口、引用和整包长度，站点清单大小单独比较。无变化时只读目录列表，不调用该文件的地址解析或媒体请求。
   - 来源大小变化或时间变新时重新传输。替换失败保留旧副本，站点删除的条目不自动从本地删除。若大小未变且站点没有提供更新的时间，则无法仅凭列表检测内容变化。
2. 冷启动时恢复排队和运行中的任务。失败与暂停等待用户操作。账号不匹配时要求切回原账号。普通文件支持强 ETag 续传，服务端忽略 Range 时重新写入。点播 HLS 重新鉴权并解析所有清单，按来源版本、重写后的清单和去除常见签名参数的引用计算摘要。摘要一致且分片长度与完成标记相符时复用，否则补传或重建。单个分片写完才改名，所有作品共用两个分片传输名额。直播与加密清单仍不支持。
3. 作品路径作为 mediaId 复用队列、断点、历史与画面偏好。仅限本地的播放策略随队列保存。本地播放不参与站点听音上报。
4. 本地 HLS 由 Media3 按相对路径读取私有分片。下载删除与清缓存分开处理。清理失效文件前重新比对数据库与活跃写入者，仅回收无人引用的私有文件和无任务的断点。公开目录中用户自行管理的文件不参与清理。

#### 3.14.1 订阅与增量入队

```mermaid
sequenceDiagram
    autonumber
    participant J as 用户或系统调度
    participant R as 订阅仓库
    participant A as 站点
    participant D as 资料库
    participant Q as 下载队列
    J->>R: 开始检查
    R->>D: 读取当前身份的有效规则
    R->>A: 在 Wi-Fi 下分页扫描子目录
    A-->>R: 返回名称、大小与修改时间
    R->>D: 查询已观察版本
    alt 初次只建立基线
        R->>D: 保存快照，不下载旧作
    else 有新增、变化或要求补齐
        R->>R: 按媒体类型过滤并按修改时间取本批
        R->>D: 事务提交快照、任务及子项
        R->>Q: 唤醒下载，自动任务只走 Wi-Fi
        Q->>D: 校验并逐文件发布
    end
```

1. 目录路径按段去重，同一身份不能同时订阅父目录和子目录。受密码保护的目录不自动订阅。扫描前后核对身份、网络和规则，未完成的扫描不推进基线。
2. 默认首次只记录版本。开启补下后按修改时间从新到旧分批处理。每次上限可选 1、3、5、10、20 个作品。超额项留待下一轮，未选择的媒体类型只记录版本。新增或同路径大小变化、时间变新的作品可再次入队。
3. 观察记录与离线索引分离。取消、主动删除后相同版本不再触发，失败待在下载任务中重试。系统收回执行时间后，已创建的任务仍可在下次运行时恢复。

#### 3.14.2 边下边播和缓存复用

```mermaid
sequenceDiagram
    autonumber
    participant P as 播放或下载
    participant A as 站点
    participant C as Media3 SimpleCache
    participant M as 媒体服务器
    P->>A: 重新鉴权并获取文件版本
    P->>C: 按账号、路径、版本及字节范围读取
    alt 已提交片段
        C-->>P: 返回本地字节
    else 缺失或其他写入者持锁
        P->>M: 按所需区间读取
        M-->>P: 返回媒体数据
        P->>C: 可写时分段提交
    end
    opt 用户发起下载
        P->>P: 独立保存并校验，成功后发布离线索引
    end
```

1. 已发布作品优先离线读取。任务内播放使用在线队列，继续原下载。可回收的播放缓存与未完成的文件都不作为已下载作品。
2. [MediaBlocks](../../app/src/main/java/dev/asmrmoon/data/cache/MediaBlocks.kt) 使用 Media3 非阻塞缓存读取。单段约 2 MiB。并发读取同一未提交区间时播放器可直接联网，避免下载因播放缓冲让行而互相等待。已有强 ETag 断点仍走原条件续传路径。
3. 缓存键由账号、完整路径、大小和修改时间计算摘要。缺少可靠版本及密码保护的作品绕过缓存。签名 URL 仅由上游持有，重定向元数据只使用逻辑地址。HLS 主清单和子清单保持真实基址，完整未加密点播的分片按作品版本和完整引用摘要共享。签名变化会导致该分片重新读取。直播、密钥及清单不进入磁盘播放缓存。

### 3.15 Google 授权与账号绑定

```mermaid
sequenceDiagram
    actor U as 用户
    participant A as 账号页面
    participant R as 账号仓库
    participant S as ASMR Moon
    participant B as 系统浏览器
    U->>A: 登录或确认绑定
    A->>R: 校验域名关联与站点开关
    R->>S: 请求指定方法的授权入口
    S-->>R: 302 与 Google 授权地址
    R-->>A: 核验地址，临时保存 state 和身份
    A->>B: 打开授权页面
    B-->>A: Android 分派本站 HTTPS 回调
    A->>R: 核验请求来源、方法、身份、时效、state
    R->>S: 交付一次性授权码
    alt 登录
        S-->>R: 登录结果和设备标识
        R->>S: 请求当前身份
        R-->>A: 成功后恢复原入口
    else 绑定
        S-->>R: 第三方账号标识
        R->>S: 核对当前用户并更新绑定
        R-->>A: 刷新账号资料
    end
```

1. 未允许 Android 打开本站链接时引导至默认打开设置。未获得关联时不启动授权。
2. 浏览器与站点处理 Google 登录。客户端不接收 Google 密码，仅接受已发起的授权请求。用户取消、进程重启、回调未送达时需重新发起。
3. 回调必须匹配原有账号、方法、五分钟时限和单次随机值。授权参数不写入日志、导航路径或磁盘缓存。
4. 登录与绑定分别处理。登录写入加密凭据后通过身份接口核验，失败清除该次凭据。绑定更新前再次核验当前身份，不覆盖已有绑定。

## 4. 数据架构

### 4.1 核心领域模型

| 模型 | 标识与含义 | 使用限制 |
| --- | --- | --- |
| MediaEntry / MediaType | 完整逻辑路径和条目类型 | 名称只用于展示。两个作者目录下的同名文件可以同时入队 |
| Page | 单次查询的条目和后续分页信息 | 只合并同一查询与筛选条件下的页 |
| Favorite | 路径、类型、加入时间 | 表示设备收藏。站点收藏另有账号、顺序和游标 |
| MediaItem | `mediaId` 对应逻辑路径 | 临时 URL 只在解析阶段使用 |
| Options / SleepTimer | 模式、倍速及独立的定时规则 | 前两者持久化，定时随进程结束 |
| 讨论和回复 | 页面 ID、评论 ID、父级关系 | 权限按身份和当前页面重新求值 |

路径是站点当前命名空间内的标识。文件移动后旧路径可能失效，不能按文件名自动迁移断点或收藏。

### 4.2 数据模型关系

下图表示跨存储的逻辑关联。只有 `FAVORITE` 对应 Room 表。队列中的顺序由数组下标表达，历史记录按路径去重。

```mermaid
erDiagram
    ENTRY ||--o| FAVORITE : "本地收藏"
    ENTRY ||--o| POSITION : "断点"
    ENTRY ||--o| RECENT : "最近播放"
    QUEUE ||--o{ QUEUE_ITEM : "有序包含"
    ENTRY ||--o{ QUEUE_ITEM : "按路径引用"
    ENTRY {
        string path PK
        string kind
    }
    FAVORITE {
        string path PK
        string kind
        long addedAt
    }
    POSITION {
        string path PK
        long positionMs
    }
    QUEUE {
        string currentPath
    }
    QUEUE_ITEM {
        int ordinal
        string path
    }
    RECENT {
        string path PK
        int rank
    }
```

清空最近播放只移除 `recent`。取消收藏只删除对应收藏关系。这两个操作都不应改变当前时间线，也不会把断点归零。

### 4.3 本地数据库设计

`library.db` 的 [Room v5 结构](../../app/schemas/dev.asmrmoon.data.local.database.LibraryDatabase/5.json) 包含六张表。`offline` 以作品路径为主键，记录 URI、名称、本地大小、下载时间、逻辑目录和私有文件定位信息。可空的 `sourceSize` 和 `sourceModified` 分别记录站点大小（字节）与修改时间（Unix 毫秒）。`transfers` 按任务 ID 保存来源、账号、类型、状态、创建时间、优先级和错误提示。`transfer_files` 以父任务 ID 和完整路径为复合主键，保存来源信息、优先级、状态和错误。子项在运行时仍记为 queued，速率与活跃状态留在内存。已完成、复用、取消的子项不再领取。父任务删除时级联清除明细，已发布文件独立保留。新增的 `subscriptions` 保存账号、范围、类型、单次配额、开关、基线及上次检查结果。`subscription_files` 以订阅 ID 和路径记录观察到的版本，退订时级联清理。`favorites` 表保留以下字段。

| 字段 | SQLite 类型 | 读写规则 |
| --- | --- | --- |
| `path` | TEXT PRIMARY KEY | 按完整路径删除，重复插入忽略 |
| `kind` | TEXT | 按枚举名称保存，改名需兼容旧值 |
| `addedAt` | INTEGER | 设备时间戳，单位毫秒，按降序读取 |

DAO 返回收藏列表的 Flow。写入后观察者收到新列表，重复添加不会重排原记录。

### 4.4 配置与状态持久化

| 持有者 | 持久内容 | 默认值与恢复 |
| --- | --- | --- |
| AppPreferences · DataStore | `playback` 中的 `mode`、`speed`、`appearance`、`grid_enabled` | 默认顺序、1 倍速。旧模式 `ALL` 按顺序播放读取，缺失或未知模式时兼容旧 `repeat_one` |
| PlaybackMemory · SharedPreferences | `paths`、`current`、`position:<path>` | 队列按数组顺序恢复，当前路径必须在队列中，缺省位置为 0 毫秒 |
| HistoryRepository 和 PlaybackMemory · SharedPreferences | `recent`、`sync` | 最近 150 条，最新在前。同步默认开启，实际发送另需有效身份与签名 |
| AccountRepository · 私有存储 | 设备客户端标识、加密会话 | 客户端标识跨启动复用。令牌需解密并通过身份校验 |
| 进程内存 | 睡眠定时、临时签名、社区票据 | 重启后重新建立，不从页面恢复参数中读取 |

位置统一在播放层使用毫秒，在站点统计边界转换为秒。系统时间用于展示收藏先后，单调时钟用于测量间隔，两者不能混算。

### 4.5 数据缓存策略

[ResourceCache](../../app/src/main/java/dev/asmrmoon/data/cache/ResourceCache.kt) 将可丢弃数据放在独立的 `resources.db`，与收藏库分离。先展示可用缓存，再按有效期决定是否更新。用户下拉时跳过有效期。目录按账号隔离，搜索仅在内存缓存。清理缓存保留登录、收藏、历史、断点和 DataStore 中的外观及布局偏好。

| 数据 | 缓存位置 | 有效期 |
| --- | --- | --- |
| 根目录、作者目录、作品目录 | 内存与 Room | 24 小时、6 小时、30 分钟 |
| 搜索 | 内存 | 10 分钟 |
| 作品详情、标签列表、标签作品 | 按账号隔离的内存缓存 | 30 分钟、30 分钟、5 分钟；普通并发请求复用已完成的响应 |
| 公开图片配置 | 内存与 Room | 24 小时 |
| 个人资料、听音统计、站点收藏 | 内存 | 15 分钟、5 分钟、5 分钟 |
| 讨论与评论页 | 内存 | 2 分钟，票据临近过期时更新 |
| 作者图片、视频帧 | Coil 与应用缓存目录 | 图片按 7 天分桶，提取帧保存 7 天，最多 256 项、合计 24 MiB |

目录与搜索共用 32 个内存快照槽位，总计最多 6,000 项。标签作品最多保留 12 份、合计 2,000 项。超出单个内存池总预算的响应只交给当前页面。目录磁盘快照每份最多 1,200 项、256 KiB，写入时撤下已超限的旧快照。设置按目录与元数据、封面图片、视频缩略帧和播放缓存分别统计缓存内容大小。播放缓存使用独立的 512 MiB LRU 空间，清理时保留离线索引、下载断点和订阅规则。清理对应类别同时释放其内存副本。

- **稳定标识先行。** 列表只需路径和展示数据。播放时解析新地址，不将签名 URL 写入历史、收藏或队列。
- **限制复用范围。** 媒体签名最多保留 12 项。社区凭据只有一个槽位，范围或身份变化即失效。封面由 Coil 管理，清图片缓存不影响业务记录。
- **区分空值和过期。** 目标页面刷新失败时保留已加载内容并提示失败。切换账号时先清除前一身份的内容，再加载新数据。

### 4.6 应用版本与数据库版本

[应用构建配置](../../app/build.gradle.kts) 统一维护 `major`、`minor` 和 `patch`，生成显示版本 `major.minor.patch` 和安装序号 `major × 10000 + minor × 100 + patch`。次版本和修订号限定在 0 到 99，结果必须为正且不能超过 Int 上限。例如 `0.2.0` 对应 `200`。发布新版本时检查安装序号递增。

Room 独立管理表结构版本。开发期的 `library.db` 从 v1 更新时允许直接重建，原收藏会清空。从 v2 升到 v3 时只新增两个可空字段，保留全部下载、未完成任务和收藏。首次检查用本地下载时间及普通文件长度作为基准，HLS 跳过未知的远端清单长度，随后补全可用信息。从 v3 升至 v4 新增任务优先级（默认 0）与子任务表，旧任务首次领取时补建明细。从 v4 升至 v5 新增两张订阅表和 transfers.subscriptionId，原任务归属为空并保留为手动任务。重建仅适用于来源版本 v1，后续结构变更需另行确定迁移策略。资源缓存库保持 v1。

## 5. 状态管理与生命周期

### 5.1 单向数据流

以点击收藏为例，作品行上报路径与目标状态，页面状态持有者选择本地或站点仓库，仓库完成写入，页面再从收藏流或服务器确认结果生成新状态。仅对当前操作显示等待。导航、提示和弹窗确认这类一次性动作不随页面重新订阅而重发。

### 5.2 全局状态与页面状态

| 范围 | 唯一来源 | 重建规则 |
| --- | --- | --- |
| 登录身份 | AccountRepository | 读取凭据后校验。待校验期间不显示上一账号的私有数据 |
| 当前播放、队列、缓冲和错误 | 服务内 Player，经控制器观察 | 先接入存活会话，服务新建时才读取快照 |
| 根栈、播放器展开层 | AppShell | 恢复目的地标识，确认仍有当前项后再展开 |
| 目录、查询、筛选、游标 | 目标页面 ViewModel | 以查询条件区分请求，条件变化时忽略迟到的旧页 |
| 拖动预览、按压、局部动画 | Compose 组件 | 手势结束提交一次，切曲或离开时丢弃预览 |

### 5.3 播放器状态机

这是界面展示状态。`Ready` 和 `Playing` 都可对应 Media3 的 `STATE_READY`。实际播放看 `isPlaying`，意图看 `playWhenReady`，还需检查播放抑制原因。错误是单独的播放器事件。

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Buffering : 准备媒体
    Buffering --> Playing : 就绪且实际播放
    Buffering --> Ready : 就绪但未播放
    Playing --> Ready : 暂停或受抑制
    Ready --> Playing : 恢复实际播放
    Playing --> Buffering : 重新缓冲或切曲
    Ready --> Buffering : 跳转后需要加载
    Playing --> Ended : 队列结束
    Ended --> Buffering : 从头播放
    Buffering --> Failed : 解析或读取失败
    Playing --> Failed : 播放错误
    Failed --> Buffering : 用户重试
    Failed --> Idle : 放弃
    Playing --> Idle : 停止
    Ready --> Idle : 停止
```

单曲切换不等于整条队列结束。自动切换由时间线驱动，界面按媒体 ID 更新封面、进度和标题。恢复后处于 Idle 也可以有当前项。

### 5.4 用户认证状态机

`Checking` 包括启动校验及登录后校验。网络故障单独显示，只有明确的身份失效才按失效规则清理已验证会话。

```mermaid
stateDiagram-v2
    [*] --> Guest : 无凭据
    [*] --> Checking : 已保存凭据
    Guest --> SigningIn : 提交登录
    SigningIn --> Guest : 拒绝或取消
    SigningIn --> Checking : 收到候选令牌
    Checking --> Active : 确认为非游客
    Checking --> Guest : 凭据无效或新登录回滚
    Checking --> Unverified : 已有会话暂时无法验证
    Unverified --> Checking : 重试
    Active --> Active : 有效令牌轮换
    Active --> Guest : 主动退出或会话失效
    Unverified --> Guest : 主动退出
```

单次操作被拒绝只更新对应页面。个人社区、站点账号和媒体资源分别判断权限，不能从一张图片请求的失败推断账号已失效。

### 5.5 生命周期与进程恢复

1. **切页或旋转**时解除旧画面绑定，复用控制器。界面停止收集高频位置，服务继续管理播放和定时。
2. **回到前台**时先读当前媒体与实际状态，再绑定画面。若背景中已经切曲，以新曲目为准。
3. **进程重建**时按 3.1 恢复。页面保存参数只负责定位，业务数据重新加载，睡眠定时关闭，播放等待用户操作。
4. **服务销毁**时保存最后快照并释放资源。异常结束不保证执行销毁回调，因此运行中也要周期性保存。


## 6. 外部系统与接口设计

### 6.1 ASMR Moon 与 AList

以站点实际契约为准。文件浏览沿用 AList 的路径语义，账号、收藏、标签和听音统计还包含站点扩展。听听由本机播放与收藏信息合成，不依赖网站首页。

| 接口组 | 典型操作 | 客户端处理 |
| --- | --- | --- |
| 配置与资源 | `settings`、`list`、`search`、`get`、`labels`、`tagged` | 列表按原始页判断是否继续，搜索按返回父路径组装，播放时才解析 |
| 账号 | `login`、`me`、`logout`、`emailPrefs` | 区分登录挑战、身份失效和普通权限不足 |
| 收藏 | `favorites`、`authors`、`favoriteStatus`、`addFavorite`、`removeFavorite`、`moveFavorite` | 服务端决定游标和顺序。筛选视图不允许调整全局顺序 |
| 听音 | `listening`、`playStart`、`playHeartbeat`、`playReplay`、`playEnd` | 个人统计查询与播放上报分别处理，不用本地断点替代服务端时长 |

### 6.2 MoonChat

站点负责签发 `ticket` 和 `userTicket`，社区客户端再携带 Bearer 票据请求数据。作品讨论包括页面、主评论、回复、上下文、表情与名片。个人区域包括个人资料、本人评论、最近动态、通知、未读数和屏蔽列表。发言、投票、删除和举报分别判断权限，保留服务器最终裁决。

`comment_enabled=false` 时仍可尝试读取获准公开的内容。保留发布接口及权限判断，站点重新开放后还需满足页面和用户条件。客户端不能用个人票据替代作品授权。

### 6.3 媒体 CDN

播放数据源先按路径查离线索引，未命中且允许联网时再将逻辑媒体 URI 解析为 HTTPS 请求。播放数据源保留请求位置与范围，支持拖动后的分段读取。HLS 清单派生出的真实分片和密钥请求按原地址处理。同一数据源中，非零偏移的 Range 请求可复用同一身份和路径下 60 秒以内的地址。复用地址被 CDN 以 401 或 403 拒绝时只重新解析一次。首次打开及账号变更后重新鉴权。封面候选链与音视频解析分开，图片失败不触发播放重试。

### 6.4 Android 系统服务

| 系统边界 | 应用责任 |
| --- | --- |
| MediaSession 与系统控制器 | 对外提供当前媒体元数据、可用命令和状态，接收通知、耳机及锁屏操作 |
| 媒体播放前台服务 | 服务管理播放生命周期。Activity 销毁只影响画面和控制器连接 |
| 音频焦点与输出设备 | 交由播放器处理焦点与音频输出变化。拔掉耳机后检查是否暂停 |
| Android Keystore | 持有加解密密钥。令牌无法解密时重新认证，避免落盘明文 |

### 6.5 接口变更与验证

1. 接口变化时，确认请求需要游客身份、站点令牌还是社区票据。测试样例必须脱敏。
2. 同步更新 Retrofit 声明、数据映射和测试，覆盖业务失败、空结果、权限不足和分页边界。
3. 发布、删除、举报等写操作用模拟响应回归。

## 7. 非功能性设计

### 7.1 性能与流畅度

验收场景包括首屏恢复、长列表滚动、播放层展开、切曲、视频收起及返回。按设备刷新率统计帧截止时间。首轮目标为稳定交互丢帧比例低于 5%，主线程无超过 100 ms 的停顿，本地点按在 100 ms 内得到可见反馈。上述指标待真机测量，方法见 [UI 验收规范](ui.md)。

### 7.2 并发与线程调度

界面和播放器命令遵守各自的主线程约束。同步媒体解析在数据源读取线程执行，网络与存储工作避开主线程。查询切换时取消旧任务，合并响应前检查查询标识。票据换发使用互斥锁，统计通过单一消费者保持事件顺序。操作完成时核对账号，避免退出后旧请求重新填充个人页面。

### 7.3 异常处理与容错

| 故障 | 用户可见结果 | 恢复动作 |
| --- | --- | --- |
| 首次加载失败 | 显示具体失败区域，保留根导航 | 重试该区域 |
| 下一页失败 | 保留原列表与滚动位置 | 使用原游标重试，成功后推进 |
| 封面缺失 | 使用下一候选或占位图 | 不阻塞标题和播控 |
| 地址失效或播放中断 | 保留当前项、队列与断点 | 用户重试时重新解析 |
| 统计或社区不可用 | 只提示相关功能受限 | 继续播放，其余区域独立加载 |
| 登录失效 | 关闭依赖身份的写入口 | 返回登录，保留设备资料 |

### 7.4 网络重试与超时

基础 OkHttp 客户端读取超时为 30 秒。该值约束一次读取等待，不能当作完整播放或整个调用的总期限。网络排查先核对应用实际使用的网络、分应用 VPN、DNS 和 TLS。浏览器可达不能证明应用走同一路线。

只读查询允许用户重试。写请求超时可能已经生效，收藏先查状态，评论先查列表。应用层不盲目自动重发。取消任务时向上传递取消信号，避免离开页面后显示错误。

### 7.5 安全与隐私

不记录密码、验证码、令牌、社区票据、媒体签名及完整临时链接。日志排障尽量使用服务名、操作、状态码和耗时。账号退出清除本地凭据和账号级缓存。设备收藏和最近播放独立保留，清历史与关闭听音同步分别提供操作。测试样例只使用虚构身份。

### 7.6 内存与电量管理

列表按需解码封面，避免同时保留多张原尺寸图片。位置刷新只驱动可见的进度与时间区域，页面不可见时停止界面轮询。定时任务只在设置后运行，统计按有效播放时间合并。视频收起释放画面绑定，维持同一个音频会话。

## 8. 工程组织

### 8.1 项目目录结构

工程使用单个 `:app` 模块。源码和 JVM 测试都从 `dev.asmrmoon` 开始，目录名与 Kotlin 包名一致。

```text
app/src/main/java/dev/asmrmoon/
  MainActivity.kt                  桌面、最近任务与外部路由入口
  MoonActivity.kt                  Compose 宿主与画中画
  MoonApp.kt                       进程级组装
  data/
    remote/                        站点、社区接口和网络客户端
      dto/                         媒体、账号、评论、收藏、统计传输对象
    local/                         加密会话与存储接口
      database/  dao/  entity/     两个 Room 库各自的声明、查询与实体
      preferences/                 外观、网格、倍速与播放模式
    cache/                         资源快照、内存缓存与视频帧
    repository/                    媒体、目录元数据、账号、收藏、历史、评论
  model/                           媒体条目、分页、偏好、账号与评论模型
  domain/                          作者识别、媒体筛选和候选图片规则
  playback/                        服务、控制器、状态、队列、取流、定时与统计
  download/                        下载服务、订阅检查、进度通知与取消
  ui/
    navigation/                    根导航、共享状态组装与弹层分发
    theme/  components/            主题与通用控件
    listen/  world/  mine/         听听、世界、我的
    search/  author/  detail/      搜索输入、作者头图与详情
    player/  library/  settings/   播放器、资料库、设置
    account/  community/           登录、个人中心和讨论
  util/                            媒体类型、路径、时间格式
```

[数据库快照](../../app/schemas/) 随数据库类的包路径保存。资料库为版本 5，资源缓存库为版本 1。历史沿用 `queue` 的 `recent` 键。世界根目录固定使用列表，其余资源页共用布局偏好。网格开关优先读 `grid_enabled`，缺失时沿用 `grid_authors`。目录和队列保留站点顺序。

用 draw.io 编辑 `figures/*.drawio`，按原画布导出同名 2 倍 PNG。源图与预览一起更新。

### 8.2 状态归属与功能入口

[MoonScreen](../../app/src/main/java/dev/asmrmoon/ui/navigation/MoonScreen.kt) 提供主题与图片配置，[AppShell](../../app/src/main/java/dev/asmrmoon/ui/navigation/AppShell.kt) 管理三个根栈和全局播放器。[MoonViewModel](../../app/src/main/java/dev/asmrmoon/ui/navigation/MoonViewModel.kt) 在 Activity 生命周期内组装四个共享状态持有者，协调账号切换、缓存清理和封面配置。它们共享同一个 viewModelScope，切页不会重复连接播放服务。

| 状态持有者 | 职责与生命周期 |
| --- | --- |
| [PlayerState](../../app/src/main/java/dev/asmrmoon/ui/player/PlayerState.kt) | 持有唯一控制器连接、播放选项、队列跳转与定时入口 |
| [AccountState](../../app/src/main/java/dev/asmrmoon/ui/account/AccountState.kt) | 恢复账号、登录和退出、资料与听音时长缓存 |
| [LibraryState](../../app/src/main/java/dev/asmrmoon/ui/library/LibraryState.kt) | 订阅收藏及历史，持有站点收藏操作状态 |
| [SettingsState](../../app/src/main/java/dev/asmrmoon/ui/settings/SettingsState.kt) | 管理外观、全局网格和听音同步开关 |
| [BrowseViewModel](../../app/src/main/java/dev/asmrmoon/ui/world/BrowseViewModel.kt) | 每个导航条目独立持有 BrowseUiState、请求任务、分页与缓存代次 |

目录、作者和搜索复用 [BrowseScreen](../../app/src/main/java/dev/asmrmoon/ui/world/BrowseScreen.kt) 的分页与下拉刷新。[AuthorHeader](../../app/src/main/java/dev/asmrmoon/ui/author/AuthorHeader.kt) 和 [SearchField](../../app/src/main/java/dev/asmrmoon/ui/search/SearchField.kt) 只接收展示参数与回调。查询文本、筛选和滚动位置随导航条目保存。设置和个人中心是独立导航目的地。

### 8.3 依赖管理

构建配置见 [根构建脚本](../../build.gradle.kts) 和 [应用构建脚本](../../app/build.gradle.kts)。沿用现有 Compose 和 Media3 依赖组合。使用 Navigation Compose，单独验证根栈恢复和系统返回。依赖由 MoonApp 组装，在测试中替换网络、存储和时钟边界。首轮保留现有依赖注入方式。

### 8.4 测试架构

| 层次 | 已有基础 | 重构回归重点 |
| --- | --- | --- |
| 纯规则 | QueueTest、MoonlightTest、ResourcePolicyTest、FeatureTest | 路径去重、播放边界、定时、听听合成与评论权限矩阵 |
| 数据与会话 | MediaRepositoryTest、CatalogRepositoryTest、AccountRepositoryTest、SiteFavoriteRepositoryTest、MediaUrlResolverTest | 空页、迟到响应、令牌轮换、排序冲突与账号隔离 |
| 组件与导航 | 计划补充 Compose 测试 | 根栈恢复、拖动取消、重复打开通知和只读状态 |
| 服务与设备 | 真机回归 | 锁屏、耳机、焦点打断、进程重建、视频交接与覆盖安装 |

[现有测试](../../app/src/test/java/dev/asmrmoon/) 可通过 `./gradlew :app:testDebugUnitTest` 运行。构建及设备操作见 [项目说明](../../README.md)。用模拟服务覆盖写入和失败分支，真机默认只读验证。

## 9. 架构决策与演进

### 9.1 关键架构决策

| 决策 | 原因 | 代价与约束 |
| --- | --- | --- |
| 单 Activity、三个根栈 | 每个入口保留自己的上下文 | 需明确跨栈跳转、重复点击和返回次序 |
| 单一播放服务 | 锁屏、通知和页面始终控制同一队列 | 界面必须处理连接中、重连和无活动项 |
| 按逻辑路径持久化 | 避免临时地址过期破坏恢复 | 文件迁移后原路径可能不可用 |
| 设备与站点收藏分离 | 游客可离线管理收藏，账号切换不串写 | 需要分别标明状态与失败范围 |
| 先按包分责 | 复用当前工程和测试，降低迁移成本 | 编译期隔离有限，评审时需检查依赖方向 |

### 9.2 当前架构与目标架构差异

三个根栈、设置与个人中心二级页、独立目录状态、共享播放连接和分层数据包均已落地。后续应优先补充导航和服务测试，并逐步将直接调用 Player 的控件收敛到控制器。保留单个 MediaSession、现有接口鉴权和存储格式。

### 9.3 后续扩展方向

| 阶段 | 可独立交付的改动 | 验收条件 |
| --- | --- | --- |
| 1 | 主题、通用组件、三个根栈和旧入口映射 | 覆盖安装后账号、收藏、历史、倍速与断点可用 |
| 2 | 全局播放层、队列、定时与视频 | 切页、锁屏、旋转、耳机控制和视频收起都延续同一会话 |
| 3 | 听听、世界、搜索、作者与详情 | 游客首启、空历史、混合目录、重名作品和滚动恢复通过 |
| 4 | 我的、收藏、历史、账号与社区 | 收藏互不串写，退出清理生效，评论只读和局部 403 可独立处理 |
| 5 | 大字体、横屏、无障碍与性能 | 按 [界面规范](ui.md) 记录真机、构建、指标与未解决问题 |

每阶段保持工程可启动、可回退。自建歌单、跨设备进度同步、定时渐弱和分时推荐单独评估。新增能力先确认数据来源、授权与存储成本，再开放页面入口。
