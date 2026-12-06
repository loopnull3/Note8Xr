#include "scene_renderer.h"

#include <initializer_list>

namespace n8 {
namespace {

const char* kVertex = R"(#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec3 vNormal;
out vec3 vWorld;
out vec3 vLocal;
out vec2 vUv;
void main() {
  vNormal = mat3(uModel) * aNormal;
  vWorld = (uModel * vec4(aPos, 1.0)).xyz;
  vLocal = aPos;
  vUv = aUv;
  gl_Position = uMvp * vec4(aPos, 1.0);
}
)";

const char* kLitFragment = R"(#version 300 es
precision mediump float;
in vec3 vNormal;
in vec3 vWorld;
in vec3 vLocal;
in vec2 vUv;
uniform vec4 uColor;
uniform vec4 uParams;
uniform vec3 uEye;
out vec4 fragColor;
void main() {
  vec3 n = normalize(vNormal);
  vec3 l = normalize(vec3(0.35, 0.9, 0.25));
  float diffuse = max(dot(n, l), 0.0);
  vec3 v = normalize(uEye - vWorld);
  float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0);
  vec3 c = uColor.rgb * (0.38 + 0.62 * diffuse) + vec3(rim * 0.18);
  vec2 e = min(vUv, 1.0 - vUv);
  float edge = smoothstep(0.0, 0.07, min(e.x, e.y));
  c *= mix(1.0, mix(0.72, 1.0, edge), uParams.y);
  c = mix(c, uColor.rgb, uParams.x);
  fragColor = vec4(c, uColor.a);
}
)";

const char* kUnlitFragment = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform vec4 uColor;
uniform vec4 uParams;
out vec4 fragColor;
void main() {
  float t = clamp(vUv.y, 0.0, 1.0);
  fragColor = vec4(uColor.rgb, uColor.a * (1.0 - uParams.x * t));
}
)";

const char* kOesFragment = R"(#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
uniform samplerExternalOES uTex;
uniform vec2 uUv[4];
uniform vec4 uColor;
uniform vec4 uParams;
out vec4 fragColor;
void main() {
  vec2 uv = mix(mix(uUv[0], uUv[1], vUv.x), mix(uUv[2], uUv[3], vUv.x), vUv.y);
  vec4 c = texture(uTex, uv);
  float alpha = 1.0;
  if (uParams.x > 0.0) {
    vec2 p = (vUv - 0.5) * vec2(uParams.y, 1.0);
    vec2 h = vec2(uParams.y * 0.5, 0.5) - vec2(uParams.x);
    float d = length(max(abs(p) - h, 0.0)) - uParams.x;
    float w = max(fwidth(d), 1e-4);
    alpha = 1.0 - smoothstep(-w, w, d);
    float border = 1.0 - smoothstep(0.0, 2.5 * w + 0.004, abs(d + 0.006));
    c.rgb = mix(c.rgb, vec3(0.62, 0.78, 1.0), border * uParams.z);
  }
  fragColor = vec4(c.rgb * uColor.rgb, alpha * uColor.a);
}
)";

const char* kGridFragment = R"(#version 300 es
precision highp float;
in vec3 vWorld;
uniform vec4 uColor;
uniform vec4 uParams;
uniform vec3 uEye;
out vec4 fragColor;
void main() {
  vec2 coord = vWorld.xz;
  vec2 fw = max(fwidth(coord), vec2(1e-4));
  vec2 g = abs(fract(coord - 0.5) - 0.5) / fw;
  float minor = 1.0 - min(min(g.x, g.y), 1.0);
  vec2 coord10 = coord * 0.2;
  vec2 g10 = abs(fract(coord10 - 0.5) - 0.5) / max(fwidth(coord10), vec2(1e-4));
  float major = 1.0 - min(min(g10.x, g10.y), 1.0);
  float dist = length(coord - uEye.xz);
  float fade = clamp(1.0 - dist / max(uParams.z, 1.0), 0.0, 1.0);
  vec3 base = vec3(0.11, 0.12, 0.15);
  vec3 col = mix(base, uColor.rgb, max(minor * 0.45, major) * fade);
  // soft glow around the user's feet
  col += vec3(0.05, 0.07, 0.1) * exp(-dist * dist * 0.5);
  fragColor = vec4(col, 1.0);
}
)";

const char* kSkyFragment = R"(#version 300 es
precision highp float;
in vec3 vLocal;
uniform vec4 uColor;
uniform vec4 uParams;
out vec4 fragColor;
void main() {
  vec3 d = normalize(vLocal);
  vec3 zenith = vec3(0.14, 0.30, 0.62);
  vec3 horizon = vec3(0.72, 0.80, 0.90);
  vec3 ground = vec3(0.16, 0.17, 0.20);
  vec3 c = d.y >= 0.0 ? mix(horizon, zenith, pow(d.y, 0.55)) : mix(horizon, ground, pow(-d.y, 0.35));
  vec3 sd = normalize(uParams.xyz + vec3(0.0, 1e-4, 0.0));
  float s = max(dot(d, sd), 0.0);
  c += vec3(1.0, 0.92, 0.75) * (pow(s, 800.0) * 5.0 + pow(s, 16.0) * 0.2);
  fragColor = vec4(c * uColor.rgb, 1.0);
}
)";

}  // namespace

bool SceneRenderer::Build(Program* p, const char* vs, const char* fs, const char* name) {
  p->id = BuildProgram(vs, fs, name);
  if (!p->id) return false;
  p->mvp = glGetUniformLocation(p->id, "uMvp");
  p->model = glGetUniformLocation(p->id, "uModel");
  p->color = glGetUniformLocation(p->id, "uColor");
  p->params = glGetUniformLocation(p->id, "uParams");
  p->eye = glGetUniformLocation(p->id, "uEye");
  p->uv = glGetUniformLocation(p->id, "uUv");
  p->tex = glGetUniformLocation(p->id, "uTex");
  return true;
}

bool SceneRenderer::Create() {
  meshes_.Create();
  bool ok = Build(&lit_, kVertex, kLitFragment, "lit");
  ok &= Build(&unlit_, kVertex, kUnlitFragment, "unlit");
  ok &= Build(&oes_, kVertex, kOesFragment, "oes");
  ok &= Build(&grid_, kVertex, kGridFragment, "grid");
  ok &= Build(&sky_, kVertex, kSkyFragment, "sky");
  created_ = true;
  CheckGlErrors("SceneRenderer::Create");
  return ok;
}

void SceneRenderer::Release() {
  if (!created_) return;
  meshes_.Release();
  for (Program* p : {&lit_, &unlit_, &oes_, &grid_, &sky_}) {
    if (p->id) glDeleteProgram(p->id);
    *p = Program{};
  }
  created_ = false;
}

void SceneRenderer::Draw(const Mat4& view, const Mat4& proj, const Vec3& eye_pos, const float* records,
                         int count) {
  if (!created_ || !records) return;
  const Mat4 view_proj = proj * view;

  // Track state to avoid redundant GL calls.
  int depth_test = -1, depth_write = -1, blend = -1, cull = -1, additive = -1;
  GLuint current_program = 0;

  for (int i = 0; i < count; ++i) {
    const float* r = records + static_cast<size_t>(i) * kRecordFloats;
    const int kind = static_cast<int>(r[0]);
    const int mesh = static_cast<int>(r[1]);
    const GLuint texture = static_cast<GLuint>(r[2]);
    const int flags = static_cast<int>(r[3]);

    const Program* p = nullptr;
    switch (kind) {
      case kKindLit: p = &lit_; break;
      case kKindUnlit: p = &unlit_; break;
      case kKindOes: p = &oes_; break;
      case kKindGrid: p = &grid_; break;
      case kKindSky: p = &sky_; break;
      default: continue;
    }
    if (!p->id) continue;
    if (kind == kKindOes && texture == 0) continue;

    const int want_depth_test = (flags & kFlagNoDepthTest) ? 0 : 1;
    if (want_depth_test != depth_test) {
      depth_test = want_depth_test;
      if (depth_test) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
    }
    const int want_depth_write = (flags & kFlagNoDepthWrite) ? 0 : 1;
    if (want_depth_write != depth_write) {
      depth_write = want_depth_write;
      glDepthMask(depth_write ? GL_TRUE : GL_FALSE);
    }
    const int want_blend = (flags & (kFlagBlend | kFlagAdditive)) ? 1 : 0;
    if (want_blend != blend) {
      blend = want_blend;
      if (blend) glEnable(GL_BLEND); else glDisable(GL_BLEND);
    }
    const int want_additive = (flags & kFlagAdditive) ? 1 : 0;
    if (blend && want_additive != additive) {
      additive = want_additive;
      if (additive) {
        glBlendFunc(GL_SRC_ALPHA, GL_ONE);
      } else {
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
      }
    }
    const int want_cull = (flags & kFlagCullBack) ? 1 : 0;
    if (want_cull != cull) {
      cull = want_cull;
      if (cull) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
    }

    if (p->id != current_program) {
      current_program = p->id;
      glUseProgram(current_program);
    }

    const Mat4 model = Mat4::FromArray(r + 8);
    const Mat4 mvp = view_proj * model;
    glUniformMatrix4fv(p->mvp, 1, GL_FALSE, mvp.m);
    if (p->model >= 0) glUniformMatrix4fv(p->model, 1, GL_FALSE, model.m);
    if (p->color >= 0) glUniform4fv(p->color, 1, r + 4);
    if (p->params >= 0) glUniform4fv(p->params, 1, r + 32);
    if (p->eye >= 0) glUniform3f(p->eye, eye_pos.x, eye_pos.y, eye_pos.z);
    if (kind == kKindOes) {
      glUniform2fv(p->uv, 4, r + 24);
      glActiveTexture(GL_TEXTURE0);
      glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture);
      glUniform1i(p->tex, 0);
    }
    meshes_.Draw(mesh);
  }

  glBindVertexArray(0);
  glDepthMask(GL_TRUE);
  glDisable(GL_BLEND);
  glDisable(GL_CULL_FACE);
}

}  // namespace n8
