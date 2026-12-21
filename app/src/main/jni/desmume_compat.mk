# Android 前端层（JNI 桥 + 视频输出 + OpenSL 音频 + 输入 + 7z ROM 读取）
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)

LOCAL_MODULE := desmumecompat

LOCAL_C_INCLUDES := $(LOCAL_PATH)/desmume/src \
					$(LOCAL_PATH)/desmume/src/android \
					$(LOCAL_PATH)/desmume/src/android/7z/CPP \
					$(LOCAL_PATH)/desmume/src/android/7z/CPP/include_windows \
					$(LOCAL_PATH)/desmume/src/libretro-common/include \
					$(LOCAL_PATH)/pcap_stub

LOCAL_SRC_FILES := desmume/src/android/main.cpp \
				   desmume/src/android/draw.cpp \
				   desmume/src/android/gl_render.cpp \
				   desmume/src/android/sndopensl.cpp \
				   desmume/src/android/mic.cpp \
				   desmume/src/android/throttle.cpp \
				   desmume/src/android/OpenArchive.cpp \
				   desmume/src/android/7zip.cpp

LOCAL_CFLAGS := -DANDROID -DHAVE_LIBZ $(DS4_JIT_FLAG) -O2 -fno-strict-aliasing \
	-Wno-unused-value -Wno-format -Wno-parentheses -Wno-switch -Wno-return-type \
	-Wno-unknown-pragmas -Wno-tautological-compare -Wno-constant-logical-operand \
	-Wno-writable-strings -Wno-c++11-narrowing -Wno-invalid-offsetof -Wno-unused-variable

LOCAL_CPPFLAGS := -std=gnu++17 -fno-rtti -fexceptions
LOCAL_STATIC_LIBRARIES := desmume_core libsevenzip
LOCAL_LDLIBS := -llog -lz -lGLESv2 -lEGL -ljnigraphics -lOpenSLES -landroid

include $(BUILD_SHARED_LIBRARY)
