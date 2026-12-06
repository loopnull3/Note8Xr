#include "yuv.h"

namespace n8 {
namespace {

inline uint8_t Clamp8(int v) { return static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v)); }

}  // namespace

void YuvToRgba(const uint8_t* y, const uint8_t* u, const uint8_t* v, int y_row_stride, int uv_row_stride,
               int uv_pixel_stride, int width, int height, int shift, uint8_t* out) {
  const int out_w = width >> shift;
  const int out_h = height >> shift;
  const int step = 1 << shift;
  for (int oy = 0; oy < out_h; ++oy) {
    const int sy = oy * step;
    const uint8_t* yrow = y + static_cast<long>(sy) * y_row_stride;
    const long uv_row = static_cast<long>(sy >> 1) * uv_row_stride;
    uint8_t* o = out + static_cast<long>(oy) * out_w * 4;
    for (int ox = 0; ox < out_w; ++ox) {
      const int sx = ox * step;
      const long uv_off = uv_row + static_cast<long>(sx >> 1) * uv_pixel_stride;
      // BT.601 limited range, fixed point (10 bit).
      const int yy = (yrow[sx] - 16) * 1192;
      const int cb = u[uv_off] - 128;
      const int cr = v[uv_off] - 128;
      o[0] = Clamp8((yy + 1634 * cr) >> 10);
      o[1] = Clamp8((yy - 833 * cr - 400 * cb) >> 10);
      o[2] = Clamp8((yy + 2066 * cb) >> 10);
      o[3] = 255;
      o += 4;
    }
  }
}

}  // namespace n8
