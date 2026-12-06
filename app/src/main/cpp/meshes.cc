#include "meshes.h"

#include <cmath>
#include <cstdint>
#include <vector>

namespace n8 {
namespace {

constexpr float kPi = 3.14159265358979f;

// Interleaved vertex: position(3) normal(3) uv(2).
struct Builder {
  std::vector<float> v;
  std::vector<uint16_t> i;

  uint16_t Vertex(float px, float py, float pz, float nx, float ny, float nz, float u, float t) {
    const uint16_t index = static_cast<uint16_t>(v.size() / 8);
    v.insert(v.end(), {px, py, pz, nx, ny, nz, u, t});
    return index;
  }
  void Tri(uint16_t a, uint16_t b, uint16_t c) { i.insert(i.end(), {a, b, c}); }
  void QuadIdx(uint16_t a, uint16_t b, uint16_t c, uint16_t d) {  // a b c d counter-clockwise
    Tri(a, b, c);
    Tri(a, c, d);
  }
};

Builder MakeCube() {
  Builder b;
  // For each face: normal, and the two in-plane axes (u, v).
  const float faces[6][9] = {
      {1, 0, 0, 0, 0, -1, 0, 1, 0},  {-1, 0, 0, 0, 0, 1, 0, 1, 0}, {0, 1, 0, 1, 0, 0, 0, 0, -1},
      {0, -1, 0, 1, 0, 0, 0, 0, 1},  {0, 0, 1, 1, 0, 0, 0, 1, 0},  {0, 0, -1, -1, 0, 0, 0, 1, 0},
  };
  for (const auto& f : faces) {
    const float nx = f[0], ny = f[1], nz = f[2];
    const float ux = f[3], uy = f[4], uz = f[5];
    const float vx = f[6], vy = f[7], vz = f[8];
    uint16_t idx[4];
    const float corners[4][2] = {{-0.5f, -0.5f}, {0.5f, -0.5f}, {0.5f, 0.5f}, {-0.5f, 0.5f}};
    for (int c = 0; c < 4; ++c) {
      const float s = corners[c][0], t = corners[c][1];
      idx[c] = b.Vertex(nx * 0.5f + ux * s + vx * t, ny * 0.5f + uy * s + vy * t,
                        nz * 0.5f + uz * s + vz * t, nx, ny, nz, s + 0.5f, t + 0.5f);
    }
    b.QuadIdx(idx[0], idx[1], idx[2], idx[3]);
  }
  return b;
}

Builder MakeQuad() {
  Builder b;
  uint16_t a = b.Vertex(-0.5f, -0.5f, 0, 0, 0, 1, 0, 0);
  uint16_t c = b.Vertex(0.5f, -0.5f, 0, 0, 0, 1, 1, 0);
  uint16_t d = b.Vertex(0.5f, 0.5f, 0, 0, 0, 1, 1, 1);
  uint16_t e = b.Vertex(-0.5f, 0.5f, 0, 0, 0, 1, 0, 1);
  b.QuadIdx(a, c, d, e);
  return b;
}

Builder MakeSphere(int slices, int stacks) {
  Builder b;
  for (int st = 0; st <= stacks; ++st) {
    const float v = static_cast<float>(st) / stacks;
    const float phi = v * kPi;  // 0 at +Y
    for (int sl = 0; sl <= slices; ++sl) {
      const float u = static_cast<float>(sl) / slices;
      const float theta = u * 2.f * kPi;
      const float x = std::sin(phi) * std::cos(theta);
      const float y = std::cos(phi);
      const float z = -std::sin(phi) * std::sin(theta);
      b.Vertex(x, y, z, x, y, z, u, 1.f - v);
    }
  }
  const int row = slices + 1;
  for (int st = 0; st < stacks; ++st) {
    for (int sl = 0; sl < slices; ++sl) {
      const uint16_t a = static_cast<uint16_t>(st * row + sl);
      const uint16_t c = static_cast<uint16_t>((st + 1) * row + sl);
      b.QuadIdx(a, c, static_cast<uint16_t>(c + 1), static_cast<uint16_t>(a + 1));
    }
  }
  return b;
}

Builder MakeCylinder(int slices) {
  Builder b;
  for (int sl = 0; sl <= slices; ++sl) {
    const float u = static_cast<float>(sl) / slices;
    const float theta = u * 2.f * kPi;
    const float x = std::cos(theta), z = -std::sin(theta);
    b.Vertex(x, 0, z, x, 0, z, u, 0);
    b.Vertex(x, 1, z, x, 0, z, u, 1);
  }
  for (int sl = 0; sl < slices; ++sl) {
    const uint16_t a = static_cast<uint16_t>(sl * 2);
    b.QuadIdx(a, static_cast<uint16_t>(a + 2), static_cast<uint16_t>(a + 3), static_cast<uint16_t>(a + 1));
  }
  return b;
}

Builder MakeRing(int slices, float inner) {
  Builder b;
  for (int sl = 0; sl <= slices; ++sl) {
    const float u = static_cast<float>(sl) / slices;
    const float theta = u * 2.f * kPi;
    const float c = std::cos(theta), s = std::sin(theta);
    b.Vertex(c * inner, s * inner, 0, 0, 0, 1, u, 0);
    b.Vertex(c, s, 0, 0, 0, 1, u, 1);
  }
  for (int sl = 0; sl < slices; ++sl) {
    const uint16_t a = static_cast<uint16_t>(sl * 2);
    b.QuadIdx(a, static_cast<uint16_t>(a + 1), static_cast<uint16_t>(a + 3), static_cast<uint16_t>(a + 2));
  }
  return b;
}

Mesh Upload(const Builder& b) {
  Mesh m;
  glGenVertexArrays(1, &m.vao);
  glBindVertexArray(m.vao);
  glGenBuffers(1, &m.vbo);
  glBindBuffer(GL_ARRAY_BUFFER, m.vbo);
  glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(b.v.size() * sizeof(float)), b.v.data(),
               GL_STATIC_DRAW);
  glGenBuffers(1, &m.ibo);
  glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, m.ibo);
  glBufferData(GL_ELEMENT_ARRAY_BUFFER, static_cast<GLsizeiptr>(b.i.size() * sizeof(uint16_t)),
               b.i.data(), GL_STATIC_DRAW);
  const GLsizei stride = 8 * sizeof(float);
  glEnableVertexAttribArray(0);
  glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<const void*>(0));
  glEnableVertexAttribArray(1);
  glVertexAttribPointer(1, 3, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<const void*>(3 * sizeof(float)));
  glEnableVertexAttribArray(2);
  glVertexAttribPointer(2, 2, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<const void*>(6 * sizeof(float)));
  glBindVertexArray(0);
  m.index_count = static_cast<GLsizei>(b.i.size());
  return m;
}

}  // namespace

void MeshLibrary::Create() {
  meshes_[kMeshCube] = Upload(MakeCube());
  meshes_[kMeshQuad] = Upload(MakeQuad());
  meshes_[kMeshSphere] = Upload(MakeSphere(20, 14));
  meshes_[kMeshCylinder] = Upload(MakeCylinder(12));
  meshes_[kMeshRing] = Upload(MakeRing(40, 0.72f));
}

void MeshLibrary::Release() {
  for (Mesh& m : meshes_) {
    if (m.vao) glDeleteVertexArrays(1, &m.vao);
    if (m.vbo) glDeleteBuffers(1, &m.vbo);
    if (m.ibo) glDeleteBuffers(1, &m.ibo);
    m = Mesh{};
  }
}

void MeshLibrary::Draw(int id) const {
  if (id < 0 || id >= kMeshCount) return;
  const Mesh& m = meshes_[id];
  if (!m.vao) return;
  glBindVertexArray(m.vao);
  glDrawElements(GL_TRIANGLES, m.index_count, GL_UNSIGNED_SHORT, nullptr);
}

}  // namespace n8
