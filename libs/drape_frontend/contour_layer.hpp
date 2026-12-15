#pragma once

#include "drape_frontend/frame_values.hpp"
#include "drape_frontend/tile_key.hpp"
#include "drape_frontend/tile_utils.hpp"

#include "shaders/program_manager.hpp"

#include "drape/graphics_context.hpp"
#include "drape/pointers.hpp"

#include "geometry/screenbase.hpp"

#include <array>
#include <chrono>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <vector>

// «ملك الصحراء»: contour lines for the zoom levels where the maps have none yet, or too few. They are
// computed on the device from heights that come with the app (tools/car/elevation.py), so they need no
// internet in Saudi Arabia; elsewhere the heights are downloaded once. From kMaxZoom + 1 on, the lines
// of the maps themselves are drawn (data/styles: z13-[isoline]).

namespace dp
{
class MeshObject;
class Texture;
}  // namespace dp

namespace df
{
struct ContourTile
{
  TileKey m_key;
  uint64_t m_request = 0;
  // Vertices for the «Texturing» program.
  std::vector<float> m_lines;
  std::vector<float> m_labels;
  // False when the heights could not be had now.
  bool m_found = false;
};

class ContourLayer
{
public:
  static int constexpr kMinZoom = 6;
  static int constexpr kMaxZoom = 12;

  enum class Colors
  {
    Day,
    Night,
    Satellite,
    Count
  };

  // |onTile| is called from threads of the loader.
  using OnTileFn = std::function<void(std::shared_ptr<ContourTile>)>;

  explicit ContourLayer(OnTileFn && onTile);
  ~ContourLayer();

  bool IsEnabled() const { return m_enabled; }
  void SetEnabled(bool enabled);

  void OnUpdateViewport(CoverageResult const & coverage, int zoomLevel);
  void OnTile(ref_ptr<dp::GraphicsContext> context, ContourTile & tile);
  void Render(ref_ptr<dp::GraphicsContext> context, ref_ptr<gpu::ProgramManager> mng, ScreenBase const & screen,
              FrameValues const & frameValues, Colors colors);
  void ClearContextDependentResources();

private:
  using Clock = std::chrono::steady_clock;

  struct Tile
  {
    drape_ptr<dp::MeshObject> m_lines;
    drape_ptr<dp::MeshObject> m_labels;
  };

  bool IsInCoverage(TileKey const & key) const;
  // The lines of the last zoom level stay until the ones of the new level are ready.
  void UpdateShownZoom();

  bool m_enabled = false;
  CoverageResult m_coverage;
  int m_zoomLevel = 0;
  int m_shownZoom = 0;
  Clock::time_point m_zoomChanged;
  uint64_t m_lastRequest = 0;
  std::map<TileKey, Tile> m_tiles;
  std::map<TileKey, uint64_t> m_pending;
  std::map<TileKey, Clock::time_point> m_failed;
  std::array<drape_ptr<dp::Texture>, static_cast<size_t>(Colors::Count)> m_textures;
};
}  // namespace df
