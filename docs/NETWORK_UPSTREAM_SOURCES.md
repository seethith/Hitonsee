# JMComic 上游线路来源核对

2026-12-07 核对 SDK 发布物、启动配置元数据和参考客户端源码。配置文件的成功响应可以确认线路来源。登录、收藏、评论和图片下载的结果由对应接口实测给出。

## 入口和线路用途

| 入口 | 用途与证据 |
| --- | --- |
| 网页与发布页 | Kujira 的上游 README 链接网页入口。SDK 还保存网页发现配置，HTML 客户端和 APP API 客户端各有入口。浏览器页面显示的 Host 不能直接用于推断登录接口。 [Kujira 上游 README](https://github.com/Utolaris/Kujira-Manga/blob/37832d9472cf590df2692e41a0f10e3254be2646/README.md) · [SDK 模块说明](https://jmcomic-api-java.readthedocs.io/zh-cn/latest/#_2) |
| APP 启动配置 | SDK 下载发布的短文本配置，去除 UTF-8 BOM 后按 SDK 实现解码。其 `Server` 字段提供内置 APP API 的候选域名。取得可解析的非空列表时更新候选，配置请求失败时继续用已知候选。 [v1.1.13 常量源码](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.13/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/constant/JmConstants.java) · [v1.1.13 API 客户端源码](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.13/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/client/impl/JmApiClient.java) |
| APP API 业务 host | `/setting`、`/login`、`/favorite`、`/forum`、章节接口各自有响应契约。一次配置读取成功只说明该 host 提供此处的设置协议。登录候选需独立验证登录协议，已有域会话的收藏读取也有自己的结果。 [SDK API 客户端源码](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.13/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/client/impl/JmApiClient.java) |
| 图片 CDN | SDK 维护初始图片列表，并从 API `/setting` 响应读取 `img_host` 补充候选。阅读器和封面请求独立评估图片 CDN 的资源命中、TTFB 和实际图片读取。返回 HTML、找不到样本和传输失败分别记录。 [SDK API 客户端源码](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.13/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/client/impl/JmApiClient.java) |
| Shelf 参考线路 | 固定版本的 `config.rs` 定义六条候选，`lines.rs` 以 `/categories` 做轻量探测。Shelf 的候选表与本项目 SDK 的 `Server` 取数路径分别维护。其每域会话保存方式可供实现参考。 [Shelf 配置](https://github.com/Slumber999/JMComic-Shelf/blob/ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1/src-tauri/src/config.rs) · [Shelf 线路探测](https://github.com/Slumber999/JMComic-Shelf/blob/ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1/src-tauri/src/lines.rs) · [Shelf 会话存储](https://github.com/Slumber999/JMComic-Shelf/blob/ba4f0ba613ae6abd93dd89dbaf8424aa6d1cd8f1/src-tauri/src/session.rs) |

## 启动配置实际核对

SDK 的三个公开配置镜像均返回 HTTP 200。三个响应均为 451 字节的 `text/plain`，字节完全一致，`Last-Modified` 均为 2026-11-29（UTC）。本次核对只下载这三份配置文件，通过已发布 SDK 在本地解析。 [新加坡镜像](https://rup4a04-c01.tos-ap-southeast-1.bytepluses.com/newsvr-2025.txt) · [香港镜像](https://rup4a04-c02.tos-cn-hongkong.bytepluses.com/newsvr-2025.txt) · [北京镜像](https://rup4a04-c03.tos-cn-beijing.bytepluses.com.cn/newsvr-2025.txt)

解析出的 `Server` 包含 `www.cdnutc.club`、`www.cdnutc.cc`、`www.cdngwc.net`、`www.cdngwc.club`。`Setting` 列出同样四条，`jm3_Server` 另包含 `www.cdnutc.me`。固定 SDK 的候选解析器只读取 `Server`。这四条与旧 1.1.8 的五个编译期默认候选没有交集，全部出现在新版的默认候选中。这是 2026-12-07 的配置快照，运行时按 SDK 的动态列表和实际请求结果选线。 [SDK 线路解析器](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.13/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/parser/ApiParser.java)

## SDK 升级和冷启动

第二轮使用 `1.1.8`。第三轮采用 Maven 上带 `v` 前缀的 `v1.1.13`。新版增加第三个配置镜像并更新默认 API、图片候选及客户端版本。两个版本的代码都将 SDK HEAD `/setting` 的 4xx 视为可达。Kujira 用独立的签名 GET 校验设置协议，并按接口记录失败。 [SDK v1.1.8 发布](https://github.com/JUKOMU/JMComic-Api-Java/releases/tag/v1.1.8) · [SDK v1.1.13 发布](https://github.com/JUKOMU/JMComic-Api-Java/releases/tag/v1.1.13) · [Maven 核心发布物](https://repo.maven.apache.org/maven2/io/github/jukomu/jmcomic-core/v1.1.13/)

1.1.8 在构造客户端后后台刷新域名并探活，随后会先标记域名初始化完成，再发 `/setting`。因此读到初始化标记时图片配置仍可能更新。新版由应用显式启动独立发现客户端的初始化。SDK 在设置请求完成后标记初始化成功，配置初始化失败时关闭其拥有的请求调度器。应用将获得的候选传给业务客户端，保留自己的安全选线、局部会话和 POST 发送约束，继续使用已存在的 APP 签名适配。 [SDK v1.1.8 初始化](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.8/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/client/AbstractJmClient.java) · [SDK v1.1.13 初始化](https://github.com/JUKOMU/JMComic-Api-Java/blob/v1.1.13/jmcomic-core/src/main/java/io/github/jukomu/jmcomic/core/client/AbstractJmClient.java)
