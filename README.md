<div align="center">
  <img src="design/logo_readme.png" alt="Hitonsee" width="128">
  <h1>Hitonsee</h1>
  <p>纯黑无界 OLED 视觉与 Compose 跨平台漫画阅读客户端（Android / macOS / Windows）<br>
  Kotlin + Compose Multiplatform / Jetpack Compose · OkHttp 模块化网络层</p>
</div>

<div align="center">
  支持平台：Android 11+ · macOS (Apple Silicon / Intel) · Windows 10/11 · 协议：GPL-3.0
</div>

> **免责声明（Disclaimer）**
> 本项目仅为个人用于 Kotlin / Jetpack Compose / Compose Multiplatform 跨平台界面动效与网络架构学习的**免费开源技术项目**。
> - 本软件仅为纯本地阅读客户端，**不提供、不存储、不托管、不分发任何第三方图片或漫画内容**，亦不包含任何代理服务；
> - 本项目**永久免费开源，无任何商业化、付费、广告或打赏机制，未设立任何社交交流群组**；
> - 请严格遵守您所在国家及地区的法律法规，因不当使用产生的任何后果均由使用者自行承担。

---

## 特性亮点

- **纯黑无界 OLED 视觉**：克制的纯黑基底、零多余 GPU 模糊与圆胶囊装饰、统一下拉刷新绿勾反馈、详情页封面氛围取色与黄金拇指操作区。
- **极速图片与封面管线**：跨域名族分片并发（旗舰机常态 6 路并发）、可见页 100ms 竞速（弱网自动切 250ms）、中途掉速换线兜底、详情页与下一话静默预热、封面双路预读与非图片/0 字节防呆。
- **沉浸阅读器**：四角迷你阅读浮标（章节页码 / 时间电量）、双击平滑缩放、上下章拉动连续切换、极简单页阅读设置抽屉、可选恢复上次阅读提示条。
- **高效发现与收藏管理**：发现 / 排行 / 分类三栏浏览、猜你喜欢与随机推荐、本地快速收藏检索与排序、详情页/阅读器长按心形直选或移动收藏夹、右侧快速拖动条。
- **离线下载与隐私保护**：独立下载书架与下载队列（支持暂停/恢复与离线续读）、系统生物识别应用锁、6 套图标伪装与相册自定义快捷方式、内置 DoH 与网络诊断。

---

## 构建与开发

- JDK：**Eclipse Temurin 21**
- 开发调试与签名说明见 [AGENTS.md](AGENTS.md)、[docs/](docs/) 与 [ARCHITECTURE.md](ARCHITECTURE.md)
- 变更记录见 [CHANGELOG.md](CHANGELOG.md)

```bash
# 运行共享核心与 Android 全量单元测试
./gradlew :shared-core:test :app:testDebugUnitTest

# 本地运行桌面端（macOS / Windows）
./gradlew :desktop:run

# 打包 macOS .dmg（需在 macOS 上执行）
./gradlew :desktop:packageDmg

# 打包 Windows .msi / .exe（需在 Windows 或 GitHub Actions Release CI 上执行）
./gradlew :desktop:packageMsi :desktop:packageExe

# 构建正式签名 Android Release APK（需先配置本机签名钥匙串）
eval "$(./scripts/android signing-env)"
./gradlew :app:assembleRelease
```

---

## 致谢与开源协议

本项目基于 [Utolaris/Kujira-Manga](https://github.com/Utolaris/Kujira-Manga)（其上游源自 [HongShi2333/jmcomic-next](https://github.com/HongShi2333/jmcomic-next)）深度演进与重构，在视觉体系、交互动效、阅读器体验与网络图片加载管线上做了全面重写。
底层接口数据解析依赖 [JUKOMU/JMComic-Api-Java](https://github.com/JUKOMU/JMComic-Api-Java)，协议生态参考 [hect0x7/JMComic-Crawler-Python](https://github.com/hect0x7/JMComic-Crawler-Python)。

本项目与上述上游项目同样采用 **GNU General Public License v3.0（GPL-3.0）** 开源，完整条款见 [LICENSE](LICENSE)。谨向各位原作者与开源社区贡献者致以诚挚谢意。
