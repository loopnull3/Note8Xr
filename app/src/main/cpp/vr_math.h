// Minimal linear algebra for the renderer. Matrices are column-major (GL).
#pragma once

#include <cmath>
#include <cstring>

namespace n8 {

struct Vec3 {
  float x = 0, y = 0, z = 0;
  Vec3() = default;
  Vec3(float ax, float ay, float az) : x(ax), y(ay), z(az) {}
  Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
  Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
  Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
  Vec3 operator-() const { return {-x, -y, -z}; }
};

inline float Dot(const Vec3& a, const Vec3& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline Vec3 Cross(const Vec3& a, const Vec3& b) {
  return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}

struct Quat {
  float x = 0, y = 0, z = 0, w = 1;
  Quat() = default;
  Quat(float ax, float ay, float az, float aw) : x(ax), y(ay), z(az), w(aw) {}
  Quat Conjugate() const { return {-x, -y, -z, w}; }
  Quat operator*(const Quat& b) const {
    return {w * b.x + x * b.w + y * b.z - z * b.y, w * b.y - x * b.z + y * b.w + z * b.x,
            w * b.z + x * b.y - y * b.x + z * b.w, w * b.w - x * b.x - y * b.y - z * b.z};
  }
  Vec3 Rotate(const Vec3& v) const {
    // v' = v + 2w(q x v) + 2 q x (q x v)
    Vec3 q(x, y, z);
    Vec3 t = Cross(q, v) * 2.f;
    return v + t * w + Cross(q, t);
  }
  Quat Normalized() const {
    float n = std::sqrt(x * x + y * y + z * z + w * w);
    if (n < 1e-8f) return {};
    return {x / n, y / n, z / n, w / n};
  }
};

struct Mat4 {
  float m[16];

  static Mat4 Identity() {
    Mat4 r;
    std::memset(r.m, 0, sizeof(r.m));
    r.m[0] = r.m[5] = r.m[10] = r.m[15] = 1.f;
    return r;
  }

  static Mat4 FromArray(const float* a) {
    Mat4 r;
    std::memcpy(r.m, a, sizeof(r.m));
    return r;
  }

  // Rigid transform: rotation q followed by translation t.
  static Mat4 FromPose(const Vec3& t, const Quat& q) {
    Mat4 r = Identity();
    const float xx = q.x * q.x, yy = q.y * q.y, zz = q.z * q.z;
    const float xy = q.x * q.y, xz = q.x * q.z, yz = q.y * q.z;
    const float wx = q.w * q.x, wy = q.w * q.y, wz = q.w * q.z;
    r.m[0] = 1 - 2 * (yy + zz);
    r.m[1] = 2 * (xy + wz);
    r.m[2] = 2 * (xz - wy);
    r.m[4] = 2 * (xy - wz);
    r.m[5] = 1 - 2 * (xx + zz);
    r.m[6] = 2 * (yz + wx);
    r.m[8] = 2 * (xz + wy);
    r.m[9] = 2 * (yz - wx);
    r.m[10] = 1 - 2 * (xx + yy);
    r.m[12] = t.x;
    r.m[13] = t.y;
    r.m[14] = t.z;
    return r;
  }

  Mat4 operator*(const Mat4& b) const {
    Mat4 r;
    for (int c = 0; c < 4; ++c) {
      for (int row = 0; row < 4; ++row) {
        r.m[c * 4 + row] = m[0 * 4 + row] * b.m[c * 4 + 0] + m[1 * 4 + row] * b.m[c * 4 + 1] +
                           m[2 * 4 + row] * b.m[c * 4 + 2] + m[3 * 4 + row] * b.m[c * 4 + 3];
      }
    }
    return r;
  }

  Vec3 TransformPoint(const Vec3& p) const {
    return {m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12], m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13],
            m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]};
  }

  // Inverse of a rigid (rotation + translation) transform.
  Mat4 RigidInverse() const {
    Mat4 r = Identity();
    // transpose rotation
    r.m[0] = m[0];
    r.m[1] = m[4];
    r.m[2] = m[8];
    r.m[4] = m[1];
    r.m[5] = m[5];
    r.m[6] = m[9];
    r.m[8] = m[2];
    r.m[9] = m[6];
    r.m[10] = m[10];
    const Vec3 t(m[12], m[13], m[14]);
    r.m[12] = -(r.m[0] * t.x + r.m[4] * t.y + r.m[8] * t.z);
    r.m[13] = -(r.m[1] * t.x + r.m[5] * t.y + r.m[9] * t.z);
    r.m[14] = -(r.m[2] * t.x + r.m[6] * t.y + r.m[10] * t.z);
    return r;
  }
};

}  // namespace n8
