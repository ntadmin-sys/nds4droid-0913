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

import java.io.File;
import java.util.Locale;
import java.util.Map.Entry;

import android.content.Context;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager.NameNotFoundException;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Environment;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.Preference.OnPreferenceClickListener;
import android.preference.PreferenceActivity;
import android.preference.PreferenceGroup;
import android.preference.PreferenceManager;
import android.view.KeyEvent;
import android.widget.Toast;

public class Settings extends PreferenceActivity {

	/* V106: 应用界面语言。空串跟随系统；否则用 createConfigurationContext 覆盖 Activity 的 Resources。 */
	public static String getAppLocaleTag(Context c) {
		try {
			String t = PreferenceManager.getDefaultSharedPreferences(c).getString(APP_LANGUAGE, "");
			return t == null ? "" : t;
		} catch (Throwable t) { return ""; }
	}

	public static Locale localeOfTag(String tag) {
		if (tag == null || tag.length() == 0) return null;
		if (tag.equals("zh-rCN")) return Locale.SIMPLIFIED_CHINESE;
		String[] p = tag.split("-");
		if (p.length == 1) return new Locale(p[0]);
		if (p.length == 2) return new Locale(p[0], p[1]);
		return new Locale(p[0], p[1], p[2]);
	}

	public static Context wrapAppLocale(Context base) {
		Locale l = localeOfTag(getAppLocaleTag(base));
		if (l == null) return base;
		Locale.setDefault(l);
		Configuration cfg = new Configuration(base.getResources().getConfiguration());
		cfg.setLocale(l);
		return base.createConfigurationContext(cfg);
	}

	/* 把语言代码翻成 “简体中文” 这类可读名，作为设置项摘要 */
	private String getAppLanguageSummary(String tag) {
		String name;
		if (tag == null || tag.length() == 0) name = getString(R.string.applang_follow);
		else {
			Locale l = localeOfTag(tag);
			name = (l == null) ? tag : l.getDisplayName(l);
		}
		return getString(R.string.AppLanguageCurrent, name);
	}


	
	static final int EDIT_LAYOUT_ID = 1337;

	/* V132: Slot-2 扩展槽 */
	static final int PICK_GBA_ROM = 1338;
	public static final String SLOT2_DEVICE = "Slot2Device";
	public static final String GBA_CART_ROM = "GbaCartRom";

	void updateGbaCartSummary() {
		Preference p = findPreference(GBA_CART_ROM);
		if(p == null)
			return;
		String v = PreferenceManager.getDefaultSharedPreferences(this).getString(GBA_CART_ROM, null);
		if(v == null || v.length() == 0)
			p.setSummary(R.string.Slot2GbaRomDesc);
		else
			p.setSummary(v);
	}

	/* V135: 递归摘掉指定 key 的 Preference（PreferenceGroup.removePreference 只认直接子项） */
	private boolean removePrefByKey(PreferenceGroup group, String key) {
		if(group == null || key == null)
			return false;
		for(int i = 0; i < group.getPreferenceCount(); i++) {
			Preference p = group.getPreference(i);
			if(key.equals(p.getKey())) {
				group.removePreference(p);
				return true;
			}
			if(p instanceof PreferenceGroup && removePrefByKey((PreferenceGroup) p, key))
				return true;
		}
		return false;
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		if(requestCode == PICK_GBA_ROM) {
			if(resultCode == RESULT_OK && data != null) {
				String path = data.getStringExtra(FileDialog.RESULT_PATH);
				if(path != null && path.length() > 0) {
					PreferenceManager.getDefaultSharedPreferences(this).edit()
						.putString(GBA_CART_ROM, path).commit();
					updateGbaCartSummary();
					Toast.makeText(this, path, Toast.LENGTH_SHORT).show();
				}
			}
			return;
		}
		super.onActivityResult(requestCode, resultCode, data);
	}
	
	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		addPreferencesFromResource(R.xml.settings);
		
		final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
		/* V106: 切换界面语言后立即重建本页，让新语言马上生效 */
		/* V114: x86/x86_64 的 JIT 是 AsmJit 后端，把条目名换掉，别写成 arm64_emit */
		if(!armHost()) {
			ListPreference cpu = (ListPreference) findPreference(CPU_MODE);
			if(cpu != null)
				cpu.setEntries(getResources().getTextArray(R.array.executionengines2x86));
		}
		Preference appLang = findPreference(APP_LANGUAGE);
		if(appLang != null) {
			appLang.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
				@Override
				public boolean onPreferenceChange(Preference pref, Object v) {
					/* 监听器比 persistString 先触发，这里先落盘再重建，避免用旧语言重建 */
					PreferenceManager.getDefaultSharedPreferences(Settings.this).edit()
						.putString(APP_LANGUAGE, String.valueOf(v)).commit();
					pref.setSummary(getAppLanguageSummary(String.valueOf(v)));
					recreate();
					return true;
				}
			});
			appLang.setSummary(getAppLanguageSummary(prefs.getString(APP_LANGUAGE, "")));
		}
		/* V133: 「屏幕过滤器」这一项按当前画面后端显示不同的一份列表：
		   Canvas 用 CPU 滤镜（2xSaI/HQ2x…），OpenGL 用 GPU 滤镜（平滑/锐利/LCD/CRT/CUT2）。 */
		final boolean glBackend = isGlBackend(this);
		/* 框架的 Preference 没有 setVisible，把不需要的那条从所属分组里摘掉。
		   V135: 这两条挂在嵌套的 PreferenceScreen（Display）下，
		   PreferenceScreen.removePreference() 只处理直接子项，必须递归找真正的父分组。 */
		if(glBackend)
			removePrefByKey(getPreferenceScreen(), SCREEN_FILTER);
		else
			removePrefByKey(getPreferenceScreen(), GL_FILTER);
		/* 切开画面后端后再进设置，过滤器那行要换成另一套，本页重建即可 */
		Preference backend = findPreference(VIDEO_BACKEND);
		if(backend != null) {
			backend.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
				@Override
				public boolean onPreferenceChange(Preference pref, Object v) {
					final boolean toGl = "1".equals(String.valueOf(v));
					if(toGl != glBackend) {
						new Handler().post(new Runnable() {
							@Override
							public void run() { recreate(); }
						});
					}
					return true;
				}
			});
		}

		/* V132: Slot-2 的 GBA 卡带 ROM —— 点一下开文件浏览器选 .gba */
		Preference gba = findPreference(GBA_CART_ROM);
		if(gba != null) {
			gba.setOnPreferenceClickListener(new OnPreferenceClickListener() {
				@Override
				public boolean onPreferenceClick(Preference pref) {
					Intent i = new Intent(Settings.this, FileDialog.class);
					i.setAction(Intent.ACTION_PICK);
					String cur = PreferenceManager.getDefaultSharedPreferences(Settings.this)
							.getString(GBA_CART_ROM, null);
					String start = Environment.getExternalStorageDirectory().getPath();
					if(cur != null) {
						File parent = new File(cur).getParentFile();
						if(parent != null && parent.isDirectory())
							start = parent.getPath();
					}
					i.putExtra(FileDialog.START_PATH, start);
					i.putExtra(FileDialog.FORMAT_FILTER, new String[] {".gba"});
					startActivityForResult(i, PICK_GBA_ROM);
					return true;
				}
			});
			updateGbaCartSummary();
		}

		findPreference(EDIT_LAYOUT).setOnPreferenceClickListener(new OnPreferenceClickListener() {
			@Override
			public boolean onPreferenceClick(Preference pref) {
				startActivityForResult(new Intent(Settings.this, ButtonLayoutEditor.class), EDIT_LAYOUT_ID);
				return true;
			}
			
		});
		
		findPreference(RESET_LAYOUT).setOnPreferenceClickListener(new OnPreferenceClickListener() {

			@Override
			public boolean onPreferenceClick(Preference preference) {
				applyLayoutDefaults(prefs, true);
				return true;
			}
			
		});
		
		findPreference(EDIT_MAPPINGS).setOnPreferenceClickListener(new OnPreferenceClickListener() {

			@Override
			public boolean onPreferenceClick(Preference preference) {
				startActivity(new Intent(Settings.this, KeyMapSettings.class));
				return true;
			}
			
		});
			
	}
	
	static void applyLayoutDefaults(SharedPreferences prefs, boolean overwrite) {
		SharedPreferences.Editor edit = prefs.edit();
		for(Entry<Integer, Button> button : Button.portraitToDefault.entrySet()) {
			final String prefBase = "Controls.Portrait." + Button.getButtonName(button.getValue().id);
			if(!overwrite && prefs.contains(prefBase + ".Left"))
				continue;
			edit.remove(prefBase + ".Left");
			edit.remove(prefBase + ".Right");
			edit.remove(prefBase + ".Top");
			edit.remove(prefBase + ".Bottom");
		}
		if(overwrite || !prefs.contains("Controls.Portrait.Draw"))
				edit.putBoolean("Controls.Portrait.Draw", true);
		for(Entry<Integer, Button> button : Button.landscapeToDefault.entrySet()) {
			final String prefBase = "Controls.Landscape." + Button.getButtonName(button.getValue().id);
			if(!overwrite && prefs.contains(prefBase + ".Left"))
				continue;
			edit.remove(prefBase + ".Left");
			edit.remove(prefBase + ".Right");
			edit.remove(prefBase + ".Top");
			edit.remove(prefBase + ".Bottom");
		}
		if(overwrite || !prefs.contains("Controls.Landscape.Draw"))
			edit.putBoolean("Controls.Landscape.Draw", true);
		if(overwrite || !prefs.contains(BUTTON_TRANSPARENCY))
			edit.putInt(BUTTON_TRANSPARENCY, 78);
		if(overwrite || !prefs.contains(HAPTIC))
			edit.putBoolean(HAPTIC, false);
		if(overwrite || !prefs.contains(ALWAYS_TOUCH))
			edit.putBoolean(ALWAYS_TOUCH, false);
		edit.apply();
	}
	
	public static final String SHOW_TOUCH_MESSAGE = "ShowTouchMessage";
	public static final String DESMUME_PATH = "DeSmuMEPath";

	/* V120: ROM 浏览器固定起点（长按文件夹设置），和存档目录 DESMUME_PATH 无关 */
	public static final String ROM_START_DIR = "RomStartDir";
	public static final String SHOW_FPS = "DisplayFps";
	public static final String FRAME_SKIP = "FrameSkip";
	public static final String SCREEN_FILTER = "Filter";
	public static final String RENDERER = "Renderer";
	public static final String ENABLE_SOUND = "SoundCore2";
	public static final String SHOW_SOUND_MESSAGE = "ShowSoundMessage";
	public static final String INSTALLED_RELEASE = "InstalledRelease";
	public static final String EDIT_LAYOUT = "Controls.EditLayout";
	public static final String RESET_LAYOUT = "Controls.ResetLayout";
	public static final String LCD_SWAP = "LCDsSwap";
	public static final String BUTTON_TRANSPARENCY = "Controls.Transparency";
	public static final String HAPTIC = "Controls.Haptic";
	public static final String EDIT_MAPPINGS = "Controls.EditMappings";
	public static final String MAPPING_UP = "Controls.KeyMap.Up";
	public static final String MAPPING_DOWN = "Controls.KeyMap.Down";
	public static final String MAPPING_LEFT = "Controls.KeyMap.Left";
	public static final String MAPPING_RIGHT = "Controls.KeyMap.Right";
	public static final String MAPPING_A = "Controls.KeyMap.A";
	public static final String MAPPING_B = "Controls.KeyMap.B";
	public static final String MAPPING_X = "Controls.KeyMap.X";
	public static final String MAPPING_Y = "Controls.KeyMap.Y";
	public static final String MAPPING_START = "Controls.KeyMap.Start";
	public static final String MAPPING_SELECT = "Controls.KeyMap.Select";
	public static final String MAPPING_L = "Controls.KeyMap.L";
	public static final String MAPPING_R = "Controls.KeyMap.R";
	public static final String MAPPING_TOUCH = "Controls.KeyMap.Touch";
	public static final String MAPPING_OPTIONS = "Controls.KeyMap.Options";
	public static final String DONT_ROTATE_LCDS = "WindowRotate";
	public static final String LANGUAGE = "Language";
	/* V106: 应用界面语言，与 DS 固件语言(Language)互相独立；空串=跟随系统 */
	public static final String APP_LANGUAGE = "AppLanguage";
	public static final String ENABLE_MICROPHONE = "EnableMicrophone";
	public static final String ALWAYS_TOUCH = "Controls.AlwaysTouch";
	public static final String MAINTAIN_ASPECT_RATIO = "MaintainAspectRatio";
	public static final String MAIN_SCREEN_ONLY = "MainScreenOnly";
	public static final String SPECIFIC_SCREEN_ONLY = "SpecificScreenOnly";
	public static final String FIRST_OUYA_RUN = "FirstOUYARun";
	public static final String LAST_ROM_DIR = "LastROMDir";
	public static final String CPU_MODE = "CpuMode";

	/* V114: 四个 ABI 都有后端了（ARM 走 byte4byte，x86 走 AsmJit） */
	public static boolean jitCapable() {
		return true;
	}

	/* ARM 主机用 byte4byte 后端，稳定性已验证，默认开 JIT；
	   x86/x86_64 用 AsmJit 后端，未在真机上验证过，默认停在解释器。 */
	public static boolean armHost() {
		final String abi = android.os.Build.CPU_ABI;
		return abi != null && (abi.startsWith("arm") || abi.startsWith("aarch64"));
	}

	public static String defaultCpuMode() {
		return armHost() ? "1" : "0";
	}

	/* V133: 画面后端。1 = OpenGL + CUT2（默认），0 = Canvas（兼容） */
	public static final String VIDEO_BACKEND = "VideoBackend";
	/* V133: OpenGL 后端专用的屏幕过滤器 */
	public static final String GL_FILTER = "GlFilter";
	/* 0 无 / 1 平滑 / 2 锐利 / 3 LCD / 4 CRT / 5 CUT2 */
	public static int glFilterIndex(Context c) {
		try {
			return Integer.parseInt(PreferenceManager.getDefaultSharedPreferences(c)
					.getString(GL_FILTER, "5"));
		} catch(Exception e) {
			return 5;
		}
	}

	public static boolean isGlBackend(Context c) {
		try {
			return !"0".equals(PreferenceManager.getDefaultSharedPreferences(c)
					.getString(VIDEO_BACKEND, "1"));
		} catch(Exception e) {
			return true;
		}
	}
	public static final String SOUND_SYNC_MODE = "SynchMode";
	public static final String JIT_SIZE ="JitSize";
	public static final String ENABLE_FOG = "EnableFog";
	public static final String ENABLE_AUTOSAVE = "EnableAutosave";
	public static final String AUTOSVAE_FREQUENCY = "AutosaveFrequency";
	public static final String DISABLE_ROM_BROWSER = "DisableROMBrowser";
	public static final String JIT_GUARD_V54 = "JitGuardV54";
	public static final String JIT_GUARD_V61 = "JitGuardV61";
	public static final String JIT_GUARD_V63 = "JitGuardV63";
	public static final String JIT_GUARD_V64 = "JitGuardV64";
	public static final String JIT_GUARD_V65 = "JitGuardV65";
	
	static void applyMappingDefaults(SharedPreferences prefs, boolean overwrite) {
		final SharedPreferences.Editor editor = prefs.edit();
		if(overwrite || !prefs.contains(MAPPING_UP))
			editor.putInt(MAPPING_UP, KeyEvent.KEYCODE_DPAD_UP);
		if(overwrite || !prefs.contains(MAPPING_DOWN))
			editor.putInt(MAPPING_DOWN, KeyEvent.KEYCODE_DPAD_DOWN);
		if(overwrite || !prefs.contains(MAPPING_LEFT))
			editor.putInt(MAPPING_LEFT, KeyEvent.KEYCODE_DPAD_LEFT);
		if(overwrite || !prefs.contains(MAPPING_RIGHT))
			editor.putInt(MAPPING_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT);
		if(overwrite || !prefs.contains(MAPPING_A))
			editor.putInt(MAPPING_A, KeyEvent.KEYCODE_BUTTON_B);
		if(overwrite || !prefs.contains(MAPPING_B))
			editor.putInt(MAPPING_B, KeyEvent.KEYCODE_BUTTON_A);
		if(overwrite || !prefs.contains(MAPPING_X))
			editor.putInt(MAPPING_X, KeyEvent.KEYCODE_BUTTON_Y);
		if(overwrite || !prefs.contains(MAPPING_Y))
			editor.putInt(MAPPING_Y, KeyEvent.KEYCODE_BUTTON_X);
		if(overwrite || !prefs.contains(MAPPING_START))
			editor.putInt(MAPPING_START, KeyEvent.KEYCODE_BUTTON_THUMBR);
		if(overwrite || !prefs.contains(MAPPING_SELECT))
			editor.putInt(MAPPING_SELECT, KeyEvent.KEYCODE_BUTTON_THUMBL);
		if(overwrite || !prefs.contains(MAPPING_L))
			editor.putInt(MAPPING_L, KeyEvent.KEYCODE_BUTTON_L1);
		if(overwrite || !prefs.contains(MAPPING_R))
			editor.putInt(MAPPING_R, KeyEvent.KEYCODE_BUTTON_R1);
		if(overwrite || !prefs.contains(MAPPING_TOUCH))
			editor.putInt(MAPPING_TOUCH, KeyEvent.KEYCODE_T);
		if(overwrite || !prefs.contains(MAPPING_OPTIONS))
			editor.putInt(MAPPING_OPTIONS, KeyEvent.KEYCODE_BUTTON_START);
		editor.apply();
	}
	
	public static void applyDefaults(Context context) {
		final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
		SharedPreferences.Editor editor = prefs.edit();
		
		if(MainActivity.IS_OUYA) {
			//check if we should overwrite settings with the OUYA defaults
			if(!prefs.contains(FIRST_OUYA_RUN)) {
				editor.putBoolean(FIRST_OUYA_RUN, true);
				
				editor.putBoolean("Controls.Landscape.Draw", false);
				editor.putBoolean("Controls.Portrait.Draw", false);
				editor.putBoolean(SHOW_TOUCH_MESSAGE, false);
				editor.putBoolean(ALWAYS_TOUCH, true);
				editor.putBoolean(ENABLE_SOUND, true);
				editor.putBoolean(ENABLE_MICROPHONE, false);
				editor.putBoolean(SHOW_SOUND_MESSAGE, false);
				
				editor.apply();
				
			}
		}
		
		if(prefs.contains(INSTALLED_RELEASE)) {
			int currentInstall = prefs.getInt(INSTALLED_RELEASE, 0);
			if(prefs.contains(FRAME_SKIP)) {
				int currentFS = Integer.valueOf(prefs.getString(FRAME_SKIP, "0"));
				//from version 20->21 the default frameskip changed from 1 to 3
				if(currentInstall <= 20 && currentFS == 1)
					editor.putString(FRAME_SKIP, "3");
			}
			if(prefs.contains(CPU_MODE)) {
				//the new default cpu engine in 35 is "lightning jit"
				if(currentInstall <= 34)
					editor.putString(CPU_MODE, "1"); /* V104: 2/3 与 1 等价，统一成 1 */
			}
		}
		
		if(!prefs.contains(SHOW_TOUCH_MESSAGE))
			editor.putBoolean(SHOW_TOUCH_MESSAGE, true);
		if(!prefs.contains(SHOW_FPS))
			editor.putBoolean(SHOW_FPS, false);
		if(!prefs.contains(FRAME_SKIP))
			editor.putString(FRAME_SKIP, "3");
		if(!prefs.contains(SCREEN_FILTER))
			editor.putString(SCREEN_FILTER, "0");
		if(!prefs.contains(RENDERER))
			editor.putString(RENDERER, "1");
		if(!prefs.contains(ENABLE_SOUND))
			editor.putBoolean(ENABLE_SOUND, false);
		if(!prefs.contains(SHOW_SOUND_MESSAGE))
			editor.putBoolean(SHOW_SOUND_MESSAGE, true);
		if(!prefs.contains(LCD_SWAP))
			editor.putBoolean(LCD_SWAP, false);
		if(!prefs.contains(DONT_ROTATE_LCDS))
			editor.putBoolean(DONT_ROTATE_LCDS, false);
		if(!prefs.contains(ENABLE_MICROPHONE))
			editor.putBoolean(ENABLE_MICROPHONE, true);
		/* V109: 铺满拉伸已废弃，无论旧值是什么都归到“保比例贴顶” */
		editor.putBoolean(MAINTAIN_ASPECT_RATIO, true);
		if(!prefs.contains(MAIN_SCREEN_ONLY))
			editor.putBoolean(MAIN_SCREEN_ONLY, false);
		if(!prefs.contains(SPECIFIC_SCREEN_ONLY))
			editor.putString(SPECIFIC_SCREEN_ONLY, "0");
		if(!prefs.contains(LAST_ROM_DIR))
			editor.putString(LAST_ROM_DIR, Environment.getExternalStorageDirectory().getPath() );
		if(!prefs.contains(CPU_MODE))
			editor.putString(CPU_MODE, "0");
		if(!prefs.contains(SOUND_SYNC_MODE))
			editor.putString(SOUND_SYNC_MODE, "0");
		if(!prefs.contains(ENABLE_FOG))
			editor.putBoolean(ENABLE_FOG, true);
		if(!prefs.contains(JIT_SIZE))
			editor.putInt(JIT_SIZE,10);
		if(!prefs.contains(ENABLE_AUTOSAVE))
			editor.putBoolean(ENABLE_AUTOSAVE, true);
		if(!prefs.contains(AUTOSVAE_FREQUENCY))
			editor.putString(AUTOSVAE_FREQUENCY, "1");
		if(!prefs.contains(DISABLE_ROM_BROWSER))
			editor.putBoolean(DISABLE_ROM_BROWSER, false);
		if(!prefs.contains(LANGUAGE)) {
			final String userLanguage = Locale.getDefault().getISO3Language();
			int lang = 1; //english
			if(userLanguage.equals("jpn")) 
				lang = 0;			
			else if(userLanguage.equals("fra")) 
				lang = 2;
			else if(userLanguage.equals("deu"))
				lang = 3;
			else if(userLanguage.equals("ita"))
				lang = 4;
			else if(userLanguage.equals("spa"))
				lang = 5;
			editor.putString(LANGUAGE, String.valueOf(lang));
		}
		applyLayoutDefaults(prefs, false);
		applyMappingDefaults(prefs, false);
		/* V104: 0.9.13 里执行引擎只有 “解释器(0)” 和 “JIT(非0)” 两条分支，
		   早期版本存下的 2/3 指向已不存在选项，统一归一到 1。 */
		if(prefs.contains(CPU_MODE)) {
			final String cm = prefs.getString(CPU_MODE, "1");
			if("2".equals(cm) || "3".equals(cm))
				editor.putString(CPU_MODE, "1");
			if(!jitCapable())
				editor.putString(CPU_MODE, "0");
		}
		// v54：AArch64 dynarec 存在越界写（会 SIGSEGV），首次升级时把执行引擎
		// 重置为解释器，保证可用；要试 JIT 请在设置→执行引擎里手动选。
		if(!prefs.contains(JIT_GUARD_V65)) {
			editor.putString(CPU_MODE, defaultCpuMode());
			editor.putBoolean(JIT_GUARD_V65, true);
		}
		if(!prefs.contains(JIT_GUARD_V64)) {
			editor.putString(CPU_MODE, defaultCpuMode());
			editor.putBoolean(JIT_GUARD_V64, true);
		}
		if(!prefs.contains(JIT_GUARD_V63)) {
			// v63: 修复 thumb_instruction_compilers 越界（ARM 指令误入 thumb 分支）
			editor.putString(CPU_MODE, defaultCpuMode());
			editor.putBoolean(JIT_GUARD_V63, true);
		}
		if(!prefs.contains(JIT_GUARD_V61)) {
			// arm64-v8a 包启用 0.9.13 自带的 AArch64 dynarec
			editor.putString(CPU_MODE, defaultCpuMode());
			editor.putBoolean(JIT_GUARD_V61, true);
		}

		if(!prefs.contains(JIT_GUARD_V54)) {
			// 32 位(armeabi-v7a)包走的是成熟的 ARM dynarec，默认开 JIT
			editor.putString(CPU_MODE, "1");
			editor.putBoolean(JIT_GUARD_V54, true);
		}

		try {
			PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
			editor.putInt(INSTALLED_RELEASE, info.versionCode);
		} catch (NameNotFoundException e) {
		}
		editor.apply();
	}
	
}
