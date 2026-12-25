# 音视频播放

[架构总览](arch.md) · [界面规范](ui.md)

## 1. 媒体播放模块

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

播放器的普通视频、全屏和系统画中画共用一个 MediaController。AppShell 切换视频输出位置，并通过 SystemBarAppearance 统一管理系统栏。横屏手势导航只隐藏底部手势条，全屏隐藏全部系统栏。退出全屏时按当前窗口恢复，画中画期间交给系统处理。Activity 管理画中画参数，全屏展示层管理播放方向。PlaybackMemory 按逻辑路径保存画面偏好。PlaybackService 在存在受支持的音轨时按偏好停用视频轨道，恢复画面时重新启用。服务保留约 30 秒的回退缓冲，按关键帧边界回收。解码器初始化失败时 Media3 尝试后备解码器，运行中失败且存在候选时，每种 MIME 在同一服务内最多自动重新准备一次。PlaybackService 使用本地缓存帧生成带月亮角标的媒体元数据封面。

[播放缓冲策略](../../app/src/main/java/dev/asmrmoon/playback/StreamLoadControl.kt) 为音频、视频和仅听模式共用向前预读目标。用户在「我的 → 设置 → 播放缓存时长」选择 1 至 5 分钟，默认 3 分钟，移动网络与 Wi-Fi 一致。播放服务订阅偏好，在下一次加载决策时使用新值。调高后可继续补充，调低后保留已读数据，播放位置与队列不变。

常速时达到目标后停止预读，剩余缓冲低于目标减 30 秒时恢复。加速时按倍速提高恢复阈值，最高为所选目标。起播、卡顿恢复和按轨道计算的内存上限沿用 Media3 默认策略。实际缓冲还会受码率、剩余时长、网速和分片边界影响，播放缓存时长不改变磁盘缓存容量。

## 2. 视频画幅恢复

1. `PlaybackController` 只采纳当前视频轨的显示尺寸。Media3 已处理旋转，按像素宽高比修正后直接用于展示。`PlaybackService` 在首帧或尺寸变化时异步记录真实比例，后台切歌也能更新。
2. 迷你条恢复队列时优先读本地画幅索引。旧版未建立索引的作品可以从未裁切的本地缩略帧头部取得比例。站点封面可能经过裁切，不作为尺寸来源。
3. 展开暂停视频且仍无画幅时，等待 500 ms 让已有取帧任务先行，再按需读取元数据。探测复用缩略帧的路径锁、鉴权和分段读取预算，得到尺寸即停止，不调用播放器的准备、播放或定位操作。收起、切歌或开始播放时取消等待。
4. 播放详情、全屏与画中画共用解析结果。尺寸未知时，16∶9 只用于布局占位，保持当前全屏方向。媒体就绪后实测比例优先，退出全屏或进入画中画时恢复原方向策略。

迷你条、播放详情和全屏通过 MediaController 的 `bufferedPosition` 读取当前作品的实际缓冲终点。播放或仍在加载时定期采样，暂停且预读停止后由会话事件唤醒。切换作品、拖动定位及总时长未知时，时间轴不推测已读范围，也不计入队列下一首的缓冲。

## 3. 画中画与最近任务

进入画中画时，系统将栈顶 MoonActivity 移入小窗，主任务保留 MainActivity。从最近任务返回时，入口优先找回原有宿主，避免创建第二个播放器界面或重新准备媒体。根页返回将主任务移到后台，避免再次触发入口。

1. 视频可见时，MoonActivity 将作品显示名交给入口绘制 [PlayerTaskPreview](../../app/src/main/java/dev/asmrmoon/ui/player/PlayerTaskPreview.kt)。Android 11 及以上允许下层预绘制，前景播放器仍完整覆盖底层。离开视频后关闭预绘制。
2. 手动进入时，入口等待静态预览完成一帧再将主任务移到后台，避免桌面保存空窗口。预览只绘制本地山水图和作品信息，无需播放地址或第二个视频输出。
3. 仅在点击「小窗播放」时，MoonActivity 根据画幅和当前视频区域请求进入画中画。Home 手势和切换应用不触发小窗，后台播放由 PlaybackService 维持。

## 4. 播放器状态机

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

## 5. 音视频播放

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
3. 同队列点播时比较纯离线约束与目标最近打开的本地 URI。约束一致且来源未变时直接定位或恢复，保留缓冲与随机顺序。其他曲目完成下载不触发整队重建。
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

**边界与恢复**　单项文件失效、损坏或解码回退耗尽时，允许短暂等待后切换到下一项，连续最多跳过两首。断网且下一项不可离线播放、权限错误、暂停、单曲循环或本首结束定时均停止自动跳过。仅展开播放器不重建队列。

自动跳过只让指定的下一首继承本轮失败计数。用户手动重试、另选作品或切换队列后独立计数。随机模式下再次点播来源列表时，先核对原始顺序和当前成员，再按真实时间线定位，保留已安排的下一首。

## 6. 播放队列与自动切歌

播放服务按当前条目、播放模式、视频连播偏好及睡眠定时统一计算曲末暂停。视频连播默认开启，关闭后音频仍按原模式继续。临时加速不写偏好。外部播放需用户确认，普通下载只读授权单个文件，在线资源重新解析临时地址，不传账号凭据。仅离线的 HLS 不向外授权分片目录。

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
4. 「本首结束」定时优先暂停。顺序播放使用 Media3 的 `REPEAT_MODE_ALL`，播放到队尾后自动回到第一首，手动切歌也沿用时间线的首尾索引。仅有一首时仍自动重播，控制器禁用手动切歌。单曲循环使用 `REPEAT_MODE_ONE`。进入随机播放时保留当前项，将其余条目打乱后放到后方。队列、通知和锁屏共用实际顺序。原序保存在 `originalOrder`，退出随机时排除已删除项，并在末尾追加新作品。
5. 手动换曲保留旧进度，自动完成时旧断点清零。
6. 同路径自动重播由统计器识别为 replay，不重复新增历史行。
7. 切换封面时按路径校验迟到结果。

**边界与恢复**　自动进入下一首沿用 Media3 的默认起点，当前代码没有对每次自动切歌另行读断点。手动选曲、恢复队列才明确读断点。列表翻页和切换页面不会自动追加曲目。

## 7. 后台播放与系统媒体控制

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

**边界与恢复**　系统回收进程后按[冷启动流程](navigation.md#7-应用冷启动与状态恢复)恢复。主动结束服务时先保存快照，再释放 MediaSession 和 ExoPlayer。不能仅凭页面不可见判定播放完成。

## 8. 播放进度保存与断点续播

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
2. 仅在播放列表结构变化时提取路径和离线标记，时长更新和 HLS 清单刷新不触发重建。进程内保留最新快照，后台合并连续变更，按序写入队列与当前路径。
3. 按路径保存位置。自然结束的曲目清零，避免下一次从结尾开始。
4. 重建时读取当前路径，在已保存的队列中查找索引。
5. 校验路径和索引，舍弃无效项，避免将旧索引套到新列表上。
6. 只重建时间线。冷启动不会主动出声。
7. 经会话准备并播放，实际读取时重新解析媒体地址。

**边界与恢复**　已有活动会话时直接连接。异常终止可能丢失最后一次采样后的进度，队列无法恢复时保留可浏览的历史入口。

## 9. 听音时长统计与上报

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

## 10. 睡眠定时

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
6. 在自动切歌前暂停。切换作品时取消本首结束规则，固定时长继续倒计时。
7. 检查暂停原因，手动暂停不消耗本首结束规则。
8. 仅清除匹配的规则，让下一次播放恢复原有循环行为。
9. 开启渐弱后，服务按剩余 30 秒与原始会话增益计算音量。曲末模式按实际倍速折算，时长未知时跳过渐弱。暂停、取消和拖回窗口外时恢复原增益，设备音量保持不变。

**边界与恢复**　进程重建后默认关闭。面板重新打开时读取服务共享状态，不另起一个控制播放的计时器。
