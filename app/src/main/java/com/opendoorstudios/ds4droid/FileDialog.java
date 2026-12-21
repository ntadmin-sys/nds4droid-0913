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

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;

import android.app.AlertDialog;
import android.app.ListActivity;
import android.content.DialogInterface;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.KeyEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SimpleAdapter;
import android.widget.TextView;
import android.widget.Toast;


//This originally came from http://code.google.com/p/android-file-dialog/

public class FileDialog extends ListActivity {
	
	public static class SelectionMode {
		public static final int MODE_CREATE = 0;

		public static final int MODE_OPEN = 1;
	}


	private static final String ITEM_KEY = "key";


	private static final String ITEM_IMAGE = "image";


	private static final String ROOT = "/";

	/* V117: 应用能浏览的"卷根"。Android 10+ 上 /storage/emulated 本身不可列，
	   从 /storage/emulated/0 往上跳会拿到 EACCES，所以到这里就不再给 ../ 了。 */
	private static String browseRoot(String p) {
		if (p == null)
			return ROOT;
		if (p.startsWith("/storage/emulated/") || p.equals("/storage/emulated"))
			return "/storage/emulated/0";
		if (p.startsWith("/storage/")) {
			String[] seg = p.split("/");
			if (seg.length >= 3 && seg[2].length() > 0
					&& !seg[2].equals("emulated") && !seg[2].equals("self"))
				return "/storage/" + seg[2];
		}
		return ROOT;
	}


	public static final String START_PATH = "START_PATH";


	public static final String FORMAT_FILTER = "FORMAT_FILTER";


	public static final String RESULT_PATH = "RESULT_PATH";


	public static final String SELECTION_MODE = "SELECTION_MODE";


	public static final String CAN_SELECT_DIR = "CAN_SELECT_DIR";

	private List<String> path = null;
	private TextView myPath;
	private EditText mFileName;
	private ArrayList<HashMap<String, Object>> mList;

	private String parentPath;
	private String currentPath = ROOT;

	private int selectionMode = SelectionMode.MODE_CREATE;

	private String[] formatFilter = null;

	private boolean canSelectDir = false;

	private File selectedFile;
	private HashMap<String, Integer> lastPositions = new HashMap<String, Integer>();


	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		setResult(RESULT_CANCELED, getIntent());

		setContentView(R.layout.file_dialog_main);
		myPath = (TextView) findViewById(R.id.path);


		selectionMode = getIntent().getIntExtra(SELECTION_MODE, SelectionMode.MODE_CREATE);

		formatFilter = getIntent().getStringArrayExtra(FORMAT_FILTER);

		canSelectDir = getIntent().getBooleanExtra(CAN_SELECT_DIR, false);


		String startPath = getIntent().getStringExtra(START_PATH);
		startPath = startPath != null ? startPath : ROOT;
		if (canSelectDir) {
			File file = new File(startPath);
			selectedFile = file;
		}
		buildVolumeTabs();
		installLongPress();

		/* V121: 先要权限再浏览。原来顺序反了——先 getDir() 列目录失败，
		   回退链会一路退到 App 私有目录（/Android/data/包名/files），
		   用户看到的就是"内部存储变成了程序目录"。清除数据后权限被回收时必现。 */
		pendingStartPath = startPath;
		if (Build.VERSION.SDK_INT >= 30) {
			if (!Environment.isExternalStorageManager())
				Toast.makeText(this, R.string.storage_permission_hint, Toast.LENGTH_LONG).show();
			getDir(startPath);
		} else if (Build.VERSION.SDK_INT >= 23 && !hasReadPermission()) {
			requestStorage();
			/* 授权弹窗期间先停在"/"，不落进 App 私有目录 */
			getDir(ROOT);
		} else {
			getDir(startPath);
		}
	}

	/* V119: 长按文件夹 = 把它设为默认目录（同时是 ROM 浏览起始目录和 States/ 存档目录） */
	private void installLongPress() {
		getListView().setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
			public boolean onItemLongClick(android.widget.AdapterView<?> parent, android.view.View v,
					int position, long id) {
				if (position < 0 || position >= path.size())
					return false;
				final String target = path.get(position);
				if (target == null)
					return false;
				/* 第 0 行是 "/"、第 1 行是 "../"，不算"文件夹" */
				if (position < 2)
					return false;
				final File file = new File(target);
				if (!file.isDirectory())
					return false;
				if (listFilesSafe(file) == null) {
					Toast.makeText(FileDialog.this, R.string.cant_read_folder, Toast.LENGTH_SHORT).show();
					return true;
				}
				AlertDialog.Builder b = new AlertDialog.Builder(FileDialog.this)
						.setIcon(R.drawable.ic_launcher)
						.setTitle(R.string.set_default_dir)
						.setMessage(getString(R.string.set_default_dir_msg, target))
						.setPositiveButton(R.string.OK, new DialogInterface.OnClickListener() {
							public void onClick(DialogInterface dialog, int which) {
								saveDefaultDir(target);
							}
						})
						.setNegativeButton(android.R.string.cancel, null);
				boolean hasPinned = android.preference.PreferenceManager
						.getDefaultSharedPreferences(FileDialog.this)
						.contains(Settings.ROM_START_DIR);
				if (hasPinned)
					b.setNeutralButton(R.string.clear_rom_start, new DialogInterface.OnClickListener() {
						public void onClick(DialogInterface dialog, int which) {
							clearDefaultDir();
						}
					});
				b.show();
				return true;
			}
		});
	}

	/* V120: 只改 ROM 浏览起点（Settings.ROM_START_DIR）。
	   V119 误改的是 Settings.DESMUME_PATH——那是工作目录，States/ 存档跟着它走，
	   改它会连带把存档位置搬走，不是"文件夹起点"该干的事。 */
	private void saveDefaultDir(String dir) {
		android.content.SharedPreferences prefs =
				android.preference.PreferenceManager.getDefaultSharedPreferences(this);
		prefs.edit().putString(Settings.ROM_START_DIR, dir).commit();
		Toast.makeText(this, getString(R.string.set_default_dir) + ": " + dir, Toast.LENGTH_LONG).show();
	}

	private void clearDefaultDir() {
		android.content.SharedPreferences prefs =
				android.preference.PreferenceManager.getDefaultSharedPreferences(this);
		prefs.edit().remove(Settings.ROM_START_DIR).commit();
		Toast.makeText(this, R.string.clear_rom_start, Toast.LENGTH_SHORT).show();
		getDir(currentPath);
	}

	/* V118: 把可用存储卷做成顶部选项卡：内部存储 + 每张外置卡 */
	private void buildVolumeTabs() {
		LinearLayout bar = (LinearLayout) findViewById(R.id.fd_tabs);
		if (bar == null)
			return;
		bar.removeAllViews();
		volumeTabs.clear();

		final int dp = (int) (getResources().getDisplayMetrics().density + 0.5f);

		File primary = Environment.getExternalStorageDirectory();
		volumeTabs.put(primary.getAbsolutePath(),
				makeTab(bar, getString(R.string.storage_internal), primary.getAbsolutePath(), dp));

		/* 外置卡：先问系统要 App 专属目录，能反推卷根；再兜底扫 /storage */
		java.util.LinkedHashSet<String> ext = new java.util.LinkedHashSet<String>();
		try {
			File[] dirs = getExternalFilesDirs(null);
			if (dirs != null) {
				for (File d : dirs) {
					if (d == null)
						continue;
					String p = d.getAbsolutePath();
					int i = p.indexOf("/Android/");
					if (i > 0)
						ext.add(p.substring(0, i));
				}
			}
		} catch (Throwable ignore) {
		}
		if (ext.isEmpty()) {
			File[] vols = listFilesSafe(new File("/storage"));
			if (vols != null)
				for (File v : vols) {
					String n = v.getName();
					if (v.isDirectory() && !n.equals("emulated") && !n.equals("self"))
						ext.add(v.getAbsolutePath());
				}
		}
		if (!hasReadPermission()) {
			TextView grant = makeTab(bar, getString(R.string.grant_storage),
					primary.getAbsolutePath(), dp);
			grant.setBackgroundDrawable(null);
			grant.setTextColor(0xFFFF7A45);
			grant.setOnClickListener(new android.view.View.OnClickListener() {
				public void onClick(android.view.View v) {
					requestStorage();
				}
			});
		}

		ext.remove(primary.getAbsolutePath());
		for (String path : ext) {
			String label = getString(R.string.storage_external);
			String name = new File(path).getName();
			if (name != null && name.length() > 0)
				label = label + " " + name;
			volumeTabs.put(path, makeTab(bar, label, path, dp));
		}
	}

	private TextView makeTab(LinearLayout bar, String label, final String path, int dp) {
		TextView tv = new TextView(this);
		tv.setText(label);
		tv.setTextSize(13);
		tv.setPadding(14 * dp, 7 * dp, 14 * dp, 7 * dp);
		tv.setSingleLine(true);
		tv.setTextColor(0xFFDDDDDD);
		android.widget.LinearLayout.LayoutParams lp =
				new android.widget.LinearLayout.LayoutParams(
						android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
						android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
		lp.rightMargin = 8 * dp;
		bar.addView(tv, lp);
		tv.setOnClickListener(new android.view.View.OnClickListener() {
			public void onClick(android.view.View v) {
				firstBrowse = false;          /* 选项卡是用户主动跳转，别触发自动回退 */
				getDir(path);
			}
		});
		paintTab(tv, false);
		return tv;
	}

	private void paintTab(TextView tv, boolean active) {
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setCornerRadius(14 * getResources().getDisplayMetrics().density);
		g.setColor(active ? 0xFF3A7BD5 : 0xFF2A2A2A);
		g.setStroke(1, active ? 0xFF5B9BE8 : 0xFF3C3C3C);
		tv.setBackgroundDrawable(g);
		tv.setTextColor(active ? 0xFFFFFFFF : 0xFFBBBBBB);
	}

	/* V118: 当前路径落在哪个卷里，就点亮哪个选项卡 */
	private void syncVolumeTabs() {
		String best = null;
		for (String p : volumeTabs.keySet())
			if (currentPath != null && (currentPath.equals(p) || currentPath.startsWith(p + "/")))
				if (best == null || p.length() > best.length())
					best = p;
		for (java.util.Map.Entry<String, TextView> e : volumeTabs.entrySet())
			paintTab(e.getValue(), e.getKey().equals(best));
	}

	private void getDir(String dirPath) {

		boolean useAutoSelection = dirPath.length() < currentPath.length();

		Integer position = lastPositions.get(parentPath);

		getDirImpl(dirPath);

		if (position != null && useAutoSelection) {
			getListView().setSelection(position);
		}

	}


	private boolean hasReadPermission() {
		return Build.VERSION.SDK_INT < 23
				|| checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
	}

	private void requestStorage() {
		if (Build.VERSION.SDK_INT >= 30) {
			/* Android 11+：只能跳到"所有文件访问"设置页自己开 */
			try {
				startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
						android.net.Uri.parse("package:" + getPackageName())));
			} catch (Throwable t) {
				try {
					startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
				} catch (Throwable ignore) {
				}
			}
			return;
		}
		requestPermissions(new String[] {
				Manifest.permission.READ_EXTERNAL_STORAGE,
				Manifest.permission.WRITE_EXTERNAL_STORAGE }, 2);
	}

	@Override
	public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
		super.onRequestPermissionsResult(requestCode, permissions, grantResults);
		/* V121: 授权了就回到本该打开的起点，没授权就停在"/"并说明原因 */
		if (hasReadPermission()) {
			getDir(pendingStartPath != null ? pendingStartPath : ROOT);
		} else {
			Toast.makeText(this, R.string.storage_permission_hint, Toast.LENGTH_LONG).show();
			getDir(ROOT);
		}
		buildVolumeTabs();
	}

	private static File[] listFilesSafe(File dir) {
		if (dir == null)
			return null;
		try {
			return dir.listFiles();
		} catch (Throwable t) {
			return null;
		}
	}

	private boolean firstBrowse = true;
	private String lastGoodPath = ROOT;
	private String pendingStartPath = null;

	/* V118: 顶端卷选项卡 —— 路径 -> 选项卡 View */
	private final java.util.LinkedHashMap<String, TextView> volumeTabs = new java.util.LinkedHashMap<String, TextView>();

	private void getDirImpl(final String dirPath) {

		currentPath = dirPath;

		final List<String> item = new ArrayList<String>();
		path = new ArrayList<String>();
		mList = new ArrayList<HashMap<String, Object>>();

		File f = new File(currentPath);
		File[] files = listFilesSafe(f);

		if (files == null && !firstBrowse) {
			/* V117: 用户主动跳进一个读不了的目录时，不要偷偷换到别的目录，
			   回到原处提示一下就行 */
			Toast.makeText(this, R.string.cant_read_folder, Toast.LENGTH_SHORT).show();
			currentPath = lastGoodPath;
			return;
		}

		if (files == null) {
			// Android 11+ 分区存储：/sdcard 根、Android/data 等目录可能直接不可列目录
			// （listFiles() 返回 null）。按可访问性依次回退，避免 NPE。
			String externalFiles = null;
			File ef = getExternalFilesDir(null);
			if (ef != null)
				externalFiles = ef.getAbsolutePath();

			String[] fallbacks = new String[] {
				Environment.getExternalStorageDirectory().getAbsolutePath(),
				Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).getAbsolutePath(),
				externalFiles,
				getFilesDir().getAbsolutePath(),
				ROOT
			};

			// 外置存储卡（/storage/XXXX-XXXX）也纳入候选：分区存储下这些卷不总是可列
			java.util.List<String> extra = new ArrayList<String>();
			File[] volumes = listFilesSafe(new File("/storage"));
			if (volumes != null) {
				for (File v : volumes) {
					String n = v.getName();
					if (v.isDirectory() && !n.equals("emulated") && !n.equals("self"))
						extra.add(v.getAbsolutePath());
				}
			}

			for (String candidate : fallbacks) {
				if (candidate == null)
					continue;
				File cf = new File(candidate);
				File[] cl = listFilesSafe(cf);
				if (cl != null) {
					currentPath = candidate;
					f = cf;
					files = cl;
					break;
				}
			}

			if (files == null) {
				for (String candidate : extra) {
					File cf = new File(candidate);
					File[] cl = listFilesSafe(cf);
					if (cl != null) {
						currentPath = candidate;
						f = cf;
						files = cl;
						break;
					}
				}
			}
		}

		if (files == null) {
			files = new File[0];
			Toast.makeText(this, R.string.cannot_read_dir, Toast.LENGTH_LONG).show();
		}
		StringBuilder pathString = new StringBuilder(getText(R.string.location) + ": " + currentPath);
		if(formatFilter != null) {
			if(formatFilter.length > 0) {
				pathString.append(" (");
				for(int i = 0 ; i < formatFilter.length ; ++i) {
					pathString.append(formatFilter[i]);
					if(i != formatFilter.length - 1)
						pathString.append(", ");
				}
				pathString.append(")");
			}
		}
		myPath.setText(pathString.toString());

		final boolean atVolumeRoot = currentPath.equals(browseRoot(currentPath));

		if (!currentPath.equals(ROOT)) {

			item.add(ROOT);
			addItem(ROOT, R.drawable.folder);
			path.add(ROOT);

			if (!atVolumeRoot) {
				item.add("../");
				addItem("../", R.drawable.updirectory);
				path.add(f.getParent());
				parentPath = f.getParent();
			} else {
				parentPath = currentPath;
			}

		}

		TreeMap<String, String> dirsMap = new TreeMap<String, String>();
		TreeMap<String, String> dirsPathMap = new TreeMap<String, String>();
		TreeMap<String, String> filesMap = new TreeMap<String, String>();
		TreeMap<String, String> filesPathMap = new TreeMap<String, String>();
		for (File file : files) {
			if (file.isDirectory()) {
				String dirName = file.getName();
				dirsMap.put(dirName, dirName);
				dirsPathMap.put(dirName, file.getPath());
			} else {
				final String fileName = file.getName();
				final String fileNameLwr = fileName.toLowerCase();
				
				if (formatFilter != null) {
					boolean contains = false;
					for (int i = 0; i < formatFilter.length; i++) {
						final String formatLwr = formatFilter[i].toLowerCase();
						if (fileNameLwr.endsWith(formatLwr)) {
							contains = true;
							break;
						}
					}
					if (contains) {
						filesMap.put(fileName, fileName);
						filesPathMap.put(fileName, file.getPath());
					}
					
				} else {
					filesMap.put(fileName, fileName);
					filesPathMap.put(fileName, file.getPath());
				}
			}
		}
		item.addAll(dirsMap.tailMap("").values());
		item.addAll(filesMap.tailMap("").values());
		path.addAll(dirsPathMap.tailMap("").values());
		path.addAll(filesPathMap.tailMap("").values());

		SimpleAdapter fileList = new SimpleAdapter(this, mList, R.layout.file_dialog_row, new String[] {
				ITEM_KEY, ITEM_IMAGE }, new int[] { R.id.fdrowtext, R.id.fdrowimage });

		for (String dir : dirsMap.tailMap("").values()) {
			addItem(dir, R.drawable.folder);
		}

		for (String file : filesMap.tailMap("").values()) {
			addItem(file, R.drawable.file);
		}

		fileList.notifyDataSetChanged();

		setListAdapter(fileList);

		firstBrowse = false;
		lastGoodPath = currentPath;
		syncVolumeTabs();

	}

	private void addItem(String fileName, int imageId) {
		HashMap<String, Object> item = new HashMap<String, Object>();
		item.put(ITEM_KEY, fileName);
		item.put(ITEM_IMAGE, imageId);
		mList.add(item);
	}

	@Override
	protected void onListItemClick(ListView l, View v, int position, long id) {

		File file = new File(path.get(position));


		if (file.isDirectory()) {
			/* V117: 不要用 File.canRead() 判断目录。
			   /storage/emulated/0 这类目录的权限位是 drwxrwx--x（组只给 x），
			   而安卓的 access() 判定会让 canRead() 返回 false——明明 listFiles() 能列，
			   点进去却弹"无法读取文件夹"。改成真的列一次。 */
			if (listFilesSafe(file) != null) {
				lastPositions.put(currentPath, position);
				getDir(path.get(position));
				if (canSelectDir) {
					selectedFile = file;
					v.setSelected(true);
				}
			} else {
				new AlertDialog.Builder(this).setIcon(R.drawable.ic_launcher)
						.setTitle("[" + file.getName() + "] " + getText(R.string.cant_read_folder))
						.setPositiveButton("OK", new DialogInterface.OnClickListener() {

							@Override
							public void onClick(DialogInterface dialog, int which) {

							}
						}).show();
			}
		} else {
			selectedFile = file;
			v.setSelected(true);
			getIntent().putExtra(RESULT_PATH, selectedFile.getPath());
			setResult(RESULT_OK, getIntent());
			finish();
		}
	}

	

}
