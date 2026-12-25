# 账号与会话

[架构总览](arch.md) · [界面规范](ui.md)

## 1. 用户认证模块

**身份入口**　邮箱注册和找回按用途请求验证码，提交前复核站点开关。Google 登录通过系统浏览器进行，回调域名为 asmrmoon.com，需用户允许 Android 链接关联。账号仓库只接受游客发起的登录请求和有效期内的一次性 state。仅向固定站点回调交付授权码，解析 AList 返回的结构化消息，不执行脚本。校验 /me 后才更新登录状态。新增 Google 绑定由网站完成。

**资料和安全**　登录时在写入加密令牌的同一个偏好事务中写入设备标识摘要。轮换令牌保留摘要，注销时同步清除。恢复旧会话时允许读设备列表，找不到本机时禁止远程退出。退出设备前仓库重新获取会话列表核对目标。用户名和密码修改保留已有第三方绑定，成功后清除本地会话。图片选择器的 URI 在本机采样、转正并重新编码，用户确认后才上传。

[SecureSessionStore](../../app/src/main/java/dev/asmrmoon/data/local/SecureSessionStore.kt) 使用 Keystore 中的 AES 密钥和 GCM 加密令牌。安装级 Client-Id 与用户身份分离。只在内存处理密码和动态验证码。登录使用站点约定的摘要，仍须 HTTPS。

登录返回的令牌先用于身份核验，通过 `me` 才发布有效用户名。响应头轮换令牌时比较请求发出时的令牌与当前值，过期响应不得覆盖更新。已有实现用“已保存的账号”表示断网等待核验，目标替换为独立状态，避免把占位文字误认为真实身份。恢复路径见[冷启动流程](navigation.md#7-应用冷启动与状态恢复)。

个人中心使用 `GET /api/me/listening` 返回的等级、门槛与计入时长。Listening.levelInfo 将相邻等级之间的每一段映射到等长圆弧，段内比例为（计入秒数 − 本级门槛）÷（下级门槛 − 本级门槛）。计算只使用 played_seconds，不重复加奖励或结转。剩余时长向上取整至分钟。等级不参与社区权限判断。

[TierIcon](../../app/src/main/java/dev/asmrmoon/ui/components/TierIcon.kt) 将账号和社区用户的 `tier`、等级详情的 `level` 映射到应用内矢量图。图标取自 [ASMR Moon](https://asmrmoon.com/) 个人中心和社区共用的 SVG，保留原始路径、视口和填充规则。按[站点等级表](https://asmrmoon.com/api/public/analytics/tier-names)的编号，1–4 依次对应月球基地、猎鹰五号、猎鹰九号和星舰。称号和门槛仍由接口提供，图标不依赖额外请求。新等级上线后先显示文字，核对图标再补充映射。资源访问所需等级不作为用户等级使用。

## 2. 用户认证状态机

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

## 3. 用户登录与身份认证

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

## 4. 令牌轮换与会话失效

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

## 5. Google 授权与账号绑定

```mermaid
sequenceDiagram
    actor U as 用户
    participant A as 账号页面
    participant R as 账号仓库
    participant S as ASMR Moon
    participant B as 系统浏览器
    U->>A: 使用 Google 登录
    A->>R: 确认域名关联后请求登录
    R->>S: 复核站点开关并请求登录授权入口
    S-->>R: 302 与 Google 授权地址
    R-->>A: 核验地址，临时保存 state 和发起时间
    A->>B: 打开授权页面
    B-->>A: Android 分派本站 HTTPS 回调
    A->>R: 核验请求来源、方法、身份、时效、state
    R->>S: 交付一次性授权码
    S-->>R: 登录结果和设备标识
    R->>S: 请求当前身份
    R-->>A: 成功后恢复原入口
```

1. 未允许 Android 打开本站链接时引导至默认打开设置。未获得关联时不启动授权。
2. 浏览器与站点处理 Google 登录。客户端不接收 Google 密码，仅接受已发起的授权请求。用户取消、进程重启、回调未送达时需重新发起。
3. 回调仅接受登录方法 `sso_get_token`，验证五分钟时限和单次随机值。已登录时拒绝回调。授权参数不写入日志、导航路径或磁盘缓存。登录写入加密凭据后通过身份接口核验，失败清除该次凭据。
4. 「绑定 Google」仅显示网站绑定提示，不发起授权或修改资料。用户在网站完成绑定后，可在「资料与安全」下拉刷新。解除绑定仍需用户确认，仓库核对当前身份与绑定状态后清空绑定。

## 6. 用户退出与账号切换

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
8. 按[登录流程](#3-用户登录与身份认证)验证新身份，按需重新加载个人资料。

**边界与恢复**　目录导航历史与播放历史使用不同的数据结构。共享设备上退出后仍可能看到本机历史，应在界面说明其作用范围。
