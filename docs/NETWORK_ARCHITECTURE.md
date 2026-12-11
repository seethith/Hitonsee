# Kujira-Manga 网络架构

基线为 canary `37832d9472cf590df2692e41a0f10e3254be2646`，参考 Shelf `ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1`，基线 SDK 为 JMComic-Api-Java 1.1.8，第三轮使用 v1.1.13。

## 基线调用链与故障点

| 客户端 | 入口与职责 | 连接及身份 |
| --- | --- | --- |
| Retrofit | `RetrofitNetworkHomeDataSource` → `ComicService` 首页推荐，`RemoteSettingRepositoryImpl` → `RemoteSettingService` 远端设置。`BaseUrlInterceptor` 按推荐服务端点重写地址，`TokenInterceptor` 签名，`ResponseConverterFactory` 读取业务码并解密。 | DoH、共享连接池、HTTP 缓存，无登录 Cookie。 |
| 内置 JMComic API | `EmbeddedComicDataSource`、评论、收藏、通知和账号经 `EmbeddedClientManager` 使用 `JmApiClient`。内容语言由 `LanguageAwareJmApiClient` 处理，`EmbeddedOfficialApiRequest` 保留 SDK 时间戳并更新签名与表单格式。 | SDK 建立独立 HTTP 客户端，应用注入 DoH。共享业务客户端与候选登录客户端 Cookie 容器独立。 |
| 封面 | Coil → `CoverImageHostResolver` → CDN 健康排名。 | 独立 Dispatcher，共享池，Coil 和 HTTP 缓存。 |
| 阅读器 | `ComicReadViewModel` → `ComicRepository` → `EmbeddedComicDataSource` 获得图片列表，再由 `ReaderImagePipeline` → `ReaderSourceLoader` → `ReaderRemoteFetcher` 下载。 | 复用 CDN 排名、DoH、连接池、有限并发对冲。原始图片、解码后 JPEG 及 Bitmap 分层缓存。 |
| 保底下载及元数据 | `EmbeddedComicDataSource` 保底图片流，应用更新元数据及 APK 下载各自派生客户端。 | DoH，生产路径注入连接池，业务超时独立。 |
| DNS 引导 | `DohManager` 选择 DoH 解析器，DoH 传输使用引导 IP 或系统 DNS 获得解析器地址。 | 应用主动开启 DoH 后，查询失败不会自动降级到系统 DNS。 |

SDK `JmApiClient.updateDomains()` 从内置域名配置服务器获取和解密动态列表，失败时沿用 `JmConstants.DEFAULT_API_DOMAINS`。基线 `EmbeddedDomainPinning` 将 SDK 列表缩为一个节点，达到连续失败阈值才恢复候选，且 HEAD 探测判断的是 HTTP 可达性。SDK 拦截器仍能对方法进行重试。API 的 HTTP 200 不保证业务成功、有效密文或可用图片。

`getPhoto()` 读取章节数据和独立加扰模板，再将模型写入 SDK 缓存，空列表也能缓存。`getComicRead()` 独立获取阅读数据，含总页数和加扰元数据。`JmPhoto.images()` 与 `JmAlbum.images()` 来自 SDK 对 `images` 字段的解析。SDK 随机选初始 CDN 并拼接 `/media/photos/<id>/<file>`，阅读器和封面用现有健康排名重写可识别的 CDN host。原列表回退把章节请求的异常压成空列表，丢失了错误类别和请求线路。

会话由 `UserManager` 跟踪账号代次，候选登录解出响应字段 `s` 并生成 AVS，`SecureCookieStorage` 提交登录快照。收藏远端查询和变更经过会话门控，`FavoriteStore` 管理本地 Room 快照。基线通过为可信 API 域复挂 AVS 来延续会话，可能把旧域会话送至新域。共享 SDK 客户端刻意不写入用户名缓存，避免其内部用缺失的密码自动登录并重放。评论获取与提交走相同会话机制，但只有读取适合重放。

阅读器以 `ReaderImageHostManager` 记录 CDN 成功和失效，`ReaderRemoteFetcher` 对慢可见页可有限对冲，`ReaderImageDecoder` 解码并依 `ReaderScramble` 重组条带。`ReaderImageDiskCache` 管理解码缓存，源缓存、Bitmap LRU、预取计划和相同请求合并已有独立生命周期。基线探活主要使用 HEAD，回调直接取消了共享 HTTP Dispatcher；错误图片与损坏缓存也需要在缓存和路由层区分。

## Shelf 源码核对

`lines.rs` 发带签名的 GET `/categories` 并检查 HTTP、JSON 和业务码，冷启动并发查找可用线路，限制切换次数并保存成功线路。`jm_client/client.rs` 封装 GET 和 POST 路由。`session.rs` 给每个域独立保存 AVS，并对恢复登录做单飞和冷却。`reader.rs` 并行取得章节与加扰数据并预热首图。`config.rs` 和 `NetworkSettings.vue` 将线路、测速和偏好串到设置。Kujira 继续使用自身 SDK 的动态候选和已有 CDN 排名、缓存，并为有副作用的请求保留单次发送语义。

## 增强版调用链

### 内置 API

EmbeddedClientManager 使用 SDK 的默认候选起步，随后读取 SDK 解密的动态候选快照。第三轮将 JMComic-Api-Java 升级到 Maven `v1.1.13`。SDK 初始化使用独立客户端，防止配置初始化异常关闭业务客户端的请求调度器。EmbeddedApiRoutingInterceptor 继续接管业务请求的路径重写、重试及健康记录。普通网络推荐的 Retrofit 客户端仍走原有端点配置。候选来源与发布配置核对见 [JMComic 上游线路来源核对](./NETWORK_UPSTREAM_SOURCES.md)。

启动时在后台并行探测，最多同时探测两条线路。动态候选在首次探测后变化时补测。重新探测使用签名的 GET /setting，验证 HTTP、JSON、业务码和解密后的设置对象。探测走无 Cookie、无 HTTP 缓存的 DoH 客户端。线路状态记录最近成功时间、耗时、失败类别与冷却，持久化最近成功 host 和手动优先 host。手动选择把该 host 提升到首位，符合条件的 GET 仍可自动回退。

普通 GET 每次最多尝试三个未冷却的 host，单次连接和读超时各为 5 秒，总调用上限 17 秒。DNS、TLS、超时、传输、HTTP 408/5xx、5xx 业务码以及格式错误可触发换线。业务拒绝和会话失效保留原业务语义。冷却从 10 秒递增至 80 秒，到期后节点可再次参与。已全部冷却时立即报告无可用线路，手动探测可以提前恢复可用线路。HTTP 读重试前关闭中间响应。修改类请求只选一个 host，禁用 SDK 重试、重定向和 OkHttp 对请求体的重发。

重写 host 后补充内容语言、WebView User-Agent、时间戳签名和官方表单格式。由 OkHttp 完成透明 gzip 解压，应用检查 JSON 业务响应，SDK 继续完成一般接口的模型解析。

### 章节图片列表

EmbeddedComicDataSource 通过 EmbeddedChapterReader 走同一个内置 API 客户端，按 host 请求 /chapter，需要时读取 /chapter_view_template。随后用 SDK 公共解析器生成 JmPhoto。备用 /comic_read 独立解析为 JmAlbum，采用它自己的图片和加扰参数。绕开 SDK 会缓存空 JmPhoto 的读路径，只有有效列表更新下载保底索引。

| 结果 | 行为 |
| --- | --- |
| DNS、TLS、超时或传输失败 | 记录类型。DNS 和 TLS 失败时，跳过同一 host 上的另一个阅读端点。 |
| HTTP 错误 | 按状态码记录。服务器要求等待时跳过同一线路的备用接口。 |
| 业务拒绝 | 保留业务码，按确有恢复可能的类型决定是否换线。 |
| 密文、JSON 或结构异常 | 记为响应解析失败，允许有界恢复。 |
| 图片为空 | 两种接口都明确声明该章节为零页时结束。空数组、缺少页数或 SDK 的缺项标记仍可试备用线路。空结果不更新线路健康。 |
| 有有效图片 | 使用本次命中端点的图片和加扰元数据，更新章节接口首选。 |

章节最多比较两条 API 线路，可在现有冷却规则许可时复查一条备用线路。带有有效 `Retry-After` 的线路继续等待。单次端点调用限时 6 秒，总预算 24 秒。章节请求要求缓存重新验证并避免存储。用户取消时取消进行中的 OkHttp 调用。读取未成功时可直接在阅读页重试。

### 会话与修改操作

活动账号的 Cookie 和 JWT 存储在原有加密认证记录中，JWT 按 host 登记且有各自的时效。HTTP 请求校验可信 HTTPS 且 Cookie 域精确命中。没有对应 AVS 时，读取和写入均先经现有会话门控。候选登录绑定目标 host，只提交该 host 从登录 JSON 获得的 AVS。自动恢复时经账号和代次校验，同账号已验证的其他 host 会话继续保留。账号切换或注销仍按原有验证与撤销路径提交。早期 JWT 仅在原记录能够确定唯一对应 host 时沿用。

AuthenticatedEmbeddedClient 对读请求最多换一次已选中的其他 host。恢复由 UserManager 以账号和 host 管理单飞与冷却。HTTP 401 或业务 401 可重建当前 host 的认证，允许安全的读取重试。写入若已开始发送，则恢复后由用户决定下一次操作。同一收藏或订阅操作内的写后补读失败，也不会触发前面的写入重放。评论提交保留 SDK 传输和业务确认，适配已恢复会话中 SDK 没有内存用户名的情况。

### CDN、DoH 与诊断

API 线路与 CDN 排名相互独立。CDN 候选由现有默认配置、可信动态 SDK host 及已配置图片线路提供。图片探测请求现有公共封面样本的前 32 字节，校验图片签名并记录 TTFB。资源 404 和单个无效样本不触发主机冷却。读取路径先核验 HTTP、长度、明确非图片的 MIME 和可解码图片格式，再提交源缓存。解码缓存损坏时删除条目，回到源文件缓存或网络。封面继续走 Coil，阅读器保留可见页优先、请求合并、Bitmap LRU 和磁盘缓存。

可见页最多尝试两条镜像，后台最多三条。对冲中只有一个响应完整读取，提前关闭落后响应并归还许可。单网络槽设备仍加载实际的首个可见页，并维持单路下载。默认网络或主要链路参数变化时，应用更新 DNS 解析器和缓存代次、清退空闲连接，并调度 API 和 CDN 重新评估。

设置中的「网络诊断与 DoH」显示实际 API host、自动或手动优先线路、业务探测状态和 CDN 状态。一键诊断检查真实 DNS 解析、签名 API 配置接口、实际 CDN 样本与已保存会话的只读收藏查询。报告可在应用中查看或复制，包含 host、分类、时间与延迟，省略账号标识、URL 参数、解析 IP、响应正文、认证头和 Cookie。

## 第二轮测试版调整

只读 API 若收到 HTML 404，可以在既有 GET 预算内尝试其他线路。评论、收藏和登录分别记录各自的接口可用性。其他接口仍可使用这一 host。明确的 JSON 404 保留业务语义，错误响应正文由本地错误文字替代。收藏和评论的解密结果在进入 SDK 宽松的分页解析器前检查必要字段。

登录发送前先探测候选的收藏接口以验证协议响应。每次用户登录只提交一次 POST。收藏优先选已有精确域会话的线路，启动暂时失败时允许已有会话的后续只读操作再次确认。账号会话探测和收藏读取关闭 SDK 收藏缓存。

章节元数据慢于 175 ms 时可与模板请求重叠。全进程只有一个额外的预探模板许可。快路径有加扰元数据或无图时取消不再需要的模板。阅读器用合并后的真实首个可见页请求代替预热 HEAD，后台预取只用剩余窗口，优先给可见页留出请求许可。足够大的有效图片将实际传输耗时纳入 CDN 排名。

Debug 版的「真机网络测试」汇集只读检查和用户操作产生的分类事件。每类最多记录 20 条并保存在进程内，长章节读图不会挤掉其他类别的内存记录。字段由事件类型控制，省略请求正文、响应正文、账号信息和完整 URL。复测方法见 [真机网络复测](./NETWORK_FIELD_TEST.md)。

## 第三轮架构调整

- **发现与业务传输。** v1.1.13 的初始化失败会关闭其 HTTP Dispatcher。应用在独立无凭据连接上执行初始化，以 SDK 解出的候选更新业务线路。固定域的登录候选也不运行 SDK 初始化和自动重发。APP 配置镜像和网页发布页的用途见 [上游来源核对](./NETWORK_UPSTREAM_SOURCES.md)。
- **登录与会话。** 显式登录用已验证的真实 API 响应或签名的公开设置接口选线。匿名收藏返回 500 不再决定能否登录。每次提交只发送一次登录 POST，发送、完成与写入均校验账号和网络代次。后台恢复只在已验证会话收到明确的认证拒绝时对原 host 发起，优先用其他已有的同账号会话继续读取。
- **接口健康。** 登录、收藏、评论、漫画详情的服务端错误按接口和 host 冷却。DNS、TLS、超时等连接错误才在多个接口间共享。HTML 401 也归类为接口错误，避免触发重新认证。
- **收藏快照。** 在一条已认证线路内完成分页并核对总数、重复条目和显式收藏夹目录。瞬时 5xx 受限重试同一页。持续失败时，只在另一个已经登录的 host 上从第一页重读一次。账户不变且完整后才写入 Room。漫画详情作为独立阶段补齐，旧的完整详情保留至有效新数据到达。
- **CDN 诊断。** 优先用最近成功的真实图片做小范围样本。URL 保存在内存中。资源缺失、Range 不受支持与线路失败分别显示。成功读图记录和样本结果独立保存。

## 第四轮架构调整

- **收藏协议和会话。** 只读 `/favorite` 显式发送页码、收藏夹和收藏时间排序，缺省时使用 `page=1`、`folder_id=0` 和 `o=mr`。同账号手动登录成功后保留其他已验证 host 的会话。每个分页快照均来自同一个已认证 host，换线后从第一页重读。
- **接口重检。** 漫画详情、章节图片列表、收藏和漫画订阅各自记录接口状态。没有可用候选时，对符合冷却条件的候选可发起一次只读重检，同一接口同一时刻最多一路，进程最多两路。收藏及订阅重检要求已有同域会话。服务端有效的 `Retry-After` 继续生效。漫画订阅失败仅在详情的订阅区显示，重试按钮发起状态查询。
- **同步诊断。** 真机网络测试在报告顶部记录最近一次真实收藏同步的范围、页码、分阶段结果、实际请求线路与会话异常。后续只读诊断独立计时和记录，图片流量或清空本轮事件不会覆盖同步摘要。摘要仅保存在当前进程。

## 第五轮架构调整

- 收藏同步报告记录接口声明总数、实际读到的唯一条目和本机提交数量。收藏网格的计数来自相同筛选查询，并额外展示未筛选的本机总数。收藏越过首批条目后，Room 更新沿当前位置重取，详情补齐以事务批量写入。
- 稳定可见的封面允许在滚动时开始下载。传输许可按设备内存档位分配，解码仍遵循滚动与可见性门控。标准封面 CDN 使用独立的较短超时，排队中的任务获准下载时重新核对线路冷却。磁盘预热仅在可见任务空闲时运行，视口变化可取消。
- 真机报告记录最近的列表封面获取排队、HTTP 传输、解码和就绪。这些是独立阶段的最近样本，可能来自不同图片。诊断仅保存分类、主机、状态与耗时，不记录漫画 ID 或图片 URL。

## 第六轮架构调整

- 收藏读取保留响应声明的总数和可选的页容量。分页继续读取有新条目的短页，按首次出现去重，只有独立扫描读足稳定声明的总数才做完整对账。总数变化、空页或重复尾页可在线路内从第一页重新核对一次。分页状态与前一次失败会分别写入诊断摘要。 [Shelf 收藏读取与去重](https://github.com/Slumber999/JMComic-Shelf/blob/ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1/src/mobile/screens/FavoriteScreen.vue#L432-L484)
- 普通收藏同步遇到分页不完整时可补入已读取的全部收藏条目，保留原有收藏、所属文件夹、顺序和上次完整同步记录。退出本地模式前则须先核验完整的远端收藏，未通过时保留待同步操作。
- 手动登录期间认证请求等待候选会话提交。公开设置探测和收藏接口单独处理 HTTP 冷却。新提交的同域会话可对短暂冷却的收藏接口做一次受限重检，服务端的 `Retry-After` 仍然生效。只读诊断选择已有同域会话的可用线路。

## 第七轮架构调整

- 受信 HTTPS `/favorite` GET 要求缓存重新验证并避免存储。手动刷新先按同一已认证线路验证收藏快照。如果条目和顺序与本机一致，等待 1.5 秒后复核同一线路的首页。与首次读取的总数或首页 ID 顺序有差异时，用新的首页接着验证剩余页面。对账前检查本机成员顺序，防止覆盖刷新期间的变更。
- 同步期间的显式刷新合并成一次后续任务，保留选择的收藏范围和已排队的强制刷新。账号变更或切换到本地模式时清理队列。
- 脱敏报告记录手动首页复核和对账增减。只读首页诊断使用正式同步的收藏解析器，显示同域线路的服务端总数和实际返回条数。

## 第八轮架构调整

- 手动刷新和快速复核仍看到同一列表时，可在其完成 4 秒后复核首页，第一次延时复核仍无变化再等 8 秒复核一次。等待期间释放同步槽，新的一轮同步会取消旧的等待。延时复核选择已有会话的线路，一次完整扫描固定在同一线路。
- 延时复核携带当前账号、范围和完整成员顺序。成员顺序有变化即跳过，提交前再次检查。总数或首页发生变化时才读取剩余分页，保留本机收藏夹目录。复核失败保留上次同步状态，后续等待不会触发重新登录。
- 报告记录收藏首页的 OkHttp 响应来源、有效的 HTTP `Age` 和受限的上游缓存提示。传输层来源与上游提示分别展示，诊断字段不会改变选线或提交条件。

## 第九轮架构调整

- Shelf 安卓刷新清除页面列表缓存，在当前窗口并行读取两页，并在后台更新收藏索引。Kujira 手动刷新先校验首页，页容量已知且页面保持完整时，每批最多并行读取两页。页码顺序、唯一条目和总数校验用于提交完整本地快照。发生重叠、容量不明或重读时回到逐页读取。 [Shelf 安卓收藏页](https://github.com/Slumber999/JMComic-Shelf/blob/ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1/src/mobile/screens/FavoriteScreen.vue#L432-L494)
- 单次收藏写入核对服务端返回的增删方向。结果与用户操作一致时，将本机成员变更和账户专属回执写在同一 Room 事务。对账时旧列表在三分钟内无法撤销这些写入。全量、普通和部分对账均应用此保护。过期后继续按远端结果对账。Room 5→6 增加回执表，保留旧收藏和下载数据。

## Test 10

- 手动刷新「全部收藏」时，具有明确页容量的有效首页可以先把新发现的收藏加入列表顶部。提交时校验本机成员顺序和账号代次，保留原有条目、所属文件夹和写入回执。完整排序、移除和同步成功记录仍等待分页核验。
- 详情展示与收藏列表共用 Room 成员状态。详情响应更新漫画数据时保留当前漫画的本机收藏状态。服务器明确返回实际写入方向时，按实际结果更新本机并记录回执。
- 自动 API 探测将一次无 Cookie 的公开设置请求放在实际 API 连接池上，以复用建连结果。使用原有探测次数和响应校验，后台进行。
- 列表封面的显示解码只为缩略图任务保留只读文件描述符。单并发后台任务读取原图并生成 WebP，最多保留四个待处理源。清除缩略图缓存后，之前的任务无法重新发布文件。

## Test 11

- 已知长度至少 512 KiB 的可见图片，在当前网络的两条线路都有近期正文实测且预计主线路能节省至少 1.2 秒时，可多等主线路响应头最多 600 毫秒。沿用现有请求预算，选中一条线路后读取正文。
- 脱敏报告在摘要中分别保留最近章节请求、最近失败、换线恢复和慢图传输。支持记录各接口的实际线路、尝试序号、总耗时、首包和可测正文耗时。

## Test 13 / Test 15 网络与资源全栈升级（对齐 JMComic-Shelf）

- **统一高可用 API 节点池**：将 JMComic-Shelf 验证的 6 条主力线路（`www.cdnbea.net`、`www.cdnhth.net`、`www.cdnhjk.net`、`www.cdnutc.cc`、`www.cdngwc.net`、`www.cdngwc.club`）与 SDK 动态发现线路合并去重（过滤 `www.cdnutc.me`），同步纳入 Retrofit 首页推荐池与内置 API 路由池；启动与切网探测并发提升至 4 路。
- **短冷却与无锁死回退**：端点冷却由 30s 缩短至 12s，全局退避封顶 30s；扩展 `COMMENTS`/`SETTINGS` 冷却探针，无绑定 GET 全部本地冷却时兜底放行最早到期线路（仍严格尊重服务端 `Retry-After`）。
- **认证接口自动换线与按需重登**：参考 Shelf `client.rs`，当已认证线路遭遇 HTTP 5xx/超时/传输故障时，`AuthenticatedEmbeddedClient` 自动切换到健康备用可信线路，经 `AuthenticatedRequestGate.establishSessionOnHost` → `UserManager.establishSessionOnHost`（`AuthAttemptOrigin.FAILOVER_RECOVERY`，复用单飞锁、单域退避冷却与 `preserveOtherHosts = true`）建立新域会话并继续完成请求，避免单条坏线路把用户锁死在 500/冷却循环。
- **收藏刷新闭环**：显式手动/强制刷新前在当前已认证线路上串行执行哨兵漫画 `468984` 的 `toggle + revert`（首线遇 5xx 触发换线重登；已换线仍受非网络策略拒绝时降级普通 GET）。缓存失效成功后跳过慢速跨线/`o=mp` 对比、单本校验与延时复核，按最多 4 页并发拉取并在列表对账完成后立即结束前台旋转，缺失漫画标签详情移至后台协程补全。
- **图片 CDN 节点池与封面/阅读器提速**：将 Shelf 6 条黄金图片 CDN（`cdn-msp2/cdn-msp/cdn-msp3.jmapiproxy2.cc`、`cdn-msp2/cdn-msp3.jmapiproxy1.cc`、`cdn-msp3.18comic.vip`）置顶于 `JM_IMAGE_HOSTS` 并将健康池上限扩至 18、冷却缩至 30s，彻底解决此前 `jmapiproxy2.cc` 被截断丢弃的问题；封面加载开启 `retryOnConnectionFailure(true)`，提升网络/磁盘/解码并发并收紧单次封面超时（4s/6s/10s）加快坏 CDN 切换；阅读器空图响应支持附带 `?ts=` 破缓存重试一次。

## Test 16 进阶网络架构升级

- **双轨网络层统一路由（Retrofit + 内置 API 共享健康排名）**：`RetrofitModule` 将 `BaseUrlInterceptor` 延迟绑定至 `EmbeddedClientManager.rankedPublicApiBaseUrls()` 与 `recordPublicEndpointOutcome(...)`，使首页推荐 / 远端设置等公开 Retrofit 请求直接复用实时健康排名并回写成功/失败与延迟样本，消除静态配置与动态路由的割裂。
- **Peak EWMA 负载均衡与时间衰减 CDN 评分**：参考 Finagle / Linkerd，`EmbeddedDomainPinning` 为每条 API 线路引入时间衰减 Peak EWMA（$\tau = 30\text{s}$）、在途请求数 `inflight` 与衰减错误率，综合代价 `base * (1 + inflight) * (1 + 4 * decayedErr)` 在延迟骤升时即时响应并均衡并发负载；`JmImageHostHealthManager` 为 CDN 首包（TTFB）与正文速率引入时间衰减 EWMA（$\tau = 60\text{s}$），让历史波动平滑衰减。
- **冷启动与慢首包阶梯并发抢跑（Staggered Hedged GET）**：借鉴 Happy Eyeballs 与 Google *The Tail at Scale*，`EmbeddedApiRoutingInterceptor` 对无会话绑定的公开只读 GET 请求启用阶梯并发对冲（冷启动未验证线路延迟 300ms、热态 1.2s 启动次选线路抢跑），胜出者立返并取消慢请求；写操作（POST）与绑定会话的认证请求严格禁用对冲。
- **收藏夹增量早停同步**：借鉴 Shelf `favorites_index.rs::update`，`SyncFavorites` 与 `FavoriteSnapshotPagination` 在服务端缓存刷新后的全部收藏同步中启用增量早停：若已扫条目仅包含头部新增条目与本机头部精确前缀，且 `declaredTotal == localOrder.size + newIds.size`，立即终止后续分页并通过 `FavoriteLocalSyncStore.reconcileIncrementalPrefix` 原地合并，常规刷新/新增场景仅需 1 次请求；发生删除或排序变化时自动回退全量分页核验。
- **阅读器跨章预取与下载器 AIMD 拥塞自适应并发**：`ReaderImagePipeline` 开启 `retryOnConnectionFailure(true)`；`ComicReadViewModel` 在在线阅读至当前章节倒数 3 页时，后台预拉下一话图片列表（切换章节零等待复用）并预热前 2 页原图至磁盘缓存；`DownloadConcurrencyController` 实现 AIMD（加性增、乘性减：初始 3 并发，连续成功 4 页 +1 至上限 6，遇超时/传输失败立即减半至下限 1），替换 `DeviceDownloadContentOperations` 的串行逐页下载。
- **持久化 DoH 缓存（SWR）与应用内独立 HTTP/SOCKS5 代理**：`DohPersistentCache`（`SharedPreferencesDohCacheStore`）持久化 DoH 解析结果，重启冷启动 0ms 命中，TTL 过期 24h 内按 Stale-While-Revalidate 立即返回旧 IP 并在后台单飞刷新；新增进程级动态 `AppProxySelector` 覆盖全部 OkHttp 客户端，支持在「网络与 DoH」页配置「跟随系统 / HTTP / SOCKS5」应用内独立代理，保存后自动清退连接池与重建 DoH 解析器，热切换立即生效。

## Test 17 体验级瞬时响应优化

- **全链路只读 API 单飞合并与短期 SWR 内存缓存**：`ReadApiSwrCache` 为 `ComicRepositoryImpl` 的只读接口（`/album`、`/chapter` 图片列表、首页分类、每周推荐、评论页）提供按内容语言隔离的有界 LRU（上限 96 条）内存缓存；并发请求同一资源合并为单次网络请求（Single-Flight），热窗口内 0ms 返回、陈旧窗口内立返旧值并后台单飞刷新；写评论成功后自动失效对应漫画评论缓存，错误响应与空章节列表绝不入缓存。
- **详情页零等待预热目标章节与首图/断点页**：`ComicDetailViewModel` 在在线详情加载完成 400ms 后，后台自动预拉「开始阅读 / 继续阅读」对应章节的 `ComicPageList`（写入 `ComicRepositoryImpl` 共享 SWR 缓存）并将首图或上次阅读断点页原图预热至 `ReaderImagePipeline` 磁盘缓存；退出详情页或切换漫画立即取消，本地模式自动跳过。
- **阅读器正文慢速断路看门狗与救援对冲**：`ReaderRemoteFetcher` 在头部胜出进入正文流读取后挂载吞吐率看门狗（1.5s 宽限后若持续低于 30 KB/s 且剩余 > 128 KB），立即在备用 CDN 并行发起救援下载，先完成者胜出，落败者与临时文件/网络许可严格回收，消除「响应头快但正文龟速」的长尾卡顿。
- **封面可见区 800ms 慢图对冲与视口前方 1 屏预热**：`VisibleCoverFetcherFactory` 为网络封面引入 `fetchCoverWithStaggeredHedge`（800ms 未回包即并发起次选 CDN 抢跑，快失败直接切备源）；`PrefetchDiskCoversBelowViewport` 在可视封面加载空闲后分两阶段预热：先内存预解码已落盘封面，再对下方最多 8 张未落盘封面进行低优先级静默预拉，用户恢复滑动或前台可见加载忙时立即中止让路。

## Test 18 / Test 19 稳定性加固与阅读器内页全栈解限

- **进程恢复与生命周期防闪退**：`MainActivity.onCreate` 丢弃进程被杀后残留的过期 `savedInstanceState`（由 `ReaderResumeManager` 持久化续读），`AndroidManifest` 补全 `uiMode|density|fontScale` 避免深浅色切换重建，`GTheme` 改用安全 `findActivity()` 拆包，`PullRefreshAndLoadMoreGrid` 消除 `stableKeys[index]!!` 空指针；新增 `CrashLogRecorder` 落盘未捕获崩溃堆栈并在下次启动导入 `LogBuffer`；`MainActivity.onStop()` 与 `TRIM_MEMORY_UI_HIDDEN` 主动清理解码位图内存缓存降低后台被杀概率；阅读页开启 `FLAG_KEEP_SCREEN_ON`；`LocalModeExitWorker` / `CacheMigrationWorker` 对 `setForeground` 降级容错并确保通知渠道已创建。
- **阅读器可见页全池跨主域名家族交错回退**：`ReaderHedge` 将可见页候选上限从 2 放宽至 18（受外层 20s 死线兜底；后台预取维持 4 条），并通过 `interleaveImageUrlsByDomainFamily` 按可注册主域名家族（如 `jmapiproxy2.cc` → `jmapiproxy1.cc` → `18comic.vip`）交错排布；`ReaderSourceLoader` 在前 2 条对冲均失败后继续顺次尝试其余家族候选。
- **放宽对冲延迟阈值与常开正文看门狗**：将急迫头部对冲退化阈值从 450ms 放宽至 1500ms；高延迟网络下跳过 100ms 急迫头对冲，但仍以 2.5s 延时对冲保留头部超时逃生与正文 30 KB/s 慢速断路看门狗。
- **`largeMemoryClass` 解锁阅读器网络与预取并发**：`ReaderImagePipeline` 改用 `maxOf(memoryClass, largeMemoryClass)` 匹配 Manifest 的 `android:largeHeap="true"`，消除现代高内存机型因标准 `memoryClass=256` 被误判为低内存单槽设备的瓶颈，将非低内存设备阅读网络总并发提升至 4 路（后台预取 2～3 路）。

## 源码来源

- Kujira 基线与项目协议。[Kujira-Manga](https://github.com/Utolaris/Kujira-Manga/tree/37832d9472cf590df2692e41a0f10e3254be2646)
- Shelf 的选线、会话、配置和阅读源码。[JMComic-Shelf](https://github.com/Slumber999/JMComic-Shelf/tree/ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1)
- 原始 SDK 与本轮构建固定版本的源码包。[v1.1.13 core](https://repo.maven.apache.org/maven2/io/github/jukomu/jmcomic-core/v1.1.13/) · [JMComic-Api-Java 1.1.8 core](https://repo.maven.apache.org/maven2/io/github/jukomu/jmcomic-core/1.1.8/) · [1.1.8 API](https://repo.maven.apache.org/maven2/io/github/jukomu/jmcomic-api/1.1.8/)
