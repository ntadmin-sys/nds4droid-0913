# nds4droid 0.9.13

把 2016 年停更的 **nds4droid**（DeSmuME 的 Android 前端）现代化到可以在 2026 年的手机上正常玩：
内核从 DeSmuME 0.9.11 快照换成上游 **0.9.13**（2022 年正式版），
前端在保留原有设置 / 按键映射 / 金手指 / 存档目录用法的前提下，把界面、布局、手柄、文件浏览器、语言和启动退出链整体重做了一遍。

- 包名仍是 `com.opendoorstudios.ds4droid`，可覆盖安装，设置与存档都保留
- 四 ABI 合包：`arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64`
- `minSdk 21` / `targetSdk 33` / `compileSdk 35`
- 许可证：GPLv3（沿用上游）

## 和原版比改了什么

**内核**

- DeSmuME 0.9.11 → 0.9.13，JNI 签名保持不变，胶水层不用重写
- arm64 首次拿到 JIT；x86 / x86_64 走 AsmJit 后端（实验性）

**画面**

- 修掉「同一个画面并排三份」：`RGB15TO16_REVERSE` / `RGB15TO32_NOALPHA` 的宏体里三次自增同一指针，
  等价于 `dst[x] = src[3x]`。改成先取值再转换
- 竖屏固定 810×1570 画布，上下双屏贴顶（各 810×607 / 810×608），控制带落在画面正下方
- 新增 **OpenGL 画面后端**：`jni/desmume/src/android/gl_render.cpp`，GLES2 两趟 **CUT2**（Cheap Upscaling Triangulation）
  边缘重建，非整数倍放大（810/256 ≈ 3.16）不再是一节一节的方块；初始化失败自动退回画布后端，不用重启
- **6 档 GPU 屏幕过滤器**：无 / 平滑 / 锐利 / LCD / CRT / CUT2（0–4 档只跑一趟着色器，CUT2 那档跑两趟）
- 画布后端仍保留原来的 18 档 CPU 滤镜（2xSaI / HQ2x-4x / xBRZ / EPX / 扫描线…），两种后端的过滤器共用「屏幕过滤器」一个入口

**手柄与界面**

- XYAB 改成代码绘制的正圆，方向键自绘十字，START / SELECT / TOUCH / 加速键是代码画的胶囊
- 所有按键统一底色 `#ACACAC`，白色符号；菜单键沿用原位图，只把 `#464646` 刷成同款灰
- 合盖从「按住翻转」改成边沿触发 + 每帧推送状态
- 新增独立「界面语言」设置项，13 项语言包

**文件浏览器**

- 弃用 `File.canRead()`（分区存储下对可读目录也会返回 false），改用直接 `listFiles()`
- 顶部存储卷选项卡（内置存储 / 外置卡）
- 长按文件夹设为 ROM 起点（`RomStartDir`），清数据后仍能引导到正确目录
- 权限请求时序重排，避免首次进浏览器就报「无法读取文件夹」

**功能补齐**

- **Slot-2 扩展槽**：自动识别 / 震动包 / GBA 卡带 / 内存扩展包 / 吉他握把 / 简易钢琴 / 打砖块旋钮 / PassME
- **存档导出 / 导入**：`Download/nds4droid-saves/<romBase>/` 下的 `States` `Battery` `Cheats` 三套子目录
- **金手指导入**：支持 `.txt` / `.xml` / `.dsc` / `.cht`，含 Action Replay 常见清单与 `[名字]` 段落标题
- 3D 渲染器选项收敛为「关 / 软件光栅」，修掉 `core3DList` 越界

## 构建

依赖：JDK 17、Android SDK（compileSdk 35）、NDK `25.2.9519653`、Gradle 8.7。

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk ANDROID_SDK_ROOT=$ANDROID_HOME
export GRADLE_USER_HOME=/tmp/gh        # 放家目录上会让 Gradle 文件锁失效

./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

只编 native（跳过 Gradle）：

```bash
cd app/src/main
$ANDROID_HOME/ndk/25.2.9519653/ndk-build -j4 \
  APP_ABI="arm64-v8a armeabi-v7a x86 x86_64" NDK_OUT=/tmp/obj NDK_LIBS_OUT=/tmp/libs
```

## 工程结构

```
app/src/main/
├── java/com/opendoorstudios/ds4droid/
│   ├── MainActivity.java     画布布局、NDSView、手柄绘制、自绘菜单
│   ├── GlScreenView.java     GLSurfaceView 包装（GLES2，透明叠加在 NDSView 之下）
│   ├── Controls.java         控制带布局与按键位图生成
│   ├── Settings.java         设置页、偏好键、按后端切换屏幕过滤器
│   ├── FileDialog.java       文件浏览器
│   └── DeSmuME.java          native 声明
├── jni/
│   ├── desmume/src/          DeSmuME 0.9.13 全树
│   │   └── android/          原 JNI 胶水 + gl_render.cpp（GL 渲染 + 4 段 shader）
│   └── desmume_compat.mk
└── res/                      布局、字符串（13 语言）、设置 XML、按键位图
```

## 致谢与许可

- 内核：DeSmuME（TASEmulators/desmume，GPLv2+）
- 原前端：nds4droid（Jeff Katz，GPLv3）
- CUT2 算法：Filippo Scognamiglio 的 *Cheap Upscaling Triangulation*（GPLv3），本项目按其算法**重写**着色器，未拷贝上游源码
- 屏幕过滤器设计参照 Lemuroid（GPLv3）的 Smooth / Sharp / LCD / CRT 四档观感

本仓库以 GPLv3 发布，见 `LICENSE`。
