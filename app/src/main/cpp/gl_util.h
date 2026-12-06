#pragma once

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <android/log.h>

#define N8_LOG_TAG "note8vr"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, N8_LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, N8_LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, N8_LOG_TAG, __VA_ARGS__)

namespace n8 {

// Compiles and links a program. Returns 0 on failure (errors are logged).
GLuint BuildProgram(const char* vertex_src, const char* fragment_src, const char* debug_name);

// Logs and clears any pending GL errors; returns true when there were none.
bool CheckGlErrors(const char* where);

bool HasGlExtension(const char* name);

}  // namespace n8
