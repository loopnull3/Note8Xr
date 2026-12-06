// Executes the per-frame draw list produced on the Kotlin side.
//
// Record layout (kRecordFloats floats per draw, mirrored in
// dev.note8vr.render.DrawList):
//   [0] kind      (DrawKind)
//   [1] mesh      (MeshId)
//   [2] texture   (GL texture name, external OES for kKindOes)
//   [3] flags     (DrawFlags bitmask)
//   [4..7]   color rgba
//   [8..23]  model matrix, column-major
//   [24..31] uv corners for the quad (BL, BR, TL, TR), kKindOes only
//   [32..35] params (meaning depends on kind)
#pragma once

#include "gl_util.h"
#include "meshes.h"
#include "vr_math.h"

namespace n8 {

constexpr int kRecordFloats = 36;

enum DrawKind : int {
  kKindLit = 1,    // directional light + rim. params.x = emissive mix, params.y = edge darkening
  kKindUnlit = 2,  // flat color. params.x = alpha fade along uv.y
  kKindOes = 3,    // external texture quad. params: x corner radius (height units), y aspect, z border glow
  kKindGrid = 4,   // procedural floor grid. params.z = fade distance
  kKindSky = 5,    // procedural sky. params.xyz = sun direction
};

enum DrawFlags : int {
  kFlagNoDepthTest = 1,
  kFlagNoDepthWrite = 2,
  kFlagBlend = 4,
  kFlagCullBack = 8,
  kFlagAdditive = 16,
};

class SceneRenderer {
 public:
  bool Create();
  void Release();
  // Draws the records with the given eye view/projection. `eye_pos` is the
  // eye position in world space (for lighting and the floor grid fade).
  void Draw(const Mat4& view, const Mat4& proj, const Vec3& eye_pos, const float* records, int count);

 private:
  struct Program {
    GLuint id = 0;
    GLint mvp = -1, model = -1, color = -1, params = -1, eye = -1, uv = -1, tex = -1;
  };
  bool Build(Program* p, const char* vs, const char* fs, const char* name);

  MeshLibrary meshes_;
  Program lit_, unlit_, oes_, grid_, sky_;
  bool created_ = false;
};

}  // namespace n8
