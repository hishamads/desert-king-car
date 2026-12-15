#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <functional>
#include <vector>

// «ملك الصحراء»: contour lines of one square of the map, from a grid of heights.
// No engine headers here, so that it runs in a desktop test.
namespace df::contours
{
int constexpr kCells = 128;

struct Step
{
  int m_minor = 0;
  int m_major = 0;
};

// Metres between two lines for a zoom level of the map.
inline Step StepForZoom(int zoomLevel)
{
  if (zoomLevel <= 7)
    return {500, 1000};
  if (zoomLevel == 8)
    return {200, 1000};
  if (zoomLevel == 9)
    return {100, 500};
  if (zoomLevel == 10)
    return {50, 200};
  return {25, 100};
}

// In parts of the square: x grows to the east, y to the south.
struct Segment
{
  float m_x1, m_y1, m_x2, m_y2;
  int m_height;
  bool m_major;
};

struct Label
{
  float m_x, m_y;
  int m_height;
};

struct Result
{
  std::vector<Segment> m_segments;
  std::vector<Label> m_labels;
};

// |height| gives the height in the middle of a cell; cells from -3 to kCells + 2 are asked for.
inline Result Build(std::function<float(int x, int y)> const & height, Step const & step, uint32_t seed)
{
  int constexpr kN = kCells + 1;
  // Smoothed heights in the corners of the cells: the data has a noise of some metres, which in flat
  // desert would make small islands.
  int constexpr kTaps = 6;
  std::array<float, kTaps> constexpr kWeights = {1 / 32.0f, 5 / 32.0f, 10 / 32.0f, 10 / 32.0f, 5 / 32.0f, 1 / 32.0f};
  std::vector<float> rows(static_cast<size_t>(kN * (kN + kTaps - 1)));
  for (int j = 0; j < kN + kTaps - 1; ++j)
  {
    for (int i = 0; i < kN; ++i)
    {
      float sum = 0.0f;
      for (int k = 0; k < kTaps; ++k)
        sum += kWeights[static_cast<size_t>(k)] * height(i - 3 + k, j - 3);
      rows[static_cast<size_t>(j * kN + i)] = sum;
    }
  }
  std::vector<float> h(static_cast<size_t>(kN * kN));
  for (int j = 0; j < kN; ++j)
  {
    for (int i = 0; i < kN; ++i)
    {
      float sum = 0.0f;
      for (int k = 0; k < kTaps; ++k)
        sum += kWeights[static_cast<size_t>(k)] * rows[static_cast<size_t>((j + k) * kN + i)];
      h[static_cast<size_t>(j * kN + i)] = sum;
    }
  }
  auto const at = [&h](int i, int j) { return h[static_cast<size_t>(j * kN + i)]; };
  auto const slope = [&at](int i, int j)
  {
    int constexpr kR = 16;
    int const i0 = std::max(0, i - kR), i1 = std::min(kCells, i + kR + 1);
    int const j0 = std::max(0, j - kR), j1 = std::min(kCells, j + kR + 1);
    float const dx = std::abs(at(i1, j) - at(i0, j)) / static_cast<float>(i1 - i0);
    float const dy = std::abs(at(i, j1) - at(i, j0)) / static_cast<float>(j1 - j0);
    return std::hypot(dx, dy);
  };

  Result result;
  float const cell = 1.0f / static_cast<float>(kCells);
  for (int j = 0; j < kCells; ++j)
  {
    for (int i = 0; i < kCells; ++i)
    {
      // Corners: 0 north-west, 1 north-east, 2 south-east, 3 south-west.
      std::array<float, 4> const c = {at(i, j), at(i + 1, j), at(i + 1, j + 1), at(i, j + 1)};
      float const low = *std::min_element(c.begin(), c.end());
      float const high = *std::max_element(c.begin(), c.end());
      // The coast is drawn by the map itself.
      int level = std::max(1, static_cast<int>(std::floor(low / static_cast<float>(step.m_minor))) + 1) * step.m_minor;
      if (static_cast<float>(level) > high)
        continue;
      // On steep slopes, where the lines would touch, only each second, fourth or eighth one stays.
      float constexpr kMaxLines = 60.0f;  // In the width of the square, which is about 650 dp.
      float const rise = slope(i, j) * kCells / kMaxLines;
      int every = step.m_minor;
      for (int const next : {step.m_minor * 2, step.m_major, step.m_major * 2})
      {
        if (rise > static_cast<float>(every) && step.m_major % every == 0)
          every = next;
      }
      for (; static_cast<float>(level) <= high; level += step.m_minor)
      {
        bool const major = level % step.m_major == 0;
        if (level % every != 0)
          continue;
        auto const v = static_cast<float>(level);
        int mask = 0;
        for (size_t k = 0; k < 4; ++k)
          mask |= c[k] >= v ? 1 << k : 0;
        if (mask == 0 || mask == 15)
          continue;
        auto const edge = [&](int e) -> std::array<float, 2>
        {
          auto const part = [v](float a, float b) { return (v - a) / (b - a); };
          auto const x = static_cast<float>(i);
          auto const y = static_cast<float>(j);
          switch (e)
          {
          case 0: return {x + part(c[0], c[1]), y};
          case 1: return {x + 1.0f, y + part(c[1], c[2])};
          case 2: return {x + part(c[3], c[2]), y + 1.0f};
          default: return {x, y + part(c[0], c[3])};
          }
        };
        auto const add = [&](int a, int b)
        {
          auto const p = edge(a);
          auto const q = edge(b);
          result.m_segments.push_back({p[0] * cell, p[1] * cell, q[0] * cell, q[1] * cell, level, major});
        };
        switch (mask)
        {
        case 1: case 14: add(3, 0); break;
        case 2: case 13: add(0, 1); break;
        case 4: case 11: add(1, 2); break;
        case 8: case 7: add(2, 3); break;
        case 3: case 12: add(3, 1); break;
        case 6: case 9: add(0, 2); break;
        case 5: case 10:
        {
          bool const middle = (c[0] + c[1] + c[2] + c[3]) / 4.0f >= v;
          if (middle == (mask == 5))
          {
            add(0, 1);
            add(2, 3);
          }
          else
          {
            add(3, 0);
            add(1, 2);
          }
          break;
        }
        default: break;
        }
      }
    }
  }

  // Numbers: the main lines first, not near each other nor near the edge of the square.
  float constexpr kEdge = 0.05f;
  float constexpr kApart = 0.22f;
  float constexpr kSameApart = 0.45f;
  size_t constexpr kMaxLabels = 7;
  float const px = 0.3f + 0.4f * static_cast<float>(seed % 97) / 96.0f;
  float const py = 0.3f + 0.4f * static_cast<float>(seed / 97 % 89) / 88.0f;
  for (bool const major : {true, false})
  {
    while (result.m_labels.size() < kMaxLabels)
    {
      float best = 1e9f;
      Label label = {};
      for (auto const & s : result.m_segments)
      {
        float const x = (s.m_x1 + s.m_x2) / 2;
        float const y = (s.m_y1 + s.m_y2) / 2;
        if (s.m_major != major || x < kEdge || x > 1 - kEdge || y < kEdge || y > 1 - kEdge)
          continue;
        bool const near = std::any_of(result.m_labels.begin(), result.m_labels.end(), [&](Label const & l)
        {
          float const d = std::hypot(l.m_x - x, (l.m_y - y) * 1.6f);
          return d < (l.m_height == s.m_height ? kSameApart : kApart);
        });
        float const d = std::hypot(x - px, y - py);
        if (!near && d < best)
        {
          best = d;
          label = {x, y, s.m_height};
        }
      }
      if (best > 1e8f)
        break;
      result.m_labels.push_back(label);
    }
  }
  return result;
}
}  // namespace df::contours
