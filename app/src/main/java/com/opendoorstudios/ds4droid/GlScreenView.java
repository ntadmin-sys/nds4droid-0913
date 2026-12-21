package com.opendoorstudios.ds4droid;

import android.content.Context;
import android.opengl.GLSurfaceView;
import android.util.Log;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * V133: 画面层。GL 上下文 + CUT2 放大都跑在这个 SurfaceView 的 GL 线程上，
 * 上面再叠一层透明的 NDSView 画虚拟手柄。
 *
 * 之所以不把 DeSMuME 的位图从原生层读回 Java 再上传，是因为内核的
 * 256x384 RGB15 显示缓冲可以直接在原生层转成 RGBA 上传成纹理，
 * 省掉一次 Bitmap 往返和一次 CPU 放大。
 */
public class GlScreenView extends GLSurfaceView {

	public interface FrameHost {
		/** 在 GL 线程调用：把布局推给原生层并画一帧 */
		int glFrame();
		/** 回到 UI 线程通知 GL 初始化结果 */
		void onGlInited(boolean ok);
	}

	private final FrameHost host;
	private volatile boolean ready = false;
	private boolean reported = false;

	public GlScreenView(Context context, FrameHost h) {
		super(context);
		host = h;

		setEGLContextClientVersion(2);
		/* 8888 + 深度 0：只要颜色，省显存 */
		setEGLConfigChooser(8, 8, 8, 8, 16, 0);
		setPreserveEGLContextOnPause(true);

		setRenderer(new Renderer() {
			@Override
			public void onSurfaceCreated(GL10 gl, EGLConfig config) {
				/* 先落滤镜再建管线，首帧就是用户选的那档 */
				int f;
				try { f = Settings.glFilterIndex(getContext()); } catch(Exception e) { f = 5; }
				DeSmuME.glSetFilter(f);
				ready = DeSmuME.glInit();
				if (!ready)
					Log.w(MainActivity.TAG, "V133 GL 初始化失败，将回退到 Canvas 渲染");
			}

			@Override
			public void onSurfaceChanged(GL10 gl, int width, int height) {
				/* 视口交给原生层按屏幕矩形设置 */
			}

			@Override
			public void onDrawFrame(GL10 gl) {
				if (!reported) {
					reported = true;
					final boolean ok = ready;
					post(new Runnable() {
						public void run() { host.onGlInited(ok); }
					});
				}
				if (!ready) {
					gl.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
					gl.glClear(GL10.GL_COLOR_BUFFER_BIT);
					return;
				}
				host.glFrame();
			}
		});
		setRenderMode(RENDERMODE_WHEN_DIRTY);
	}

	public boolean isReady() {
		return ready;
	}
}
