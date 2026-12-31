# RsBox Native 第一批验收报告

**交付版本 native.1 · com.sbr.box.native · arm64-v8a · 测试签名**

本地分支 `native-compose` 从 SBR 的 `4b1e646feb88c00531d29575f401f303cbf9e97e` 创建。原 Flutter 应用与原构建工作流保持原样。netlab-core 固定为启动任务时 main 的 `9388a5495908924e7572affbb519ed3c2090d511`，检出目录无修改。遵照最终交付选择，未推送、未创建发布，未使用或读取正式签名密钥。

## 验收结论

| 项目 | 实际结果 |
| --- | --- |
| 构建与识别 | Gradle 9.7.0、AGP 9.3.1、Kotlin Compose 插件 2.4.10。应用 minSdk 26、targetSdk 37、compileSdk 37.2、versionCode 1。APK 签名 v2 通过，仅 arm64-v8a。Android 12、15 专用 arm64 模拟器安装成功。 |
| 进程 | UI 和 `:core` 分别运行。AIDL 服务不导出，VPN 服务由系统 BIND_VPN_SERVICE 保护。UI 通过 Binder 取快照、校验文件、切换模式和断开。配置文本不通过 Binder。 |
| 导入与启停 | 两个系统均通过系统文件选择器导入临时直连 JSON，用户授权路径使用系统 VPN 弹框。修复后 Android 15 同进程连续 3 轮成功，Android 12 一轮成功。起停均用系统连接记录中的 tun0 核对，断开后 IP 清空。 |
| 数据通路 | Android 15 上接收本机回环服务返回的 16,393 字节。初次测试首页会话总量从 10.8 KB 变成 26.8 KB，修复后重复测试也收到相同载荷。测试流量可能同时混有系统后台流量。普通 shell 无权读取接口计数器，未将其作为证据。内核状态与系统 VPN 记录交叉验证。 |
| 后台与模式 | 在已连接状态切换直连，内核回读后持久化成功。重新切回规则。系统右边缘向左划离开应用，tun0 和 :core 保持，重入时保留计时和出口。二级页用系统返回逐级退回。 |
| 编辑 | 连接卡拖到代理后，重新进入仍保持顺序。左滑才出现删除，移除后强制退出并重开，隐藏状态仍保持。可重新添加和恢复默认。规则与 DNS 作为一组排序和增删。 |
| 地图 | 复用 SBR 的 earth.sbr 与 2026-12 定位库。已扫描 2,593 个图块及 619,714 个点，校验索引、解压与图层长度。实际 APK 内是 assets/earth.sbr 和 assets/geo/exit-geo.bin。已观察到启动后出口 IP。未逐国家核验标记准确度。 |
| 质量检查 | 9 项 JUnit 全部通过，涵盖递归模式、模式回退、TUN 幂等、拒绝多 TUN、卡片恢复、采样时差和回退、限长、出口清理、格式化。Lint 0 错误、24 警告，主要为版本建议、KTX、Modifier、备份和单 ABI 提示。AGP 对 37.2 有测试范围警告。 |
| 交付范围 | 原生首页与本批详情、主题、配置文件入口。未做完整 Flutter 其他工具迁移，未对两版逐像素叠图，也未使用真实代理节点、订阅或商业线路。无真机帧率优劣结论。 |

## 首页行为和数据来源

依据现版首页结构、卡片尺寸、边距和状态对齐重新实现，未取用 Stash 或 FlClash 源码与素材。顶栏是配置入口与铅笔，连接卡无 Switch。首页左右边距 16 dp、卡间距 14 dp、连接区最小高度 132 dp、地图 166 dp。断开时状态左对齐，连接后右对齐，底部双线根据内核 traffic_up 与 traffic_down 累计字节按单调时钟差分。仅保留最近 48 个采样点，首次读数、计数倒退或间隔过长时无虚拟曲线。

配置文件使用系统文档选择器，放在 noBackupFilesDir。运行时副本按需补 TUN、开启 auto_route，使用选中的 clash_mode，保留导入原文。此批限定单 TUN，本地相对路径依赖需另行安排。模式来自 route 和 dns 递归收集，Rule 优先，不凭空列出全局或直连。没有主动测速入口或启动测速。配置自身的 URLTest、远程规则等仍按内核语义运行。出口只在启动成功或实际切换出站后经当前路由请求 ipify，失败时显示不可用。地图不请求在线瓦片，定位不向 DB-IP 发送查询。

地图由独立 Kotlin 解码器和 Android Canvas 离屏绘制。按区域读索引中相关压缩块，在后台渲染，最多缓存两张位图。无匹配记录只显示世界图，不生成虚构坐标。地图原始数据来自 [Natural Earth](https://www.naturalearthdata.com/about/terms-of-use/)，公有领域。定位为 [DB-IP Lite](https://db-ip.com/) 国家和 ASN 范围，按 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 授权，沿用 SBR 合并转换的数据，坐标是估计值。

网络卡显示接口、上传、下载、本次总量，流量卡记录按本地日累计。DNS 使用内核 ui.dnsCache 的最近耗时和缓存数量，无主动探测。规则、规则集、本地节点数按配置汇总。日志只显示最近 60 条服务事件和内核级别，不保存原始日志正文。内存卡突出 UI PSS 减 Graphics，详情列出 RSS、TOTAL PSS、原生堆和内核 PSS。UI 离开前台停采界面，服务继续低频采样。导航用 AndroidX PredictiveBackHandler，仅二级栈消费系统返回，根页交还系统，局部拖动手柄和滑动删除不接管全屏返回。

## 玻璃依赖和实际调用

| 依赖 | 实际使用和边界 |
| --- | --- |
| [Miuix UI 0.9.4](https://repo.maven.apache.org/maven2/top/yukonga/miuix/kmp/miuix-ui/0.9.4/) | 使用 MiuixTheme、lightColorScheme、darkColorScheme、Card、CardDefaults、Text。查询时最新稳定版为 0.9.4。导航、图标、地图、波形、拖动和胶囊布局由原生 Compose 绘制，未引入全套图标或偏好组件库。 |
| [Miuix Blur 0.9.4](https://repo.maven.apache.org/maven2/top/yukonga/miuix/kmp/miuix-blur/0.9.4/) | API 33 起调用 rememberLayerBackdrop、layerBackdrop、drawBackdrop、blur。标准档 12 dp，极致档先用 5 dp。该 AAR 声明 minSdk 33，清单仅对它覆写合并要求，相关调用独立放在受 API 33 保护的 Blur33.kt。 |
| [Kyant0 AndroidLiquidGlass 的 Backdrop 2.0.2](https://repo.maven.apache.org/maven2/io/github/kyant0/backdrop/2.0.2/) | 极致档在 Miuix 模糊输出上调用 Kyant 的 rememberLayerBackdrop、layerBackdrop、drawPlainBackdrop 和 lens。RuntimeShader 实际折射高度 13 dp、幅度 18 dp，启用深度和色散。未引入 Miuix Glass。 |
| Android 12、12L 和更低 | API 31–32 采用 Compose blur 的平台模糊。API 26–30 用缓存的 80×36 局部色块进行两轮软件模糊。极致降级，Android 12 实测显示降级说明，26–30 未运行验证。 |

玻璃覆盖顶栏、底部导航和卡片，每个区域只记录自身大小的渐变与高光底图。该版本不采集底栏背后实时滚动的文字、地图或波形，也不对全屏持续截图。无档关闭录制、模糊与折射，保留染色。主题页可切自动、浅、深和六种主题色。Android 15 的同一固定区域截图 RGB 绝对差和，无与标准为 438594，标准与极致为 111029。Android 12 下标准与极致为 0，无与标准为 365252。该测试验证显示分支差异，不能单独证明 GPU 帧耗。

## 构建和签名

分支专用 Actions 复用现版编译方法，固定内核提交，Linux runner 使用 NDK 26.3.11579264、arm64 API 21 编译链、Cargo 锁文件、客户端 scoped_jni.cpp 和 go build 的 c-shared tsnet。应用通过独立 `-p native` 构建。正式签名使用现版同名 Secrets，构建后校验并上传 Actions artifact。工作流尚未在 GitHub 运行，未验证正式证书指纹。测试 APK 不能直接覆盖不同证书签名的同包应用。

本地测试环境使用可用的 macOS NDK r30、API 24 交叉工具链、Rust 1.101.0 与 Go 1.27.4。三库 ELF 均为 AArch64，加载段按 16 KiB 对齐，JNI 桥含 3 个 Scoped 导出。还包含 Compose 传递依赖的 libandroidx.graphics.path.so，未包含 Flutter 引擎。客户端的 VPN 服务类型为 systemExempted。Android 的 [VPN 前台服务资格](https://developer.android.com/develop/background-work/services/fgs/service-types#system-exempted) 由系统 VPN 授权路径满足。针对 Lint 另要求闹钟权限的静态检查只在 VPN 服务节点作了说明和忽略，保留系统豁免前台服务权限，未申请闹钟权限。

## Flutter 对照实验

本次仅验证采集流程。Android 15 虚拟机使用 SwiftShader、调试包、600×1320，有过系统组件无响应，机器同时承担编译负载。两次采集各只有 25 帧，HWUI jank 比例分别 100% 和 92%，最近帧 p95 约 1035 和 1145 ms，UI PSS 100228 和 96431 KiB，内核 PSS 185637 和 171606 KiB，Graphics 返回 0。该环境明显过载，不能外推真机性能。未测 Flutter 基线，不声称已经改善掉帧。

1. 同一台 arm64 真机固定刷新率、亮度、系统动画和电量区间。用同等优化的两版 release，统一主题、玻璃、配置、卡片顺序与网络，另一版 VPN 先断开。Flutter 当前基线为 com.sbr.box.rusttest。记录两版内核提交和 Android 版本。
2. 每种玻璃分别测断连和连接空闲，先静置 30 秒。每轮将待测应用置于首页顶部。下列脚本预热 2 次，每次采集 6 组往返滑动，交替两版，以降低温升影响。参数 tag 写入文件名，请为每个场景分别命名。

```sh
python3 native/tools/compare.py native --runs 5 --cycles 6 --tag standard-idle
python3 native/tools/compare.py flutter --runs 5 --cycles 6 --tag standard-idle
```

3. 脚本只控制当前前台包，采集 dumpsys gfxinfo framestats、dumpsys meminfo，写入 results/*.csv。比对 UI TOTAL PSS、Graphics、差值、RSS、Swap 和 :core PSS，报告每轮及中位数。不要混合 UI 与 VPN 进程，不把缺失值当成零。另在滚动结束后 30 秒与 120 秒各复采一次内存，检查驻留变化。
4. **跨渲染器帧率以 Perfetto FrameTimeline 为准。** 在 Android 系统跟踪中开启图形、调度和 FrameTimeline，覆盖同一段往返滚动。分别选中 Flutter 实际呈现的 SurfaceView 和原生窗口的应用图层，按同一有效滚动区间去重计数呈现帧，FPS 为成功呈现帧数除以区间秒数。统计实际与预期呈现的超时比例、帧间隔 p50/p95/p99，剔除休息区间。gfxinfo 的最近帧窗口和 Flutter SurfaceView 覆盖范围不同，只作辅助。60 Hz 每帧预算约 16.67 ms，120 Hz 约 8.33 ms。
5. 在相同连接工况核查 DNS、出口、系统 VPN 与吞吐，确保帧率收益未以停止采样或停掉内核为代价。保留原始追踪在测试机私有目录，去除网络地址与配置再分享。
