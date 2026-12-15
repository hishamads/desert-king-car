#pragma once

#include "drape_frontend/frame_values.hpp"
#include "drape_frontend/tile_key.hpp"
#include "drape_frontend/tile_utils.hpp"

#include "shaders/program_manager.hpp"

#include "drape/graphics_context.hpp"
#include "drape/pointers.hpp"

#include "geometry/rect2d.hpp"
#include "geometry/screenbase.hpp"

#include <chrono>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <vector>

// «ملك الصحراء»: satellite pictures under the map. The area fills are left out while it is on (see
// RuleDrawer), so that roads, names and contour lines stay readable above the pictures.
// The mapping of tiles follows RasterTileProvider of Organic Maps (Apache License 2.0).

namespace dp
{
class MeshObject;
class Texture;
}  // namespace dp

namespace df
{
// A decoded picture for one tile. An empty |m_rgba| means that there is none, now.
struct SatelliteImage
{
  TileKey m_key;
  uint64_t m_request = 0;
  uint32_t m_width = 0;
  uint32_t m_height = 0;
  // The part of the picture that covers the tile; v grows to the north.
  m2::RectF m_rect{0.0f, 0.0f, 1.0f, 1.0f};
  // False for a piece of a coarser picture, shown until the right one can be had.
  bool m_exact = true;
  // True for the bare satellite picture, shown while the pictures to blend over it still load.
  bool m_partial = false;
  std::vector<uint8_t> m_rgba;
};

class SatelliteLayer
{
public:
  // |onImage| is called from threads of the loader.
  using OnImageFn = std::function<void(std::shared_ptr<SatelliteImage>)>;

  // Pictures blended over the satellite ones.
  enum Overlay
  {
    Vegetation = 1,  // «كشف الربيع»: green plants, Sentinel-2
    Moisture = 2,    // «كشف المياه»: Sentinel-2
    Rain = 4,        // radar, and the rain expected in the next six hours
    Relief = 8,      // shaded mountains and valleys
  };

  explicit SatelliteLayer(OnImageFn && onImage);
  ~SatelliteLayer();

  bool IsEnabled() const { return m_enabled; }
  void SetEnabled(bool enabled);
  void SetOverlays(int overlays);

  void OnUpdateViewport(CoverageResult const & coverage, uint8_t zoomLevel);
  void OnImage(ref_ptr<dp::GraphicsContext> context, SatelliteImage & image);
  void Render(ref_ptr<dp::GraphicsContext> context, ref_ptr<gpu::ProgramManager> mng, ScreenBase const & screen,
              FrameValues const & frameValues);
  void ClearContextDependentResources();

private:
  using Clock = std::chrono::steady_clock;

  struct Tile
  {
    drape_ptr<dp::Texture> m_texture;
    drape_ptr<dp::MeshObject> m_mesh;
    bool m_exact = true;
  };

  bool IsInCoverage(TileKey const & key) const;
  // Pictures of other zoom levels fill the gaps while the current ones load.
  void DropOldTiles();

  bool m_enabled = false;
  int m_overlays = 0;
  CoverageResult m_coverage;
  uint8_t m_zoomLevel = 0;
  uint64_t m_lastRequest = 0;
  // Ordered by the zoom level first, so finer pictures are drawn over coarser ones.
  std::map<TileKey, Tile> m_tiles;
  std::map<TileKey, uint64_t> m_pending;
  std::map<TileKey, Clock::time_point> m_failed;
};
}  // namespace df
