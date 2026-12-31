# 工程组织与回归测试

[架构总览](arch.md) · [界面规范](ui.md)

## 1. 项目目录结构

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
      preferences/                 外观、网格、倍速、播放模式与下载偏好
    cache/                         资源快照、内存缓存与视频帧
    repository/                    媒体、目录元数据、账号、收藏、历史、评论与下载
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

[数据库快照](../../app/schemas/) 随数据库类的包路径保存。资料库为版本 7，资源缓存库为版本 1。历史沿用 `queue` 的 `recent` 键。世界根目录固定使用列表，其余资源页共用布局偏好。网格开关优先读 `grid_enabled`，缺失时沿用 `grid_authors`。目录和队列保留站点顺序。

用 draw.io 编辑 `figures/*.drawio`，按原画布导出同名 2 倍 PNG。源图与预览一起更新。

## 2. 数据仓库模块

| 当前组件 | 对外能力 | 约束 |
| --- | --- | --- |
| [MediaRepository](../../app/src/main/java/dev/asmrmoon/data/repository/MediaRepository.kt) | 目录与搜索分页 | 保留站点顺序，按原始行数判断下一页 |
| [CatalogRepository](../../app/src/main/java/dev/asmrmoon/data/repository/CatalogRepository.kt) | 详情、标签、作者与封面配置 | 详情缓存剔除临时地址和签名 |
| [FavoriteRepository](../../app/src/main/java/dev/asmrmoon/data/repository/FavoriteRepository.kt) | 本地收藏流与增删 | 写入 Room，不触发站点收藏 |
| [HistoryRepository](../../app/src/main/java/dev/asmrmoon/data/repository/HistoryRepository.kt) | 最近播放、去重与清空 | 最近 500 条，本次起播标识只存内存 |
| [AppPreferences](../../app/src/main/java/dev/asmrmoon/data/local/preferences/AppPreferences.kt) | 外观、全局网格、模式与倍速 | 复用 playback DataStore |
| [SiteFavoriteRepository](../../app/src/main/java/dev/asmrmoon/data/repository/SiteFavoriteRepository.kt) | `page`、`contains`、`change`、`move` | 游标来自服务器原始末行，按作者筛选时不能改全局顺序 |
| [AccountRepository](../../app/src/main/java/dev/asmrmoon/data/repository/AccountRepository.kt) | 恢复、认证、身份验证、退出 | 唯一站点令牌写入者 |
| [CommentRepository](../../app/src/main/java/dev/asmrmoon/data/repository/CommentRepository.kt) | 页面讨论、个人信息流、未读数、清理票据 | 页面凭据和个人凭据按用途隔离 |
| [OfflineLibrary](../../app/src/main/java/dev/asmrmoon/data/repository/OfflineLibrary.kt) | 下载、订阅、进度恢复、离线索引与空间管理 | 按完整路径发布，保护活跃写入者和已下载作品 |

目录、标签文件和站点收藏需要不同的 DTO 适配器。目标统一向页面提供领域条目和可继续加载的标记，保留各自原始页码或游标。不能用展示行数猜测服务端还有多少项。站点收藏操作状态当前由 [SiteState](../../app/src/main/java/dev/asmrmoon/ui/library/SiteState.kt) 持有。

## 3. 依赖管理

构建配置见 [根构建脚本](../../build.gradle.kts) 和 [应用构建脚本](../../app/build.gradle.kts)。沿用现有 Compose 和 Media3 依赖组合。使用 Navigation Compose，单独验证根栈恢复和系统返回。依赖由 MoonApp 组装，在测试中替换网络、存储和时钟边界。首轮保留现有依赖注入方式。

[系统密码管理器](account.md#31-系统密码管理器)使用 AndroidX Credentials。应用清单对两项不适用的检查做了局部豁免。第三方客户端不声明与网站共享密码，因而没有 `asset_statements`。Android 8–13 仅使用 Autofill，无需旧版 Play 服务适配库。如果将来获得站点的凭据共享授权或把选择器扩展到旧系统，应重新核对 `CredManMissingDal` 和 `CredentialDependency`。

## 4. 性能与流畅度

验收场景包括首屏恢复、长列表滚动、播放层展开、切曲、视频收起及返回。按设备刷新率统计帧截止时间。首轮目标为稳定交互丢帧比例低于 5%，主线程无超过 100 ms 的停顿，本地点按在 100 ms 内得到可见反馈。上述指标待真机测量，方法见 [UI 验收规范](ui.md)。

## 5. 并发与线程调度

界面和播放器命令遵守各自的主线程约束。同步媒体解析在数据源读取线程执行，网络与存储工作避开主线程。查询切换时取消旧任务，合并响应前检查查询标识。票据换发使用互斥锁，统计通过单一消费者保持事件顺序。操作完成时核对账号，避免退出后旧请求重新填充个人页面。

## 6. 内存与电量管理

列表按需解码封面，避免同时保留多张原尺寸图片。位置刷新只驱动可见的进度与时间区域，页面不可见时停止界面轮询。定时任务只在设置后运行，统计按有效播放时间合并。视频收起释放画面绑定，维持同一个音频会话。

## 7. 测试架构

| 层次 | 已有基础 | 重构回归重点 |
| --- | --- | --- |
| 纯规则 | QueueTest、MoonlightTest、ResourcePolicyTest、FeatureTest | 路径去重、播放边界、定时、听听合成与评论权限矩阵 |
| 数据与会话 | MediaRepositoryTest、CatalogRepositoryTest、AccountRepositoryTest、SiteFavoriteRepositoryTest、MediaUrlResolverTest | 空页、迟到响应、令牌轮换、排序冲突与账号隔离 |
| 组件与导航 | [NavigationSmoke](../../app/src/androidTestUiSmoke/java/dev/asmrmoon/NavigationSmoke.kt) | 根栈保留、多选退出、设置与系统返回 |
| 服务与设备 | 真机回归 | 锁屏、耳机、焦点打断、进程重建、视频交接与覆盖安装 |

[现有测试](../../app/src/test/java/dev/asmrmoon/) 可通过 `./gradlew :app:testDebugUnitTest` 运行。构建及设备操作见 [项目说明](../../README.md)。用模拟服务覆盖写入和失败分支，真机默认只读验证。

### 7.1 离线界面回归

`uiSmoke` 使用独立应用 ID `dev.asmrmoon.uitest`，没有网络权限、桌面入口或外部分享入口。[SmokeApp](../../app/src/uiSmoke/java/dev/asmrmoon/SmokeApp.kt) 在内存中返回固定目录，未定义的请求直接失败。平台 Instrumentation 通过界面文字和按钮说明操作真实页面，无需账号、密钥或额外框架。

在专用、保持解锁的设备上运行，先将 `ANDROID_SERIAL` 设为对应的设备序列号。测试会短暂申请音频焦点，只操作独立安装包，保留原应用及数据。

```sh
./gradlew -PuiSmoke=true :app:assembleUiSmoke :app:assembleUiSmokeAndroidTest
adb -s "$ANDROID_SERIAL" install -r -t app/build/outputs/apk/uiSmoke/app-uiSmoke.apk
adb -s "$ANDROID_SERIAL" install -r -t app/build/outputs/apk/androidTest/uiSmoke/app-uiSmoke-androidTest.apk
adb -s "$ANDROID_SERIAL" shell am instrument -w dev.asmrmoon.uitest.test/dev.asmrmoon.NavigationSmoke
```

可在 `am instrument -w` 后加入 `-e stage local-migration` 单独验证 v6 到 v7。测试按已发布的 v6 快照创建临时库，通过 Room 迁移并核对原六张表，再写入本机文件和目录，重开数据库检查关联。

导航变更对照[导航与返回验收矩阵](navigation-checklist.md)选择用例。以下阶段均运行在无网络权限的独立验收包中，使用 `-e stage` 指定单个名称。

| 阶段名 | 核验内容 |
| --- | --- |
| `playlist-drag` | 按住歌单和作品的更多按钮拖动，切换排序后核对自定义顺序。多选同时加入两张歌单和本地收藏，再验证队列双向调序及暂停状态 |
| `origin`、`navigation-tabs` | 历史的不同入口、底栏主动选来源、切换无关入口和复点回根 |
| `updates`、`navigation-recreate` | 最近更新、作者、查看更多作者、横竖屏和 Activity 重建后的筛选与滚动位置 |
| `navigation-predictive` | 在听听 → 历史 → 目录中推进返回至 50%，取消后检查原条目，再次推进并提交，只返回历史 |
| `navigation-player`、`navigation-detail` | 播放器页签、切歌失效、导入目录，长详情进入讨论后核对评论入口的屏幕位置 |
| `navigation-overlay` | 通过播放器进作者目录再选根目录，连续两次转发播放通知后退回原阅读位置，队列仍暂停 |
| `navigation-video` | 静音分享预览退出后恢复队列与断点，展开播放器、全屏视频、切换比例与倍速并逐层关闭 |
| `navigation-tags`、`favorite-origin` | 标签全集与直达的不同路径、收藏作者名单及筛选 |
| `navigation-login`、`navigation-downloads` | 登录取消与成功后回原分组、下载设置两种来源 |
| `login-passwords` | 使用随机临时凭据向 Compose 派发填充，隔离系统密码库。核验动态码排除、取消选择、失败重试、首次保存、退出再登录、免重复保存及拒绝更新后保留登录 |
| `navigation-cold`、`navigation-external` | 冷启动资源链接、热启动目录与文件链接、消息通知 |

预测返回用例向实际宿主的返回分发器注入进度，检查前后页面的生命周期与条目身份。系统边缘识别需在正常包另做手势验证。Activity 重建与系统回收进程分开记录。

指定 `-e stage download-recovery` 验证默认网络仍连通时的域名解析故障、待发布文件首次读长、断点追加和暂停保护。指定 `-e stage navigation` 或 `-e stage navigation-list` 分别验证网格和列表中的历史菜单、目录跳转、搜索返回与单条删除。指定 `-e stage history-press` 或 `-e stage history-large` 验证晨光常规字号和月夜 1.6 倍字号下的历史副标题、标签内外按压反馈与作者跳转。

指定 `-e stage download-actions` 检查列表与网格的下载勾位于名称下方、历史删除保留文件、图标排序与三种下载删除确认。`-e stage 5` 验证社区消息与评论标签的点击与横滑切换、分页失败重试、设置回写和一次返回。`-e stage comments-focus` 验证铃铛进入讨论后的定位、已读和返回。 `-e stage 6` 验证订阅首次检查、权限、分批入队和 Wi-Fi 续传。`-e stage subscription-row` 核对订阅列表的长路径、类型与编辑入口。

指定 `-e stage queue-window` 核对同曲去重、500 条历史上限及独立的前序位置。依次运行 `queue-dynamic` 和 `queue-resume` 验证千项来源、30 条待播、插队与冷恢复。依次运行 `queue-rewind` 和 `queue-restore` 验证暂停时通过系统控制器跨轮往返、清空历史与重启保持位置。`mini-swipe` 双向拖过整个内容区，按住 1.2 秒比对当前媒体、封面与控制键位置，再分别检验拉回取消和松手仅切一首。

通过时输出 `ASMRMOON_UI_OK`。再次执行最后一条命令可重复回归。

1. 从听听进入世界，验证目录部分选中后补齐全选、再次点按清空勾选、退出多选、重复批量收藏以及跨一级页面保留子目录。从「我的收藏」检查视频空结果、显示全部、音频筛选和排序菜单。游客切换到站点收藏时取消登录，应回到本地列表。
2. 在网格和列表中分别按住 750 ms、1250 ms，检查超过系统长按阈值后提前松手不触发播放，满 1 秒进入多选。还原网格开关，验证菜单、设置页和一级页面的系统返回行为。
3. 建立暂停的两曲队列，检查分享确认前无请求、点播前不读媒体。播放内存生成的六分钟静音 WAV，在同一会话中验证预读从三分钟补充到五分钟。退出后校验原顺序、索引、断点、暂停状态与历史。
4. 打开样本文本与图片，核验三种字幕的出现、消失和回退。展开并收起音频播放器，再次检查播放位置与暂停状态。
5. [下载回归](../../app/src/uiSmoke/java/dev/asmrmoon/DownloadSmoke.kt) 在独立进程内使用 Room 内存库和临时私有文件，构造文件已发布而索引尚未提交的状态，验证冷启动补登、单项恢复与兄弟项暂停时间、截断文件重新入队，以及千项目录的计数与明细。Android 10 及以上还在系统下载目录创建唯一命名的临时样本，移动后核对旧索引的删除保护，最后仅清理验收包创建的样本。
6. 用暂停的视频条目打开全屏队列，检查窗口标题无关闭按钮、单项移除仍可用。返回先关闭队列，再分别退出全屏和播放器，最后恢复验收包原有的两曲队列。
7. 方向验收使用已知画幅的横向视频。验收包只移除入口的外部意图过滤器，保留正常版的旋转配置。锁定竖屏后分别通过退出按钮、系统返回和画中画展开后返回，检查播放详情回到竖屏、系统仍锁定竖屏。另检查横屏进入与自动旋转，确认退出后没有残留强制方向。
8. 混合播放验收需在独立包先导入 90 秒的静音样本 `Moon-Audio.m4a` 和 `Moon-Video.mp4`。依次指定 `-e stage local-playback` 和 `-e stage local-restore`，分别验证四种来源按序播放、拖动后进度推进及重新启动后的暂停位置。两项依赖手动授权，不随默认套件运行。
9. 保持上述暂停队列，继续运行 `-e stage local-library` 和 `-e stage local-library-restore`。前者在独立包创建混合歌单和本地收藏，后者重启后只读核对歌单次序、收藏类型、历史、标题和断点。站点替身检查请求中是否含本机标识、文档授权地址或样本文件名。
10. 手动授权测试文件夹，核对单选与目录合并、同名文件共存、按艺术家搜索和批量收藏。替换或移走测试样本后下拉刷新，再从失效项重新定位，检查保留原断点。移除文件夹后检查单独导入项与原件都还在。

带阶段参数可单独复测故障场景。以下命令验证本地播放来源。

```shell
adb -s "$ANDROID_SERIAL" shell am instrument -w -e stage 2 dev.asmrmoon.uitest.test/dev.asmrmoon.NavigationSmoke
```

| stage | 验收范围 |
| --- | --- |
| 1 | 下载恢复、移走文件的删除保护、断点保留策略的确认和取消 |
| 2 | 菜单入队、同路径插队、详情点播、文件失效时的媒体请求次数及实际来源 |
| 3 | 结尾前暂停、定时自然结束、回拖、换曲重播、停止后单击恢复 |
| 4 | 虚构账号的异常资料、临时错误、切换后的旧响应和明确失效 |
| 5 | 站内消息翻页重试、通知设置切页、筛选与未筛选时的收藏排序请求 |
| 5-guest | 紧接阶段 5 独立运行，验证模拟账号退出后冷启动仍为游客 |
| 6 | 模拟周期检查与续传交错启动和撤回，注入 Wi-Fi 中断及恢复，核对断点、调度次数与手动任务隔离 |
| 6-search | 临时旋转验收窗口，使用系统软键盘检查收起键盘后保留搜索词、范围和结果 |
| theme-system、theme-night、theme-day | 从跟随系统开始依次执行，每次新进程核对上次保存的选项，再切到下一项，最后恢复跟随系统。配合冷启动录制检查月夜首屏没有晨光过渡帧 |
| listen-press | 竖屏下按住截断标题、头像和封面，核对全名浮层、图外采样点与图内反馈，横滑取消后不导航或取流 |
| listen-preview | 横滑到第 15 位作者和第 15 条最近播放，核对收藏归组后仅预览 10 项，常规字号下相邻收藏行中心距为 52 dp |
| download-mark | 在暂停的目录中检查已完成和已复用作品的勾位于路径左侧，按住下载设置图标时比较图标与热区边缘的像素 |
| resource-list、resource-list-night、resource-list-large | 晨光与月夜常规字号、月夜 1.6 倍字号下，检查月夜底栏渐变末色是否延伸到手势区，核对目录与本机文件的标题独占首行、长短署名或格式与大小同排。检查顶栏、日期、行高和独立触控区，点按日期下缘、更多和收藏，验证无误触且可撤销 |
| favorites | 双标签横滑、单项取消免确认、本地和站点收藏跨层浏览、听听预览、列表和网格返回、跨层筛选、跨页分组下拉刷新、移除父目录后的子项恢复及详情爱心来源隔离 |
| favorite-recovery | 排序期间断网，原游标下拉重试，进入长列表末尾分组并返回，核对标题纵向偏移在 4 dp 以内 |
| offline-update | 播放 400 秒静音 HLS 时发布新版，清理闲置空间后跳至 350 秒，检查停止、回收、重开和同队列切歌回切 |
| offline-repair | 删除 HLS 尾片和截断 WAV，核对离线拒播、在线回退、损坏标记、页面重下与修复后离线播放 |

## 8. 设计原则

1. **一个播放会话。** 服务持有唯一 ExoPlayer。页面、视频窗口、耳机、通知和锁屏都控制同一条时间线。
2. **每类数据有明确归属。** 播放位置以服务为准，持久化断点用于恢复。本地收藏与站点收藏分开写入，听音统计以站点结果为准。
3. **页面按用户任务划分。** 听听组合本机内容，世界浏览真实目录，我的管理个人内容和账号。不接入网站首页，不因某个分区失败阻塞整页。
4. **先显示本地数据，再请求必要的远端数据。** 页面只持有可恢复的标识和展示状态。可查看历史不等于已缓存媒体。
5. **网络边界即凭据边界。** 站点令牌、社区票据与媒体签名各有用途。账号切换必须清空旧账号的短期状态。
6. **渐进迁移。** 保留服务、逻辑路径和已有存储格式。只有存在复用、组合或独立测试需求时才抽取用例。

## 9. 关键架构决策

| 决策 | 原因 | 代价与约束 |
| --- | --- | --- |
| 入口与 Compose 宿主分工、三个根栈 | 每个入口保留自己的上下文 | 需明确跨栈跳转、重复点击和返回次序 |
| 单一播放服务 | 锁屏、通知和页面始终控制同一队列 | 界面必须处理连接中、重连和无活动项 |
| 按逻辑路径持久化 | 避免临时地址过期破坏恢复 | 文件迁移后原路径可能不可用 |
| 设备与站点收藏分离 | 游客可离线管理收藏，账号切换不串写 | 需要分别标明状态与失败范围 |
| 先按包分责 | 复用当前工程和测试，降低迁移成本 | 编译期隔离有限，评审时需检查依赖方向 |

## 10. 当前架构与目标架构差异

三个根栈、设置与个人中心二级页、独立目录状态、共享播放连接和分层数据包均已落地。后续应优先补充导航和服务测试，并逐步将直接调用 Player 的控件收敛到控制器。保留单个 MediaSession、现有接口鉴权和存储格式。

## 11. 分阶段回归与后续扩展

| 阶段 | 可独立交付的改动 | 验收条件 |
| --- | --- | --- |
| 1 | 主题、通用组件、三个根栈和旧入口映射 | 覆盖安装后账号、收藏、历史、倍速与断点可用 |
| 2 | 全局播放层、队列、定时与视频 | 切页、锁屏、旋转、耳机控制和视频收起都延续同一会话 |
| 3 | 听听、世界、搜索、作者与详情 | 游客首启、空历史、混合目录、重名作品和滚动恢复通过 |
| 4 | 我的、收藏、历史、账号与社区 | 收藏互不串写，退出清理生效，评论只读和局部 403 可独立处理 |
| 5 | 大字体、横屏、无障碍与性能 | 按 [界面规范](ui.md) 记录真机、构建、指标与未解决问题 |

每阶段保持工程可启动、可回退。跨设备进度同步和分时推荐单独评估。新增能力先确认数据来源、授权与存储成本，再开放页面入口。
