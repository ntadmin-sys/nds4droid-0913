/*
 * V133: OpenGL ES 2.0 渲染路径 + CUT2 放大（实现）
 *
 * CUT2（Cheap Upscaling Triangulation 2）由 Filippo Scognamiglio 提出，
 * 上游实现见 Swordfish90/cheap-upscaling-triangulation（GPLv3）。本文件是按算法
 * 重写的 GLES2 版本：只用一个 varying，所有邻近纹素坐标在片元里算（全部 NEAREST），
 * 因此能够绕开上游 12 个 varying 的做法在 GLES2 上的数量限制。
 *
 * 数据流：
 *   displayBuffers[curr] (256x384 RGB15)
 *     -> texSrc  (256x384 RGBA8, NEAREST)
 *     -> pass0   (256x384 FBO，打包方向位 + 4 个边缘权重)
 *     -> pass1   (按输出分辨率，在上下两个屏幕矩形上各画一次)
 */
#include "gl_render.h"

#include <GLES2/gl2.h>
#include <string.h>

#include "../types.h"

extern "C" {
#include "video.h"
}

#include "main.h"

extern u16 displayBuffers[3][256 * 192 * 4];
extern volatile int currDisplayBuffer;
extern volatile int newestDisplayBuffer;
extern VideoInfo video;

#define SRC_W     256
#define SRC_H     384
#define SCREEN_H  192

static GLuint prog0 = 0, prog1 = 0, progFx = 0;
static GLuint texSrc = 0, texFlags = 0, fbo = 0, vbo = 0;
static int inited = 0;
static int shaderOk = 0;

static int s_filter = 5;   /* 0 无 / 1 平滑 / 2 锐利 / 3 LCD / 4 CRT / 5 CUT2 */
static int surfW = 0, surfH = 0;
static int rx0 = 0, ry0 = 0, rw0 = 0, rh0 = 0;
static int rx1 = 0, ry1 = 0, rw1 = 0, rh1 = 0;

static unsigned int rgbaBuf[SRC_W * SRC_H];

/* ------------------------------------------------------------------ shader */

static const char* VS_SRC =
"attribute vec2 aPos;\n"
"uniform vec2 quadSize;\n"
"uniform float flipY;\n"
"varying vec2 vScreen;\n"
"void main(){\n"
"  vec2 uv = aPos * 0.5 + 0.5;\n"
"  /* uv 与纹理行序一致（v=0 是源图第 0 行）；是否上下翻转只影响落屏位置 */\n"
"  vScreen = uv * 1.00006103515625 * quadSize - 0.5;\n"
"  gl_Position = vec4(aPos.x, aPos.y * flipY, 0.0, 1.0);\n"
"}\n";

static const char* FS_PASS0 =
"#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
"precision highp float;\n"
"#else\n"
"precision mediump float;\n"
"#endif\n"
"uniform sampler2D tex0;\n"
"uniform vec2 texSize;\n"
"varying vec2 vScreen;\n"
"#define EPS 0.02\n"
"vec3 T(vec2 off){\n"
"  vec2 p = floor(vScreen) + off + 0.5;\n"
"  p = clamp(p, vec2(0.5), texSize - vec2(0.5));\n"
"  return texture2D(tex0, p / texSize).rgb;\n"
"}\n"
"float lm(vec3 v){ return dot(v, vec3(0.299, 0.587, 0.114)); }\n"
"void quadOf(vec4 v, out vec4 scores, out float mec, out float ms){\n"
"  vec4 e = v.xyzx - v.ywwz;\n"
"  scores = vec4(abs(e.x + e.z), abs(e.w + e.y),\n"
"                max(abs(e.x - e.y), abs(e.w - e.z)),\n"
"                max(abs(e.x + e.w), abs(e.y + e.z)));\n"
"  ms = max(max(scores.x, scores.y), max(scores.z, scores.w));\n"
"  mec = max(max(abs(e.x), abs(e.y)), max(abs(e.z), abs(e.w)));\n"
"}\n"
"int patternOf(vec4 s, vec4 n, float mec, float ms){\n"
"  float maxO = max(s.x, s.y);\n"
"  float maxD = max(s.z, s.w);\n"
"  bool diag = maxD > maxO;\n"
"  vec4 a = s + 0.25 * n;\n"
"  int r = 0;\n"
"  float th = 1.05;\n"
"  if(!diag){\n"
"    if(a.x > max(th * a.y, EPS)) r = 1;\n"
"    else if(a.y > max(th * a.x, EPS)) r = 2;\n"
"  } else {\n"
"    if(a.z > max(th * a.w, EPS)) r = 3;\n"
"    else if(a.w > max(th * a.z, EPS)) r = 4;\n"
"  }\n"
"  float err = 2.0 * mec - ms;\n"
"  if(err > 0.25 * (0.5 + 0.5 * mec)) r = -r;\n"
"  return r;\n"
"}\n"
"float hew(int cp, int np, int vert, int pos, int neg){\n"
"  float r = 0.0;\n"
"  if((cp == vert && np == pos) || (np == vert && cp == neg)) r = 0.5;\n"
"  else if((cp == vert && np == neg) || (np == vert && cp == pos)) r = -0.5;\n"
"  return r;\n"
"}\n"
"float sew(float a, float b, float c, float d){\n"
"  float diff = abs(b - c);\n"
"  float r = 0.0;\n"
"  r += clamp(diff / (abs(a - c) + EPS), 0.0, 1.0);\n"
"  r -= clamp(diff / (abs(b - d) + EPS), 0.0, 1.0);\n"
"  return clamp(2.0 * r, -1.0, 1.0);\n"
"}\n"
"float pk2(float a, float b){\n"
"  return dot(floor(vec2(a, b) * 12.0 + 0.5), vec2(0.0625, 0.00390625));\n"
"}\n"
"void main(){\n"
"  float l01 = lm(T(vec2( 0.0, -1.0)));\n"
"  float l02 = lm(T(vec2( 1.0, -1.0)));\n"
"  float l04 = lm(T(vec2(-1.0,  0.0)));\n"
"  float l05 = lm(T(vec2( 0.0,  0.0)));\n"
"  float l06 = lm(T(vec2( 1.0,  0.0)));\n"
"  float l07 = lm(T(vec2( 2.0,  0.0)));\n"
"  float l08 = lm(T(vec2(-1.0,  1.0)));\n"
"  float l09 = lm(T(vec2( 0.0,  1.0)));\n"
"  float l10 = lm(T(vec2( 1.0,  1.0)));\n"
"  float l11 = lm(T(vec2( 2.0,  1.0)));\n"
"  float l13 = lm(T(vec2( 0.0,  2.0)));\n"
"  float l14 = lm(T(vec2( 1.0,  2.0)));\n"
"  vec4 s0, s1, s2, s3, s4;\n"
"  float m0, x0f, m1, x1f, m2, x2f, m3, x3f, m4, x4f;\n"
"  quadOf(vec4(l05, l06, l09, l10), s0, m0, x0f);\n"
"  quadOf(vec4(l01, l02, l05, l06), s1, m1, x1f);\n"
"  quadOf(vec4(l06, l07, l10, l11), s2, m2, x2f);\n"
"  quadOf(vec4(l09, l10, l13, l14), s3, m3, x3f);\n"
"  quadOf(vec4(l04, l05, l08, l09), s4, m4, x4f);\n"
"  vec4 zero = vec4(0.0);\n"
"  int p  = patternOf(s0, zero, m0, x0f);\n"
"  int n1 = patternOf(s1, zero, m1, x1f);\n"
"  int n2 = patternOf(s2, zero, m2, x2f);\n"
"  int n3 = patternOf(s3, zero, m3, x3f);\n"
"  int n4 = patternOf(s4, zero, m4, x4f);\n"
"  vec4 e;\n"
"  e.x = hew(p, n1, 1, 4, 3);\n"
"  e.y = hew(p, n2, 2, 3, 4);\n"
"  e.z = hew(p, n3, 1, 3, 4);\n"
"  e.w = hew(p, n4, 2, 4, 3);\n"
"  vec4 se = vec4(sew(l04, l05, l06, l07),\n"
"                 sew(l02, l06, l10, l14),\n"
"                 sew(l08, l09, l10, l11),\n"
"                 sew(l01, l05, l09, l13));\n"
"  e = mix(se, e, step(vec4(EPS), abs(e)));\n"
"  p = patternOf(s0, s1 + s2 + s3 + s4, m0, x0f);\n"
"  p = p > 0 ? p : -p;\n"
"  if(p == 3) e = vec4(-e.x, e.w, -e.z, e.y);\n"
"  float b0 = (p >= 3) ? 0.5 : 0.0;\n"
"  float b1 = (p == 3) ? 0.25 : 0.0;\n"
"  gl_FragColor = vec4(b0 + b1,\n"
"                      pk2(e.x * 0.5 + 0.5, e.y * 0.5 + 0.5),\n"
"                      pk2(e.z * 0.5 + 0.5, e.w * 0.5 + 0.5), 1.0);\n"
"}\n";

static const char* FS_PASS1 =
"#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
"precision highp float;\n"
"#else\n"
"precision mediump float;\n"
"#endif\n"
"uniform sampler2D tex0;\n"
"uniform sampler2D flagsTex;\n"
"uniform vec2 texSize;\n"
"uniform float rowOffset;\n"
"varying vec2 vScreen;\n"
"#define EPS 0.02\n"
"vec3 S(vec2 off){\n"
"  vec2 p = floor(vScreen) + off + vec2(0.0, rowOffset) + 0.5;\n"
"  p = clamp(p, vec2(0.5), texSize - vec2(0.5));\n"
"  return texture2D(tex0, p / texSize).rgb;\n"
"}\n"
"vec2 unpackF2(float v){\n"
"  float c = v * 16.0;\n"
"  float a = floor(c); c -= a;\n"
"  c *= 16.0;\n"
"  float b = floor(c);\n"
"  return vec2(a, b) / 12.0;\n"
"}\n"
"float adjustMid(float x, float mp){\n"
"  float a = (mp > 0.0) ? clamp(x / mp, 0.0, 1.0) : 1.0;\n"
"  float d = 1.0 - mp;\n"
"  float b = (abs(d) > 1.0e-6) ? clamp((x - mp) / d, 0.0, 1.0) : 1.0;\n"
"  return 0.5 * (a + b);\n"
"}\n"
"vec3 blendC(vec3 a, vec3 b, float t, float mp, float bs){\n"
"  float contrast = clamp(abs(a.g - b.g) / 0.25, 0.0, 1.0);\n"
"  float sh = bs * (0.375 * contrast);\n"
"  float nt = adjustMid(t, mp);\n"
"  nt = clamp((nt - sh) / max(1.0 - 2.0 * sh, EPS), 0.0, 1.0);\n"
"  return mix(a, b, nt);\n"
"}\n"
"void main(){\n"
"  vec3 p0 = S(vec2(0.0, 0.0));\n"
"  vec3 p1 = S(vec2(1.0, 0.0));\n"
"  vec3 p2 = S(vec2(0.0, 1.0));\n"
"  vec3 p3 = S(vec2(1.0, 1.0));\n"
"  vec2 fuv = (floor(vScreen) + vec2(0.0, rowOffset) + 0.5) / texSize;\n"
"  vec3 fp = texture2D(flagsTex, fuv).xyz;\n"
"  vec2 ea = unpackF2(fp.y + 0.001953125);\n"
"  vec2 eb = unpackF2(fp.z + 0.001953125);\n"
"  vec4 ew = clamp(vec4(ea, eb), vec4(EPS), vec4(1.0 - EPS));\n"
"  float cur = fp.x + 0.125;\n"
"  cur *= 2.0; float fb0 = floor(cur); cur -= fb0;\n"
"  cur *= 2.0; float fb1 = floor(cur);\n"
"  bool triangle = fb0 > 0.5;\n"
"  bool flip = fb1 > 0.5;\n"
"  vec2 px = fract(vScreen);\n"
"  if(flip){\n"
"    vec3 tmp = p0; p0 = p1; p1 = tmp;\n"
"    tmp = p2; p2 = p3; p3 = tmp;\n"
"    px.x = 1.0 - px.x;\n"
"  }\n"
"  bool firstTri = triangle && ((px.x + px.y) <= 1.0);\n"
"  bool secondTri = triangle && !firstTri;\n"
"  if(secondTri){\n"
"    px = vec2(1.0 - px.y, 1.0 - px.x);\n"
"    vec3 a = p0; vec3 b = p1; vec3 c = p2; vec3 d = p3;\n"
"    p0 = d; p1 = b; p2 = c; p3 = a;\n"
"    ew = vec4(1.0) - ew.yxwz;\n"
"  }\n"
"  vec2 mid;\n"
"  vec3 q0, q1, q2, q3;\n"
"  float bs2 = 1.0;\n"
"  if(triangle){\n"
"    float cs = px.x + px.y;\n"
"    float den = ew.w * px.x + ew.x * px.y;\n"
"    mid.x = (abs(den) > EPS) ? (ew.x * ew.w * cs / den) : 0.5;\n"
"    mid.y = 0.5 + 0.5 * clamp(-ew.x + ew.y - ew.z + ew.w, -1.0, 1.0);\n"
"    px = vec2(cs, (cs > EPS) ? (px.y / cs) : 0.0);\n"
"    bs2 = 0.0;\n"
"    q0 = p0; q1 = p1; q2 = p0; q3 = p2;\n"
"  } else {\n"
"    mid.x = mix(ew.x, ew.z, px.y);\n"
"    mid.y = mix(ew.w, ew.y, px.x);\n"
"    q0 = p0; q1 = p1; q2 = p2; q3 = p3;\n"
"  }\n"
"  vec3 o1 = blendC(q0, q1, px.x, mid.x, 1.0);\n"
"  vec3 o2 = blendC(q2, q3, px.x, mid.y, 1.0);\n"
"  vec3 fin = blendC(o1, o2, px.y, mid.x, bs2);\n"
"  gl_FragColor = vec4(fin, 1.0);\n"
"}\n";

/* 单趟过滤器：无 / 平滑 / 锐利 / LCD / CRT。
   对齐 Lemuroid 的四档（Smooth、Sharp、LCD、CRT），采样全部用 NEAREST 纹素自行插值，
   保证不同 GPU 上结果一致。 */
static const char* FS_FX =
"#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
"precision highp float;\n"
"#else\n"
"precision mediump float;\n"
"#endif\n"
"uniform sampler2D tex0;\n"
"uniform vec2 texSize;\n"
"uniform float rowOffset;\n"
"uniform int uFx;\n"
"uniform vec2 uRectOrigin;\n"
"uniform vec2 uRectSize;\n"
"varying vec2 vScreen;\n"
"vec3 texelAt(vec2 p){\n"
"  vec2 q = floor(p) + vec2(0.0, rowOffset) + 0.5;\n"
"  q = clamp(q, vec2(0.5), texSize - vec2(0.5));\n"
"  return texture2D(tex0, q / texSize).rgb;\n"
"}\n"
"vec3 bilinearAt(float sharp, vec2 off){\n"
"  vec2 p = vScreen + off;\n"
"  vec2 fl = floor(p);\n"
"  vec2 f = p - fl;\n"
"  if(sharp > 0.0) f = clamp((f - 0.5) * sharp + 0.5, 0.0, 1.0);\n"
"  vec3 c00 = texelAt(fl);\n"
"  vec3 c10 = texelAt(fl + vec2(1.0, 0.0));\n"
"  vec3 c01 = texelAt(fl + vec2(0.0, 1.0));\n"
"  vec3 c11 = texelAt(fl + vec2(1.0, 1.0));\n"
"  return mix(mix(c00, c10, f.x), mix(c01, c11, f.x), f.y);\n"
"}\n"
"vec3 bilinear(float sharp){ return bilinearAt(sharp, vec2(0.0)); }\n"
"void main(){\n"
"  vec2 lp = gl_FragCoord.xy - uRectOrigin;\n"
"  vec3 c;\n"
"  if(uFx == 0){\n"
"    c = texelAt(vScreen);\n"
"  } else if(uFx == 1){\n"
"    c = bilinear(0.0);\n"
"  } else if(uFx == 2){\n"
"    c = bilinear(2.2);\n"
"  } else if(uFx == 3){\n"
"    /* LCD：先做锐利采样，再叠 2x2 像素格网 + 竖向微纹 */\n"
"    c = bilinear(2.2);\n"
"    float gx = fract(lp.x * 0.5);\n"
"    float gy = fract(lp.y * 0.5);\n"
"    float grid = 1.0;\n"
"    if(gx < 0.18) grid *= 0.58;\n"
"    if(gy < 0.18) grid *= 0.70;\n"
"    float stripe = 0.95 + 0.05 * cos(lp.x * 2.0943951);\n"
"    c *= grid * stripe;\n"
"  } else {\n"
"    /* CRT：锐利采样 + 每两行一条扫描线 + 暗角 + 轻微色散 */\n"
"    c.r = bilinearAt(1.6, vec2( 0.35, 0.0)).r;\n"
"    c.g = bilinearAt(1.6, vec2( 0.0,  0.0)).g;\n"
"    c.b = bilinearAt(1.6, vec2(-0.35, 0.0)).b;\n"
"    float scan = 0.78 + 0.22 * cos(lp.y * 3.14159265);\n"
"    vec2 uv = lp / max(uRectSize, vec2(1.0));\n"
"    float d = length(uv - vec2(0.5, 0.5));\n"
"    float vig = clamp(1.0 - 1.1 * d * d, 0.0, 1.0);\n"
"    c *= scan * (0.4 + 0.6 * vig);\n"
"  }\n"
"  gl_FragColor = vec4(c, 1.0);\n"
"}\n";

/* ------------------------------------------------------------------ helpers */

static GLuint compile(GLenum type, const char* src, const char* tag)
{
	GLuint s = glCreateShader(type);
	glShaderSource(s, 1, &src, NULL);
	glCompileShader(s);
	GLint ok = 0;
	glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
	if (!ok) {
		char log[1024];
		glGetShaderInfoLog(s, sizeof(log), NULL, log);
		LOGW("V133 shader %s 编译失败: %s", tag, log);
		glDeleteShader(s);
		return 0;
	}
	return s;
}

static GLuint link_prog(const char* fs, const char* tag)
{
	GLuint vs = compile(GL_VERTEX_SHADER, VS_SRC, tag);
	GLuint f = compile(GL_FRAGMENT_SHADER, fs, tag);
	if (!vs || !f)
		return 0;
	GLuint p = glCreateProgram();
	glAttachShader(p, vs);
	glAttachShader(p, f);
	glBindAttribLocation(p, 0, "aPos");
	glLinkProgram(p);
	GLint ok = 0;
	glGetProgramiv(p, GL_LINK_STATUS, &ok);
	if (!ok) {
		char log[1024];
		glGetProgramInfoLog(p, sizeof(log), NULL, log);
		LOGW("V133 program %s 链接失败: %s", tag, log);
		glDeleteProgram(p);
		glDeleteShader(vs);
		glDeleteShader(f);
		return 0;
	}
	glDeleteShader(vs);
	glDeleteShader(f);
	return p;
}

static GLuint make_tex(int w, int h)
{
	GLuint t = 0;
	glGenTextures(1, &t);
	glBindTexture(GL_TEXTURE_2D, t);
	glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
	return t;
}

/* ------------------------------------------------------------------ public */

int glr_init(void)
{
	/* EGL 上下文可能被系统回收后重建（切后台、旋转、内存紧张），
	   旧的 program/texture 编号会全部失效，这里无条件重建一次。 */
	if (inited)
		glr_shutdown();

	prog0 = link_prog(FS_PASS0, "cut2_pass0");
	prog1 = link_prog(FS_PASS1, "cut2_pass1");
	progFx = link_prog(FS_FX, "filter_fx");
	if (!prog0 || !prog1 || !progFx) {
		inited = 0;
		shaderOk = 0;
		return 0;
	}

	texSrc = make_tex(SRC_W, SRC_H);
	texFlags = make_tex(SRC_W, SRC_H);

	glGenFramebuffers(1, &fbo);
	glBindFramebuffer(GL_FRAMEBUFFER, fbo);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texFlags, 0);
	GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	if (st != GL_FRAMEBUFFER_COMPLETE) {
		LOGW("V133 FBO 不完整: 0x%x", (unsigned)st);
		inited = 0;
		shaderOk = 0;
		return 0;
	}

	static const GLfloat verts[8] = { -1.0f, -1.0f, 1.0f, -1.0f, -1.0f, 1.0f, 1.0f, 1.0f };
	glGenBuffers(1, &vbo);
	glBindBuffer(GL_ARRAY_BUFFER, vbo);
	glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STATIC_DRAW);
	glBindBuffer(GL_ARRAY_BUFFER, 0);

	inited = 1;
	shaderOk = 1;
	LOGI("V133 GL 渲染器就绪（CUT2）");
	return 1;
}

void glr_shutdown(void)
{
	if (prog0) glDeleteProgram(prog0);
	if (prog1) glDeleteProgram(prog1);
	if (progFx) glDeleteProgram(progFx);
	if (texSrc) glDeleteTextures(1, &texSrc);
	if (texFlags) glDeleteTextures(1, &texFlags);
	if (fbo) glDeleteFramebuffers(1, &fbo);
	if (vbo) glDeleteBuffers(1, &vbo);
	prog0 = prog1 = progFx = 0;
	texSrc = texFlags = fbo = vbo = 0;
	inited = 0;
	shaderOk = 0;
}

void glr_set_filter(int index)
{
	s_filter = (index < 0 || index > 5) ? 5 : index;
}

void glr_set_layout(int sw, int sh, int x0, int y0, int w0, int h0,
                    int x1, int y1, int w1, int h1)
{
	surfW = sw; surfH = sh;
	rx0 = x0; ry0 = y0; rw0 = w0; rh0 = h0;
	rx1 = x1; ry1 = y1; rw1 = w1; rh1 = h1;
}

static void upload_source(void)
{
	const u16* src = (const u16*)video.srcBuffer;
	if (!src)
		return;
	for (int i = 0; i < SRC_W * SRC_H; i++) {
		const u16 c = src[i];
		rgbaBuf[i] = 0xFF000000u
			| (unsigned int)((c & 0x001Fu) << 3)
			| (unsigned int)((c & 0x03E0u) << 6)
			| (unsigned int)((c & 0x7C00u) << 9);
	}
	glBindTexture(GL_TEXTURE_2D, texSrc);
	glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, SRC_W, SRC_H, GL_RGBA, GL_UNSIGNED_BYTE, rgbaBuf);
}

static void bind_quad(GLuint prog)
{
	glBindBuffer(GL_ARRAY_BUFFER, vbo);
	glEnableVertexAttribArray(0);
	glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, 0);
	glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
	glDisableVertexAttribArray(0);
}

static void draw_fx(int x, int y, int w, int h, float rowOffset)
{
	if (w <= 0 || h <= 0)
		return;
	const int vpY = surfH - (y + h);
	glViewport(x, vpY, w, h);
	glUseProgram(progFx);
	glActiveTexture(GL_TEXTURE0);
	glBindTexture(GL_TEXTURE_2D, texSrc);
	glUniform1i(glGetUniformLocation(progFx, "tex0"), 0);
	glUniform2f(glGetUniformLocation(progFx, "texSize"), (float)SRC_W, (float)SRC_H);
	glUniform2f(glGetUniformLocation(progFx, "quadSize"), (float)SRC_W, (float)SCREEN_H);
	glUniform1f(glGetUniformLocation(progFx, "flipY"), -1.0f);
	glUniform1f(glGetUniformLocation(progFx, "rowOffset"), rowOffset);
	glUniform1i(glGetUniformLocation(progFx, "uFx"), s_filter);
	glUniform2f(glGetUniformLocation(progFx, "uRectOrigin"), (float)x, (float)vpY);
	glUniform2f(glGetUniformLocation(progFx, "uRectSize"), (float)w, (float)h);
	bind_quad(progFx);
}

static void draw_screen(int x, int y, int w, int h, float rowOffset)
{
	if (w <= 0 || h <= 0)
		return;
	/* GL 视口原点在左下，Java 侧 rect 是左上原点 */
	glViewport(x, surfH - (y + h), w, h);
	glUseProgram(prog1);
	glActiveTexture(GL_TEXTURE0);
	glBindTexture(GL_TEXTURE_2D, texSrc);
	glUniform1i(glGetUniformLocation(prog1, "tex0"), 0);
	glActiveTexture(GL_TEXTURE1);
	glBindTexture(GL_TEXTURE_2D, texFlags);
	glUniform1i(glGetUniformLocation(prog1, "flagsTex"), 1);
	glUniform2f(glGetUniformLocation(prog1, "texSize"), (float)SRC_W, (float)SRC_H);
	glUniform2f(glGetUniformLocation(prog1, "quadSize"), (float)SRC_W, (float)SCREEN_H);
	glUniform1f(glGetUniformLocation(prog1, "flipY"), -1.0f);
	glUniform1f(glGetUniformLocation(prog1, "rowOffset"), rowOffset);
	bind_quad(prog1);
}

int glr_draw(void)
{
	if (!inited || !shaderOk)
		return 0;

	glDisable(GL_BLEND);
	glDisable(GL_DEPTH_TEST);
	glDisable(GL_SCISSOR_TEST);

	/* 与 JNI(draw) 相同的三缓冲轮转 */
	if (currDisplayBuffer < 0 || currDisplayBuffer > 2)
		currDisplayBuffer = 0;
	const int todo = newestDisplayBuffer;
	if (todo >= 0 && todo <= 2 && todo != currDisplayBuffer) {
		currDisplayBuffer = todo;
		video.srcBuffer = (u8*)displayBuffers[currDisplayBuffer];
	}

	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	glViewport(0, 0, surfW > 0 ? surfW : 1, surfH > 0 ? surfH : 1);
	glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
	glClear(GL_COLOR_BUFFER_BIT);

	if (!video.srcBuffer)
		return 0;

	upload_source();

	/* 非 CUT2 的滤镜只要一趟，省掉 pass 0 和那张 FBO */
	if (s_filter != 5) {
		draw_fx(rx0, ry0, rw0, rh0, 0.0f);
		draw_fx(rx1, ry1, rw1, rh1, (float)SCREEN_H);
		return 1;
	}

	/* pass 0 -> FBO */
	glBindFramebuffer(GL_FRAMEBUFFER, fbo);
	glViewport(0, 0, SRC_W, SRC_H);
	glUseProgram(prog0);
	glActiveTexture(GL_TEXTURE0);
	glBindTexture(GL_TEXTURE_2D, texSrc);
	glUniform1i(glGetUniformLocation(prog0, "tex0"), 0);
	glUniform2f(glGetUniformLocation(prog0, "texSize"), (float)SRC_W, (float)SRC_H);
	glUniform2f(glGetUniformLocation(prog0, "quadSize"), (float)SRC_W, (float)SRC_H);
	glUniform1f(glGetUniformLocation(prog0, "flipY"), 1.0f);
	bind_quad(prog0);

	/* pass 1 -> 窗口，两次 */
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	draw_screen(rx0, ry0, rw0, rh0, 0.0f);
	draw_screen(rx1, ry1, rw1, rh1, (float)SCREEN_H);

	return 1;
}
