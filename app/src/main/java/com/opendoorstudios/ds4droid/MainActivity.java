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
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Date;
import java.util.Timer;
import java.util.TimerTask;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.DialogInterface.OnCancelListener;
import android.content.Intent;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.content.SharedPreferences;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Bitmap.Config;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Message;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceHolder.Callback;
import android.view.SurfaceView;
import android.view.View; /* V80FIX */
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.view.WindowManager;

public class MainActivity extends Activity implements OnSharedPreferenceChangeListener {

	static EmulatorThread coreThread;
	static Controls controls;
	NDSView view;
	/* V133: GL 画面层与承载它的根布局 */
	GlScreenView glView;
	FrameLayout rootLayout;
	boolean glMode = false;
	static final String TAG = "nds4droid";
	Dialog loadingDialog = null;
	
	Handler msgHandler = new Handler() {
		
		@Override
		public
		void dispatchMessage(Message msg) {
			switch(msg.what) {
			case PICK_ROM:
				pickRom();
				break;
			case LOADING_START:
				if(loadingDialog == null) {
					final String loadingMsg = getResources().getString(R.string.loading);
					loadingDialog = ProgressDialog.show(MainActivity.this, null, loadingMsg, true);
					break;
				}
				break;
			case LOADING_END:
				if(loadingDialog != null) {
					loadingDialog.dismiss();
					loadingDialog = null;
				}
				break;
			case ROM_ERROR:
				AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
				builder.setMessage(R.string.rom_error).setPositiveButton(R.string.OK, new DialogInterface.OnClickListener() {
					
					@Override
					public void onClick(DialogInterface arg0, int arg1) {
						arg0.dismiss();
						pickRom();
					}
				}).setOnCancelListener(new OnCancelListener() {

					@Override
					public void onCancel(DialogInterface arg0) {
						arg0.dismiss();
						pickRom();
					}
					
				});
				builder.create().show();
			}
		}
		
	};
	
	public static final int PICK_ROM = 1338;
	public static final int PICK_ROM_SAF = 1342;
	/* V132: 金手指文件选择 */
	public static final int PICK_CHEAT_FILE = 1343;
	public static final int LOADING_START = 1339;
	public static final int LOADING_END = 1340;
	public static final int ROM_ERROR = 1341;
	
	public static boolean IS_OUYA = tv.ouya.console.api.OuyaFacade.getInstance().isRunningOnOUYAHardware();
	
	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		
		if(IS_OUYA)
			Log.i(TAG, "Starting in OUYA mode");

		ensureStorageAccess();

		Settings.applyDefaults(this);
		prefs = PreferenceManager.getDefaultSharedPreferences(MainActivity.this);
		prefs.registerOnSharedPreferenceChangeListener(this);

		view = new NDSView(this);
		controls = new Controls(view);

		/* V133: 画面层用 GL（CUT2 放大），手柄层用透明 View 叠在上面。
		   偏好里选了 Canvas（0）就只用 NDSView，行为与 v132 一致。 */
		rootLayout = new FrameLayout(this);
		/* 不能给根布局刷不透明底色：它盖在 GL 的 SurfaceView 上面，会把画面挡掉 */
		rootLayout.setBackgroundColor(Color.TRANSPARENT);
		glMode = Settings.isGlBackend(this);
		if(glMode) {
			/* 窗口底色也要透明，否则 GL 层同样看不见（手柄层只画按键，其余像素是透明的） */
			getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
		}
		if(glMode) {
			glView = new GlScreenView(this, view);
			rootLayout.addView(glView, new FrameLayout.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		}
		rootLayout.addView(view, new FrameLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		setContentView(rootLayout);
		
		loadJavaSettings(null);
		
		if(savedInstanceState != null) 
			timeAtLastAutosave = savedInstanceState.getLong(LASTSAVE_KEY);
		
		
		/* V128: 判据从 inited 改成 romLoaded。
		   inited 是 static，进程还活着时它就是 true——上次"无 ROM 直接退出"后
		   再进来，这里会觉得"已经初始化过了"而不弹选 ROM，于是停在黑屏上。 */
		if(!DeSmuME.romLoaded)
			pickRom();
		
	}
	
	/**
	 * Android 11+ 起，应用无法再通过 READ/WRITE_EXTERNAL_STORAGE 访问任意目录，
	 * 而本模拟器需要浏览 /sdcard 下的 .nds 文件并把存档写回该目录，
	 * 因此申请 MANAGE_EXTERNAL_STORAGE（所有文件访问）。
	 */
	private void ensureStorageAccess() {
		if (Build.VERSION.SDK_INT >= 30) {
			if (!Environment.isExternalStorageManager()) {
				try {
					Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
							Uri.parse("package:" + getPackageName()));
					startActivity(i);
				} catch (Exception e) {
					try {
						startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
					} catch (Exception ignored) {
					}
				}
			}
		} else if (Build.VERSION.SDK_INT >= 23) {
			if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
				requestPermissions(new String[] {
						android.Manifest.permission.READ_EXTERNAL_STORAGE,
						android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
						android.Manifest.permission.RECORD_AUDIO }, 1);
			}
		}
	}

	@Override
	public void onConfigurationChanged(Configuration newConfig) {
	    super.onConfigurationChanged(newConfig);
	    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
	}
	
	void runEmulation() {
		boolean created = false;
		if(coreThread == null) {
			coreThread = new EmulatorThread(this);
			created = true;
		}
		else
			coreThread.setCurrentActivity(this);
		coreThread.setPause(!DeSmuME.romLoaded);
		if(created)
			coreThread.start();
	}
	
	/* V130: 只 finish()，不要再用 native exit(0)。
	   v129 用 exit(0) 杀进程，结果 MainActivity 是在前台被杀掉的，
	   系统把它当成异常退出并**重启**该 Activity：onCreate 再跑一遍 →
	   !romLoaded → pickRom() → 又弹回文件浏览器。 */
	void hardExit() {
		finish();
	}

	@Override
	public void onBackPressed() {
		if(!DeSmuME.romLoaded) {
			hardExit();
			return;
		}
		super.onBackPressed();
	}

	void pauseEmulation() {
		if(coreThread != null) {
			coreThread.setPause(true);
		}
	}
	
	void pickRom() {
		Intent i = new Intent(this, prefs.getBoolean(Settings.DISABLE_ROM_BROWSER, false) ? 
				FileDialog.class : com.opendoorstudios.ds4droid.NDSScanner.CollectionActivity.class);
		i.setAction(Intent.ACTION_PICK);
		
		String startPath = Environment.getExternalStorageDirectory().getPath();
		/* V120: 长按设的"浏览起点"优先；没有才退回上次访问过的目录 */
		final String pinned = prefs.getString(Settings.ROM_START_DIR, null);
		if(pinned != null && new File(pinned).isDirectory()) {
			startPath = pinned;
		} else {
			final File path = new File(prefs.getString(Settings.LAST_ROM_DIR, startPath));
			if(path.exists()) //make sure this path actually exists -- otherwise default back to /mnt/sdcard/
				startPath = path.getPath();
		}
		
		i.putExtra(FileDialog.START_PATH, startPath);
		i.putExtra(FileDialog.FORMAT_FILTER, new String[] {".nds", ".zip", ".7z", ".rar"});
		startActivityForResult(i, PICK_ROM);
	}
	
	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		/* V132: 选金手指文件，跟选 ROM 的取消逻辑无关 */
		if(requestCode == PICK_CHEAT_FILE) {
			if(resultCode == Activity.RESULT_OK && data != null) {
				String p = data.getStringExtra(FileDialog.RESULT_PATH);
				if(p != null && p.length() > 0)
					importCheatsFromFile(p);
			}
			runEmulation();
			return;
		}
		if(resultCode != Activity.RESULT_OK) {
			/* V125: 取消了选 ROM。手上没有已加载的游戏就没有东西可显示，
			   直接退出，别让用户停在黑屏/提示页上。 */
			if(!DeSmuME.romLoaded) {
				hardExit();
				return;
			}
			if(view != null)
				view.postInvalidate();
			return;
		}
		if(requestCode == PICK_ROM_SAF) {
			if(data != null && data.getData() != null)
				importRomFromUri(data.getData());
			return;
		}
		if(requestCode != PICK_ROM)
			return;
		String romPath = data.getStringExtra(FileDialog.RESULT_PATH);
		if(romPath != null)
			startLoadedRom(romPath);
	}

	/* ===================== V132: 存档 / 金手指 导入导出 ===================== */

	File emuWorkingDir() {
		final String def = Environment.getExternalStorageDirectory().getAbsolutePath() + "/nds4droid";
		return new File(prefs.getString(Settings.DESMUME_PATH, def));
	}

	/** 当前 ROM 的文件名主干（不带扩展名），存档文件名都以它开头 */
	String currentRomBase() {
		if(DeSmuME.loadedRom == null)
			return null;
		String n = new File(DeSmuME.loadedRom).getName();
		int dot = n.lastIndexOf('.');
		String base = dot > 0 ? n.substring(0, dot) : n;
		return base.length() == 0 ? null : base;
	}

	/** 导出/导入的落地目录：Download/nds4droid-saves/<romBase>/（保持 States/Battery/Cheats 结构） */
	File saveBackupDir(String base) {
		File dl = Environment.getExternalStoragePublicDirectory("Download");
		return new File(new File(dl, "nds4droid-saves"), base);
	}

	private static final String[] SAVE_SUBDIRS = { "States", "Battery", "Cheats" };

	private static boolean copyFile(File from, File to) {
		try {
			File parent = to.getParentFile();
			if(parent != null)
				parent.mkdirs();
			java.io.FileInputStream in = new java.io.FileInputStream(from);
			FileOutputStream out = new FileOutputStream(to);
			byte[] buf = new byte[64 * 1024];
			int n;
			while((n = in.read(buf)) > 0)
				out.write(buf, 0, n);
			out.getFD().sync();
			out.close();
			in.close();
			return true;
		}
		catch(Exception e) {
			Log.w(TAG, "copy failed " + from + " -> " + to + " : " + e);
			return false;
		}
	}

	void exportSaves() {
		final String base = currentRomBase();
		if(base == null) {
			Toast.makeText(this, R.string.NeedRom, Toast.LENGTH_SHORT).show();
			return;
		}
		final File src = emuWorkingDir();
		final File dst = saveBackupDir(base);
		int count = 0;
		for(String sub : SAVE_SUBDIRS) {
			File[] files = new File(src, sub).listFiles();
			if(files == null)
				continue;
			for(File f : files) {
				if(!f.isFile())
					continue;
				final String name = f.getName();
				/* 只挑本游戏的：<base>.ds1 / <base>.dsv / <base>.dct，
				   用 "base." 而不是 "base" 前缀，避免 AE2 误吃 AE2X 的存档 */
				if(!name.startsWith(base + "."))
					continue;
				if(copyFile(f, new File(new File(dst, sub), name)))
					count++;
			}
		}
		if(count == 0)
			Toast.makeText(this, R.string.ExportNothing, Toast.LENGTH_LONG).show();
		else
			Toast.makeText(this, getString(R.string.ExportDone, count, dst.getAbsolutePath()), Toast.LENGTH_LONG).show();
	}

	void importSaves() {
		final String base = currentRomBase();
		if(base == null) {
			Toast.makeText(this, R.string.NeedRom, Toast.LENGTH_SHORT).show();
			return;
		}
		final File dst = emuWorkingDir();
		final File src = saveBackupDir(base);
		if(!src.isDirectory()) {
			Toast.makeText(this, R.string.ImportNothing, Toast.LENGTH_LONG).show();
			return;
		}
		new AlertDialog.Builder(this)
			.setTitle(R.string.ImportSaves)
			.setMessage(getString(R.string.ImportConfirm) + "\n\n" + src.getAbsolutePath())
			.setPositiveButton(R.string.OK, new DialogInterface.OnClickListener() {
				public void onClick(DialogInterface d, int which) {
					int count = 0;
					for(String sub : SAVE_SUBDIRS) {
						File[] files = new File(src, sub).listFiles();
						if(files == null)
							continue;
						for(File f : files) {
							if(!f.isFile())
								continue;
							if(copyFile(f, new File(new File(dst, sub), f.getName())))
								count++;
						}
					}
					if(count == 0)
						Toast.makeText(MainActivity.this, R.string.ImportNothing, Toast.LENGTH_LONG).show();
					else
						Toast.makeText(MainActivity.this, getString(R.string.ImportDone, count), Toast.LENGTH_LONG).show();
				}
			})
			.setNegativeButton(R.string.cancel, null)
			.show();
	}

	void pickCheatFile() {
		if(!DeSmuME.romLoaded) {
			Toast.makeText(this, R.string.NeedRom, Toast.LENGTH_SHORT).show();
			return;
		}
		Intent i = new Intent(this, FileDialog.class);
		i.setAction(Intent.ACTION_PICK);
		String startPath = Environment.getExternalStorageDirectory().getPath();
		final File path = new File(prefs.getString(Settings.LAST_ROM_DIR, startPath));
		if(path.exists())
			startPath = path.getPath();
		i.putExtra(FileDialog.START_PATH, startPath);
		i.putExtra(FileDialog.FORMAT_FILTER, new String[] { ".txt", ".xml", ".dsc", ".cht" });
		startActivityForResult(i, PICK_CHEAT_FILE);
	}

	/**
	 * 解析常见的 Action Replay 文本清单：
	 *   [名字]        ← 段落标题
	 *   94000130 FEFF0000
	 *   12345678 00000000
	 * 也接受 “名字:” 这种行内标题、以 # / // / ; 开头的注释行。
	 */
	void importCheatsFromFile(String path) {
		final java.util.ArrayList<String[]> parsed = new java.util.ArrayList<String[]>();
		String desc = null;
		StringBuilder code = new StringBuilder();
		StringBuilder body = new StringBuilder();
		try {
			java.io.BufferedReader r = new java.io.BufferedReader(
					new java.io.InputStreamReader(new java.io.FileInputStream(path), "UTF-8"));
			String line;
			while((line = r.readLine()) != null)
				body.append(line).append('\n');
			r.close();
		}
		catch(Exception e) {
			Log.w(TAG, "cheat file read failed: " + e);
			Toast.makeText(this, e.toString(), Toast.LENGTH_LONG).show();
			return;
		}

		final String[] lines = body.toString().split("\n");
		for(String raw : lines) {
			String t = raw.trim();
			if(t.length() == 0 || t.startsWith("#") || t.startsWith("//") || t.startsWith(";"))
				continue;
			if(t.startsWith("[") && t.endsWith("]")) {
				if(code.length() > 0) {
					parsed.add(new String[] { desc != null ? desc : "Cheat " + (parsed.size() + 1), code.toString() });
					code.setLength(0);
				}
				desc = t.substring(1, t.length() - 1).trim();
				continue;
			}
			/* 代码行：去掉空格与分隔符后，应为 16 的整数倍个十六进制字符 */
			String hex = t.replaceAll("[^0-9A-Fa-fOo]", "");
			boolean isCode = hex.length() >= 16 && (hex.length() % 16) == 0;
			if(isCode) {
				code.append(hex).append('\n');
			}
			else {
				if(code.length() > 0) {
					parsed.add(new String[] { desc != null ? desc : "Cheat " + (parsed.size() + 1), code.toString() });
					code.setLength(0);
					desc = null;
				}
				String d = t;
				if(d.endsWith(":") || d.endsWith("："))
					d = d.substring(0, d.length() - 1);
				desc = d.trim();
			}
		}
		if(code.length() > 0)
			parsed.add(new String[] { desc != null ? desc : "Cheat " + (parsed.size() + 1), code.toString() });

		int added = 0;
		for(String[] item : parsed) {
			try {
				DeSmuME.addCheat(item[0], item[1]);
				added++;
			}
			catch(Throwable t) {
				Log.w(TAG, "addCheat failed: " + t);
			}
		}
		if(added > 0) {
			DeSmuME.saveCheats();
			Toast.makeText(this, getString(R.string.CheatsImported, added), Toast.LENGTH_LONG).show();
		}
		else
			Toast.makeText(this, R.string.CheatsImportNone, Toast.LENGTH_LONG).show();
	}

	private void startLoadedRom(String romPath) {
		if(view != null)
			view.bootGate = true;   /* V111 */
		final File romDir = new File(romPath);
		prefs.edit().putString(Settings.LAST_ROM_DIR, romDir.getParent()).apply();
		runEmulation();
		coreThread.loadRom(romPath);
		timeAtLastAutosave = System.currentTimeMillis();
		scheduleAutosave();
	}

	/**
	 * 通过 SAF(ACTION_OPEN_DOCUMENT) 选 ROM：可访问 microSD、其他 App 目录等
	 * 目录浏览器够不到的位置。选中后复制到本应用的私有外部目录再交给内核加载，
	 * 因为 DeSmuME 内核只认文件系统路径（fopen），不认 content:// URI。
	 */
	void pickRomViaSaf() {
		Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
		i.addCategory(Intent.CATEGORY_OPENABLE);
		i.setType("*/*");
		try {
			startActivityForResult(i, PICK_ROM_SAF);
		} catch (Exception e) {
			Toast.makeText(this, getString(R.string.ImportRomFailed) + e, Toast.LENGTH_LONG).show();
		}
	}

	private void importRomFromUri(final Uri uri) {
		final ProgressDialog pd = ProgressDialog.show(this, null, getString(R.string.ImportingRom), true, false);
		new Thread(new Runnable() {
			public void run() {
				File out = null;
				String err = null;
				try {
					String name = null;
					Cursor c = getContentResolver().query(uri, null, null, null, null);
					if (c != null) {
						int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
						if (c.moveToFirst() && idx >= 0)
							name = c.getString(idx);
						c.close();
					}
					if (name == null || name.length() == 0)
						name = "rom.nds";

					File dir = new File(getExternalFilesDir(null), "roms");
					dir.mkdirs();
					out = new File(dir, name);

					InputStream in = getContentResolver().openInputStream(uri);
					FileOutputStream fos = new FileOutputStream(out);
					byte[] buf = new byte[1 << 16];
					int n;
					while ((n = in.read(buf)) > 0)
						fos.write(buf, 0, n);
					in.close();
					fos.close();

					if (out.length() == 0) {
						out.delete();
						out = null;
						err = "empty file";
					}
				} catch (Throwable t) {
					out = null;
					err = t.toString();
				}

				final File result = out;
				final String error = err;
				runOnUiThread(new Runnable() {
					public void run() {
						if (pd.isShowing())
							pd.dismiss();
						if (result == null) {
							Toast.makeText(MainActivity.this, getString(R.string.ImportRomFailed) + (error != null ? error : ""), Toast.LENGTH_LONG).show();
						} else {
							startLoadedRom(result.getAbsolutePath());
						}
					}
				});
			}
		}).start();
	}
	
	private static final String LASTSAVE_KEY = "LASTSAVE_KEY";
	
	@Override
	public void onSaveInstanceState(Bundle out) {
		out.putLong(LASTSAVE_KEY, timeAtLastAutosave);
	}
	
	/* V106: 应用界面语言 */
	private String appliedLocaleTag = "";

	@Override
	protected void attachBaseContext(Context base) {
		appliedLocaleTag = Settings.getAppLocaleTag(base);
		super.attachBaseContext(Settings.wrapAppLocale(base));
	}

	@Override
	public void onResume() {
		super.onResume();
		if(!appliedLocaleTag.equals(Settings.getAppLocaleTag(this))) {
			recreate();   /* 在设置里换了界面语言，回到这里时重建 */
			return;
		}
		if(glView != null && glMode)
			glView.onResume();
		runEmulation();
		startDrawTimer();
		if(view != null) {
			/* V124: 只请求重画，不要 forceResize。
			   resize() 会 Bitmap.createBitmap 重新分配两块**全黑**位图，
			   核心暂停时没人往里写，画面就一直是黑的——v122 就是这么引入的。 */
			view.postInvalidate();
			final NDSView v = view;
			for(int i = 1; i <= 4; i++)
				v.postDelayed(new Runnable() { public void run() { v.postInvalidate(); } }, 80L * i);
		}
		if(DeSmuME.romLoaded)
			scheduleAutosave();
	}
	
	@Override
	public void onPause() {
		super.onPause();
		if(glView != null)
			glView.onPause();
		pauseEmulation();
		stopDrawTimer();
		cancelAutosave();
	}
	
	Timer drawtimer;
	void startDrawTimer() { 
		drawtimer = new Timer();
		drawtimer.schedule(new TimerTask() {
			public void run(){
				/* V124: 无条件刷新。以前只在 frameFinished 时 invalidate，
				   核心一旦处于暂停态就再也不画，窗口被系统重绘成黑后无法恢复 */
				if(coreThread != null)
					coreThread.frameFinished = false;
				view.postInvalidate();
					
			}
		}, 12, 12);
	}
	
	void stopDrawTimer() {
		if (drawtimer != null)
			drawtimer.cancel();
	}
	
	@Override
	public boolean onCreateOptionsMenu(Menu menu) {
		MenuInflater inflater = getMenuInflater();
	    inflater.inflate(R.menu.activity_main, menu);
	    return true;
	}
	
	@Override
	public boolean onPrepareOptionsMenu(Menu menu) {
		pauseEmulation();
		menu.findItem(R.id.cheats).setVisible(DeSmuME.romLoaded);
		menu.findItem(R.id.lid).setChecked(DeSmuME.lidOpen);
		
		final String defaultWorkingDir = Environment.getExternalStorageDirectory().getAbsolutePath() + "/nds4droid";
		final String statesPath = prefs.getString(Settings.DESMUME_PATH, defaultWorkingDir) + "/States/";
		
		String romSaveName = DeSmuME.loadedRom != null ? new File(DeSmuME.loadedRom).getName() : null;
		if(romSaveName != null)
			romSaveName = romSaveName.substring(0, romSaveName.lastIndexOf('.'));
		
		for(int i = 1 ; i <= 10 ; ++i) {
			
			MenuItem saveItem = null, loadItem = null;
			switch(i) {
			case 1: saveItem = menu.findItem(R.id.save1); loadItem = menu.findItem(R.id.restore1); break;
			case 2: saveItem = menu.findItem(R.id.save2); loadItem = menu.findItem(R.id.restore2); break;
			case 3: saveItem = menu.findItem(R.id.save3); loadItem = menu.findItem(R.id.restore3); break;
			case 4: saveItem = menu.findItem(R.id.save4); loadItem = menu.findItem(R.id.restore4); break;
			case 5: saveItem = menu.findItem(R.id.save5); loadItem = menu.findItem(R.id.restore5); break;
			case 6: saveItem = menu.findItem(R.id.save6); loadItem = menu.findItem(R.id.restore6); break;
			case 7: saveItem = menu.findItem(R.id.save7); loadItem = menu.findItem(R.id.restore7); break;
			case 8: saveItem = menu.findItem(R.id.save8); loadItem = menu.findItem(R.id.restore8); break;
			case 9: saveItem = menu.findItem(R.id.save9); loadItem = menu.findItem(R.id.restore9); break;
			case 10: loadItem = menu.findItem(R.id.restoreauto); break;
			}
			
			String newTitle = i == 10 ? "Autosave" : String.valueOf(i);
			
			if(romSaveName != null) {
				final File thisSave = new File(statesPath + romSaveName + ".ds" + i);
				if(thisSave.exists()) {
					final String date = new Date(thisSave.lastModified()).toString();
					if(i == 10)
						newTitle = "Autosave - " + date;
					else
						newTitle = String.format("%d - %s", i, date);
				}
			}
			
			if(i != 10)
				saveItem.setTitle(newTitle);
			loadItem.setTitle(newTitle);
		}
		
		return true;
	}
	
	@Override
	public void onOptionsMenuClosed(Menu menu) {
		runEmulation();
	}
	
	@Override
	public boolean onMenuItemSelected (int featureId, MenuItem item) {
		return handleMenuId(item.getItemId());
	}
	
	/* V89MENU: 菜单动作统一按 id 分发，系统菜单和自绘菜单共用同一套逻辑 */
	boolean handleMenuId(int id) {
		switch(id) {
		case R.id.load:
			pickRom();
			break;
		case R.id.loadsaf:
			pickRomViaSaf();
			break;
		case R.id.quicksave:
			saveState(0);
			break;
		case R.id.quickrestore:
			restoreState(0);
			break;
		case R.id.restoreauto: restoreState(10); break;
		case R.id.restore1: restoreState(1); break;
		case R.id.restore2: restoreState(2); break;
		case R.id.restore3: restoreState(3); break;
		case R.id.restore4: restoreState(4); break;
		case R.id.restore5: restoreState(5); break;
		case R.id.restore6: restoreState(6); break;
		case R.id.restore7: restoreState(7); break;
		case R.id.restore8: restoreState(8); break;
		case R.id.restore9: restoreState(9); break;
		case R.id.save1: saveState(1); break;
		case R.id.save2: saveState(2); break;
		case R.id.save3: saveState(3); break;
		case R.id.save4: saveState(4); break;
		case R.id.save5: saveState(5); break;
		case R.id.save6: saveState(6); break;
		case R.id.save7: saveState(7); break;
		case R.id.save8: saveState(8); break;
		case R.id.save9: saveState(9); break;
		case R.id.settings:
			startActivity(new Intent(this, Settings.class));
			break;
		case R.id.cheats:
			startActivity(new Intent(this, Cheats.class));
			break;
		case R.id.exit:
			DeSmuME.exit();
			finish();
			break;
		case R.id.lid:
			if(coreThread != null) {
				DeSmuME.lidOpen = !DeSmuME.lidOpen;
				/* V116: 立刻推一次，不用等下帧/下次触摸 */
				if(controls != null)
					controls.sendStates();
			}
			break;
		case R.id.about:
			startActivity(new Intent(this, About.class));
			break;
		default:
			return false;
		}
		runEmulation();
		return true;
	}

	/* ---------- V89MENU: 自绘菜单（系统 openOptionsMenu 的旧面板在本机几乎全透明，不可用） ---------- */

	private float dp(float v) {
		return v * getResources().getDisplayMetrics().density;
	}

	private LinearLayout menuPanel() {
		final LinearLayout root = new LinearLayout(this);
		root.setOrientation(LinearLayout.VERTICAL);
		final GradientDrawable bg = new GradientDrawable();
		bg.setColor(0xF51A1A1A);
		bg.setCornerRadius(dp(14));
		bg.setStroke((int) dp(2), 0xFF4CAF50);
		root.setBackgroundDrawable(bg);
		root.setPadding((int) dp(6), (int) dp(8), (int) dp(6), (int) dp(8));
		return root;
	}

	private void menuRow(LinearLayout parent, String text, boolean enabled, View.OnClickListener click) {
		final TextView tv = new TextView(this);
		tv.setText(text);
		tv.setTextSize(18);
		tv.setTextColor(enabled ? 0xFFFFFFFF : 0xFF707070);
		tv.setPadding((int) dp(20), (int) dp(15), (int) dp(20), (int) dp(15));
		if(enabled) {
			tv.setOnClickListener(click);
			tv.setClickable(true);
		}
		parent.addView(tv, new LinearLayout.LayoutParams(
				LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
	}

	private Dialog makeMenuDialog(LinearLayout panel) {
		final Dialog d = new Dialog(this);
		d.requestWindowFeature(Window.FEATURE_NO_TITLE);
		final Window w = d.getWindow();
		if(w != null)
			w.setBackgroundDrawable(new ColorDrawable(0x00000000));
		final ScrollView sv = new ScrollView(this);
		sv.setPadding((int) dp(28), (int) dp(28), (int) dp(28), (int) dp(28));
		sv.addView(panel);
		d.setContentView(sv);
		return d;
	}

	void showOwnMenu() {
		pauseEmulation();
		
		final LinearLayout root = menuPanel();
		final Dialog dlg = makeMenuDialog(root);
		
		/* V109: 去掉“画面铺满拉伸”这一项——竖屏用它会把 256x384 拉伸变形，
		   而保比例贴顶(默认)本来就没有上下黑边，留着只会误触。 */
		menuRow(root, getString(R.string.menu_resume), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); }
		});
		menuRow(root, getString(R.string.Load), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.load); }
		});
		menuRow(root, getString(R.string.QuickSave), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.quicksave); }
		});
		menuRow(root, getString(R.string.QuickRestore), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.quickrestore); }
		});
		menuRow(root, getString(R.string.menu_save_slot), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); showSlotMenu(false); }
		});
		menuRow(root, getString(R.string.menu_restore_slot), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); showSlotMenu(true); }
		});
		menuRow(root, getString(R.string.Cheats), DeSmuME.romLoaded, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.cheats); }
		});
		/* V132: 存档 / 金手指传递 */
		menuRow(root, getString(R.string.ExportSaves), DeSmuME.romLoaded, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); exportSaves(); }
		});
		menuRow(root, getString(R.string.ImportSaves), DeSmuME.romLoaded, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); importSaves(); }
		});
		menuRow(root, getString(R.string.ImportCheats), DeSmuME.romLoaded, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); pickCheatFile(); }
		});
		menuRow(root, getString(R.string.menu_lid), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.lid); }
		});
		/* V133: 一键切换画面后端（GL 黑屏时用来立刻退回画布） */
		menuRow(root, getString(glMode ? R.string.menu_backend_gl : R.string.menu_backend_canvas),
				true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); toggleVideoBackend(); }
		});
		menuRow(root, getString(R.string.Settings), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.settings); }
		});
		menuRow(root, getString(R.string.about), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.about); }
		});
		menuRow(root, getString(R.string.Exit), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.exit); }
		});
		
		dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
			public void onDismiss(DialogInterface d) { runEmulation(); }
		});
		dlg.show();
	}

	/* V133: 运行时切换画面后端，不需要重启进程 */
	void toggleVideoBackend() {
		if(glMode) {
			glMode = false;
			prefs.edit().putString(Settings.VIDEO_BACKEND, "0").apply();
			if(glView != null) {
				glView.onPause();
				glView.setVisibility(View.GONE);
			}
		}
		else {
			prefs.edit().putString(Settings.VIDEO_BACKEND, "1").apply();
			glMode = true;
			if(glView == null) {
				glView = new GlScreenView(this, view);
				/* 索引 0：放在手柄层下面 */
				rootLayout.addView(glView, 0, new FrameLayout.LayoutParams(
						ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
			}
			else {
				glView.setVisibility(View.VISIBLE);
				glView.onResume();
			}
			glView.requestRender();
		}
		Toast.makeText(this, R.string.backend_switched, Toast.LENGTH_SHORT).show();
		if(view != null)
			view.postInvalidate();
	}

	void showSlotMenu(final boolean restore) {		pauseEmulation();
		
		final int[] saveIds = { R.id.save1, R.id.save2, R.id.save3, R.id.save4, R.id.save5,
				R.id.save6, R.id.save7, R.id.save8, R.id.save9 };
		final int[] restoreIds = { R.id.restore1, R.id.restore2, R.id.restore3, R.id.restore4, R.id.restore5,
				R.id.restore6, R.id.restore7, R.id.restore8, R.id.restore9 };
		
		final LinearLayout root = menuPanel();
		final Dialog dlg = makeMenuDialog(root);
		
		menuRow(root, getString(restore ? R.string.menu_slot_load_title : R.string.menu_slot_save_title), false, null);
		if(restore) {
			menuRow(root, getString(R.string.menu_autosave), true, new View.OnClickListener() {
				public void onClick(View v) { dlg.dismiss(); handleMenuId(R.id.restoreauto); }
			});
		}
		for(int i = 0; i < 9; ++i) {
			final int id = restore ? restoreIds[i] : saveIds[i];
			menuRow(root, getString(R.string.menu_slot_prefix, i + 1), true, new View.OnClickListener() {
				public void onClick(View v) { dlg.dismiss(); handleMenuId(id); }
			});
		}
		menuRow(root, getString(R.string.menu_back), true, new View.OnClickListener() {
			public void onClick(View v) { dlg.dismiss(); showOwnMenu(); }
		});
		
		dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
			public void onDismiss(DialogInterface d) { runEmulation(); }
		});
		dlg.show();
	}

	/* V103I18N: 左上角浮层提示改成资源字符串 */
	String getStateName(int slot) {
		switch(slot) {
		case 0: return getString(R.string.state_quick);
		case 10: return getString(R.string.state_autosave);
		default: return getString(R.string.state_slot, slot);
		}
	}
	
	void restoreState(int slot) {
		if(DeSmuME.romLoaded) {
			coreThread.inFrameLock.lock();
				DeSmuME.restoreState(slot);
			coreThread.inFrameLock.unlock();
			view.stateText = getString(R.string.status_restored, getStateName(slot));
			view.stateDrawStart = System.currentTimeMillis();
		}
	}
	
	void saveState(int slot) {
		if(DeSmuME.romLoaded) {
			coreThread.inFrameLock.lock();
				DeSmuME.saveState(slot);
			coreThread.inFrameLock.unlock();
			view.stateText = getString(R.string.status_saved, getStateName(slot));
			view.stateDrawStart = System.currentTimeMillis();
		}
	}

	
	SharedPreferences prefs = null;
	
	@Override
	public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {

		if(DeSmuME.inited)
			DeSmuME.loadSettings();
		loadJavaSettings(key);
			
	}
	
	void loadJavaSettings(String key)
	{
		if(key != null) {
			if(DeSmuME.inited && key.equals(Settings.LANGUAGE))
				DeSmuME.reloadFirmware();
		}
		
		if(view != null) {
			view.showfps = prefs.getBoolean(Settings.SHOW_FPS, false);
			view.showTouchMessage = prefs.getBoolean(Settings.SHOW_TOUCH_MESSAGE, true);
			view.showSoundMessage = prefs.getBoolean(Settings.SHOW_SOUND_MESSAGE, true);
			view.lcdSwap = prefs.getBoolean(Settings.LCD_SWAP, false);
			view.buttonAlpha = (int)(prefs.getInt(Settings.BUTTON_TRANSPARENCY, 78) * 2.55f);
			view.haptic = prefs.getBoolean(Settings.HAPTIC, false);
			view.dontRotate = prefs.getBoolean(Settings.DONT_ROTATE_LCDS, false);
			view.alwaysTouch = prefs.getBoolean(Settings.ALWAYS_TOUCH, false);
			
			controls.loadMappings(this);
			
			if(key != null) {
				if(key.equals(Settings.SCREEN_FILTER)) {
					int newFilter = DeSmuME.getSettingInt(Settings.SCREEN_FILTER, 0);
					DeSmuME.setFilter(newFilter);
					view.forceResize();
				}
				else if(key.equals(Settings.GL_FILTER)) {
					/* V133: GL 滤镜只影响 GL 层，立刻生效 */
					DeSmuME.glSetFilter(Settings.glFilterIndex(this));
					if(glView != null)
						glView.requestRender();
				}
				else if(key.equals(Settings.VIDEO_BACKEND)) {
					/* 在设置里换了后端：保持与偏好一致 */
					boolean want = Settings.isGlBackend(this);
					if(want != glMode)
						toggleVideoBackend();
				}
				else if(key.equals(Settings.RENDERER)) {
					int new3D = DeSmuME.getSettingInt(Settings.RENDERER, 2);
					if(coreThread != null)
						coreThread.change3D(new3D);
				}
				else if(key.equals(Settings.ENABLE_SOUND)) {
					int newSound = DeSmuME.getSettingInt(Settings.ENABLE_SOUND, 0);
					if(coreThread != null)
						coreThread.changeSound(newSound);
				}
				else if(key.equals(Settings.CPU_MODE) || key.equals(Settings.JIT_SIZE)) {
					int newCpuMode = DeSmuME.getSettingInt(Settings.CPU_MODE, 1);
					if(coreThread != null)
						coreThread.changeCPUMode(newCpuMode);
				}
				else if(key.equals(Settings.SOUND_SYNC_MODE)) {
					int newSoundSyncMode = DeSmuME.getSettingInt(Settings.SOUND_SYNC_MODE, 0);
					if(coreThread != null)
						coreThread.changeSoundSyncMode(newSoundSyncMode);
				}
				else if(key.equals(Settings.ENABLE_AUTOSAVE) || key.equals(Settings.AUTOSVAE_FREQUENCY)) {
					cancelAutosave();
					if(coreThread != null) {
						if(DeSmuME.romLoaded)
							scheduleAutosave();
					}
				}
			}
		}
	}
	
	long timeAtLastAutosave = 0;
	Timer autosaveTask;
	
	void cancelAutosave() {
		if(autosaveTask != null) {
			autosaveTask.cancel();
			autosaveTask = null;
		}
	}
	
	void scheduleAutosave() {
		cancelAutosave();
		if(prefs.getBoolean(Settings.ENABLE_AUTOSAVE, true)) {
			final int freqSel = Integer.valueOf(prefs.getString(Settings.AUTOSVAE_FREQUENCY, "1"));
			long autosaveDelay = 0;
			switch(freqSel) {
			case 0: autosaveDelay = 1 * 60 * 1000; break; //1 minute
			case 2: autosaveDelay = 15 * 60 * 1000; break; //15 minutes
			case 3: autosaveDelay = 30 * 60 * 1000; break; //30 minutes
			case 4: autosaveDelay = 60 * 60 * 1000; break; //1 hour
			default: autosaveDelay = 5 * 60 * 1000; break; //5 minutes
			}
			long timeSinceLastAuto = System.currentTimeMillis() - timeAtLastAutosave;
			if(timeSinceLastAuto >= autosaveDelay) 
				timeSinceLastAuto = autosaveDelay;
			autosaveTask = new Timer();
			autosaveTask.scheduleAtFixedRate(new TimerTask() {

				@Override
				public void run() {
					if(!coreThread.paused.get()) {
						saveState(10);
						timeAtLastAutosave = System.currentTimeMillis();
					}
				}
				
			}, autosaveDelay - timeSinceLastAuto, autosaveDelay);
		}
	}
	
	class NDSView extends View implements Callback, GlScreenView.FrameHost { /* V80FIX: 原来 extends SurfaceView，但画面全在 onDraw 里画，surface 从未被写入，合成层会平铺显存里的旧帧 */
		Bitmap emuBitmapMain, emuBitmapTouch;
		/* V111: ROM 刚载入、DS 还没画出 3 帧之前，画布只刷黑 + 探针，
		   避免把半帧/旧内容当成画面贴上去（启动瞬间那屏彩点）。 */
		boolean bootGate = true;
		
		final Paint emuPaint = new Paint();
		final Paint hudPaint = new Paint();
		final float defhudsize = 15;
		float curhudsize = defhudsize;
		public boolean showfps = false;
		public boolean showTouchMessage = false;
		public boolean showSoundMessage = false;
		public boolean lcdSwap = false;
		public boolean forceTouchScreen = false;
		public int buttonAlpha = 78;
		public boolean haptic = true;
		public boolean alwaysTouch = false;
		
		@Override
		protected void onSizeChanged(int nw, int nh, int ow, int oh) {
			super.onSizeChanged(nw, nh, ow, oh);
			if(nw > 0 && nh > 0)
				resize(nw, nh, PixelFormat.RGB_565); /* V80FIX */
		}

		public NDSView(Context context) {
			super(context);
			// V80FIX: 普通 View 没有 getHolder()，resize 改由 onSizeChanged 触发
			setKeepScreenOn(true);
			setWillNotDraw(false);
			setFocusable(true);
			setFocusableInTouchMode(true);
			
			hudPaint.setColor(Color.WHITE);
			hudPaint.setShadowLayer(1, 0, 0, Color.BLACK);
			hudPaint.setTextSize(defhudsize);
			hudPaint.setAntiAlias(false);
		}
		
		boolean doForceResize = false;
		public void forceResize() {
			doForceResize = true;
		}
		
		
		
		@Override
		public void onDraw(Canvas canvas) {
			/* V133: GL 模式下画面由下面那层 SurfaceView 输出，这里不能刷黑，
			   否则整块不透明内容会把 GL 画面盖掉。 */
			if(!glMode)
				canvas.drawColor(Color.BLACK);
			
			if(showTouchMessage) {
				prefs.edit().putBoolean(Settings.SHOW_TOUCH_MESSAGE, showTouchMessage = false).apply();
				AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
				builder.setPositiveButton(R.string.OK, null).setMessage(R.string.touchnotify).create().show();
			}
			
			if(showSoundMessage) {
				prefs.edit().putBoolean(Settings.SHOW_SOUND_MESSAGE, showSoundMessage = false).apply();
				AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
				builder.setMessage(R.string.soundmsg).setPositiveButton(R.string.yes, new Dialog.OnClickListener() {

					@Override
					public void onClick(DialogInterface arg0, int arg1) {
						prefs.edit().putBoolean(Settings.ENABLE_SOUND, true).apply();
						arg0.dismiss();
					}
					
				}).setNegativeButton(R.string.no, null).create().show();
			}

			/* V123: 用 View 的真实尺寸兜底。onSizeChanged 之外（例如从文件浏览器返回、
			   窗口重建）onDraw 可能先于任何 resize 执行，此时 width/height 还是 0，
			   位图没建、提示文字也会画在 (0,0) 之外的不可见位置 → 一片黑。 */
			final int vw = view.getWidth();
			final int vh = view.getHeight();
			if(doForceResize && vw > 0 && vh > 0) {
				view.resize(vw, vh, pixelFormat);
				doForceResize = false;
			}

			/* V126: 诊断行已定位完成（i=1 r=0 f=0 → 没有 ROM，本来就无内容可画），去掉 */

			if(glMode) {
				/* V133: 只是一个透明的手柄/HUD 层；DS 画面在 GL 层 */
				if(glView != null)
					glView.requestRender();
				if(DeSmuME.romLoaded)
					drawGlOverlay(canvas);
				return;
			}

			if(bootGate && !DeSmuME.romLoaded) {
				/* V122: 没有 ROM 时永远等不到第 3 帧，会一直黑着。
				   从文件浏览器按返回、或清数据后首启都会卡在这里。 */
				bootGate = false;
				hudPaint.setTextSize(defhudsize);
			}

			if(bootGate) {
				final int fc = DeSmuME.inited ? DeSmuME.getFrameCount() : 0;
				if(fc >= 3) {
					bootGate = false;
					hudPaint.setTextSize(defhudsize);
				} else {
					return;   /* V112: 诊断行已确认无效用，去掉，只留纯黑等待 */
				}
			}

			synchronized(view) {
				if(!DeSmuME.inited || !DeSmuME.romLoaded || emuBitmapMain == null) {
					/* V125: 不再画"未加载游戏"提示页——这种中间页用户看着别扭，
					   没有 ROM 时直接退出（见 onActivityResult） */
					return;
				}
				
				
				int data = DeSmuME.fastForwardMode ? fpsData : DeSmuME.draw(emuBitmapMain, emuBitmapTouch, landscape && dontRotate);
				
				emuPaint.setFilterBitmap(false); /* V77FIX: 关双线性去糊 */
				emuPaint.setDither(false);
				final boolean drawTouch = destTouch.left != 0 || destTouch.right != 0;

				if(lcdSwap) {
					if(drawTouch) {
						canvas.drawBitmap(emuBitmapTouch, srcMain, destMain, emuPaint);
						canvas.drawBitmap(emuBitmapMain, srcTouch, destTouch, emuPaint);
					}
					else
						canvas.drawBitmap(emuBitmapMain, srcMain, destMain, emuPaint);
				}
				else {
					canvas.drawBitmap(emuBitmapMain, srcMain, destMain, emuPaint);
					if(drawTouch)
						canvas.drawBitmap(emuBitmapTouch, srcTouch, destTouch, emuPaint);
				}
				
				controls.drawControls(canvas);

				if(stateText != null) {
					final long fadeHoldMs = 1000;
					final float fadeAwayMs = 750.0f;
					
					final long time = System.currentTimeMillis();
					final long fadeDiff = time - stateDrawStart;
					
					if(fadeDiff >= (fadeHoldMs + fadeAwayMs))
						stateText = null;
					else {
						final boolean fading = fadeDiff > fadeHoldMs;
						if(fading) {
							final float fadeTime = (fadeDiff - fadeHoldMs) / fadeAwayMs;
							final int fadeColor = Color.argb(255 - (int) (fadeTime * 255), 255, 255, 255);
							hudPaint.setColor(fadeColor);
						}
						canvas.drawText(stateText, 10, curhudsize * 2, hudPaint);
						if(fading)
							hudPaint.setColor(Color.WHITE);
					}
				}
				
				if (showfps)
				{
					if(data != fpsData || fpsText == null) {
						int fps = (data >> 24) & 0xFF;
						int fps3d = (data >> 16) & 0xFF;
						int cpuload0 = (data >> 8) & 0xFF;
						int cpuload1 = data & 0xFF;
						
						fpsText = "Fps:"+fps+"/"+fps3d+"("+cpuload0+"%/"+cpuload1+"%)";
						fpsData = data;
					}
					canvas.drawText(fpsText, 10, curhudsize, hudPaint);
				}
			}
			
		}
		
		
		@Override
		public boolean onTouchEvent(MotionEvent event) {
			return controls.onTouchEvent(event);
		}

		/* ---------------- V133: GL 画面层回调 ---------------- */

		/** GL 线程：把当前布局推给原生层，再画一帧 CUT2 */
		@Override
		public int glFrame() {
			synchronized(this) {
				if(!DeSmuME.inited || !DeSmuME.romLoaded)
					return 0;
				final int w = getWidth(), h = getHeight();
				if(w <= 0 || h <= 0 || destMain == null || destTouch == null)
					return 0;
				/* lcdSwap 时上下屏互换，源图上半屏（rowOffset 0）要落到下面那个矩形 */
				final Rect rt = lcdSwap ? destTouch : destMain;
				final Rect rb = lcdSwap ? destMain : destTouch;
				DeSmuME.glSetLayout(w, h,
						rt.left, rt.top, rt.width(), rt.height(),
						rb.left, rb.top, rb.width(), rb.height());
				return DeSmuME.glDraw();
			}
		}

		/** UI 线程：GL 初始化结果 */
		@Override
		public void onGlInited(boolean ok) {
			if(ok) {
				Log.i(TAG, "V133 GL 渲染就绪");
				return;
			}
			Log.w(TAG, "V133 GL 初始化失败，回退到 Canvas 渲染");
			prefs.edit().putString(Settings.VIDEO_BACKEND, "0").apply();
			glMode = false;
			if(glView != null)
				glView.setVisibility(View.GONE);
			Toast.makeText(MainActivity.this, R.string.gl_fallback, Toast.LENGTH_LONG).show();
			invalidate();
		}

		/** GL 模式下这层只画手柄 + 状态文字 */
		void drawGlOverlay(Canvas canvas) {
			controls.drawControls(canvas);

			if(stateText != null) {
				final long fadeHoldMs = 1000;
				final float fadeAwayMs = 750.0f;
				final long time = System.currentTimeMillis();
				final long fadeDiff = time - stateDrawStart;

				if(fadeDiff >= (fadeHoldMs + fadeAwayMs))
					stateText = null;
				else {
					final boolean fading = fadeDiff > fadeHoldMs;
					if(fading) {
						final float fadeTime = (fadeDiff - fadeHoldMs) / fadeAwayMs;
						hudPaint.setColor(Color.argb(255 - (int)(fadeTime * 255), 255, 255, 255));
					}
					canvas.drawText(stateText, 10, curhudsize * 2, hudPaint);
					if(fading)
						hudPaint.setColor(Color.WHITE);
				}
			}

			if(showfps) {
				/* 内核的 Hud 数据由原生 draw 路径返回，GL 路径另算一个帧率 */
				final long now = System.currentTimeMillis();
				final int fc = DeSmuME.inited ? DeSmuME.getFrameCount() : 0;
				if(glFpsTime == 0) {
					glFpsTime = now;
					glFpsCount = fc;
				} else if(now - glFpsTime >= 1000) {
					glFps = (int)((fc - glFpsCount) * 1000L / (now - glFpsTime));
					glFpsTime = now;
					glFpsCount = fc;
					fpsText = "GL " + glFps + "fps";
				}
				if(fpsText == null)
					fpsText = "GL";
				canvas.drawText(fpsText, 10, curhudsize, hudPaint);
			}
		}

		long glFpsTime = 0;
		int glFpsCount = 0;
		int glFps = 0;
		
		boolean resized = false;
		boolean sized = false;
		boolean landscape = false;
		boolean dontRotate = false;
		int sourceWidth;
		int sourceHeight;
		Rect srcMain, destMain, srcTouch, destTouch;
		int width = 0, height = 0, pixelFormat;
		String stateText = null;
		long stateDrawStart = 0;
		int fpsData = 0;
		int screenOption = 0;
		int blockHeight = 0;          /* V91TOP: DS 画面块实际高度 */
		Rect controlBand = null;      /* V91TOP: 画面下方那条控制带 */
		String fpsText = null;
		
		
		void resize(int newWidth, int newHeight, int newPixelFormat) {
			
			synchronized(view) {
				sourceWidth = DeSmuME.getNativeWidth();
				sourceHeight = DeSmuME.getNativeHeight();
				/* V85GUARD: 首次布局可能早于 native 初始化，此时 video.width/height 还是 0，
				   Bitmap.createBitmap(0,0) 会抛 IllegalArgumentException 直接闪退。
				   这里回落到 NDS 的固定帧尺寸（native 初始化后也是 256x384，无需再等）。 */
				if(sourceWidth < 1 || sourceHeight < 2) {
					sourceWidth = 256;
					sourceHeight = 384;
				}
				resized = true;
				
				screenOption = Integer.valueOf(prefs.getString(Settings.SPECIFIC_SCREEN_ONLY, "0"));
				final boolean hasScreenFilter = DeSmuME.getSettingInt(Settings.SCREEN_FILTER, 0) != 0;
				final boolean is565 = newPixelFormat == PixelFormat.RGB_565 && !hasScreenFilter;
				final boolean stretch = false;   /* V109: 铺满拉伸已废弃，恒为保比例贴顶 */
				landscape = newWidth > newHeight;
				controls.setView(this);
				int xBlack = 0, yBlack = 0;
				blockHeight = 0;
				controlBand = null;
				
				forceTouchScreen = !prefs.getBoolean("Controls." + (landscape ? "Landscape." : "Portrait.") + "Draw", false);
				
				final Rect emptyRect = new Rect(0, 0, 0, 0);
				
				if(landscape) {
					if(stretch) {
						if(screenOption > 0) {
							final Rect full = new Rect(0, 0, newWidth, newHeight);
							destMain = screenOption == 1 ? full : emptyRect;
							destTouch = screenOption == 1 ? emptyRect : full;
						}
						else {
							destMain = new Rect(0, 0, newWidth / 2, newHeight);
							destTouch = new Rect(newWidth / 2, 0, newWidth, newHeight);
						}
					}
					else {
						final float dsAspect = (screenOption > 0) ? (float)(sourceWidth) / (float)(sourceHeight / 2) :
							(float)(sourceWidth * 2) / (float)(sourceHeight / 2);
						final float screenAspect = (float)newWidth / (float)newHeight;
						if(dsAspect > screenAspect) {
							//the DS is "wider" than our screen -- match to the width
							final int aspectHeight = (int)((float)newWidth / dsAspect);
							final int black = yBlack = (newHeight - aspectHeight) / 2;
							if(screenOption > 0) {
								final Rect full = new Rect(0,black,newWidth,newHeight - black);
								destMain = screenOption == 1 ? full : emptyRect;
								destTouch = screenOption == 1 ? emptyRect : full;
							}
							else {
								destMain = new Rect(0,black,newWidth / 2,newHeight - black);
								destTouch = new Rect(newWidth / 2,black,newWidth,newHeight-black);
							}
						}
						else {
							//match to the height
							final int aspectWidth = (int)((float)newHeight * dsAspect);
							final int black = xBlack = (newWidth - aspectWidth) / 2;
							if(screenOption > 0) {
								final Rect full = new Rect(black, 0, newWidth - black, newHeight);
								destMain = screenOption == 1 ? full : emptyRect;
								destTouch = screenOption == 1 ? emptyRect : full;
							}
							else {
								destMain = new Rect(black, 0, aspectWidth / 2 + black, newHeight);
								destTouch = new Rect(aspectWidth / 2 + black, 0, newWidth - black, newHeight);
							}
						}
					}
				}
				else {
					if(stretch) {
						if(screenOption > 0) {
							final Rect full = new Rect(0, 0, newWidth, newHeight);
							destMain = screenOption == 1 ? full : emptyRect;
							destTouch = screenOption == 1 ? emptyRect : full;
						}
						else {
							destMain = new Rect(0, 0, newWidth, newHeight / 2);
							destTouch = new Rect(0, newHeight / 2, newWidth, newHeight);
						}
					}
					else {
						final float dsAspect = (screenOption > 0) ? (float)sourceWidth / (float)(sourceHeight / 2) : 
							(float)sourceWidth / (float)sourceHeight;
						final float screenAspect = (float)newWidth / (float)newHeight;
						if(dsAspect > screenAspect) {
							/* V91TOP: 原来黑边上下各分一半。改成贴顶——DS 画面从 y=0 开始，
							   多出来的黑边全部留在下方，由控制带接手柄（用户给的那张正常截图就是这样）。 */
							final int aspectHeight = (int)((float)newWidth / dsAspect);
							yBlack = 0;
							blockHeight = aspectHeight;
							controlBand = new Rect(0, aspectHeight, newWidth, newHeight);
							if(screenOption > 0) {
								final Rect full = new Rect(0, 0, newWidth, aspectHeight);
								destMain = screenOption == 1 ? full : emptyRect;
								destTouch = screenOption == 1 ? emptyRect : full;
							}
							else {
								destMain = new Rect(0, 0, newWidth, aspectHeight / 2);
								destTouch = new Rect(0, aspectHeight / 2, newWidth, aspectHeight);
							}
						}
						else {
							//match to the height
							final int aspectWidth = (int)((float)newHeight * dsAspect);
							final int black = xBlack = (newWidth - aspectWidth) / 2;
							if(screenOption > 0) {
								final Rect full = new Rect(black, 0, newWidth - black, newHeight);
								destMain = screenOption == 1 ? full : emptyRect;
								destTouch = screenOption == 1 ? emptyRect : full;
							}
							else {
								destMain = new Rect(black, 0, aspectWidth + black, newHeight / 2);
								destTouch = new Rect(black, newHeight / 2, aspectWidth + black, newHeight);
							}
						}
					}
				}
				
				controls.loadControls(MainActivity.this, newWidth, newHeight, xBlack, yBlack, screenOption, is565, landscape, blockHeight, controlBand);
				
				final Config wantedConfig = is565 ? Config.RGB_565 : Config.ARGB_8888;
				final int bmpW = (landscape && dontRotate) ? sourceHeight / 2 : sourceWidth;
				final int bmpH = (landscape && dontRotate) ? sourceWidth : sourceHeight / 2;
				/* V124: 尺寸和格式没变就复用旧位图。
				   重建等于把当前画面抹成黑色，核心暂停期间没人再写回来。 */
				final boolean reuse = emuBitmapMain != null && emuBitmapTouch != null
						&& emuBitmapMain.getWidth() == bmpW && emuBitmapMain.getHeight() == bmpH
						&& emuBitmapMain.getConfig() == wantedConfig
						&& emuBitmapTouch.getWidth() == bmpW && emuBitmapTouch.getHeight() == bmpH
						&& emuBitmapTouch.getConfig() == wantedConfig;
				if(reuse) {
					srcMain = new Rect(0, 0, bmpW, bmpH);
					srcTouch = new Rect(0, 0, bmpW, bmpH);
				}
				else if(landscape && dontRotate) {
					emuBitmapMain = Bitmap.createBitmap(sourceHeight / 2, sourceWidth, wantedConfig);
					emuBitmapTouch = Bitmap.createBitmap(sourceHeight / 2, sourceWidth, wantedConfig);
					srcMain = new Rect(0, 0, sourceHeight / 2, sourceWidth);
					srcTouch = new Rect(0, 0, sourceHeight / 2, sourceWidth);
				}
				else {
					emuBitmapMain = Bitmap.createBitmap(sourceWidth, sourceHeight / 2, wantedConfig);
					emuBitmapTouch = Bitmap.createBitmap(sourceWidth, sourceHeight / 2, wantedConfig);
					srcMain = new Rect(0, 0, sourceWidth, sourceHeight / 2);
					srcTouch = new Rect(0, 0, sourceWidth, sourceHeight / 2);
				}
				DeSmuME.resize(emuBitmapMain);
				
				requestFocus();
				
				width = newWidth;
				height = newHeight;
				pixelFormat = newPixelFormat;
				sized = true;
				doForceResize = false;
				
				float max_wh = newWidth > newHeight ? newWidth : newHeight;
				curhudsize = (max_wh / 384.0f) * defhudsize;
				hudPaint.setTextSize(curhudsize);
				
			}
		}


		@Override
		public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
			synchronized(view) {
				if(width > 0 && height > 0) //not sure why, but some devices are sending 0s for these values sometimes
					view.resize(width, height, format);
			}
		}


		@Override
		public void surfaceCreated(SurfaceHolder arg0) {
		}


		@Override
		public void surfaceDestroyed(SurfaceHolder arg0) {
		}
		
		@Override
		public boolean onKeyDown(int keyCode, KeyEvent event) {
			return controls.onKeyDown(keyCode, event);
		}
		
		@Override
		public boolean onKeyUp(int keyCode, KeyEvent event) {
			return controls.onKeyUp(keyCode, event);
		}
		
		public void showMenu() {
			/* V89MENU: 改用自绘菜单，见 showOwnMenu() */
			MainActivity.this.showOwnMenu();
		}
		
	}
	
}
