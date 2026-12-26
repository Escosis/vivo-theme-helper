# vivo主题增强

面向原版 **vivo主题 24.3.5.0** 的 LSPosed 模块（由 24.2.8.0 分支适配），从 [Modded-APKs](https://github.com/Escosis/Modded-APKs) 迁移，Xposed 官方仓库地址为 [io.github.escosis.vivothemehelper](https://github.com/Xposed-Modules-Repo/io.github.escosis.vivothemehelper)。支持本地导入、原生预览与 SAF 导出，以及缺失授权材料的解析兼容。本仓库仅提供模块源码。

| 项目 | 值 |
| --- | --- |
| 应用名 | vivo主题增强 |
| 模块包名 / Java 命名空间 | `io.github.escosis.vivothemehelper` |
| 模块版本 | `24.3.5.0-r1` / `24035001` |
| LSPosed 作用域 | `com.bbk.theme`，只勾选 vivo主题 |
| 宿主版本 | `24.3.5.0` / `100024350`；8 个 DEX 的哈希仅用于诊断，不阻断挂载 |
| 环境 | OriginOS、Root、支持 legacy Xposed API 82 的 LSPosed；模块 `minSdk 28` / `targetSdk 36` |

[发布与使用说明](docs/RELEASE.md) 是 Release 与模块启动页共用的 Markdown，构建时直接作为 `assets/RELEASE.md` 打包。[更新日志](CHANGELOG.md) 按版本由新到旧记录源码变更。启动页采用 Miuix 风格的原生卡片，优先展示「必看」，适配系统字号和窄屏，随系统切换浅色、深色。HTTPS 链接只在点击时交给浏览器。「打开 vivo主题」使用宿主的系统启动入口；「检查宿主」重新计算已安装宿主的 DEX 哈希并以 Toast 显示结果，不判断 LSPosed 是否正在运行；「访问项目仓库」在浏览器中打开 [vivo-theme-helper](https://github.com/Escosis/vivo-theme-helper)。启动页左上角徽标显示的是构建时写入的 `ModuleInfo.RELEASE`。

## 构建

1. 用支持 **Android Gradle Plugin 9.2.1** 的 Android Studio 打开本仓库根目录。Gradle JDK 推荐 21，SDK Manager 中安装 Android SDK Platform 36；Wrapper 固定为 Gradle 9.4.1。首次同步允许解析 Google Maven 和 Maven Central 的构建依赖；无须提供宿主安装包、反编译文件或本地签名配置。
2. Gradle Sync 后运行 `:app:assembleRelease`。Release 使用工程默认的未签名配置。若需装到测试设备，请在 Android Studio 用自己的签名生成；不要提交签名文件。

```powershell
.\gradlew.bat :app:assembleRelease
```

Linux / macOS 可用 `sh ./gradlew :app:assembleRelease`。不必安装额外的 Gradle，不要把 `--offline` 用在依赖尚未缓存的首次构建上。[Xposed API 82](app/libs/xposed-api-82.jar) 仅用于 `compileOnly`；运行时由 LSPosed 提供。见[来源与 SHA-256](app/libs/xposed-api-82.provenance.json)。

## 导入、导出与保存位置

- 模块从系统文件选择器接收文件，先在宿主私有缓存中准备并校验，再交由原生解析器识别，最后使用当前用户的原生保存根及内容提供器入库。重复资源 ID 经确认后可改写；解析或入库失败不会报告成功。仅请求所需的 URI 授权，没有全盘存储权限。
- 支持共 12 类 `.itz`。也支持静态图像 `png/jpg/jpeg/webp/heic/heif`、动态壁纸 `mp4`、字体 `ttf`。视频预览采样原文件，字体预览使用实际导入字体；预览生成失败不影响导入。
- 普通字体应用时，宿主按显示名拼出 `显示名.ttf`，解包时不保留目录。直接导入 TTF 时，生成包的中英文显示名与正文 `fonts/显示名.ttf` 使用同一个标题；导入普通字体 `.itz` 时，使用原生解析后的显示名核对文件名，不一致仅作提示。模块不改写已入库资源或原生应用流程。
- 预览页「导出」处理受支持分类中任意可读的单个文件，用系统文件选择器输出，不发布绕过宿主目录权限的文件提供器。导出源不在宿主保存根内只记日志。
- 真实目录由宿主 `com.bbk.theme.utils.jc#getResSavePath(int): String` 决定。下表为其使用的 `getDownloadSubDir(int,String)` 空 subtype 分支：基底为当前内部卷，或宿主选择的私有 `DATA_THEME_PATH`（常见 `/data/bbkcore/theme/`，不同用户可变）；之后是 `.dwd/c/o/m/b/b/k/t/h/e/m/e/` 和下列子目录。非 vivo 设备及其他 subtype 另有宿主分支，这不是建议手工写入绝对路径。

| 分类 ID | 资源 | 子目录 |
| ---: | --- | --- |
| 1 | 主题 | `T/` |
| 16 | 妙玩组件 | `Widget/` |
| 2 | 动态壁纸（默认/MP4） | `L/` |
| 9 | 静态壁纸 | `W/` |
| 13 | 行为壁纸 | `B/` |
| 4 | 字体 | `F/` |
| 18 | 图标 | `I/` |
| 5 | 锁屏样式 | `U/` |
| 20 | 控制中心 | `C2/` |
| 7 | 熄屏样式 | `C/` |
| 14 | 视频铃声 | `V/` |
| 12 | 输入法皮肤 | `I2/` |

## 解析与兼容

- 解析放宽：原生 `getRuleEntry` 返回 `null` 时，模块以同路径 `lg.k` 基础模型构造空摘要 `RuleEntry` 交回原生；规则 `uid` 取包内 `description.xml` 的 `<uid>`，以保留商店资源 ID。非空规则不介入，不区分地区、旗标组合与资源类别。
- 读取与入库不设容量、条目数量、压缩比与处理时间上限；保留取消能力、原子提交与入库结果核对。ZIP 直接使用 `ZipFile` 枚举，模块不另行校验结构、CRC 或条目路径。
- 重复资源 ID 经确认后改写 `id`/`uid`/`id3`，改写时移除原包 `key` 条目；组件包无 `resId` 时补 `16` + 包 ID。
- 数据表必需列缺失才失败，宿主没有的列从写入内容中丢弃；`insertDb` 返回 `false` 时按文件名复查记录。

## 完整 Hook 清单（27 个目标）

签名为绑定宿主的实际重载。`String` 是 `java.lang.String`，`Context`/`Intent` 是 `android.content` 类型，`Bundle` 是 `android.os.Bundle`，`View` 是 `android.view.View`，`Fragment` 是 `android.app.Fragment`。**Before** 表示在原方法前，**After** 表示原方法返回后；未命中所列条件则保留原行为。引导只在 `com.bbk.theme` 内注册；业务 Hook 按功能逐个校验方法签名，未命中的单独记日志，不影响其它功能。主进程限制见 UI 表。

### 引导和自有会话恢复（2）

| 目标签名 | 时机、条件与效果 |
| --- | --- |
| `android.app.Application#attach(Context): void` | **Before**。宿主 Context 包名必须为 `com.bbk.theme`，每个进程的初始化只尝试一次。记录版本名、版本代码及 8 个 DEX 的哈希差异（仅诊断，不阻断），再按各功能自己的精确 ABI 安装。 |
| `android.app.Fragment#instantiate(Context,String,Bundle): Fragment` | **Static / Before**。仅匹配宿主 Context 和本模块的 `ImportFragment`/`AbandonedSessionFragment` 全名。UI 路由就绪则恢复本模块导入 Fragment，否则用退出占位 Fragment 结束旧会话；传递原 Bundle，不接管宿主 Fragment，不重跑旧操作。 |

### 客户端状态、开屏、升级与整主题（9）

| 目标签名 | 时机、条件与效果 |
| --- | --- |
| `com.bbk.theme.task.MemberInformationQuery$MemberData#isActivated(): boolean` | **Before**。返回 `true`；仅客户端激活判断。 |
| `com.bbk.theme.task.MemberInformationQuery$MemberData#isValid(): boolean` | **Before**。返回 `true`；仅客户端数据有效性判断。 |
| `com.bbk.theme.pay.payment.f#themeHasPayed(Context,String,int): boolean` | **Static / Before**。返回 `true`，改变此客户端购买判断；不修改账户或服务端订单。 |
| `com.bbk.theme.rich.payment.entry.GetAuthorizeEntry#authorizeSuccess(): boolean` | **Before**。返回 `true`，不生成服务端授权内容或有效密钥。其他授权对象的同名方法不拦截。 |
| `com.bbk.theme.utils.ThemeUtils#isTryuseRes(String): boolean` | **Static / Before**。返回 `false`，跳过试用标记判断，不重写或清除既有文件。 |
| `g7.a#showSplashIfNeed(): boolean` | **Before**。向常规开屏管理路径返回 `true`，避免继续普通开屏检查/后备广告调用。不更改独立开屏服务。 |
| `g7.a#showVivoAdView(com.bbk.theme.splash.SplashInfo,boolean): void` | **Before**。跳过常规展示方法；不覆盖其他推广通道。 |
| `com.vivo.upgradelibrary.common.upgraderequest.app.c#request(com.vivo.upgradelibrary.upmode.appdialog.AppUpdateInfo): com.vivo.upgradelibrary.upmode.appdialog.AppUpdateInfo` | **Before**。不执行此应用内升级请求体。优先使用传入信息，否则从原生工厂或具体 `NormalAppUpdateInfo` 创建；返回 `stat=200`、`needUpdate=false`、`willShowDialog=false`，构造失败则记日志并返回 `null`。不拦截系统或应用商店升级。 |
| `com.bbk.theme.apply.ApplyThemeUtils#isWholeTheme(com.bbk.theme.common.ThemeItem): boolean` | **Static / After**。原方法无异常、未判为整主题；仅 `category=1`、已下载、本地归档含 `vivo` 条目时补判 `true`。不按样式名收窄，也不要求条目非空；无参或单 `boolean` 重载不动。不代替资源应用。 |

### 解析放宽（2）

只放宽原生取不到规则这一条，不介入下载、授权材料、ZIP 结构与数据库。

| 目标签名 | 时机、条件与效果 |
| --- | --- |
| `com.bbk.theme.utils.vg#parseResItzFile(String,int,boolean,boolean,boolean,boolean,boolean): com.bbk.theme.common.ThemeItem` | **Before + After**。仅在本线程记录这次解析的路径与类别，用于配对下一次规则查询；不改参数、不改返回值、不替换结果。五/六参数包装重载不 Hook。 |
| `com.bbk.theme.utils.vg#getRuleEntry(String): com.bbk.theme.rich.payment.entry.RuleEntry` | **Static / After**。仅当原返回 `null` 且路径与当前解析一致时，用同路径 `vg.k` 基础模型填充一个默认空摘要的 `RuleEntry`；包 ID、资源 ID、名称、价格、开放 ID、权益与 Google 价格字段照抄基础模型，`uid` 取包内 `<uid>`。原生随后的摘要比较对空值成立，保留原解析结果。真实规则非空时不介入，不区分国内/海外、旗标组合或资源类别，也不重试或改写下载数据。 |

### 下载修复（3）

只修正宿主的两处真实缺陷，不介入下载、授权或入库判断。

| 目标签名 | 时机、条件与效果 |
| --- | --- |
| `com.bbk.theme.rich.payment.utils.k0#getAuthorizeJson(Context,String,int,int): String` | **Static / After**。仅记录本次调用是否返回 `null` 或空字符串；不改返回值，不调用网络或 Getter。 |
| `com.bbk.theme.rich.payment.utils.k0#addKeyToZip(Context,String,int,String,int): boolean` | **Static / Before + After**。原返回 `false` 且同一次规则读取为空时，把结果提升为 `true`，让原生解析器继续执行；其它情况原样返回。 |
| `com.bbk.theme.utils.m2#e(ig.b,ig.a,com.bbk.theme.common.ThemeItem): void` | **Static / Before**。仅当源文件是 `_temp.itz` 且标题会重复目录、或标题字面以 `_temp` 结尾时，替换这一次调用携带的物理文件名；显示名、资源 ID 与授权材料不变。 |

### 导入入口、结果路由和预览导出（11）

仅宿主主进程；确认模块自有 Fragment 恢复及结果路由能安装后才给 UI 增加入口。

| 目标签名 | 时机、条件与效果 |
| --- | --- |
| `com.bbk.theme.Theme#onActivityResult(int,int,Intent): void` | **Before**。只消费模块自有请求号中、由该 Activity 的自有等待片段接收，或短时内已处理的重复结果；防止宿主接管返回并退出。其他请求不变。 |
| `android.app.Activity#onDestroy(): void` | **Before**。仅清理由本模块在该 Activity 持有的顶层选择窗口；尚未交接才释放会话，不处理其他窗口。 |
| `com.bbk.theme.mine.widget.LocalDownloadLayout#a(): java.util.ArrayList` | **After**。原方法正常返回列表、且尚无模块条目时在末尾追加导入 DTO，保留原有列表、适配器和离线列数。 |
| `com.bbk.theme.mine.widget.LocalDownloadLayout#itemOnClick(com.bbk.theme.common.MyLocalAndDownload): void` | **Before**。仅名称「本地导入」且 `resType=[-1]` 的 DTO 消费点击，打开原生样式的类型选择；其他项目交宿主。 |
| `com.bbk.theme.mine.widget.LocalDownloadHorScrollLayout#itemOnClick(com.bbk.theme.common.MyLocalAndDownload): void` | **Before**。在线入口使用同一哨兵检查与类型选择，保留其他点击。 |
| `com.bbk.theme.mine.widget.LocalDownloadHorScrollLayout#isCanScroll(): boolean` | **Before**。仅成功注入且带模块网格标记的实例返回 `false`，关闭该区横向翻页。 |
| `com.bbk.theme.mine.widget.LocalDownloadHorScrollLayout#c(String,boolean): void` | **After**。原方法正常完成且存在模块网格时，调用同一个原生红点助手补管第三行及后续行。 |
| `com.bbk.theme.mine.widget.LocalDownloadHorScrollLayout#onFinishInflate(): void` | **After**。原方法正常时在 UI 线程注入，导入放最后，每行至多四项；幂等，不替换宿主原有条目的监听器。 |
| `com.bbk.theme.mine.widget.LocalDownloadHorScrollLayout#onResume(boolean): void` | **After**。原方法正常完成时只对已标记网格重新计算布局，无重复注入。 |
| `com.bbk.theme.fragment.LocalFragment#onViewCreated(View,Bundle): void` | **After**。原方法正常、宿主 `W0` 实例存在时做幂等补注入。 |
| `com.bbk.theme.ImmersionResBasePreview#initView(): void` | **After**。原方法正常、原生分享容器存在且未加入过时显示导出（24dp 图标、11sp 白字）。点击时读取当前已保存资源，把可读单文件交给 SAF。 |

`jc` 路径计算、`ResDbUtils` 查询和入库、`j50.d` 事件总线、`b7.h` 命名助手、`x9.a` 字体容器解析、`kb.f` 原生监听器、`l7.a` 服务查找、对话框、Toast、Fragment 生命周期 override、普通 View listener 都是调用、反射或 Android 回调，**不是额外 Hook**。失败保留原生结果，不运行模块重试。

## 反馈

注入与资源应用效果以设备实际表现为准。反馈请附 LSPosed 的 `VivoTheme24` 日志、宿主版本和设备信息，并删去账号、授权材料及资源链接。
