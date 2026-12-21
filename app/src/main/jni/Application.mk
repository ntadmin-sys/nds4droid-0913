# Android NDK makefile for nds4droid — modernized (clang + libc++)
#
# 2026 现代化改造：
#   * APP_STL 从已被移除的 gnustl_static 迁移到 c++_static
#   * 删除 NDK_TOOLCHAIN_VERSION=4.9（GCC 工具链在 NDK r18 之后已移除）
#   * 删除已被移除的 armeabi ABI，新增 arm64-v8a
#   * 编译选项从 GCC 专属（-ftree-loop-*, -floop-*, -fbranch-target-load-optimize2,
#     -fforce-addr, -fvariable-expansion-in-unroller 等）精简为 clang 可用的等价集合
#   * APP_PLATFORM 提升到 android-21（64 位 ABI 的最低要求）

APP_STL := c++_static
# V113: 补齐 32 位 ARM 与 x86/x86_64。
#   arm64-v8a / armeabi-v7a  -> byte4byte JIT（arm64_emit / arm_emit 各自的后端）
#   x86 / x86_64             -> 无同构后端，走解释器（见 desmume_core.mk）
APP_ABI := arm64-v8a armeabi-v7a x86 x86_64
APP_PLATFORM := android-21
APP_CPPFLAGS := -std=gnu++17 -fno-rtti

# 统一的优化选项（原 GCC 版本的等价移植）
APP_CFLAGS := -O3 \
              -ffast-math \
              -fsingle-precision-constant \
              -fomit-frame-pointer \
              -fno-math-errno \
              -funsafe-math-optimizations \
              -ffinite-math-only \
              -fdata-sections \
              -ffunction-sections \
              -funroll-loops \
              -fno-stack-protector \
              -Wno-psabi \
              -Wno-deprecated-register \
              -Wno-c++11-narrowing \
              -Wno-invalid-offsetof \
              -Wno-unused-value \
              -Wno-format \
              -Wno-writable-strings \
              -Wno-return-type \
              -Wno-parentheses \
              -Wno-switch \
              -Wno-tautological-compare \
              -Wno-constant-logical-operand \
              -Wno-unknown-pragmas

APP_LDFLAGS := -Wl,--gc-sections
