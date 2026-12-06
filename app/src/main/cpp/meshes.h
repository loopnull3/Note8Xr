#pragma once

#include "gl_util.h"

namespace n8 {

// Mesh ids shared with Kotlin (dev.note8vr.render.MeshId).
enum MeshId : int {
  kMeshCube = 0,      // unit cube centered at origin (-0.5..0.5)
  kMeshQuad = 1,      // XY quad (-0.5..0.5), normal +Z, uv (0,0) bottom-left
  kMeshSphere = 2,    // radius 1
  kMeshCylinder = 3,  // radius 1, from y=0 to y=1, uv.y along the axis
  kMeshRing = 4,      // XY annulus, inner radius 0.72, outer radius 1
  kMeshCount = 5,
};

struct Mesh {
  GLuint vao = 0;
  GLuint vbo = 0;
  GLuint ibo = 0;
  GLsizei index_count = 0;
};

class MeshLibrary {
 public:
  void Create();
  void Release();
  void Draw(int id) const;

 private:
  Mesh meshes_[kMeshCount];
};

}  // namespace n8
