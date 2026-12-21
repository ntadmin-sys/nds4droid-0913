/*
 * V133: OpenGL ES 2.0 渲染路径 + CUT2 放大
 *
 * CUT2（Cheap Upscaling Triangulation 2）由 Filippo Scognamiglio 提出，
 * 见 Swordfish90/cheap-upscaling-triangulation（GPLv3）。这里按算法重写为
 * "单一 varying + 片元内计算邻近纹素"的 GLES2 版本，规避 varying 数量上限，
 * 并直接消费内核的 256x384 RGB15 显示缓冲（上屏 0..191 行，下屏 192..383 行）。
 */
#ifndef GL_RENDER_H
#define GL_RENDER_H

#ifdef __cplusplus
extern "C" {
#endif

int  glr_init(void);                 /* 需在 GL 线程、EGL 上下文当前时调用 */
void glr_shutdown(void);
void glr_set_filter(int index);   /* 0 无 / 1 平滑 / 2 锐利 / 3 LCD / 4 CRT / 5 CUT2 */
void glr_set_layout(int surfW, int surfH,
                    int x0, int y0, int w0, int h0,
                    int x1, int y1, int w1, int h1);
int  glr_draw(void);                 /* 1=已绘制，0=未就绪/无内容 */

#ifdef __cplusplus
}
#endif

#endif
