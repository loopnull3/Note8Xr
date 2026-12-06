#include "vr_app.h"

#include <time.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace n8 {
namespace {

constexpr float kZNear = 0.03f;
constexpr float kZFar = 300.f;

int64_t BootTimeNs() {
  timespec ts;
  clock_gettime(CLOCK_BOOTTIME, &ts);
  return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

}  // namespace

VrApp::VrApp(JavaVM* vm, jobject context) {
  Cardboard_initializeAndroid(vm, context);
  head_tracker_ = CardboardHeadTracker_create();
  for (int e = 0; e < 2; ++e) {
    const Mat4 id = Mat4::Identity();
    std::memcpy(eye_from_head_[e], id.m, sizeof(id.m));
    std::memcpy(projection_[e], id.m, sizeof(id.m));
    std::fill(fov_[e], fov_[e] + 4, 0.f);
  }
}

VrApp::~VrApp() {
  if (head_tracker_) CardboardHeadTracker_destroy(head_tracker_);
  if (lens_distortion_) CardboardLensDistortion_destroy(lens_distortion_);
  if (distortion_renderer_) CardboardDistortionRenderer_destroy(distortion_renderer_);
}

void VrApp::OnSurfaceCreated() {
  // A new EGL context: everything GL-side has to be recreated.
  distortion_renderer_ = nullptr;  // owned by the old (lost) context
  eye_texture_[0] = eye_texture_[1] = 0;
  eye_fbo_[0] = eye_fbo_[1] = 0;
  eye_depth_[0] = eye_depth_[1] = 0;
  targets_dirty_ = true;
  screen_params_changed_ = true;

  if (HasGlExtension("GL_EXT_multisampled_render_to_texture")) {
    fb_tex_ms_ = reinterpret_cast<PFNGLFRAMEBUFFERTEXTURE2DMULTISAMPLEEXTPROC>(
        eglGetProcAddress("glFramebufferTexture2DMultisampleEXT"));
    rb_storage_ms_ = reinterpret_cast<PFNGLRENDERBUFFERSTORAGEMULTISAMPLEEXTPROC>(
        eglGetProcAddress("glRenderbufferStorageMultisampleEXT"));
  }
  LOGI("GL: %s / %s / %s, MSAA-RTT=%d", glGetString(GL_VENDOR), glGetString(GL_RENDERER),
       glGetString(GL_VERSION), fb_tex_ms_ != nullptr);
  scene_.Create();
}

void VrApp::OnSurfaceChanged(int width, int height) {
  screen_width_ = width;
  screen_height_ = height;
  screen_params_changed_ = true;
  targets_dirty_ = true;
}

void VrApp::OnPause() {
  if (head_tracker_) CardboardHeadTracker_pause(head_tracker_);
}

void VrApp::OnResume() {
  if (head_tracker_) CardboardHeadTracker_resume(head_tracker_);
  // The viewer may have been changed by the QR scanner activity.
  screen_params_changed_ = true;
}

void VrApp::SwitchViewer() { CardboardQrCode_scanQrCodeAndSaveDeviceParams(); }

void VrApp::Recenter() { recenter_requested_ = true; }

void VrApp::SetRenderOptions(float render_scale, int msaa_samples, int64_t prediction_ns) {
  render_scale = std::clamp(render_scale, 0.4f, 1.2f);
  msaa_samples = msaa_samples >= 4 ? 4 : (msaa_samples >= 2 ? 2 : 0);
  if (std::fabs(render_scale - render_scale_) > 1e-3f || msaa_samples != msaa_samples_) {
    render_scale_ = render_scale;
    msaa_samples_ = msaa_samples;
    targets_dirty_ = true;
  }
  prediction_ns_ = std::clamp<int64_t>(prediction_ns, 0, 100'000'000);
}

bool VrApp::UpdateDeviceParams() {
  if (screen_width_ <= 0 || screen_height_ <= 0) return false;
  const int32_t count = CardboardQrCode_getDeviceParamsChangedCount();
  if (!screen_params_changed_ && count == last_params_count_ && lens_distortion_ && distortion_renderer_) {
    return true;
  }
  last_params_count_ = count;
  screen_params_changed_ = false;

  uint8_t* buffer = nullptr;
  int size = 0;
  CardboardQrCode_getSavedDeviceParams(&buffer, &size);
  bool owned = true;
  if (size <= 0 || buffer == nullptr) {
    if (buffer) CardboardQrCode_destroy(buffer);
    // No viewer scanned yet: fall back to the Cardboard v1 parameters.
    buffer = nullptr;
    size = 0;
    owned = false;
    CardboardQrCode_getCardboardV1DeviceParams(&buffer, &size);
    using_default_viewer_ = true;
  } else {
    using_default_viewer_ = false;
  }
  if (size <= 0 || buffer == nullptr) {
    LOGE("No Cardboard device params available");
    return false;
  }

  if (lens_distortion_) CardboardLensDistortion_destroy(lens_distortion_);
  lens_distortion_ = CardboardLensDistortion_create(buffer, size, screen_width_, screen_height_);
  if (owned) CardboardQrCode_destroy(buffer);
  if (!lens_distortion_) {
    LOGE("CardboardLensDistortion_create failed");
    return false;
  }

  CardboardMesh left_mesh;
  CardboardMesh right_mesh;
  CardboardLensDistortion_getDistortionMesh(lens_distortion_, kLeft, &left_mesh);
  CardboardLensDistortion_getDistortionMesh(lens_distortion_, kRight, &right_mesh);

  if (distortion_renderer_) CardboardDistortionRenderer_destroy(distortion_renderer_);
  const CardboardOpenGlEsDistortionRendererConfig config{kGlTexture2D};
  distortion_renderer_ = CardboardOpenGlEs2DistortionRenderer_create(&config);
  CardboardDistortionRenderer_setMesh(distortion_renderer_, &left_mesh, kLeft);
  CardboardDistortionRenderer_setMesh(distortion_renderer_, &right_mesh, kRight);

  for (int e = 0; e < 2; ++e) {
    const CardboardEye eye = e == 0 ? kLeft : kRight;
    CardboardLensDistortion_getEyeFromHeadMatrix(lens_distortion_, eye, eye_from_head_[e]);
    CardboardLensDistortion_getProjectionMatrix(lens_distortion_, eye, kZNear, kZFar, projection_[e]);
    CardboardLensDistortion_getFieldOfView(lens_distortion_, eye, fov_[e]);
  }
  LOGI("Viewer params updated (default=%d), screen %dx%d", using_default_viewer_, screen_width_,
       screen_height_);
  CheckGlErrors("UpdateDeviceParams");
  return true;
}

void VrApp::DestroyEyeTargets() {
  for (int e = 0; e < 2; ++e) {
    if (eye_fbo_[e]) glDeleteFramebuffers(1, &eye_fbo_[e]);
    if (eye_texture_[e]) glDeleteTextures(1, &eye_texture_[e]);
    if (eye_depth_[e]) glDeleteRenderbuffers(1, &eye_depth_[e]);
    eye_fbo_[e] = eye_texture_[e] = eye_depth_[e] = 0;
  }
}

bool VrApp::CreateEyeTargets() {
  DestroyEyeTargets();
  eye_width_ = std::max(64, static_cast<int>(screen_width_ * 0.5f * render_scale_));
  eye_height_ = std::max(64, static_cast<int>(screen_height_ * render_scale_));
  const bool use_msaa = msaa_samples_ > 1 && fb_tex_ms_ && rb_storage_ms_;
  msaa_active_ = use_msaa ? msaa_samples_ : 0;

  for (int e = 0; e < 2; ++e) {
    glGenTextures(1, &eye_texture_[e]);
    glBindTexture(GL_TEXTURE_2D, eye_texture_[e]);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, eye_width_, eye_height_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    glGenRenderbuffers(1, &eye_depth_[e]);
    glBindRenderbuffer(GL_RENDERBUFFER, eye_depth_[e]);
    if (use_msaa) {
      rb_storage_ms_(GL_RENDERBUFFER, msaa_samples_, GL_DEPTH_COMPONENT24, eye_width_, eye_height_);
    } else {
      glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, eye_width_, eye_height_);
    }

    glGenFramebuffers(1, &eye_fbo_[e]);
    glBindFramebuffer(GL_FRAMEBUFFER, eye_fbo_[e]);
    if (use_msaa) {
      fb_tex_ms_(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, eye_texture_[e], 0, msaa_samples_);
    } else {
      glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, eye_texture_[e], 0);
    }
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, eye_depth_[e]);
    const GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
      LOGE("Eye framebuffer incomplete: 0x%04x (msaa=%d)", status, msaa_active_);
      glBindFramebuffer(GL_FRAMEBUFFER, 0);
      if (use_msaa) {
        // Retry without MSAA.
        msaa_samples_ = 0;
        return CreateEyeTargets();
      }
      return false;
    }
  }
  glBindFramebuffer(GL_FRAMEBUFFER, 0);
  glBindTexture(GL_TEXTURE_2D, 0);
  LOGI("Eye targets %dx%d msaa=%d", eye_width_, eye_height_, msaa_active_);
  targets_dirty_ = false;
  return CheckGlErrors("CreateEyeTargets");
}

bool VrApp::BeginFrame(float* out_pose, int64_t* out_timestamp_ns) {
  if (!UpdateDeviceParams()) return false;
  if (recenter_requested_.exchange(false)) CardboardHeadTracker_recenter(head_tracker_);

  const int64_t t = BootTimeNs() + prediction_ns_.load();
  float position[3] = {0, 0, 0};
  float orientation[4] = {0, 0, 0, 1};
  CardboardHeadTracker_getPose(head_tracker_, t, kLandscapeLeft, position, orientation);

  // Cardboard returns the *view* transform (head_from_world = T(p) * R(q)).
  // Convert to world_from_head = R(q)^-1 * T(-p).
  const Quat view_q = Quat(orientation[0], orientation[1], orientation[2], orientation[3]).Normalized();
  const Quat head_q = view_q.Conjugate();
  const Vec3 head_p = head_q.Rotate(Vec3(-position[0], -position[1], -position[2]));
  out_pose[0] = head_p.x;
  out_pose[1] = head_p.y;
  out_pose[2] = head_p.z;
  out_pose[3] = head_q.x;
  out_pose[4] = head_q.y;
  out_pose[5] = head_q.z;
  out_pose[6] = head_q.w;
  if (out_timestamp_ns) *out_timestamp_ns = t;
  return true;
}

void VrApp::DrawFrame(const float* head_pose, const float* records, int count, const float* clear_rgba) {
  if (!lens_distortion_ || !distortion_renderer_) return;
  if (targets_dirty_ && !CreateEyeTargets()) return;

  const Vec3 head_p(head_pose[0], head_pose[1], head_pose[2]);
  const Quat head_q = Quat(head_pose[3], head_pose[4], head_pose[5], head_pose[6]).Normalized();
  const Mat4 world_from_head = Mat4::FromPose(head_p, head_q);
  const Mat4 head_from_world = world_from_head.RigidInverse();

  const GLenum discard_depth[] = {GL_DEPTH_ATTACHMENT};
  for (int e = 0; e < 2; ++e) {
    glBindFramebuffer(GL_FRAMEBUFFER, eye_fbo_[e]);
    glViewport(0, 0, eye_width_, eye_height_);
    glDisable(GL_SCISSOR_TEST);
    glDepthMask(GL_TRUE);
    glClearColor(clear_rgba[0], clear_rgba[1], clear_rgba[2], clear_rgba[3]);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);

    const Mat4 eye_from_head = Mat4::FromArray(eye_from_head_[e]);
    const Mat4 view = eye_from_head * head_from_world;
    const Vec3 eye_pos = view.RigidInverse().TransformPoint(Vec3(0, 0, 0));
    scene_.Draw(view, Mat4::FromArray(projection_[e]), eye_pos, records, count);
    glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, discard_depth);
  }

  glBindFramebuffer(GL_FRAMEBUFFER, 0);
  glViewport(0, 0, screen_width_, screen_height_);
  glDisable(GL_DEPTH_TEST);
  glClearColor(0, 0, 0, 1);
  glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

  CardboardEyeTextureDescription left{};
  left.texture = eye_texture_[0];
  left.left_u = 0.f;
  left.right_u = 1.f;
  left.top_v = 1.f;
  left.bottom_v = 0.f;
  CardboardEyeTextureDescription right = left;
  right.texture = eye_texture_[1];
  CardboardDistortionRenderer_renderEyeToDisplay(distortion_renderer_, /*target=*/0, 0, 0, screen_width_,
                                                 screen_height_, &left, &right);
  CheckGlErrors("DrawFrame");
}

void VrApp::GetInfo(float* out) const {
  out[kInfoEyeWidth] = static_cast<float>(eye_width_);
  out[kInfoEyeHeight] = static_cast<float>(eye_height_);
  out[kInfoMsaa] = static_cast<float>(msaa_active_);
  out[kInfoUsingDefaultViewer] = using_default_viewer_ ? 1.f : 0.f;
  for (int i = 0; i < 4; ++i) out[kInfoFovLeft + i] = fov_[0][i];
  out[kInfoGpuFrameMs] = 0.f;
}

}  // namespace n8
