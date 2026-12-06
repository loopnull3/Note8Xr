// JNI entry points for dev.note8vr.render.NativeBridge.
#include <jni.h>

#include "gl_util.h"
#include "scene_renderer.h"
#include "vr_app.h"
#include "yuv.h"

namespace {
JavaVM* g_vm = nullptr;

inline n8::VrApp* App(jlong ptr) { return reinterpret_cast<n8::VrApp*>(ptr); }
}  // namespace

#define JNI_METHOD(ret, name) \
  extern "C" JNIEXPORT ret JNICALL Java_dev_note8vr_render_NativeBridge_##name

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
  g_vm = vm;
  return JNI_VERSION_1_6;
}

JNI_METHOD(jlong, nativeCreate)(JNIEnv* env, jobject /*thiz*/, jobject context) {
  return reinterpret_cast<jlong>(new n8::VrApp(g_vm, context));
}

JNI_METHOD(void, nativeDestroy)(JNIEnv*, jobject, jlong app) { delete App(app); }

JNI_METHOD(void, nativeOnSurfaceCreated)(JNIEnv*, jobject, jlong app) { App(app)->OnSurfaceCreated(); }

JNI_METHOD(void, nativeOnSurfaceChanged)(JNIEnv*, jobject, jlong app, jint width, jint height) {
  App(app)->OnSurfaceChanged(width, height);
}

JNI_METHOD(void, nativeOnPause)(JNIEnv*, jobject, jlong app) { App(app)->OnPause(); }

JNI_METHOD(void, nativeOnResume)(JNIEnv*, jobject, jlong app) { App(app)->OnResume(); }

JNI_METHOD(void, nativeSwitchViewer)(JNIEnv*, jobject, jlong app) { App(app)->SwitchViewer(); }

JNI_METHOD(void, nativeRecenter)(JNIEnv*, jobject, jlong app) { App(app)->Recenter(); }

JNI_METHOD(void, nativeSetRenderOptions)
(JNIEnv*, jobject, jlong app, jfloat render_scale, jint msaa, jlong prediction_ns) {
  App(app)->SetRenderOptions(render_scale, msaa, prediction_ns);
}

JNI_METHOD(jlong, nativeBeginFrame)(JNIEnv* env, jobject, jlong app, jfloatArray out_pose) {
  float pose[7];
  int64_t timestamp = 0;
  if (!App(app)->BeginFrame(pose, &timestamp)) return 0;
  env->SetFloatArrayRegion(out_pose, 0, 7, pose);
  return static_cast<jlong>(timestamp);
}

JNI_METHOD(void, nativeDrawFrame)
(JNIEnv* env, jobject, jlong app, jfloatArray head_pose, jobject records, jint count, jfloatArray clear) {
  float pose[7];
  float clear_rgba[4];
  env->GetFloatArrayRegion(head_pose, 0, 7, pose);
  env->GetFloatArrayRegion(clear, 0, 4, clear_rgba);
  const float* data = records ? static_cast<const float*>(env->GetDirectBufferAddress(records)) : nullptr;
  if (data) {
    const jlong capacity = env->GetDirectBufferCapacity(records);
    const jlong max_count = capacity / n8::kRecordFloats;
    if (count > max_count) count = static_cast<jint>(max_count);
  } else {
    count = 0;
  }
  App(app)->DrawFrame(pose, data, count, clear_rgba);
}

JNI_METHOD(void, nativeGetInfo)(JNIEnv* env, jobject, jlong app, jfloatArray out) {
  float info[n8::kInfoCount];
  App(app)->GetInfo(info);
  const jsize n = env->GetArrayLength(out);
  env->SetFloatArrayRegion(out, 0, n < n8::kInfoCount ? n : n8::kInfoCount, info);
}

JNI_METHOD(jboolean, nativeYuvToRgba)
(JNIEnv* env, jobject, jobject y, jobject u, jobject v, jint y_row_stride, jint uv_row_stride,
 jint uv_pixel_stride, jint width, jint height, jint downscale, jobject out) {
  auto* yp = static_cast<const uint8_t*>(env->GetDirectBufferAddress(y));
  auto* up = static_cast<const uint8_t*>(env->GetDirectBufferAddress(u));
  auto* vp = static_cast<const uint8_t*>(env->GetDirectBufferAddress(v));
  auto* op = static_cast<uint8_t*>(env->GetDirectBufferAddress(out));
  if (!yp || !up || !vp || !op) return JNI_FALSE;
  const int shift = downscale >= 2 ? 1 : 0;
  const jlong needed = static_cast<jlong>(width >> shift) * (height >> shift) * 4;
  if (env->GetDirectBufferCapacity(out) < needed) return JNI_FALSE;
  n8::YuvToRgba(yp, up, vp, y_row_stride, uv_row_stride, uv_pixel_stride, width, height, shift, op);
  return JNI_TRUE;
}
