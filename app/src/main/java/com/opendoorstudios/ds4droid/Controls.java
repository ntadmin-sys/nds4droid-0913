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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.Map.Entry;

import com.opendoorstudios.ds4droid.MainActivity.NDSView;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.preference.PreferenceManager;
import android.util.SparseArray;
import android.util.SparseIntArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;

class Controls {
	
	float xscale = 0, yscale = 0;
	final Paint controlsPaint = new Paint();
	NDSView view;
	boolean landscape;
	int currentAlpha = -1;
	Rect screen;
	int screenWidth = 0, screenHeight = 0;
	int dsBlockH = 0; /* V91TOP: DS 画面实际占用的高度，0 表示铺满整屏 */
	boolean dsTouchActive = false; /* V92TOUCH: 当前是否正按着触摸屏 */
	int xBlack = 0, yBlack = 0;
	
	Controls(NDSView view) {
		this.view = view;
	}
	
	public void setView(NDSView view) {
		this.view = view;
	}
	
	Button touchButton;
	//Button fastForwardButton;
	Button optionsButton;
	
	final SparseArray<int[]> keyMappings = new SparseArray<int[]>();
	
	public static final int[] KEYS_WITH_MAPPINGS = new int[] { Button.BUTTON_UP, Button.BUTTON_DOWN, Button.BUTTON_LEFT, Button.BUTTON_RIGHT,
			Button.BUTTON_A, Button.BUTTON_B, Button.BUTTON_X, Button.BUTTON_Y, Button.BUTTON_START, Button.BUTTON_SELECT,
			Button.BUTTON_TOUCH, Button.BUTTON_L, Button.BUTTON_R, Button.BUTTON_OPTIONS };
	
	void loadMappings(Context context) {
		keyMappings.clear();
		
		final HashMap<Integer, LinkedList<Integer>> buildKey = new HashMap<Integer, LinkedList<Integer>>();
		
		final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
		for(int id : KEYS_WITH_MAPPINGS) {
			int map = prefs.getInt("Controls.KeyMap." + Button.getButtonName(id), 0);
			if(map != 0) {
				if(!buildKey.containsKey(map))
					buildKey.put(map, new LinkedList<Integer>());
				buildKey.get(map).add(id);
			}	
		}
		
		//iterating over hashmaps is like 10x more complicated than it needs to be
		final Iterator<Entry<Integer, LinkedList<Integer>>> it = buildKey.entrySet().iterator();
		while(it.hasNext()) {
			final Entry<Integer, LinkedList<Integer>> entry = it.next();
			final int[] thisKeysMappings = new int[entry.getValue().size()];
			int counter = 0;
			for(Integer mapping : entry.getValue()) 
				thisKeysMappings[counter++] = mapping.intValue();
			keyMappings.put(entry.getKey(), thisKeysMappings);
		}

	}
	
	void loadControls(Context context, int screenWidth, int screenHeight, int xBlack, int yBlack, int screenOption, boolean is565, boolean landscape) {
		loadControls(context, screenWidth, screenHeight, xBlack, yBlack, screenOption, is565, landscape, 0, null);
	}
	
	void loadControls(Context context, int screenWidth, int screenHeight, int xBlack, int yBlack, int screenOption, boolean is565, boolean landscape, int dsBlockH, Rect band) {
		
		screen = new Rect(0, 0, this.screenWidth = screenWidth, this.screenHeight = screenHeight);
		
		this.xBlack = xBlack;
		this.yBlack = yBlack;
		this.dsBlockH = dsBlockH;
		xscale = (float)(screen.width() - (xBlack * 2)) / (screenOption == 0 ? (landscape ? 512.0f : 256.0f) : 256.0f);
		yscale = (float)(screen.height() - (yBlack*2)) / (screenOption == 0 ? (landscape ? 192.0f : 384.0f) : 192.0f);
		/* V91TOP: 画面只占顶部一块时，触摸映射的纵向比例要按这块来算，否则点触摸屏会串位 */
		if(dsBlockH > 0)
			yscale = (float)dsBlockH / (screenOption == 0 ? 384.0f : 192.0f);
		
		for(int i = 0 ; i < buttonStates.length ; ++i)
			buttonStates[i] = 0;
		
		buttonsToDraw.clear();
		buttonsToProcess.clear();
		activeTouches.clear();
		
		this.landscape = landscape;
		
		if(band != null && band.height() > 0) {
			loadBandControls(context, band, is565);
			return;
		}
		
		boolean uiLand = landscape;
		Rect uiScreen = screen;
		Rect space = landscape ? defaultLandSpace : defaultPortSpace;
		if(band != null && band.height() > 0) {
			/* V91TOP: 竖屏保比例贴顶后，下方只剩一条横向控制带。
			   竖屏那套 768x1152 的布局塞进去会被压扁/缩得极小，
			   改用横屏那套 1152x768（L/R 在角上、十字键与 ABXY 分列两侧），等比缩放后按钮仍是正圆。 */
			uiLand = true;
			uiScreen = band;
			space = defaultLandSpace;
		}
		
		final Button l = Button.load(context, Button.BUTTON_L, R.drawable.l, uiLand, is565, uiScreen, space, false);
		if(l.bitmap != null) {
			buttonsToDraw.add(l);
			buttonsToProcess.add(l);
		}
		
		final Button r = Button.load(context, Button.BUTTON_R, R.drawable.r, uiLand, is565, uiScreen, space, false);
		if(r.bitmap != null) {
			buttonsToDraw.add(r);
			buttonsToProcess.add(r);
		}
		
		touchButton = Button.load(context, Button.BUTTON_TOUCH, R.drawable.touch, uiLand, is565, uiScreen, space, false);
		if(touchButton.bitmap != null) 
			buttonsToDraw.add(touchButton);
		
		
		final Button start = Button.load(context, Button.BUTTON_START, R.drawable.start, uiLand, is565, uiScreen, space, false);
		if(start.bitmap != null) {
			buttonsToDraw.add(start);
			buttonsToProcess.add(start);
		}
		
		final Button select = Button.load(context, Button.BUTTON_SELECT, R.drawable.select, uiLand, is565, uiScreen, space, false);
		if(select.bitmap != null) {
			buttonsToDraw.add(select);
			buttonsToProcess.add(select);
		}
		
		/*
		fastForwardButton = Button.load(context, Button.BUTTON_FASTFORWARD, R.drawable.ff, landscape, is565, space, space, false);
		if(fastForwardButton.bitmap != null) 
			buttonsToDraw.add(fastForwardButton);
		*/
		
		optionsButton = Button.load(context, Button.BUTTON_OPTIONS, R.drawable.menu, uiLand, is565, uiScreen, space, false);
		if(optionsButton.bitmap != null)
			buttonsToDraw.add(optionsButton);
		
		final Button dpad = Button.load(context, Button.BUTTON_DPAD, R.drawable.dpad, uiLand, is565, uiScreen, space, false);
		if(dpad.bitmap != null) {
			buttonsToDraw.add(dpad);
			
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.334f, 0.0f, 0.647f, 0.353f), Button.BUTTON_UP));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.631f, 0.35f, 0.973f, 0.643f), Button.BUTTON_RIGHT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.0f, 0.35f, 0.356f, 0.643f), Button.BUTTON_LEFT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.334f, 0.643f, 0.647f, 1.0f), Button.BUTTON_DOWN));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.026f, 0.047f, 0.344f, 0.334f), Button.BUTTON_UPLEFT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.64f, 0.047f, 0.862f, 0.334f), Button.BUTTON_UPRIGHT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.026f, 0.65f, 0.344f, 0.926f), Button.BUTTON_DOWNLEFT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.64f, 0.65f, 0.862f, 0.926f), Button.BUTTON_DOWNRIGHT));
		}
		
		final Button abxy = Button.load(context, Button.BUTTON_ABXY, R.drawable.abxy, uiLand, is565, uiScreen, space, false);
		if(abxy.bitmap != null) {
			buttonsToDraw.add(abxy);
			
			buttonsToProcess.add(new Button(getRatioRect(abxy.position, 0.317f, 0.0f, 0.676f, 0.378f), Button.BUTTON_X));
			buttonsToProcess.add(new Button(getRatioRect(abxy.position, 0.662f, 0.293f, 1.0f, 0.681f), Button.BUTTON_A));
			buttonsToProcess.add(new Button(getRatioRect(abxy.position, 0.317f, 0.611f, 0.676f, 1.0f), Button.BUTTON_B));
			buttonsToProcess.add(new Button(getRatioRect(abxy.position, 0.0f, 0.293f, 0.334f, 0.681f), Button.BUTTON_Y));
		}
		
	}
	
	/* V93BAND: 竖屏保比例贴顶时，画面下方那条黑带就是控制区。
	   这里直接按带子的实际像素排一套：十字键/ABXY 贴在带底两角、按带高尽量放大，
	   L/R 在带顶两角，中间一排是 选项/start/select/touch。全程不缩放模板，尺寸就是真实像素。 */
	/* V107: 加速档位按钮。100=原速，200/300/400=倍速，0=不节流(最大) */
	Button speedButton = null;
	int speedIndex = 0;
	boolean speedTouching = false;
	static final int[] SPEED_STEPS = {100, 200, 300, 400, 0};

	static String speedLabel(int pct) {
		return pct <= 0 ? "MAX" : (pct / 100) + "\u00d7";
	}

	void applySpeed(int pct) {
		if(DeSmuME.inited)
			DeSmuME.setSpeed(pct);
		if(speedButton != null && speedButton.position != null) {
			final Rect r = speedButton.position;
			speedButton.bitmap = makeCapsule(r.width(), r.height(), speedLabel(pct));
		}
	}

	void cycleSpeed() {
		speedIndex = (speedIndex + 1) % SPEED_STEPS.length;
		applySpeed(SPEED_STEPS[speedIndex]);
	}

	void loadBandControls(Context context, Rect band, boolean is565) {
		final int W = band.width();
		final int H = band.height();
		final int m = Math.max(3, (int)(W * 0.02f));
		/* V97SPREAD: 十字键/ABXY 的框改成“从胶囊行下方一直到带底”的全部剩余高度，
		   原来是按 W*0.30 卡死的 243，四个圆挤得互相重叠。 */
		final int ph0 = Math.max(40, (int)(H * 0.16f));
		final int rowY0 = band.top + Math.max(4, (int)(H * 0.02f));
		final int boxTop = rowY0 + ph0 + Math.max(6, (int)(H * 0.04f));
		final int boxBottom = band.bottom - m;
		final int s = Math.min(boxBottom - boxTop, (int)(W * 0.36f));
		final int top = boxBottom - s;
		final int lw = (int)(W * 0.145f);
		final int lh = Math.max(40, Math.min((int)(H * 0.24f), top - band.top - 2));
		
		/* V100: L/R 回退成原位图 */
		final Button l = Button.loadRect(context, Button.BUTTON_L, R.drawable.l, is565, new Rect(0, band.top, lw, band.top + lh));
		if(l.bitmap != null) { buttonsToDraw.add(l); buttonsToProcess.add(l); }
		final Button r = Button.loadRect(context, Button.BUTTON_R, R.drawable.r, is565, new Rect(W - lw, band.top, W, band.top + lh));
		if(r.bitmap != null) { buttonsToDraw.add(r); buttonsToProcess.add(r); }
		
		final Rect dpadRect = new Rect(m, top, m + s, top + s);
		final Button dpad = new Button(new Rect(dpadRect), Button.BUTTON_DPAD, makeDpad(s));
		{
			buttonsToDraw.add(dpad);
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.334f, 0.0f, 0.647f, 0.353f), Button.BUTTON_UP));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.631f, 0.35f, 0.973f, 0.643f), Button.BUTTON_RIGHT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.0f, 0.35f, 0.356f, 0.643f), Button.BUTTON_LEFT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.334f, 0.643f, 0.647f, 1.0f), Button.BUTTON_DOWN));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.026f, 0.047f, 0.344f, 0.334f), Button.BUTTON_UPLEFT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.64f, 0.047f, 0.862f, 0.334f), Button.BUTTON_UPRIGHT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.026f, 0.65f, 0.344f, 0.926f), Button.BUTTON_DOWNLEFT));
			buttonsToProcess.add(new Button(getRatioRect(dpad.position, 0.64f, 0.65f, 0.862f, 0.926f), Button.BUTTON_DOWNRIGHT));
		}
		
		/* V96CIRC: X/Y/A/B 原来是把 abxy.png 整张塞进正方形框，源图不是正方形，
		   四个圆被压成椭圆。改成逐个画正圆——簇框位置不动，圆心沿用原来的比例。 */
		final Rect abxyRect = new Rect(W - m - s, top, W - m, top + s);
		final int d = (int)(s * 0.37f);
		addCircleButton(abxyRect.centerX(), abxyRect.top + d / 2, d, Button.BUTTON_X, "X");
		addCircleButton(abxyRect.left + d / 2, abxyRect.centerY(), d, Button.BUTTON_Y, "Y");
		addCircleButton(abxyRect.right - d / 2, abxyRect.centerY(), d, Button.BUTTON_A, "A");
		addCircleButton(abxyRect.centerX(), abxyRect.bottom - d / 2, d, Button.BUTTON_B, "B");
		
		/* V94BAND: start/touch/select 改成横向胶囊，一排贴在画面正下方；选项按钮缩一点挪到带底正中 */
		final int ph = ph0;
		final int gap = Math.max(8, (int)(W * 0.015f));
		final int pw = Math.min((int)(W * 0.19f), (W - 2 * (lw + gap) - 2 * gap) / 3);
		final int rowX = (W - (pw * 3 + gap * 2)) / 2;
		final int rowY = rowY0;
		
		/* V95CAP: 这三个改成用代码画的真胶囊（圆角半径 = 高的一半），不再是拉伸的位图 */
		final Button start = new Button(new Rect(rowX, rowY, rowX + pw, rowY + ph), Button.BUTTON_START, makeCapsule(pw, ph, "START"));
		buttonsToDraw.add(start);
		buttonsToProcess.add(start);
		touchButton = new Button(new Rect(rowX + pw + gap, rowY, rowX + pw * 2 + gap, rowY + ph), Button.BUTTON_TOUCH, makeCapsule(pw, ph, "TOUCH"));
		buttonsToDraw.add(touchButton);
		final Button select = new Button(new Rect(rowX + pw * 2 + gap * 2, rowY, rowX + pw * 3 + gap * 2, rowY + ph), Button.BUTTON_SELECT, makeCapsule(pw, ph, "SELECT"));
		buttonsToDraw.add(select);
		buttonsToProcess.add(select);

		/* V108: 加速按钮挪到 TOUCH 正下方——夹在方向键与 ABXY 之间的空档里，
		   左右都不压到摇杆簇，上方紧贴胶囊行。 */
		final int gapY = Math.max(6, (int)(H * 0.03f));
		final int sw = Math.max(96, Math.min(190, W - 2 * (m + s) - 12));
		final int sh = ph + gapY;
		final int scx = (touchButton.position != null) ? touchButton.position.centerX() : W / 2;
		final int sy = rowY + ph + gapY;
		if(sw >= 80) {
			speedButton = new Button(new Rect(scx - sw / 2, sy, scx + sw / 2, sy + sh), -1,
					makeCapsule(sw, sh, speedLabel(SPEED_STEPS[speedIndex])));
			buttonsToDraw.add(speedButton);
		} else {
			speedButton = null;
		}
		if(DeSmuME.inited)
			DeSmuME.setSpeed(SPEED_STEPS[speedIndex]);
		
		final int mw = Math.max(56, (int)(W * 0.11f));
		final int mh = Math.max(44, (int)(mw * 0.72f));
		/* V137: 外观照旧用 drawable/menu.png，只把它的深灰（#464646）换成和其它键一致的 #ACACAC。
		   V136 曾把它改成代码画的胶囊，形状变了，这里退回原位图 + 只改颜色。 */
		optionsButton = Button.loadRect(context, Button.BUTTON_OPTIONS, R.drawable.menu, is565,
				new Rect((W - mw) / 2, band.bottom - mh - Math.max(4, (int)(H * 0.02f)), (W - mw) / 2 + mw, band.bottom - Math.max(4, (int)(H * 0.02f))));
		tintOpaque(optionsButton.bitmap, 0xFFACACAC);
		if(optionsButton.bitmap != null)
			buttonsToDraw.add(optionsButton);
	}
	
	/* V98DPAD: 方向键也用代码画——两臂叠加成一个十字，端点带圆角，
	   中间一个浅色圆盘，四个方向各一枚白色三角。原 dpad.png 是 334x314，
	   塞进正方形框横向要压掉 22%，箭头会变形。 */
	static Bitmap makeDpad(int d) {
		final Bitmap bmp = Bitmap.createBitmap(Math.max(1, d), Math.max(1, d), Bitmap.Config.ARGB_8888);
		final Canvas c = new Canvas(bmp);
		final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
		final float t = d * 0.36f;              // 臂宽
		final float o = (d - t) / 2f;
		final float rr = t * 0.30f;
		p.setColor(0xFFACACAC);
		c.drawRoundRect(new RectF(o, 0, o + t, d), rr, rr, p);
		c.drawRoundRect(new RectF(0, o, d, o + t), rr, rr, p);
		p.setColor(0xFF9C9C9C);
		c.drawCircle(d / 2f, d / 2f, t * 0.30f, p);
		p.setColor(0xFFFFFFFF);
		final float cx = d / 2f, cy = d / 2f;
		final float tip = d * 0.40f;            // 尖端到中心的距离
		final float len = d * 0.13f;
		final float a = d * 0.075f;
		for(int i = 0 ; i < 4 ; ++i) {
			final float dx = (i == 0) ? 0 : (i == 1) ? 1 : (i == 2) ? 0 : -1;
			final float dy = (i == 0) ? -1 : (i == 1) ? 0 : (i == 2) ? 1 : 0;
			final float ax = cx + dx * tip, ay = cy + dy * tip;
			final float bx = cx + dx * (tip - len) + dy * a, by = cy + dy * (tip - len) + dx * a;
			final float ex = cx + dx * (tip - len) - dy * a, ey = cy + dy * (tip - len) - dx * a;
			final Path path = new Path();
			path.moveTo(ax, ay);
			path.lineTo(bx, by);
			path.lineTo(ex, ey);
			path.close();
			c.drawPath(path, p);
		}
		return bmp;
	}
	
	/* V96CIRC: 正圆按键，和胶囊同一套配色 */
	static Bitmap makeCircle(int d, String label) {
		final Bitmap bmp = Bitmap.createBitmap(Math.max(1, d), Math.max(1, d), Bitmap.Config.ARGB_8888);
		final Canvas c = new Canvas(bmp);
		final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
		final float r = d / 2f;
		p.setColor(0xFFACACAC);
		c.drawCircle(r, r, r, p);
		if(label != null && label.length() > 0) {
			p.setColor(0xFFFFFFFF);
			p.setTypeface(Typeface.DEFAULT_BOLD);
			p.setTextSize(d * 0.46f);
			p.setTextAlign(Paint.Align.CENTER);
			final Paint.FontMetrics fm = p.getFontMetrics();
			c.drawText(label, r, r - (fm.ascent + fm.descent) / 2f, p);
		}
		return bmp;
	}
	
	private void addCircleButton(int cx, int cy, int d, int id, String label) {
		final int half = d / 2;
		final Button b = new Button(new Rect(cx - half, cy - half, cx - half + d, cy - half + d), id, makeCircle(d, label));
		buttonsToDraw.add(b);
		buttonsToProcess.add(b);
	}
	
	/* V137: 把位图里所有不透明像素统一刷成一个颜色，保留原有 alpha 轮廓（不改形状） */
	static void tintOpaque(Bitmap bmp, int color) {
		if(bmp == null || bmp.getWidth() <= 0 || bmp.getHeight() <= 0)
			return;
		final int w = bmp.getWidth(), h = bmp.getHeight();
		final int[] px = new int[w * h];
		bmp.getPixels(px, 0, w, 0, 0, w, h);
		final int rgb = color & 0x00FFFFFF;
		for(int i = 0 ; i < px.length ; ++i) {
			final int a = px[i] >>> 24;
			if(a != 0)
				px[i] = (a << 24) | rgb;
		}
		bmp.setPixels(px, 0, w, 0, 0, w, h);
	}
	
	/* V95CAP: 胶囊按钮。配色照搬原有位图（底 #ACACAC、白色粗体字），
	   圆角半径取高度的一半就是标准胶囊形，横向拉得多宽都不会露出直角。 */
	static Bitmap makeCapsule(int w, int h, String label) {
		final Bitmap bmp = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
		final Canvas c = new Canvas(bmp);
		final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
		final float r = Math.min(w, h) / 2f;
		p.setColor(0xFFACACAC);
		p.setStyle(Paint.Style.FILL);
		c.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
		if(label != null && label.length() > 0) {
			p.setColor(0xFFFFFFFF);
			p.setTypeface(Typeface.DEFAULT_BOLD);
			p.setTextSize(Math.min(h * 0.60f, w * 0.24f));
			p.setTextAlign(Paint.Align.CENTER);
			final Paint.FontMetrics fm = p.getFontMetrics();
			c.drawText(label, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, p);
		}
		return bmp;
	}
	
	static Rect getRatioRect(Rect base, float left, float top, float right, float bottom) {
		final int width = base.width();
		final int height = base.height();
		return new Rect(
				(int)(base.left + (width * left)),
				(int)(base.top + (height * top)),
				(int)(base.left + (width * right)),
				(int)(base.top + (height * bottom))
				);
	}
	
	
	//These coordinates are in our "native" coordinate space, which was arbitrarily chosen to be 768x1152 (exactly three times the DS native resolution)
	public static final Rect defaultPortSpace = new Rect(0, 0, 768, 1152);
	public static final Rect defaultLandSpace = new Rect(0, 0, 1152, 768);
	
	
	//These are the final on/off values that will get sent to the emulator.
	//They go from BUTTON_RIGHT to BUTTON_SELECT
	final int[] buttonStates = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
	
	//This map goes from pointer id (from the android os) to the different buttons we have
	final SparseArray<Button> activeTouches = new SparseArray<Button>(); 
	
	final ArrayList<Button> buttonsToDraw = new ArrayList<Button>();
	final ArrayList<Button> buttonsToProcess = new ArrayList<Button>();
	
	boolean touchScreenProcess(MotionEvent event) {
		switch(event.getAction()) {
		case MotionEvent.ACTION_DOWN:
		case MotionEvent.ACTION_MOVE:
		{
			final float rx = event.getX();
			final float ry = event.getY();
			if(landscape && view.dontRotate) {
				/* 横屏且不旋转：画面整体转了 90 度，保持原来的换算 */
				if( rx < xBlack || rx > screenWidth - xBlack)
					return true;
				if( ry < yBlack || ry > (dsBlockH > 0 ? dsBlockH : screenHeight - yBlack))
					return true;
				final float ux = (rx - xBlack) / xscale;
				final float uy = (ry - yBlack) / yscale;
				final float newy = ux / 1.33f;
				final float newx = (192 - uy) * 1.33f;
				DeSmuME.touchScreenTouch((int)newx, (int)newy);
				dsTouchActive = true;
				break;
			}
			/* V92TOUCH: 直接按“触摸屏实际显示出来的矩形”换算，不再用黑边+整屏比例去反推。
			   之前那套一旦画面改成贴顶(yBlack=0)或拉伸，算出来的 DS 坐标就整体跑偏，点哪都不生效。 */
			final Rect t = (view.lcdSwap || view.screenOption == 2) ? view.destMain : view.destTouch;
			if(t == null || t.width() <= 0 || t.height() <= 0)
				break;
			if(!t.contains((int)rx, (int)ry))
				break;
			int x = (int)((rx - t.left) * 256f / (float)t.width());
			int y = (int)((ry - t.top) * 192f / (float)t.height());
			if(x < 0) x = 0; else if(x > 255) x = 255;
			if(y < 0) y = 0; else if(y > 191) y = 191;
			dsTouchActive = true;
			DeSmuME.touchScreenTouch(x, y);
			break;
		}
		case MotionEvent.ACTION_UP:
		case MotionEvent.ACTION_CANCEL:
			dsTouchActive = false;
			DeSmuME.touchScreenRelease();
			if(touchButton.bitmap != null && !view.forceTouchScreen && touchButton.position.contains((int)event.getX(), (int)event.getY())) {
				DeSmuME.touchScreenMode = false;
			}
			break;
		default:
			return false;
		}
		return true;		
	}
	
	boolean onTouchEvent(MotionEvent event) {
		if(xscale == 0 || yscale == 0)
			return false;
		if(DeSmuME.touchScreenMode || view.forceTouchScreen) 
			return touchScreenProcess(event);	
		else
		{
			switch(event.getActionMasked()) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN:
			case MotionEvent.ACTION_MOVE:
			{
				int i = event.getActionIndex();
				int id = event.getPointerId(i);
				
				final Button existingTouch = activeTouches.get(id);
				if(existingTouch != null) {
					//reset touch, it may get re-set below but we need to deal with sliding off a button
					existingTouch.apply(buttonStates, false);
				}
				int x = (int) event.getX(i);
				int y = (int) event.getY(i);
				
				/* V107: 加速键是切换式的档位键，按下时不动 DS 按键位 */
				if(speedButton != null && speedButton.position.contains(x, y)) {
					speedTouching = true;
					return true;
				}

				boolean pressedButton = false;
				for(Button process : buttonsToProcess) {
					if(process.position.contains(x, y)) {
						process.apply(buttonStates, true);
						activeTouches.put(id, process);
						if(view.haptic && (event.getActionMasked() != MotionEvent.ACTION_MOVE))
							view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
						pressedButton = true;
						break;
					}
				}
				/*
				if(fastForwardButton.bitmap != null && fastForwardButton.position.contains(x, y))
					DeSmuME.fastForwardMode = true;
				*/
				
				/* V92TOUCH: 除了“整屏都是触摸屏”的偏好，直接点在下屏画面上也当触摸处理 */
				if(!pressedButton && (view.alwaysTouch
						|| (view.destTouch != null && view.destTouch.width() > 0 && view.destTouch.contains(x, y))))
					return touchScreenProcess(event);
					
			}
				break;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP:
				if(speedTouching) {
					speedTouching = false;
					if(speedButton != null && speedButton.position.contains((int)event.getX(), (int)event.getY()))
						cycleSpeed();
					sendStates();
					return true;
				}
				if(touchButton.bitmap != null && touchButton.position.contains((int)event.getX(), (int)event.getY())) {
					DeSmuME.touchScreenMode = true;
					activeTouches.clear();
					break;
				}
				/*
				if(fastForwardButton.bitmap != null && fastForwardButton.position.contains((int)event.getX(), (int)event.getY()))
					DeSmuME.fastForwardMode = false;
				*/
				if(view.alwaysTouch || dsTouchActive)
					touchScreenProcess(event);
				if(optionsButton.bitmap != null && optionsButton.position.contains((int)event.getX(), (int)event.getY()))
					view.showMenu();
				//FT
			case MotionEvent.ACTION_CANCEL:
			{
				speedTouching = false;
				int i = event.getActionIndex();
				int id = event.getPointerId(i);
				Button button = activeTouches.get(id);
				if(button == null)
					break;
				button.apply(buttonStates, false);
				activeTouches.remove(id);
				/*
				if(fastForwardButton.bitmap != null && fastForwardButton.position.contains((int)event.getX(), (int)event.getY()))
					DeSmuME.fastForwardMode = false;
				*/
			}
				break;
			default:
				return false;
			}
			sendStates();
			return true;
		}
	}
	
	boolean onKeyDown(int keyCode, KeyEvent event) {
		final int[] mappings = keyMappings.get(keyCode, null);
		if(mappings == null)
			return false;
		for(int button : mappings) {
			if(button >=0 && button < buttonStates.length)
				buttonStates[button] = 1;
		}
		sendStates();
		return true;
	}
	
	boolean onKeyUp(int keyCode, KeyEvent event) {
		final int[] mappings = keyMappings.get(keyCode, null);
		if(mappings == null)
			return false;
		for(int button : mappings) {
			if(button >=0 && button < buttonStates.length)
				buttonStates[button] = 0;
			else if(button == Button.BUTTON_TOUCH)
				DeSmuME.touchScreenMode = !DeSmuME.touchScreenMode;
			else if(button == Button.BUTTON_OPTIONS)
				view.showMenu();
		}
		sendStates();
		return true;
	}
	
	void sendStates() {
		DeSmuME.setButtons(buttonStates[Button.BUTTON_L], buttonStates[Button.BUTTON_R], buttonStates[Button.BUTTON_UP], buttonStates[Button.BUTTON_DOWN], buttonStates[Button.BUTTON_LEFT], buttonStates[Button.BUTTON_RIGHT], 
				buttonStates[Button.BUTTON_A], buttonStates[Button.BUTTON_B], buttonStates[Button.BUTTON_X], buttonStates[Button.BUTTON_Y], 
				buttonStates[Button.BUTTON_START], buttonStates[Button.BUTTON_SELECT], DeSmuME.lidOpen ? 1 : 0);

	}
	
	void drawControls(Canvas canvas) {
		if(view.forceTouchScreen)
			return;
		if(currentAlpha != view.buttonAlpha)
			controlsPaint.setAlpha(currentAlpha = view.buttonAlpha);
		if(DeSmuME.touchScreenMode) {
			if(touchButton.bitmap != null)
				canvas.drawBitmap(touchButton.bitmap, touchButton.position.left, touchButton.position.top, controlsPaint);
		}
		else {
			for(Button button : buttonsToDraw)  {
				if(button.bitmap != null && button.position != null)
					canvas.drawBitmap(button.bitmap, button.position.left, button.position.top, controlsPaint);
			}
		}
			
	}

}
