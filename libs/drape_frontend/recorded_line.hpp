#pragma once

#include <atomic>
#include <cstdint>

namespace df
{
/// How the track being recorded is drawn. Written by the settings, read by the thread that draws.
struct RecordedLine
{
  static void Set(int style, float width, uint32_t rgba)
  {
    ms_style = style;
    ms_width = width;
    ms_rgba = rgba;
  }

  static inline std::atomic<int> ms_style{0};  // UserLineMark::Style
  static inline std::atomic<float> ms_width{5.0f};
  static inline std::atomic<uint32_t> ms_rgba{0};  // 0 - by the speed
};
}  // namespace df
