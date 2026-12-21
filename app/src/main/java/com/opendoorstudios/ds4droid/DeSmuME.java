package com.opendoorstudios.ds4droid;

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

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.preference.PreferenceManager;
import android.util.Log;

class DeSmuME {
	
	public static Context context;
	
	static boolean loaded = false;
	
	static final int CPUTYPE_COMPAT =  0;
	static final int CPUTYPE_V7 = 1;
	static final int CPUTYPE_NEON = 2;
	
	static void load()
	{
		if(loaded)
			return;
		// 改造后只保留单一内核库：
		//   armeabi-v7a 包含 ARM JIT，arm64-v8a 走解释器
		System.loadLibrary("desmumecompat");
		Log.i(MainActivity.TAG, "Using unified native library (libdesmumecompat)");
		loaded = true;
	}
	
	// 原实现在 cpudetect 原生库中（该库依赖 NDK cpufeatures 模块，已随多模块架构一并废弃），
	// 这里改用 Java 层实现，仅供“关于”界面展示使用。
	static int getCPUFamily()
	{
		for (String abi : android.os.Build.SUPPORTED_ABIS)
		{
			if (abi.startsWith("arm")) return 1;
			if (abi.startsWith("x86")) return 2;
		}
		return 0;
	}

	static int getCPUType()
	{
		for (String abi : android.os.Build.SUPPORTED_ABIS)
		{
			if (abi.equals("armeabi-v7a")) return CPUTYPE_V7;   // 含 ARM JIT
			if (abi.equals("arm64-v8a")) return CPUTYPE_COMPAT; // 解释器
		}
		return CPUTYPE_COMPAT;
	}
	static native void init();
	static native void runCore();
	static native void resize(Bitmap bitmap);
	static native int draw(Bitmap bitmapMain, Bitmap bitmapTouch, boolean rotate);
	static native void touchScreenTouch(int x, int y);
	static native void touchScreenRelease();
	static native void setButtons(int l, int r, int up, int down, int left, int right, int a, int b, int x, int y, int start, int select, int lid);
	static native boolean loadRom(String path);
	static native void setWorkingDir(String path, String temp);
	static native void saveState(int slot);
	static native void restoreState(int slot);
	static native void loadSettings();
	static native int getNativeWidth();
	static native String getProbe();
	/* V111: 已完整渲染并推入三缓冲的帧数 */
	static native int getFrameCount();
	static native int getNativeHeight();
	static native void setFilter(int index);
	static native void change3D(int set);
	static native void changeSound(int set);
	static native void setSoundPaused(int set);
	static native void reloadFirmware();
	static native int getNumberOfCheats();
	static native String getCheatName(int pos);
	static native boolean getCheatEnabled(int pos);
	static native String getCheatCode(int pos);
	static native int getCheatType(int pos);
	static native void addCheat(String description, String code);
	static native void updateCheat(String description, String code, int pos);
	static native void saveCheats();
	static native void setCheatEnabled(int pos, boolean enabled);
	static native void deleteCheat(int pos);
	static native void setMicPaused(int set);
	static native void closeRom();
	static native void exit();
	static native void changeCpuMode(int mode);
	/* V107: 100=原速，200=2倍…，0=不节流(最大) */
	static native void setSpeed(int percent);
	static native void changeSoundSynchMode(int mode);
	/* V132: 按设置项插入 Slot-2 设备（无/震动包/GBA 卡带…），开新游戏前调用 */
	static native void applySlot2();

	/* V133: OpenGL / CUT2 渲染路径（都必须在 GL 线程调用） */
	static native boolean glInit();
	static native void glSetFilter(int index);
	static native void glShutdown();
	static native void glSetLayout(int sw, int sh,
			int x0, int y0, int w0, int h0,
			int x1, int y1, int w1, int h1);
	static native int glDraw();
	
	static boolean touchScreenMode = false;
	static boolean fastForwardMode = false;
	static boolean inited = false;
	static boolean romLoaded = false;
	static boolean lidOpen = true;
	static String loadedRom = null;
	
	/* V132: 原生层读字符串偏好（Slot-2 的 GBA 卡带路径等） */
	public static String getSettingString(String name, String def)
	{
		try {
			SharedPreferences pm = PreferenceManager.getDefaultSharedPreferences(context);
			String v = pm.getString(name, def);
			return v == null ? def : v;
		}
		catch(ClassCastException e) {
			return def;
		}
	}

	public static int getSettingInt(String name, int def)
	{
		SharedPreferences pm = PreferenceManager.getDefaultSharedPreferences(context);
		if(!pm.contains(name))
			return def;
		try {
			return pm.getInt(name, def);
		}
		catch(ClassCastException e) {
		}
		try {
			String ret = pm.getString(name, String.valueOf(def));
			return Integer.valueOf(ret);
		}
		catch(ClassCastException e) {
		}
		try {
			Boolean ret = pm.getBoolean(name, def == 0 ? false : true);
			return ret.booleanValue() ? 1 : 0;
		}
		catch(ClassCastException e) {
		}
		return def;
	}

}
