# nds4droid 0.9.13 内核（静态库）— 只含模拟器核心，不含 Android 前端
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)

# V114: 每个 ABI 各配一个 JIT 后端
#   arm64-v8a / armeabi-v7a : byte4byte 风格（arm64_emit / arm_emit）
#   x86 / x86_64            : AsmJit 版 arm_jit.cpp（自带寄存器分配，历史实现）
ifeq ($(filter arm64-v8a armeabi-v7a,$(TARGET_ARCH_ABI)),$(TARGET_ARCH_ABI))
DS4_JIT_SRC   := desmume/src/utils/arm_jit/arm_jit_arm.cpp
DS4_JIT_FLAG  := -DHAVE_JIT
else ifeq ($(TARGET_ARCH_ABI),x86_64)
# AsmJit 后端：arm_jit.cpp + trees 里的 utils/AsmJit（core 19 个 .cpp / x86 10 个 .cpp）
DS4_JIT_SRC   := desmume/src/arm_jit.cpp $(patsubst $(LOCAL_PATH)/%,%,$(wildcard $(LOCAL_PATH)/desmume/src/utils/AsmJit/core/*.cpp)) $(patsubst $(LOCAL_PATH)/%,%,$(wildcard $(LOCAL_PATH)/desmume/src/utils/AsmJit/x86/*.cpp))
DS4_JIT_FLAG  := -DHAVE_JIT -DHOST_64 -I $(LOCAL_PATH)/desmume/src/utils
else ifeq ($(TARGET_ARCH_ABI),x86)
DS4_JIT_SRC   := desmume/src/arm_jit.cpp $(patsubst $(LOCAL_PATH)/%,%,$(wildcard $(LOCAL_PATH)/desmume/src/utils/AsmJit/core/*.cpp)) $(patsubst $(LOCAL_PATH)/%,%,$(wildcard $(LOCAL_PATH)/desmume/src/utils/AsmJit/x86/*.cpp))
DS4_JIT_FLAG  := -DHAVE_JIT -DHOST_32 -I $(LOCAL_PATH)/desmume/src/utils
else
DS4_JIT_SRC   :=
DS4_JIT_FLAG  :=
endif

LOCAL_MODULE := desmume_core

LOCAL_C_INCLUDES := $(LOCAL_PATH)/desmume/src \
					$(LOCAL_PATH)/desmume/src/utils/arm_jit \
					$(LOCAL_PATH)/desmume/src/libretro-common/include \
					$(LOCAL_PATH)/pcap_stub

LOCAL_SRC_FILES := 							desmume/src/driver.cpp \
							desmume/src/libretro-common/encodings/encoding_utf.c \
							desmume/src/armcpu.cpp \
							desmume/src/arm_instructions.cpp \
							desmume/src/bios.cpp \
							desmume/src/cp15.cpp \
							desmume/src/common.cpp \
							desmume/src/debug.cpp \
							desmume/src/Database.cpp \
							desmume/src/emufile.cpp \
							desmume/src/encrypt.cpp \
							desmume/src/FIFO.cpp \
							desmume/src/firmware.cpp \
							desmume/src/GPU.cpp \
							desmume/src/mc.cpp \
							desmume/src/path.cpp \
							desmume/src/readwrite.cpp \
							desmume/src/wifi.cpp \
							desmume/src/MMU.cpp \
							desmume/src/NDSSystem.cpp \
							desmume/src/ROMReader.cpp \
							desmume/src/render3D.cpp \
							desmume/src/rtc.cpp \
							desmume/src/saves.cpp \
							desmume/src/slot1.cpp \
							desmume/src/slot2.cpp \
							desmume/src/SPU.cpp \
							desmume/src/matrix.cpp \
							desmume/src/gfx3d.cpp \
							desmume/src/thumb_instructions.cpp \
							desmume/src/movie.cpp \
							desmume/src/utils/advanscene.cpp \
							desmume/src/utils/datetime.cpp \
							desmume/src/utils/guid.cpp \
							desmume/src/utils/emufat.cpp \
							desmume/src/utils/fsnitro.cpp \
							desmume/src/utils/xstring.cpp \
							desmume/src/utils/decrypt/crc.cpp \
							desmume/src/utils/decrypt/decrypt.cpp \
							desmume/src/utils/decrypt/header.cpp \
							desmume/src/utils/task.cpp \
							desmume/src/utils/vfat.cpp \
							desmume/src/utils/colorspacehandler/colorspacehandler.cpp \
							desmume/src/utils/dlditool.cpp \
							desmume/src/utils/libfat/cache.cpp \
							desmume/src/utils/libfat/directory.cpp \
							desmume/src/utils/libfat/disc.cpp \
							desmume/src/utils/libfat/fatdir.cpp \
							desmume/src/utils/libfat/fatfile.cpp \
							desmume/src/utils/libfat/filetime.cpp \
							desmume/src/utils/libfat/file_allocation_table.cpp \
							desmume/src/utils/libfat/libfat.cpp \
							desmume/src/utils/libfat/libfat_public_api.cpp \
							desmume/src/utils/libfat/lock.cpp \
							desmume/src/utils/libfat/partition.cpp \
							desmume/src/utils/tinyxml/tinystr.cpp \
							desmume/src/utils/tinyxml/tinyxml.cpp \
							desmume/src/utils/tinyxml/tinyxmlerror.cpp \
							desmume/src/utils/tinyxml/tinyxmlparser.cpp \
							desmume/src/addons/slot2_auto.cpp \
							desmume/src/addons/slot2_mpcf.cpp \
							desmume/src/addons/slot2_paddle.cpp \
							desmume/src/addons/slot2_gbagame.cpp \
							desmume/src/addons/slot2_none.cpp \
							desmume/src/addons/slot2_rumblepak.cpp \
							desmume/src/addons/slot2_guitarGrip.cpp \
							desmume/src/addons/slot2_expMemory.cpp \
							desmume/src/addons/slot2_piano.cpp \
							desmume/src/addons/slot2_passme.cpp \
							desmume/src/addons/slot1_none.cpp \
							desmume/src/addons/slot1_r4.cpp \
							desmume/src/addons/slot1_retail_nand.cpp \
							desmume/src/addons/slot1_retail_auto.cpp \
							desmume/src/addons/slot1_retail_mcrom.cpp \
							desmume/src/addons/slot1_retail_mcrom_debug.cpp \
							desmume/src/addons/slot1comp_mc.cpp \
							desmume/src/addons/slot1comp_rom.cpp \
							desmume/src/addons/slot1comp_protocol.cpp \
							desmume/src/cheatSystem.cpp \
							desmume/src/texcache.cpp \
							desmume/src/rasterize.cpp \
							desmume/src/metaspu/metaspu.cpp \
							desmume/src/filter/2xsai.cpp \
							desmume/src/filter/bilinear.cpp \
							desmume/src/filter/deposterize.cpp \
							desmume/src/filter/epx.cpp \
							desmume/src/filter/hq2x.cpp \
							desmume/src/filter/hq3x.cpp \
							desmume/src/filter/hq4x.cpp \
							desmume/src/filter/lq2x.cpp \
							desmume/src/filter/scanline.cpp \
							desmume/src/filter/videofilter.cpp \
							desmume/src/filter/xbrz.cpp \
							desmume/src/version.cpp \
							desmume/src/metaspu/SndOut.cpp \
							desmume/src/metaspu/Timestretcher.cpp \
							desmume/src/libretro-common/compat/compat_getopt.c \
							desmume/src/libretro-common/file/file_path.c \
							desmume/src/libretro-common/compat/compat_strl.c \
							desmume/src/libretro-common/features/features_cpu.c \
							desmume/src/libretro-common/file/retro_dirent.c \
							desmume/src/libretro-common/file/retro_stat.c \
							desmume/src/libretro-common/rthreads/async_job.c \
							desmume/src/libretro-common/rthreads/rsemaphore.c \
							desmume/src/libretro-common/rthreads/rthreads.c \
							desmume/src/lua_stub.cpp \
							pcap_stub/pcap_stub.c





LOCAL_SRC_FILES += $(DS4_JIT_SRC)

LOCAL_CFLAGS := -DANDROID -DHAVE_LIBZ $(DS4_JIT_FLAG) -O2 -fno-strict-aliasing \
	-Wno-unused-value -Wno-format -Wno-parentheses -Wno-switch -Wno-return-type \
	-Wno-unknown-pragmas -Wno-tautological-compare -Wno-constant-logical-operand \
	-Wno-writable-strings -Wno-c++11-narrowing -Wno-invalid-offsetof

LOCAL_CPPFLAGS := -std=gnu++17 -fno-rtti
LOCAL_CXXFLAGS := -fexceptions
LOCAL_LDLIBS := -lz -llog

include $(BUILD_STATIC_LIBRARY)
