// Owns the Cardboard SDK objects (head tracker, lens distortion, distortion
// renderer) and the per-eye render targets. All methods except the
// constructor/destructor, Pause/Resume, SwitchViewer and Recenter must be
// called on the GL thread.
#pragma once

#include <jni.h>

#include <atomic>
#include <cstdint>

#include "cardboard.h"
#include "scene_renderer.h"
#include "vr_math.h"

namespace n8 {

// Layout of the stats array returned by VrApp::GetInfo (mirrored in Kotlin).
enum InfoIndex : int {
  kInfoEyeWidth = 0,
  kInfoEyeHeight = 1,
  kInfoMsaa = 2,
  kInfoUsingDefaultViewer = 3,
  kInfoFovLeft = 4,  // left eye fov: left, right, bottom, top (radians)
  kInfoGpuFrameMs = 8,
  kInfoCount = 9,
};

class VrApp {
 public:
  VrApp(JavaVM* vm, jobject context);
  ~VrApp();

  void OnSurfaceCreated();
  void OnSurfaceChanged(int width, int height);
  void OnPause();
  void OnResume();
  void SwitchViewer();
  void Recenter();
  void SetRenderOptions(float render_scale, int msaa_samples, int64_t prediction_ns);

  // Returns the predicted world_from_head pose as [px py pz qx qy qz qw] and
  // the monotonic (boot time) timestamp the prediction was made for.
  // Returns false if the viewer is not ready yet.
  bool BeginFrame(float* out_pose, int64_t* out_timestamp_ns);

  // Renders both eyes with the draw list and distorts them to the display.
  // `head_pose` is world_from_head [px py pz qx qy qz qw].
  void DrawFrame(const float* head_pose, const float* records, int count, const float* clear_rgba);

  void GetInfo(float* out) const;

 private:
  bool UpdateDeviceParams();
  void DestroyEyeTargets();
  bool CreateEyeTargets();

  CardboardHeadTracker* head_tracker_ = nullptr;
  CardboardLensDistortion* lens_distortion_ = nullptr;
  CardboardDistortionRenderer* distortion_renderer_ = nullptr;

  SceneRenderer scene_;

  int screen_width_ = 0;
  int screen_height_ = 0;
  bool screen_params_changed_ = false;
  int32_t last_params_count_ = -1;
  bool using_default_viewer_ = false;

  float eye_from_head_[2][16];
  float projection_[2][16];
  float fov_[2][4];

  GLuint eye_texture_[2] = {0, 0};
  GLuint eye_fbo_[2] = {0, 0};
  GLuint eye_depth_[2] = {0, 0};
  int eye_width_ = 0;
  int eye_height_ = 0;
  int msaa_active_ = 0;
  bool targets_dirty_ = true;

  float render_scale_ = 0.85f;
  int msaa_samples_ = 4;
  std::atomic<int64_t> prediction_ns_{50'000'000};
  std::atomic<bool> recenter_requested_{false};

  PFNGLFRAMEBUFFERTEXTURE2DMULTISAMPLEEXTPROC fb_tex_ms_ = nullptr;
  PFNGLRENDERBUFFERSTORAGEMULTISAMPLEEXTPROC rb_storage_ms_ = nullptr;
};

}  // namespace n8
