# 数据模型与存储

[架构总览](arch.md) · [界面规范](ui.md)

## 1. 本地存储模块

Room 保存本地收藏、下载任务与离线索引，DataStore 保存收藏位置、模式与速度，独立的 `playlists` DataStore 串行保存歌单名称和有序逻辑路径，SharedPreferences 保存轻量恢复快照和加密凭据。每份数据只经负责组件写入。页面可订阅变化，不直接拼接存储键。

## 2. 核心领域模型

| 模型 | 标识与含义 | 使用限制 |
| --- | --- | --- |
| MediaEntry / MediaType | 完整逻辑路径和条目类型 | 名称只用于展示。两个作者目录下的同名文件可以同时入队 |
| Page | 单次查询的条目和后续分页信息 | 只合并同一查询与筛选条件下的页 |
| Favorite | 路径、类型、加入时间 | 表示设备收藏。站点收藏另有账号、顺序和游标 |
| MediaItem | `mediaId` 对应逻辑路径 | 临时 URL 只在解析阶段使用 |
| Options / SleepTimer | 模式、倍速及独立的定时规则 | 前两者持久化，定时随进程结束 |
| 讨论和回复 | 页面 ID、评论 ID、父级关系 | 权限按身份和当前页面重新求值 |

路径是站点当前命名空间内的标识。文件移动后旧路径可能失效，不能按文件名自动迁移断点或收藏。

## 3. 数据模型关系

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

## 4. 本地数据库设计

`library.db` 的 [Room v6 结构](../../app/schemas/dev.asmrmoon.data.local.database.LibraryDatabase/6.json) 包含六张表。`offline` 以作品路径为主键，记录 URI、名称、本地大小、下载时间、逻辑目录和私有文件定位信息。可空的 `sourceSize` 和 `sourceModified` 分别记录站点大小（字节）与修改时间（Unix 毫秒）。`transfers` 按任务 ID 保存来源、账号、类型、状态、创建时间、优先级和错误提示。`transfer_files` 以父任务 ID 和完整路径为复合主键，保存来源信息、优先级、状态和错误。父子任务分别保存 `pausedAt`，文件明细另存 `downloadedBytes`、`totalBytes` 和 `updatedAt`。子项在运行时仍记为 queued，速率与活跃状态留在内存。已完成、复用、取消的子项不再领取。父任务删除时级联清除明细，已发布文件独立保留。新增的 `subscriptions` 保存账号、范围、类型、单次配额、开关、基线及上次检查结果。`subscription_files` 以订阅 ID 和路径记录观察到的版本，退订时级联清理。`favorites` 表保留以下字段。

| 字段 | SQLite 类型 | 读写规则 |
| --- | --- | --- |
| `path` | TEXT PRIMARY KEY | 按完整路径删除，重复插入忽略 |
| `kind` | TEXT | 按枚举名称保存，改名需兼容旧值 |
| `addedAt` | INTEGER | 设备时间戳，单位毫秒，按降序读取 |

DAO 返回收藏列表的 Flow。写入后观察者收到新列表，重复添加不会重排原记录。

## 5. 配置与状态持久化

播放队列、历史和歌单保留原有 JSON 格式。读取时逐条检查类型和媒体路径，跳过损坏条目，整条记录无法解析时仅忽略该记录。读取过程不覆盖原始内容。当前曲目缺失时恢复到第一条有效曲目，仍等待用户主动播放。

| 持有者 | 持久内容 | 默认值与恢复 |
| --- | --- | --- |
| AppPreferences · DataStore | `playback` 中的 `mode`、`speed`、`appearance`、`grid_enabled` | 默认顺序、1 倍速。旧模式 `ALL` 按顺序播放读取，缺失或未知模式时兼容旧 `repeat_one` |
| 播放缓存时长 | `playback` 中的 `forward_buffer_minutes` | 按整数分钟保存，范围 1–5。旧安装缺少此键或数值无效时读作 3，不覆盖播放模式、速度或断点 |
| AppPreferences · 下载 | `downloads_wifi`、`downloads_limit`、`downloads_results`、`downloads_retention_days` | 默认允许移动网络、同时下载 2 个文件、关闭结果通知、暂停断点保留 3 天。详见[断点管理](downloads.md#3-断点恢复与空间管理) |
| PlaybackMemory · SharedPreferences | `paths`、`current`、`position:<path>` | 队列按数组顺序恢复，当前路径必须在队列中，缺省位置为 0 毫秒 |
| HistoryRepository 和 PlaybackMemory · SharedPreferences | `recent`、`sync` | 最近 150 条，最新在前。同步默认开启，实际发送另需有效身份与签名 |
| AccountRepository · 私有存储 | 设备客户端标识、加密会话 | 客户端标识跨启动复用。令牌需解密并通过身份校验 |
| 进程内存 | 睡眠定时、临时签名、社区票据 | 重启后重新建立，不从页面恢复参数中读取 |

位置统一在播放层使用毫秒，在站点统计边界转换为秒。系统时间用于展示收藏先后，单调时钟用于测量间隔，两者不能混算。

## 6. 数据缓存策略

视频封面和画幅共享版本索引。新收到的站点列表按会话与路径摘要记录大小和修改时间，最多保留 2048 项。搜索缺失字段沿用已知值。版本变化后，旧帧与旧画幅不再命中，暂停视频也会重查比例。离线封面仍按本地文件保存时间区分。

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

## 7. 应用版本与数据库版本

[应用构建配置](../../app/build.gradle.kts) 统一维护 `major`、`minor` 和 `patch`，生成显示版本 `major.minor.patch` 和安装序号 `major × 10000 + minor × 100 + patch`。次版本和修订号限定在 0 到 99，结果必须为正且不能超过 Int 上限。例如 `0.3.0` 对应 `300`。发布新版本时检查安装序号递增。

Room 独立管理表结构版本。开发期的 `library.db` 从 v1 更新时允许直接重建，原收藏会清空。从 v2 升到 v3 时只新增两个可空字段，保留全部下载、未完成任务和收藏。首次检查用本地下载时间及普通文件长度作为基准，HLS 跳过未知的远端清单长度，随后补全可用信息。从 v3 升至 v4 新增任务优先级（默认 0）与子任务表，旧任务首次领取时补建明细。从 v4 升至 v5 新增两张订阅表和 transfers.subscriptionId，原任务归属为空并保留为手动任务。从 v5 升至 v6 原地增加暂停时间和进度列。旧暂停记录从升级时起计时，已下载字节由首次冷启动校正。重建仅适用于来源版本 v1，后续结构变更需另行确定迁移策略。资源缓存库保持 v1。
