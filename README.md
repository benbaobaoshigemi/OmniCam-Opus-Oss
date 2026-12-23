# OmniCam Opus

Find X9 Ultra（PMA110）的 KernelSU 模块与设置应用：理光 GR、POP、X10 滤镜与调色盘、大师色彩、自然模式、哈苏超清、移轴模式、柔光（弱 = HDF、中 = 1/4 黑柔、强 = 白柔）、XPAN 显影实况、XPan 取景净化、专业视频 OpenGate（0.6x / 1x / 3x 全幅读出，SDR / HDR / O-Log2）。LSPosed 钩子加原生库在相机进程里工作，模块文件通过 KSU 绑定覆盖 `/odm` 配置。当前发布的身份以 `module/module.prop` 为准；本地 Git 检查点标签与 Android 安装包版本是不同的标记。

## 目录

滤镜与水印业务结构见 [FILTER_WATERMARK.md](docs/FILTER_WATERMARK.md)。

| 路径 | 内容 |
|---|---|
| `app/` | 设置应用与钩子：Java（`hook/*`）、Kotlin（`ui/*`）、C++（`cpp/*`，大师色彩引擎 `master_*`） |
| `module/` | KSU 模块：脚本、`system/odm/` 配置与库、`payload/` 应用侧资源 |
| `stock/` | 模块里厂商文件的原件（`originals/`）、补丁（`diffs/`）与清单（来源、哈希），`tools/stock_diff.py` 由原件重建成品，见 [STOCK.md](docs/STOCK.md) |
| `tools/` | 生成与离线测试：`mastercolor/`（大师色彩）、`softlight/`（柔光权重表）、`symbols/`（混淆符号特征）、`opengate/`（OpenGate 调校、菜单与 UI layer）、`basictone_router/`（X9/X10 BasicTone 路由库源码）、`stock_diff.py`、`patch_25mp.py`、`bake_master_luts.py`、`offline_tests/` |
| `tools/refs.py` | 仓库外参考资料的位置（`MUSE_REFS` 可改根目录） |
| `docs/` | `MODULE.md` 各功能的原理与涉及文件、`DEV_NOTES.md` 设备操作与排查、`STOCK.md` 厂商文件与差分 |

大师色彩引擎（`app/src/main/cpp/master_*`、`style_*`）把一帧的 LMT 烘成 64³ 表，分三段：场景前级（镜头 Adobe Standard 标定，`master_core.cpp`）→ 风格插件 → 输出级（显示色经大师 HDR 模型反推成 LMT 码）。风格是编译进包的插件（`master_style.h` 写明合同，`master_styles.cpp` 登记）：输入是 ProPhoto D50 的场景线性光、帧元数据（色温、CCM、镜头、路径）和风格自己的设置，输出是 P3 显示线性 [0, 1]。HNCS、Lumix、胶片、Canon、Darktable、固件移植（Leica M9 / M240 / M10-R、X100VI）、基础各是一个插件，另有“原厂表”插件直接提供 X7U / X8U 的整张表。
风格设置是 `名字 → 数值` 的键值，宿主不解释：相机用 `MCOLKEYA` 编码写入成片设置记录 `files/jiege/mastercolor/selections-v2` 与预览的 `key.bin`，插件自己读取、限幅、补默认值；某项缺失就是该风格的默认。缩略图、HybridRaw 和主图按同一拍摄时间戳取当时生效的设置，同一次开机内重启相机仍可读取。

大师成片的配置记录保存拍摄时所选引擎的原始选项、公共设置和本次渲染参数。JPG 使用 XMP 的 `urn:omnicam:1` 命名空间下的 `Preset` 属性（Base64），HEIC 使用顶层 `free` 的填充区（`OmniCam`、两字节大端长度、配置）。只使用原有空间，容量不足时保留原片。

配置格式 2 以版本字节、两字节小端原始设置长度开头。原始设置首字节为当前引擎编号，其余按 Opus 3.6.0 的 `MasterPresetSettings.encode` 顺序逐项保存整数原值（ZigZag 后用无符号 LEB128 编码）。LOG 保存所选系列、级别、当前曲线和该曲线的 LUT 选择。随后是风格名长度、风格名、色调与色彩百分比及 `encodePreset` 中定义的渲染参数。自定义 LUT 保存所选资源的编号。
每个风格在 Java 侧有一个自述类（`settings/MasterStyle` 的子类，`MasterStyles` 登记）：显示名与说明、持久化的风格序号、选项卡（照片风格、胶片与成片方式……）、参数（设置名、范围、默认、单位）和“当前选择对应哪个 look id”。大师色彩页和相机里的钩子只读这份自述：页面按它画选项卡与滑杆，钩子按它算 look id、收集参数。新增风格 = 一个 `style_*.cpp` 加一个自述类，各登记一行。`exposure` 每个渲染插件都认，其余设置名（`gamma`、`contrast`、`hue`、`black`、`white`、`toe`、`shoulder`）由各自的自述类声明；胶片清单另见 `tools/mastercolor/catalog.json`（资源构建用），`check_catalog.py` 核对两者一致。胶片 look 由 `tools/mastercolor/fotufilm_looks.py` 预烘：fotufilm 色彩引擎（工作区 `实验\fotufilm色彩引擎`，路径走 `refs.py`）逐点算出 65³ 格点，每个胶片一个文件（负片另有“数字参考”一份）。

大师色彩的“曝光补偿”有两种：偏移量（加减固定 EV；“基准模式”开启时抵消相机自己的 EV，偏移量 +1 EV、相机 -0.3 EV 则引擎提亮 1.3 EV，相机降 EV 保高光、成片亮度仍在基准上；相机 EV 取自预览结果的 `CONTROL_AE_EXPOSURE_COMPENSATION`）和对齐（把所选 look 对到原厂大师模式（LMTLut3）的曝光）：中灰、中间调（中灰下 3 档到上 1 档的平均明度）、高光（上 1 档到传感器削顶点）、白点（90% 漫反射白）。对齐量是加在曝光补偿上的 EV 偏移，由 `tools/mastercolor/align_table.py` 生成 `MasterAlignTable.java`（中性灰阶，偏移与色温无关）；look 达不到原厂值时（胶片的高光与白点）不提供该项。

## 构建

环境：Windows、JDK 17、Android SDK 37、NDK 29.0.14206865、CMake 3.22.1、Python（含 numpy、pycryptodome）、Git for Windows。`local.properties` 写 `sdk.dir=…`（已忽略）。

```powershell
$env:OMNICAM_PYTHON = 'python'
.\build.ps1
```

`build.ps1` 是模块发布入口，使用原 Gradle 签名配置，在独立暂存目录生成并核对本轮安装包和模块助手，再装入仓库明确声明的模块载荷。输出位置由脚本打印；不修改模块载荷源文件，不使用其他构建遗留的 APK 或助手。普通 Gradle 构建只生成应用；设置输出路径可使用内部属性 `omnicamAppBuildDirectory`。

离线检查手动运行，普通应用构建和发布都不自动执行：

```powershell
.\tools\offline_tests\run.ps1            # JVM 和原生夹具
.\tools\offline_tests\run.ps1 -JvmOnly   # 仅 JVM 夹具
```

JVM 检查采用 Gradle 离线解析的生产类和本地缓存依赖；原生夹具使用本机 MSVC。均不连接手机。

## 发布与版本

发布版本与 Android 内部版本号只在 `module/module.prop` 声明；Gradle 读取同一份。已有 `3.8.1` 是 Git 检查点标签，不能当作安装包版本号；当前安装包声明仍是 `Opus 3.8.0`／537。
