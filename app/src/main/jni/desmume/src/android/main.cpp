#include <android/log.h>
#include <android/set_abort_message.h>
/*
	Copyright (C) 2012 Jeffrey Quesnelle

	This file is free software: you can redistribute it and/or modify
	it under the terms of the GNU General Public License as published by
	the Free Software Foundation, either version 2 of the License, or
	(at your option) any later version.

	This file is distributed in the hope that it will be useful,
	but WITHOUT ANY WARRANTY; without even the implied warranty of
	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
	GNU General Public License for more details.

	You should have received a copy of the GNU General Public License
	along with the this software.  If not, see <http://www.gnu.org/licenses/>.
*/

#include <jni.h>
#include "gl_render.h"
#include <errno.h>

#include <android/native_window_jni.h>

#include <EGL/egl.h>
#include <GLES/gl.h>
#include <android/sensor.h>
#include <android/bitmap.h>


#include "main.h"
#include "../rasterize.h"
#include "../SPU.h"
#include "../debug.h"
#include "../NDSSystem.h"
#include "../path.h"
#include "../slot1.h"
#include "../slot2.h"
#include "../render3D.h"
#include "../saves.h"
#include "throttle.h"
#include "video.h"
#include "OpenArchive.h"
#include "sndopensl.h"
#include "cheatSystem.h"
#ifdef HAVE_NEON
#include "neontest.h"
#endif

// 0.9.13 的 GPU 输出为 15-bit RGB555，前端自行转换
#define RGB15TO32_NOALPHA(c) (0xFF000000ul | ((u32)((c) & 0x001Fu) << 3) | ((u32)((c) & 0x03E0u) << 6) | ((u32)((c) & 0x7C00u) << 9))
#define RGB15TO16_REVERSE(c) ((u16)((((c) & 0x001Fu) << 11) | (((c) & 0x03E0u) << 1) | (((c) & 0x7C00u) >> 10)))
/* V76DIAG: BGR555 -> 单字符灰度（0 最暗 F 最亮），用于把一行像素画成可肉眼比对的字符串 */
static char ds4_lumch(u16 c)
{
	static const char hx[] = "0123456789ABCDEF";
	int r = (c) & 0x1F, g = (c >> 5) & 0x1F, b = (c >> 10) & 0x1F;
	int v = ((r * 3 + g * 6 + b) / 10) * 15 / 31;
	return hx[v > 15 ? 15 : v];
}

#define JNI(X,...) Java_com_opendoorstudios_ds4droid_DeSmuME_##X(JNIEnv* env, jclass* clazz, __VA_ARGS__)
#define JNI_NOARGS(X) Java_com_opendoorstudios_ds4droid_DeSmuME_##X(JNIEnv* env, jclass* clazz)
int scanline_filter_a = 0, scanline_filter_b = 2, scanline_filter_c = 2, scanline_filter_d = 4;
static char ds4_probe_buf[400] = ""; /* V77PROBE */

unsigned int frameCount = 0;

GPU3DInterface *core3DList[] = {
	&gpu3DNull,
	&gpu3DRasterize,
	NULL
};

SoundInterface_struct *SNDCoreList[] = {
	&SNDDummy,
	&SNDOpenSL,
	NULL
};

volatile bool execute = false;
volatile bool paused = true;
volatile BOOL pausedByMinimize = FALSE;
bool autoframeskipenab=1;
int frameskiprate=1;
int lastskiprate=0;
int emu_paused = 0;
bool frameAdvance = false;
bool continuousframeAdvancing = false;
bool staterewindingenabled = false;
bool FrameLimit = true;
int sndcoretype, sndbuffersize;

static int snd_synchmode=0;
static int snd_synchmethod=0;
AndroidBitmapInfo bitmapInfo;
EGLSurface surface;
EGLContext context;
const char* IniName = NULL;
char androidTempPath[1024];
bool useMmapForRomLoading;
extern bool enableMicrophone;

#ifdef USE_PROFILER
bool profiler_start = false;
bool profiler_end = false;
#include "android-ndk-profiler/prof.h"
#endif

#ifdef MEASURE_FIRST_FRAMES
int mff_totalFrames = 0;
unsigned int mff_totalTime = 0;
bool mff_do = false;
const int mff_toMeasure = 600;
#endif


//triple buffering logic
u16 displayBuffers[3][256*192*4];
volatile int currDisplayBuffer=-1;
volatile int newestDisplayBuffer=-2;

struct HudStruct2
{
public:
	HudStruct2()
	{
		resetTransient();
	}

	void resetTransient()
	{
		fps = 0;
		fps3d = 0;
		cpuload[0] = cpuload[1] = 0;
		cpuloopIterationCount = 0;
	}

	void reset()
	{
	}

	int fps, fps3d, cpuload[2], cpuloopIterationCount;
};

HudStruct2 Hud;

struct MainLoopData
{
	u64 freq;
	int framestoskip;
	int framesskipped;
	int skipnextframe;
	u64 lastticks;
	u64 curticks;
	u64 diffticks;
	u64 fpsticks;
	int fps;
	int fps3d;
	int fpsframecount;
	int toolframecount;
}  mainLoopData = {0};

VideoInfo video;

void doBitmapDraw(u8* pixels, u8* dest, int width, int height, int stride, int pixelFormat, int verticalOffset, bool rotate);

extern "C" {

void logCallback(const Logger& logger, const char* message)
{
	if(message)
		LOGI("%s", message);
}

/**
 * Initialize an EGL context for the current display.
 */
static bool android_opengl_init() {
	//call back into java here?
	
	const EGLint attribs[] = {
            EGL_RED_SIZE, 8,
			EGL_GREEN_SIZE, 8,
			EGL_BLUE_SIZE, 8,
			EGL_ALPHA_SIZE, 8,
			EGL_DEPTH_SIZE, 16,
			EGL_STENCIL_SIZE, 8,
			EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
			EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
			EGL_NONE 
    };
	EGLint major, minor;
    EGLint w, h, format;
    EGLint numConfigs;
    EGLConfig config;
    EGLSurface surface;
    EGLContext context;

    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);

    eglInitialize(display, &major, &minor);

    /* Here, the application chooses the configuration it desires. In this
     * sample, we have a very simplified selection process, where we pick
     * the first EGLConfig that matches our criteria */
    eglChooseConfig(display, attribs, &config, 1, &numConfigs);

	const EGLint surfaceAttribs[] = {
            EGL_WIDTH, 256,
			EGL_HEIGHT, 256,
			EGL_LARGEST_PBUFFER, EGL_FALSE,
			EGL_NONE
    };
	
    surface = eglCreatePbufferSurface(display, config, surfaceAttribs);

	const EGLint contextAttribs[] = {
			EGL_CONTEXT_CLIENT_VERSION, 2,
			EGL_NONE
    };

    context = eglCreateContext(display, config, NULL, contextAttribs);

    if (eglMakeCurrent(display, surface, surface, context) == EGL_FALSE) {
        LOGW("Unable to eglMakeCurrent\n");
        return false;
    }
	
	INFO("EGL(%u.%u): Created OpenGLES\n", major ,minor);
    return true;
}



bool NDS_Pause(bool showMsg = true)
{
	if(paused) return false;

	emu_halt(EMUHALT_REASON_USER_REQUESTED_HALT, NDSErrorTag_None);
	paused = TRUE;
	SPU_Pause(1);
	while (!paused) {}
	if (showMsg) INFO("Emulation paused\n");

	return true;
}

void NDS_UnPause(bool showMsg = true)
{
	if (/*romloaded &&*/ paused)
	{
		paused = FALSE;
		pausedByMinimize = FALSE;
		execute = TRUE;
		SPU_Pause(0);
		if (showMsg) INFO("Emulation unpaused\n");

	}
}

void nds4droid_display()
{
	/* V71FIX: 原实现直接用 (curr+1)%3 - newest 累加，C 的 % 对负数返回负值，
	   newestDisplayBuffer 可能变负 -> displayBuffers[负数] 越界，
	   把整帧 0x30000 字节拷进 .data，砸坏 MMU_MEM / MMU_MASK。
	   这里先把两个下标规整到 [0,n)，再走原来的三缓冲推进逻辑。 */
	const int n = (int)(sizeof(displayBuffers) / sizeof(displayBuffers[0]));

	int cur = currDisplayBuffer;
	int nxt = newestDisplayBuffer;
	if (cur < 0 || cur >= n) cur = 0;
	if (nxt < 0 || nxt >= n) nxt = 0;

	int diff = (cur + 1) % n - nxt;
	if (diff) nxt += diff;
	else nxt = (cur + 2) % n;

	if (nxt < 0 || nxt >= n) nxt = 0;

	currDisplayBuffer = cur;
	newestDisplayBuffer = nxt;

	memcpy(displayBuffers[nxt],GPU->GetDisplayInfo().masterNativeBuffer16,256*192*4);
	frameCount++;   /* V111: 每推一帧记一次，前端据此判断"首帧是否已经画出来" */

}

static void nds4droid_throttle(bool allowSleep = true, int forceFrameSkip = -1)
{
	int skipRate = (forceFrameSkip < 0) ? frameskiprate : forceFrameSkip;
	int ffSkipRate = (forceFrameSkip < 0) ? 9 : forceFrameSkip;

	if(lastskiprate != skipRate)
	{
		lastskiprate = skipRate;
		mainLoopData.framestoskip = 0; // otherwise switches to lower frameskip rates will lag behind
	}

	if(!mainLoopData.skipnextframe || forceFrameSkip == 0 || frameAdvance || (continuousframeAdvancing && !FastForward))
	{
		mainLoopData.framesskipped = 0;

		if (mainLoopData.framestoskip > 0)
			mainLoopData.skipnextframe = 1;
	}
	else
	{
		mainLoopData.framestoskip--;

		if (mainLoopData.framestoskip < 1)
			mainLoopData.skipnextframe = 0;
		else
			mainLoopData.skipnextframe = 1;

		mainLoopData.framesskipped++;

		NDS_SkipNextFrame();
	}

	if(FastForward)
	{
		if(mainLoopData.framesskipped < ffSkipRate)
		{
			mainLoopData.skipnextframe = 1;
			mainLoopData.framestoskip = 1;
		}
		if (mainLoopData.framestoskip < 1)
			mainLoopData.framestoskip += ffSkipRate;
	}
	else if((/*autoframeskipenab && frameskiprate ||*/ FrameLimit) && allowSleep)
	{
		SpeedThrottle();
	}

	if (autoframeskipenab && frameskiprate)
	{
		if(!frameAdvance && !continuousframeAdvancing)
		{
			AutoFrameSkip_NextFrame();
			if (mainLoopData.framestoskip < 1)
				mainLoopData.framestoskip += AutoFrameSkip_GetSkipAmount(0,skipRate);
		}
	}
	else
	{
		if (mainLoopData.framestoskip < 1)
			mainLoopData.framestoskip += skipRate;
	}

	if (frameAdvance && allowSleep)
	{
		frameAdvance = false;
		emu_halt(EMUHALT_REASON_USER_REQUESTED_HALT, NDSErrorTag_None);
		SPU_Pause(1);
	}
	if(execute && emu_paused && !frameAdvance)
	{
		// safety net against running out of control in case this ever happens.
		NDS_UnPause(); NDS_Pause();
	}

	//ServiceDisplayThreadInvocations();
}

void nds4droid_user()
{
	const int kFramesPerToolUpdate = 1;

	Hud.fps = mainLoopData.fps;
	Hud.fps3d = mainLoopData.fps3d;

	nds4droid_display();

	// 0.9.13 只保留 gfx3d.render3DFrameCount（每 60 个视频帧归零）
	mainLoopData.fps3d = gfx3d.render3DFrameCount;

	mainLoopData.toolframecount++;

	//Update_RAM_Search(); // Update_RAM_Watch() is also called.

	mainLoopData.fpsframecount++;
	mainLoopData.curticks = GetTickCount();
	bool oneSecond = mainLoopData.curticks >= mainLoopData.fpsticks + mainLoopData.freq;
	if(oneSecond) // TODO: print fps on screen in DDraw
	{
		mainLoopData.fps = mainLoopData.fpsframecount;
		mainLoopData.fpsframecount = 0;
		mainLoopData.fpsticks = GetTickCount();
	}

	if(nds.idleFrameCounter==0 || oneSecond) 
	{
		//calculate a 16 frame arm9 load average
		for(int cpu=0;cpu<2;cpu++)
		{
			int load = 0;
			//printf("%d: ",cpu);
			for(int i=0;i<16;i++)
			{
				//blend together a few frames to keep low-framerate games from having a jittering load average
				//(they will tend to work 100% for a frame and then sleep for a while)
				//4 frames should handle even the slowest of games
				s32 sample = 
					nds.runCycleCollector[cpu][(i+0+nds.idleFrameCounter)&15]
				+	nds.runCycleCollector[cpu][(i+1+nds.idleFrameCounter)&15]
				+	nds.runCycleCollector[cpu][(i+2+nds.idleFrameCounter)&15]
				+	nds.runCycleCollector[cpu][(i+3+nds.idleFrameCounter)&15];
				sample /= 4;
				load = load/8 + sample*7/8;
			}
			//printf("\n");
			load = std::min(100,std::max(0,(int)(load*100/1120380)));
			Hud.cpuload[cpu] = load;
		}
	}

	Hud.cpuloopIterationCount = nds.cpuloopIterationCount;
}

void nds4droid_core()
{
#ifdef MEASURE_FIRST_FRAMES
	unsigned int start = GetTickCount();
#endif
	NDS_beginProcessingInput();
	NDS_endProcessingInput();
	NDS_exec<false>();
	SPU_Emulate_user();
#ifdef MEASURE_FIRST_FRAMES
	unsigned int end = GetTickCount();
	if(mff_do)
	{
		mff_totalTime += (end - start);
		if(++mff_totalFrames == mff_toMeasure)
		{
			LOGI("Total time for first %i frames: %i ms", mff_toMeasure, mff_totalTime);
			mff_do = false;
		}
	}
#endif
}

void nds4droid_unpause()
{
	if(!execute) NDS_Pause(false);
	if (emu_paused && autoframeskipenab && frameskiprate) AutoFrameSkip_IgnorePreviousDelay();
	NDS_UnPause();
}

bool doRomLoad(const char* path, const char* logical)
{
#ifdef USE_PROFILER
	if(profiler_start && !profiler_end)
	{
		moncleanup();
		profiler_end = true;
		
		INFO("profile end\n");
	}
	if(!profiler_start && !profiler_end)
	{
		setenv("CPUPROFILE_FREQUENCY", "1000000", 1);
		monstartup("libdesmumeneon.so");
		profiler_start = true;
		INFO("profile start\n");
	}
#endif
	NDS_Pause(false);
	if(NDS_LoadROM(path, logical) >= 0)
	{
		INFO("Loading %s was successful\n",path);
		nds4droid_unpause();
		if (autoframeskipenab && frameskiprate) AutoFrameSkip_IgnorePreviousDelay();
		return true;
	}
	return false;
}

bool nds4droid_loadrom(const char* path)
{
	char LogicalName[1024], PhysicalName[1024];

	const char* s_nonRomExtensions [] = {"txt", "nfo", "htm", "html", "jpg", "jpeg", "png", "bmp", "gif", "mp3", "wav", "lnk", "exe", "bat", "gmv", "gm2", "lua", "luasav", "sav", "srm", "brm", "cfg", "wch", "gs*", "dst"};

	if(!ObtainFile(path, LogicalName, PhysicalName, "rom", s_nonRomExtensions, ARRAY_SIZE(s_nonRomExtensions)))
		return false;
		
	return doRomLoad(path, PhysicalName);
}

jint JNI(draw, jobject bitmapMain, jobject bitmapTouch, jboolean rotate)
{
	int todo;
	bool alreadyDisplayed;

	{
		//find a buffer to display
		if(currDisplayBuffer < 0 || currDisplayBuffer > 2) currDisplayBuffer = 0; /* V75FIX: 首帧 -1 会读 displayBuffers[-1] */
		todo = newestDisplayBuffer;
		alreadyDisplayed = (todo == currDisplayBuffer);

		//something new to display:
		if(!alreadyDisplayed) {
			//start displaying a new buffer
			currDisplayBuffer = todo;
			video.srcBuffer = (u8*)displayBuffers[currDisplayBuffer];
		}
	}

	//convert pixel format to 32bpp for compositing
	//why do we do this over and over? well, we are compositing to
	//filteredbuffer32bpp, and it needs to get refreshed each frame..
	//const int size = video.size();
	const int size = 256*384;
	u16* src = (u16*)video.srcBuffer;

	/* V111: 首帧诊断探针——直接读显示缓冲里的原始像素，判断"彩点"到底是
	   缓冲内容本身还是后面某一步画上去的。 */
	{
		const u16* p = (const u16*)video.srcBuffer;
		snprintf(ds4_probe_buf, sizeof(ds4_probe_buf), "f=%u c=%d n=%d A=%04X B=%04X C=%04X",
				frameCount, (int)currDisplayBuffer, (int)newestDisplayBuffer,
				p[0], p[256*100], p[256*300]);
	}
	/* V87FIX: 这里是"三份并排、每份横向压扁约3倍"的真正根因。
	   RGB15TO16_REVERSE / RGB15TO32_NOALPHA 都是宏，宏体里参数 (c) 被引用了 3 次：
	       #define RGB15TO16_REVERSE(c) (((c) & 0x1F) << 11 | ((c) & 0x3E0) << 1 | ((c) & 0x7C00) >> 10)
	   旧代码把带副作用的 *src++ 直接当参数传进去，于是每输出 1 个像素 src 前进了 3 个像素，
	   等价于 dst[x] = src[x*3]：一整行 256 像素被压成 85，再横向叠上 3 层源行，
	   视觉上就是"三份并排、每份横压三倍"，同时垂直方向也被压成 1/3。
	   必须先把像素读进临时变量，再交给宏。 */
	if(bitmapInfo.format == ANDROID_BITMAP_FORMAT_RGBA_8888)
	{
		u32* dest = video.buffer;
		for(int i=0;i<size;++i)
		{
			const u16 c = *src++;
			*dest++ = 0xFF000000ul | RGB15TO32_NOALPHA(c);
		}

		video.filter();
	}
	else if(bitmapInfo.format == ANDROID_BITMAP_FORMAT_RGB_565)
	{
		u16* dest = (u16*)video.buffer;
		for(int i=0;i<size;++i)
		{
			const u16 c = *src++;
			*dest++ = RGB15TO16_REVERSE(c);
		}
		video.filter();   /* V111: 原 565 分支漏了这一句，选了滤镜时 finalBuffer() 永远是空的 */
	}

	//here the magic happens
	void* pixels = NULL;
	//LOGI("width = %i, height = %i", bitmapInfo.width, bitmapInfo.height);
	if(AndroidBitmap_lockPixels(env,bitmapMain,&pixels) >= 0)
	{
		doBitmapDraw((u8*)video.finalBuffer(), (u8*)pixels, bitmapInfo.width, bitmapInfo.height, bitmapInfo.stride, bitmapInfo.format, 0, rotate == JNI_TRUE);
		AndroidBitmap_unlockPixels(env, bitmapMain);
	}
	if(AndroidBitmap_lockPixels(env,bitmapTouch,&pixels) >= 0)
	{
		doBitmapDraw((u8*)video.finalBuffer(), (u8*)pixels, bitmapInfo.width, bitmapInfo.height, bitmapInfo.stride, bitmapInfo.format, video.height / 2, rotate == JNI_TRUE);
		AndroidBitmap_unlockPixels(env, bitmapTouch);
	}

	return ((Hud.fps & 0xFF)<<24)|((Hud.fps3d & 0xFF)<<16)|((Hud.cpuload[0] & 0xFF)<<8)|((Hud.cpuload[1] & 0xFF));
}

void JNI(resize, jobject bitmap)
{
	AndroidBitmap_getInfo(env, bitmap, &bitmapInfo);
	if(bitmapInfo.format == ANDROID_BITMAP_FORMAT_RGBA_8888)
		LOGI("bitmapInfo.format == ANDROID_BITMAP_FORMAT_RGBA_8888");
	else if(bitmapInfo.format == ANDROID_BITMAP_FORMAT_RGB_565)
		LOGI("bitmapInfo.format == ANDROID_BITMAP_FORMAT_RGB_565");
}

jstring JNI_NOARGS(getProbe) /* V77PROBE */
{
	return env->NewStringUTF(ds4_probe_buf);
}

int JNI_NOARGS(getNativeWidth)
{
	return video.width;
}

int JNI_NOARGS(getNativeHeight)
{
	return video.height;
}

int JNI_NOARGS(getFrameCount)
{
	return (int)frameCount;
}

void JNI(setFilter, int index)
{
	video.setfilter(index);
}


void JNI_NOARGS(runCore)
{
	nds4droid_core();
	nds4droid_user();
	nds4droid_throttle();
}

/* ---------------- V133: OpenGL / CUT2 渲染路径 ---------------- */
/* JNI(X,...) 宏要求至少一个形参，带返回值的无参函数单独走这个宏 */
#define JNI_RET(X, RT) RT Java_com_opendoorstudios_ds4droid_DeSmuME_##X(JNIEnv* env, jclass* clazz)

/* 必须在 GL 线程（EGL 上下文当前）调用 */
JNI_RET(glInit, jboolean)
{
	return glr_init() ? JNI_TRUE : JNI_FALSE;
}

void JNI_NOARGS(glShutdown)
{
	glr_shutdown();
}

void JNI(glSetFilter, jint index)
{
	glr_set_filter((int)index);
}

void JNI(glSetLayout, jint sw, jint sh,
	jint x0, jint y0, jint w0, jint h0,
	jint x1, jint y1, jint w1, jint h1)
{
	glr_set_layout((int)sw, (int)sh,
		(int)x0, (int)y0, (int)w0, (int)h0,
		(int)x1, (int)y1, (int)w1, (int)h1);
}

/* 返回 1 表示这一帧已经画到窗口上 */
JNI_RET(glDraw, jint)
{
	return (jint)glr_draw();
}

/* V107: 加速档位 */
void JNI(setSpeed, int percent)
{
	SetSpeedPercent(percent);
}

void JNI(setSoundPaused, int set)
{
	if(sndcoretype != 1)
		return;
	SNDOpenSLPaused(set == 0 ? false : true);
}

int JNI_NOARGS(runOther)
{
	if(execute)
	{
		if(sndcoretype != 0)
			SPU_Emulate_user();
		nds4droid_user();
		nds4droid_throttle();
		return mainLoopData.fps > 0 ? mainLoopData.fps : 1;
	}
	return 1;
}

void JNI(saveState, int slot)
{
	savestate_slot(slot);
}

void JNI(restoreState, int slot)
{
	loadstate_slot(slot);
#ifdef MEASURE_FIRST_FRAMES
	mff_do = true;
	mff_totalFrames = 0;
	mff_totalTime = 0;
#endif
}

void loadSettings(JNIEnv* env)
{
	CommonSettings.num_cores = sysconf( _SC_NPROCESSORS_ONLN );
	LOGI("%i cores detected", CommonSettings.num_cores); 
	CommonSettings.cheatsDisable = GetPrivateProfileBool(env,"General", "cheatsDisable", false, IniName);
	CommonSettings.autodetectBackupMethod = GetPrivateProfileInt(env,"General", "autoDetectMethod", 0, IniName);
	enableMicrophone = GetPrivateProfileBool(env, "General", "EnableMicrophone", true, IniName);

	video.rotation =  GetPrivateProfileInt(env,"Video","WindowRotate", 0, IniName);
	video.rotation_userset =  GetPrivateProfileInt(env,"Video","WindowRotateSet", video.rotation, IniName);
	video.layout_old = video.layout = GetPrivateProfileInt(env,"Video", "LCDsLayout", 0, IniName);
	video.swap = GetPrivateProfileInt(env,"Video", "LCDsSwap", 0, IniName);
	video.reset(); /* V72FIX: width/height 原先只由 setfilter 赋值，未调用时全为 0 */

	CommonSettings.hud.FpsDisplay = GetPrivateProfileBool(env,"Display","DisplayFps", false, IniName);
	CommonSettings.hud.FrameCounterDisplay = GetPrivateProfileBool(env,"Display","FrameCounter", false, IniName);
	CommonSettings.hud.ShowInputDisplay = GetPrivateProfileBool(env,"Display","DisplayInput", false, IniName);
	CommonSettings.hud.ShowGraphicalInputDisplay = GetPrivateProfileBool(env,"Display","DisplayGraphicalInput", false, IniName);
	CommonSettings.hud.ShowLagFrameCounter = GetPrivateProfileBool(env,"Display","DisplayLagCounter", false, IniName);
	CommonSettings.hud.ShowMicrophone = GetPrivateProfileBool(env,"Display","DisplayMicrophone", false, IniName);
	CommonSettings.hud.ShowRTC = GetPrivateProfileBool(env,"Display","DisplayRTC", false, IniName);
	video.screengap = GetPrivateProfileInt(env,"Display", "ScreenGap", 0, IniName);
	CommonSettings.showGpu.main = GetPrivateProfileInt(env,"Display", "MainGpu", 1, IniName) != 0;
	CommonSettings.showGpu.sub = GetPrivateProfileInt(env,"Display", "SubGpu", 1, IniName) != 0;
	frameskiprate = GetPrivateProfileInt(env,"Display", "FrameSkip", 1, IniName);

	CommonSettings.micMode = (TCommonSettings::MicMode)GetPrivateProfileInt(env,"MicSettings", "MicMode", (int)TCommonSettings::InternalNoise, IniName);

	CommonSettings.spu_advanced = GetPrivateProfileBool(env,"Sound", "SpuAdvanced", false, IniName);
	CommonSettings.spuInterpolationMode = (SPUInterpolationMode)GetPrivateProfileInt(env, "Sound","SPUInterpolation", 1, IniName);
	snd_synchmode = GetPrivateProfileInt(env, "Sound","SynchMode",0,IniName);
	snd_synchmethod = GetPrivateProfileInt(env, "Sound","SynchMethod",0,IniName);

	CommonSettings.advanced_timing = GetPrivateProfileBool(env,"Emulation", "AdvancedTiming", false, IniName);
	CommonSettings.use_jit = GetPrivateProfileInt(env, "Emulation","CpuMode", 1, IniName) != 0;
#ifndef HAVE_JIT
	/* V113: x86/x86_64 包里没有 ARM 代码生成后端，强制解释器 */
	CommonSettings.use_jit = false;
#endif
	CommonSettings.jit_max_block_size = GetPrivateProfileInt(env, "Emulation", "JitSize", 10, IniName);
	
	CommonSettings.GFX3D_HighResolutionInterpolateColor = GetPrivateProfileBool(env, "3D", "HighResolutionInterpolateColor", 0, IniName);
	CommonSettings.GFX3D_EdgeMark = GetPrivateProfileBool(env, "3D", "EnableEdgeMark", 0, IniName);
	CommonSettings.GFX3D_Fog = GetPrivateProfileBool(env, "3D", "EnableFog", 1, IniName);
	CommonSettings.GFX3D_Texture = GetPrivateProfileBool(env, "3D", "EnableTexture", 1, IniName);
	CommonSettings.GFX3D_LineHack = GetPrivateProfileBool(env, "3D", "EnableLineHack", 0, IniName);
	useMmapForRomLoading = GetPrivateProfileBool(env, "General", "UseMmap", true, IniName);
	CommonSettings.fwConfig.language = GetPrivateProfileInt(env, "Firmware","Language", 1, IniName);

}

void JNI_NOARGS(reloadFirmware)
{
	// 0.9.13 在 NDS_Reset() 内部重新生成固件（NDS_InitDefaultFirmware +
	// NDS_ApplyFirmwareSettingsWithConfig(CommonSettings.fwConfig)）
	NDS_Reset();
}

void JNI_NOARGS(loadSettings)
{
	loadSettings(env);
}

/* ===== V132: Slot-2 扩展设备 =====
   设置项存在 Java 偏好里（键 Slot2Device = NDS_SLOT2_TYPE 的整数值，
   GbaCartRom = .gba 文件绝对路径）。这里在 NDS_Init() 之后、NDS_Reset() 之前
   把设备插上；slot2_Reset() 会负责 connect()。GBA 卡带路径不可读时退化为“无”。 */
static std::string prefsString(JNIEnv* env, const char* key, const char* def)
{
	std::string out(def ? def : "");
	jclass javaClass = env->FindClass("com/opendoorstudios/ds4droid/DeSmuME");
	if(!javaClass)
		return out;
	jmethodID getSettingString = env->GetStaticMethodID(javaClass, "getSettingString",
			"(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
	if(!getSettingString)
		return out;
	jstring jkey = env->NewStringUTF(key);
	jstring jdef = env->NewStringUTF(def ? def : "");
	jstring val = (jstring)env->CallStaticObjectMethod(javaClass, getSettingString, jkey, jdef);
	env->DeleteLocalRef(jdef);
	env->DeleteLocalRef(jkey);
	if(val != NULL)
	{
		const char* c = env->GetStringUTFChars(val, NULL);
		if(c != NULL)
		{
			out = c;
			env->ReleaseStringUTFChars(val, c);
		}
		env->DeleteLocalRef(val);
	}
	return out;
}

static bool fileReadable(const std::string& p)
{
	if(p.empty())
		return false;
	FILE* f = fopen(p.c_str(), "rb");
	if(!f)
		return false;
	fclose(f);
	return true;
}

static void applySlot2FromPrefs(JNIEnv* env)
{
	if(slot2_device == NULL)		/* NDS_Init() 还没跑 */
		return;

	int type = GetPrivateProfileInt(env, "General", "Slot2Device", 0, IniName);
	if(type < 0 || type >= NDS_SLOT2_COUNT)
		type = NDS_SLOT2_NONE;

	if(type == NDS_SLOT2_GBACART)
	{
		std::string rom = prefsString(env, "GbaCartRom", "");
		if(!fileReadable(rom))
		{
			LOG("V132: Slot2 GBA cart ROM missing/unreadable, fallback to NONE\n");
			type = NDS_SLOT2_NONE;
		}
		else
		{
			GBACartridge_RomPath = rom;
			std::string::size_type dot = rom.find_last_of('.');
			std::string base = (dot == std::string::npos) ? rom : rom.substr(0, dot);
			GBACartridge_SRAMPath = base + ".sav";
			LOG("V132: Slot2 = GBA cart %s\n", rom.c_str());
		}
	}

	if((int)slot2_device_type != type)
		slot2_Change((NDS_SLOT2_TYPE)type);
}

void JNI_NOARGS(applySlot2)
{
	/* 每次开新游戏前调用：设置改了不用重启进程，重进一次游戏即生效 */
	applySlot2FromPrefs(env);
}


void JNI(init, jobject _inst)
{
#ifdef HAVE_NEON
	//neontest();
	enable_runfast();
#endif
	INFO("");


	InitDecoder();
	
	path.ReadPathSettings();
	if (video.layout > 2)
	{
		video.layout = video.layout_old = 0;
	}
	
	loadSettings(env);

	Desmume_InitOnce();
	//gpu_SetRotateScreen(video.rotation);
	Hud.reset();
	
	INFO("Init NDS");
	
	// slot1_List / slot2_List 由 MMU_Init() 填充，而 MMU_Init() 由 NDS_Init() 调用；
	// 因此 Change 必须放在 NDS_Init() 之后，否则 slot2_device 为 NULL 会 SIGSEGV。
	NDS_Init();

	slot1_Change(NDS_SLOT1_RETAIL_AUTO);
	/* V132: 先按设置项插入 Slot-2 设备（无/震动包/GBA 卡带/内存扩展…），
	   真正的 connect 由随后的 NDS_Reset() 里的 slot2_Reset() 完成。 */
	applySlot2FromPrefs(env);
	
	// 0.9.13 用 GPU->Change3DRendererByID()；Android 上没有 GL/EGL 3D 后端，走软光栅
	cur3DCore = RENDERID_SOFTRASTERIZER;
	GPU->Change3DRendererByID(cur3DCore);
	
	LOG("Init sound core\n");
	sndcoretype = GetPrivateProfileInt(env, "Sound","SoundCore2", SNDCORE_OPENSL, IniName);
	/* V73FIX: Java 侧 ENABLE_SOUND 默认 false，写进 ini 后这里读到 0 = SNDCORE_DUMMY -> 全程静音。
	   用户明确要声音，故 ini 给出的 0 一律按 OpenSL 处理（运行中仍可通过设置切回静音）。 */
	if (sndcoretype == SNDCORE_DUMMY)
		sndcoretype = SNDCORE_OPENSL;
	sndbuffersize = GetPrivateProfileInt(env, "Sound","SoundBufferSize2", DESMUME_SAMPLE_RATE*8/60, IniName);
	SPU_ChangeSoundCore(sndcoretype, sndbuffersize);
	SPU_SetSynchMode(snd_synchmode,snd_synchmethod);
	
	video.setfilter(GetPrivateProfileInt(env,"Video", "Filter", video.NONE, IniName));
	
	InitSpeedThrottle();
	
	mainLoopData.freq = 1000;
	mainLoopData.lastticks = GetTickCount();
}

void JNI(changeCpuMode, int type)
{
	// 0.9.13 的 JIT 由 CommonSettings.use_jit 控制，arm_jit_reset() 重建代码缓存
#ifdef HAVE_JIT
	CommonSettings.use_jit = (type != 0);
	arm_jit_reset(CommonSettings.use_jit);
#else
	CommonSettings.use_jit = false;
#endif
}

void JNI(change3D, int type)
{
	/* V131: core3DList 只有 {NULL, SOFTRASTERIZER} 两项，索引必须是 0/1。
	   旧设置里的 "2"（原 OpenGL 位）会让 Change3DRendererByID 读到数组外，
	   拿到的指针不可控；这里统一收敛：<=0 关 3D，其余一律软光栅。 */
	if (type <= 0)
		type = RENDERID_NULL;
	else
		type = RENDERID_SOFTRASTERIZER;

	cur3DCore = type;
	GPU->Change3DRendererByID(type);
}

void JNI(changeSound, int type)
{
	SPU_ChangeSoundCore(sndcoretype = type, sndbuffersize);
}

void JNI(changeSoundSynchMode, int synchmode)
{
	SPU_SetSynchMode(snd_synchmode = synchmode,snd_synchmethod);
}

void JNI(changeSoundSynchMethod, int synchmethod)
{
	SPU_SetSynchMode(snd_synchmode,snd_synchmethod = synchmethod);
}

jboolean JNI(loadRom, jstring path)
{
	/* V110: 换 ROM 前把三缓冲和输出缓冲清黑、下标复位，避免开机瞬间看到
	   上一个游戏最后一帧，或者上一帧没写满留下的噪点。 */
	memset(displayBuffers, 0, sizeof(displayBuffers));
	memset(video.buffer, 0, sizeof(video.buffer));
	memset(video.filteredbuffer, 0, sizeof(video.filteredbuffer));
	currDisplayBuffer = -1;
	newestDisplayBuffer = -2;

	jboolean isCopy; 
	const char* szPath = env->GetStringUTFChars(path, &isCopy);
	bool ret = nds4droid_loadrom(szPath);
	env->ReleaseStringUTFChars(path, szPath);
	return ret ? JNI_TRUE : JNI_FALSE;
}

void JNI(setWorkingDir, jstring path, jstring temp)
{
	jboolean isCopy; 
	const char* szPath = env->GetStringUTFChars(path, &isCopy);
	strncpy(::path.pathToModule, szPath, MAX_PATH);
	env->ReleaseStringUTFChars(path, szPath);
	
	szPath = env->GetStringUTFChars(temp, &isCopy);
	strncpy(androidTempPath, szPath, 1024);
	env->ReleaseStringUTFChars(temp, szPath);
}

void JNI(touchScreenTouch, int x, int y)
{
	if(x<0) x = 0; else if(x>255) x = 255;
	if(y<0) y = 0; else if(y>192) y = 192;
	NDS_setTouchPos(x,y);
}

void JNI_NOARGS(touchScreenRelease)
{
	NDS_releaseTouch();
}

void JNI(setButtons, int l, int r, int up, int down, int left, int right, int a, int b, int x, int y, int start, int select, int lid)
{
	NDS_setPad(right, left, down, up, select, start, b, a, y, x, l, r, false, !lid);
}

jint JNI_NOARGS(getNumberOfCheats)
{
	return cheats == NULL ? 0 : cheats->getSize();
}

jstring JNI(getCheatName, int pos)
{
	if(cheats == NULL || pos < 0 || pos >= cheats->getSize())
		return 0;
	return env->NewStringUTF(cheats->getItemByIndex(pos)->description);
}

jboolean JNI(getCheatEnabled, int pos)
{
	if(cheats == NULL || pos < 0 || pos >= cheats->getSize())
		return 0;
	return cheats->getItemByIndex(pos)->enabled ? JNI_TRUE : JNI_FALSE;
}

jstring JNI(getCheatCode, int pos)
{
	if(cheats == NULL || pos < 0 || pos >= cheats->getSize())
		return 0;
	char buffer[1024] = {0};
	cheats->getXXcodeString(*cheats->getItemByIndex(pos), buffer);
	jstring ret = env->NewStringUTF(buffer);
	return ret;
}

jint JNI(getCheatType, int pos)
{
	if(cheats == NULL || pos < 0 || pos >= cheats->getSize())
		return 0;
	return cheats->getItemByIndex(pos)->type;
}

void JNI(addCheat, jstring description, jstring code)
{
	if(cheats == NULL)
		return;
	jboolean isCopy;
	const char* descBuff = env->GetStringUTFChars(description, &isCopy);
	const char* codeBuff = env->GetStringUTFChars(code, &isCopy);
	char codeCopy[1024], descCopy[1024];
	strncpy(codeCopy, codeBuff, sizeof(codeCopy)-1); codeCopy[sizeof(codeCopy)-1] = 0;
	strncpy(descCopy, descBuff, sizeof(descCopy)-1); descCopy[sizeof(descCopy)-1] = 0;
	cheats->add_AR(codeCopy, descCopy, TRUE);
	env->ReleaseStringUTFChars(description, descBuff);
	env->ReleaseStringUTFChars(code, codeBuff);
}

void JNI(updateCheat, jstring description, jstring code, jint pos)
{
	if(cheats == NULL)
		return;
	jboolean isCopy;
	const char* descBuff = env->GetStringUTFChars(description, &isCopy);
	const char* codeBuff = env->GetStringUTFChars(code, &isCopy);
	char codeCopy[1024], descCopy[1024];
	strncpy(codeCopy, codeBuff, sizeof(codeCopy)-1); codeCopy[sizeof(codeCopy)-1] = 0;
	strncpy(descCopy, descBuff, sizeof(descCopy)-1); descCopy[sizeof(descCopy)-1] = 0;
	cheats->update_AR(codeCopy, descCopy, TRUE, pos);
	env->ReleaseStringUTFChars(description, descBuff);
	env->ReleaseStringUTFChars(code, codeBuff);
}

void JNI_NOARGS(saveCheats)
{
	if(cheats)
		cheats->save();
}

void JNI(setCheatEnabled, int pos, jboolean enabled)
{
	if(cheats)
		cheats->getItemByIndex(pos)->enabled = enabled == JNI_TRUE ? true : false;
}

void JNI(deleteCheat, jint pos)
{
	if(cheats)
		cheats->remove(pos);
}

void JNI_NOARGS(closeRom)
{
	NDS_FreeROM();
	execute = false;
	Hud.resetTransient();
	NDS_Reset();
}

void JNI_NOARGS(exit)
{
#ifdef USE_PROFILER
	if(profiler_start && !profiler_end)
	{
		moncleanup();
		profiler_end = true;
		
		INFO("profile end\n");
	}
#endif
	exit(0);
}

} //end extern "C"

unsigned int GetPrivateProfileInt(JNIEnv* env, const char* lpAppName, const char* lpKeyName, int nDefault, const char* lpFileName)
{
	jclass javaClass = env->FindClass("com/opendoorstudios/ds4droid/DeSmuME");
	if(!javaClass)
		return nDefault;
	jmethodID getSettingInt = env->GetStaticMethodID(javaClass, "getSettingInt","(Ljava/lang/String;I)I");
	jstring key = env->NewStringUTF(lpKeyName);
	int ret = env->CallStaticIntMethod(javaClass, getSettingInt, key, nDefault);
	return ret;
}

bool GetPrivateProfileBool(JNIEnv* env, const char* lpAppName, const char* lpKeyName, bool bDefault, const char* lpFileName)
{
	return GetPrivateProfileInt(env, lpAppName, lpKeyName, bDefault ? 1 : 0, lpFileName);
}