/* compat_prelude.h — 现代化编译兼容前置头文件
 *
 * 2016 年的 DeSmuME 代码在 GCC 4.9 下依赖隐式声明（如 strncpy/memcpy/malloc），
 * clang 对 C++ 里的隐式函数声明是硬错误。这里统一定义 -include 前置头，
 * 把当年靠 <stdio.h> 间接带进来的 C 头全部显式引入，避免逐文件打补丁。
 */
#ifndef DS4DROID_COMPAT_PRELUDE_H
#define DS4DROID_COMPAT_PRELUDE_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <stdarg.h>
#include <math.h>
#include <ctype.h>
#include <errno.h>
#include <limits.h>
#include <time.h>
#include <wchar.h>

#ifdef __cplusplus
#include <algorithm>
#include <string>
#include <cstring>
#include <cstdio>
#include <cstdlib>
#include <cmath>
#include <new>
#endif

#endif /* DS4DROID_COMPAT_PRELUDE_H */
