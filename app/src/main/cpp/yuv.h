#pragma once

#include <cstdint>

namespace n8 {

// Converts an Android YUV_420_888 image (any plane layout) to RGBA8888.
// When `shift` is 1 the output is downscaled 2x in both axes.
void YuvToRgba(const uint8_t* y, const uint8_t* u, const uint8_t* v, int y_row_stride, int uv_row_stride,
               int uv_pixel_stride, int width, int height, int shift, uint8_t* out);

}  // namespace n8
