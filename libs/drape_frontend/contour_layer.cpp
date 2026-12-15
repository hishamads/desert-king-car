#include "drape_frontend/contour_layer.hpp"

#include "drape_frontend/contour_builder.hpp"
#include "drape_frontend/render_state_extension.hpp"
#include "drape_frontend/visual_params.hpp"

#include "shaders/program_params.hpp"
#include "shaders/programs.hpp"

#include "drape/glsl_types.hpp"
#include "drape/hw_texture.hpp"
#include "drape/mesh_object.hpp"
#include "drape/texture.hpp"

#include "platform/http_client.hpp"
#include "platform/platform.hpp"

#include "coding/reader.hpp"

#include "base/logging.hpp"
#include "base/thread_pool_delayed.hpp"

#include "3party/stb_image/stb_image.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <mutex>
#include <string>
#include <tuple>

namespace df
{
namespace
{
#include "drape_frontend/contour_glyphs.inc"

int constexpr kAtlasWidth = 256;
int constexpr kAtlasHeight = 64;
// Below the glyphs: the cross-section of a line, from edge to edge.
int constexpr kLineTop = 40;
int constexpr kLineHeight = 16;
int constexpr kLineX = 16;

int constexpr kDemSize = 256;
int constexpr kMinDemZoom = 5;
int constexpr kMaxDemZoom = 9;  // The finest in the app.
auto constexpr kContourRetryAfter = std::chrono::seconds(20);
auto constexpr kMaxWaitForZoom = std::chrono::milliseconds(1500);

using Dem = std::vector<int16_t>;

// ContourHeights of web tiles: from the app, from the device, else from the internet.
class ContourHeights
{
public:
  std::shared_ptr<Dem const> Get(int z, int x, int y)
  {
    int const n = 1 << z;
    if (y < 0 || y >= n)
      return nullptr;
    x = (x % n + n) % n;
    auto const key = std::make_tuple(z, x, y);
    std::lock_guard lock(m_mutex);
    for (auto it = m_recent.begin(); it != m_recent.end(); ++it)
    {
      if (it->first == key)
      {
        std::rotate(m_recent.begin(), it, std::next(it));
        return m_recent.front().second;
      }
    }
    auto dem = Load(z, x, y);
    if (dem)
    {
      m_recent.insert(m_recent.begin(), {key, dem});
      if (m_recent.size() > 48)
        m_recent.pop_back();
    }
    return dem;
  }

private:
  using Key = std::tuple<int, int, int>;

  void Open()
  {
    m_opened = true;
    try
    {
      m_pack = GetPlatform().GetReader("dk_elevation.bin", "r");
      std::string head(8, '\0');
      m_pack->Read(0, head.data(), head.size());
      uint32_t count = 0;
      std::memcpy(&count, head.data() + 4, 4);
      if (head.compare(0, 4, "DKE1") != 0 || count > 100000)
        return;
      head.resize(count * 13);
      m_pack->Read(8, head.data(), head.size());
      for (uint32_t i = 0; i < count; ++i)
      {
        char const * p = head.data() + i * 13;
        uint16_t xy[2];
        uint32_t place[2];
        std::memcpy(xy, p + 1, 4);
        std::memcpy(place, p + 5, 8);
        m_index[Key(static_cast<uint8_t>(p[0]), xy[0], xy[1])] = {place[0], place[1]};
      }
    }
    catch (RootException const & e)
    {
      LOG(LWARNING, ("No heights in the app:", e.Msg()));
    }
  }

  std::shared_ptr<Dem const> Load(int z, int x, int y)
  {
    if (!m_opened)
      Open();
    std::string png;
    if (auto const it = m_index.find(Key(z, x, y)); it != m_index.end())
    {
      try
      {
        png.resize(it->second.second);
        m_pack->Read(it->second.first, png.data(), png.size());
      }
      catch (RootException const & e)
      {
        LOG(LWARNING, ("Can't read heights:", e.Msg()));
        return nullptr;
      }
      return Decode(png);
    }

    std::string const dir = GetPlatform().WritableDir() + "dk_heights/";
    std::string const name =
        dir + std::to_string(z) + "_" + std::to_string(x) + "_" + std::to_string(y) + ".png";
    {
      std::ifstream in(name, std::ios::binary);
      if (in)
        png.assign(std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>());
    }
    if (auto dem = Decode(png))
      return dem;

    // One failure is enough for all the squares that wait now.
    auto const now = std::chrono::steady_clock::now();
    if (now < m_offlineUntil)
      return nullptr;
    platform::HttpClient http("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/" + std::to_string(z) + "/" +
                              std::to_string(x) + "/" + std::to_string(y) + ".png");
    http.SetTimeout(12.0);
    if (!http.RunHttpRequest() || http.ErrorCode() != 200)
    {
      m_offlineUntil = now + std::chrono::seconds(10);
      return nullptr;
    }
    png = http.ServerResponse();
    auto dem = Decode(png);
    if (dem && Platform::MkDirRecursively(dir))
    {
      std::ofstream out(name + ".part", std::ios::binary);
      out.write(png.data(), static_cast<std::streamsize>(png.size()));
      out.close();
      if (!out.good() || std::rename((name + ".part").c_str(), name.c_str()) != 0)
        std::remove((name + ".part").c_str());
    }
    return dem;
  }

  static std::shared_ptr<Dem const> Decode(std::string const & png)
  {
    if (png.empty())
      return nullptr;
    int w = 0, h = 0, comp = 0;
    stbi_uc * data = stbi_load_from_memory(reinterpret_cast<stbi_uc const *>(png.data()), static_cast<int>(png.size()),
                                           &w, &h, &comp, 3 /* RGB */);
    if (data == nullptr)
      return nullptr;
    std::shared_ptr<Dem> dem;
    if (w == kDemSize && h == kDemSize)
    {
      dem = std::make_shared<Dem>(static_cast<size_t>(w * h));
      for (size_t i = 0; i < dem->size(); ++i)
        (*dem)[i] = static_cast<int16_t>(std::max(0, data[i * 3] * 256 + data[i * 3 + 1] - 32768));
    }
    stbi_image_free(data);
    return dem;
  }

  std::mutex m_mutex;
  bool m_opened = false;
  std::unique_ptr<ModelReader> m_pack;
  std::map<Key, std::pair<uint32_t, uint32_t>> m_index;
  std::vector<std::pair<Key, std::shared_ptr<Dem const>>> m_recent;
  std::chrono::steady_clock::time_point m_offlineUntil;
};

void AddContourVertex(std::vector<float> & to, float x, float y, float nx, float ny, float u, float v)
{
  to.insert(to.end(), {x, y, 0.0f, nx, ny, u / kAtlasWidth, v / kAtlasHeight});
}

// One for the life of the process: its threads may be busy when the map closes.
class ContourBuilder
{
public:
  static ContourBuilder & Instance()
  {
    static ContourBuilder * builder = new ContourBuilder();
    return *builder;
  }

  void SetListener(ContourLayer::OnTileFn fn)
  {
    std::lock_guard lock(m_mutex);
    m_listener = std::move(fn);
    m_wanted.clear();
  }

  void Request(TileKey const & key, uint64_t request)
  {
    {
      std::lock_guard lock(m_mutex);
      m_wanted[key] = request;
    }
    m_pool.Push([this, key, request] { Work(key, request); });
  }

  void Cancel(TileKey const & key)
  {
    std::lock_guard lock(m_mutex);
    m_wanted.erase(key);
  }

private:
  ContourBuilder() : m_pool(2 /* threads */) {}

  void Work(TileKey const & key, uint64_t request)
  {
    {
      std::lock_guard lock(m_mutex);
      auto const it = m_wanted.find(key);
      if (it == m_wanted.end() || it->second != request)
        return;
    }
    auto tile = std::make_shared<ContourTile>();
    tile->m_key = key;
    tile->m_request = request;
    tile->m_found = Fill(key, *tile);

    // Under the lock, so that after SetListener(nullptr) nobody is still called.
    std::lock_guard lock(m_mutex);
    auto const it = m_wanted.find(key);
    if (it == m_wanted.end() || it->second != request)
      return;
    m_wanted.erase(it);
    if (m_listener)
      m_listener(std::move(tile));
  }

  bool Fill(TileKey const & key, ContourTile & tile)
  {
    // The tile (0, 0) of the map has its corner at lon 0, lat 0 and y grows to the north; see satellite_layer.cpp.
    int const z = static_cast<int>(key.m_zoomLevel) - 1;
    int const n = 1 << z;
    int const wx = key.m_x + n / 2;
    int const wy = n / 2 - 1 - key.m_y;
    if (wy < 0 || wy >= n)
      return true;

    // A cell is a pixel where the app has the heights so fine, else a half of one; more pixels on the first levels.
    int const demZoom = std::clamp(z - 1, kMinDemZoom, kMaxDemZoom);
    // Pixels in a map tile.
    int const span = demZoom >= z ? kDemSize << (demZoom - z) : kDemSize >> (z - demZoom);
    float const stride = static_cast<float>(span) / contours::kCells;
    int const border = static_cast<int>(std::ceil(3 * stride)) + 1;
    int const x0 = wx * span;
    int const y0 = wy * span;

    // The tiles with heights under this one, and their neighbours.
    auto const floorDiv = [](int a) { return a >= 0 ? a / kDemSize : -((kDemSize - 1 - a) / kDemSize); };
    int const tx0 = floorDiv(x0 - border), tx1 = floorDiv(x0 + span + border);
    int const ty0 = floorDiv(y0 - border), ty1 = floorDiv(y0 + span + border);
    int const cols = tx1 - tx0 + 1;
    std::vector<std::shared_ptr<Dem const>> dems;
    for (int ty = ty0; ty <= ty1; ++ty)
    {
      for (int tx = tx0; tx <= tx1; ++tx)
      {
        auto dem = m_heights.Get(demZoom, tx, ty);
        bool const under = tx * kDemSize < x0 + span && (tx + 1) * kDemSize > x0 && ty * kDemSize < y0 + span &&
                           (ty + 1) * kDemSize > y0;
        if (!dem && under)
          return false;
        dems.push_back(std::move(dem));
      }
    }
    auto const find = [&](int x, int y) -> int
    {
      int const tx = floorDiv(x), ty = floorDiv(y);
      auto const & dem = dems[static_cast<size_t>((ty - ty0) * cols + tx - tx0)];
      return dem ? (*dem)[static_cast<size_t>((y - ty * kDemSize) * kDemSize + x - tx * kDemSize)] : -1;
    };
    auto const pixel = [&](int x, int y) -> float
    {
      int const v = find(x0 + x, y0 + y);
      // At the border of what is known the last pixels are repeated.
      return static_cast<float>(v >= 0 ? v : find(x0 + std::clamp(x, 0, span - 1), y0 + std::clamp(y, 0, span - 1)));
    };
    auto const height = [&](int cellX, int cellY) -> float
    {
      float const x = (static_cast<float>(cellX) + 0.5f) * stride - 0.5f;
      float const y = (static_cast<float>(cellY) + 0.5f) * stride - 0.5f;
      int const ix = static_cast<int>(std::floor(x));
      int const iy = static_cast<int>(std::floor(y));
      float const fx = x - static_cast<float>(ix);
      float const fy = y - static_cast<float>(iy);
      float const top = fx == 0.0f ? pixel(ix, iy) : pixel(ix, iy) * (1 - fx) + pixel(ix + 1, iy) * fx;
      if (fy == 0.0f)
        return top;
      return top * (1 - fy) + (pixel(ix, iy + 1) * (1 - fx) + pixel(ix + 1, iy + 1) * fx) * fy;
    };

    auto const built = contours::Build(height, contours::StepForZoom(key.m_zoomLevel),
                                       static_cast<uint32_t>(wx * 7919 + wy * 104729));

    auto const size = static_cast<float>(key.GetGlobalRect(false /* clipByDataMaxZoom */).SizeX());
    // Widths are parts of the tile, whose side is about 650 dp.
    float constexpr kMinor = 1.3f / 650.0f;
    float constexpr kMajor = 2.2f / 650.0f;
    tile.m_lines.reserve(built.m_segments.size() * 42);
    for (auto const & s : built.m_segments)
    {
      // From «y to the south» to the coordinates of the map, from the south-western corner of the tile.
      float x1 = s.m_x1, y1 = 1.0f - s.m_y1, x2 = s.m_x2, y2 = 1.0f - s.m_y2;
      float dx = x2 - x1, dy = y2 - y1;
      float const length = std::hypot(dx, dy);
      if (length < 1e-6f)
        continue;
      dx /= length;
      dy /= length;
      // A third more on each side for the soft edge, and a little overlap to close the joints.
      float const half = (s.m_major ? kMajor : kMinor) * 0.66f;
      float const over = half * 0.35f;
      x1 -= dx * over;
      y1 -= dy * over;
      x2 += dx * over;
      y2 += dy * over;
      float const nx = -dy * half, ny = dx * half;
      float constexpr u = kLineX;
      float constexpr v0 = kLineTop + 0.5f, v1 = kLineTop + kLineHeight - 0.5f;
      auto & to = tile.m_lines;
      AddContourVertex(to, (x1 + nx) * size, (y1 + ny) * size, 0, 0, u, v0);
      AddContourVertex(to, (x1 - nx) * size, (y1 - ny) * size, 0, 0, u, v1);
      AddContourVertex(to, (x2 + nx) * size, (y2 + ny) * size, 0, 0, u, v0);
      AddContourVertex(to, (x2 + nx) * size, (y2 + ny) * size, 0, 0, u, v0);
      AddContourVertex(to, (x1 - nx) * size, (y1 - ny) * size, 0, 0, u, v1);
      AddContourVertex(to, (x2 - nx) * size, (y2 - ny) * size, 0, 0, u, v1);
    }

    // Numbers are placed in pixels of the screen, so they stay upright when the map turns.
    float const scale = static_cast<float>(VisualParams::Instance().GetVisualScale()) * 0.62f;
    for (auto const & l : built.m_labels)
    {
      // «850 م» as it looks from left to right.
      std::vector<size_t> glyphs = {11 /* م */};
      for (char const c : std::to_string(l.m_height))
        glyphs.push_back(static_cast<size_t>(c - '0'));
      float constexpr kSpace = 4.0f;
      float width = kSpace;
      for (size_t const g : glyphs)
        width += static_cast<float>(kGlyphWidths[g] - 2 * kGlyphPad);
      float x = -width / 2;
      for (size_t k = 0; k < glyphs.size(); ++k)
      {
        int left = 0;
        for (size_t g = 0; g < glyphs[k]; ++g)
          left += kGlyphWidths[g];
        auto const u0 = static_cast<float>(left);
        auto const w = static_cast<float>(kGlyphWidths[glyphs[k]]);
        float const l0 = (x - kGlyphPad) * scale, l1 = l0 + w * scale;
        float constexpr kTop = -kGlyphHeight / 2.0f;
        float const t0 = kTop * scale, t1 = -t0;
        float const px = l.m_x * size, py = (1.0f - l.m_y) * size;
        auto & to = tile.m_labels;
        AddContourVertex(to, px, py, l0, t0, u0, 0);
        AddContourVertex(to, px, py, l0, t1, u0, kGlyphHeight);
        AddContourVertex(to, px, py, l1, t0, u0 + w, 0);
        AddContourVertex(to, px, py, l1, t0, u0 + w, 0);
        AddContourVertex(to, px, py, l0, t1, u0, kGlyphHeight);
        AddContourVertex(to, px, py, l1, t1, u0 + w, kGlyphHeight);
        x += w - 2 * kGlyphPad + (k == 0 ? kSpace : 0.0f);
      }
    }
    return true;
  }

  ContourHeights m_heights;
  std::mutex m_mutex;
  ContourLayer::OnTileFn m_listener;
  std::map<TileKey, uint64_t> m_wanted;
  base::DelayedThreadPool m_pool;
};

class ContourAtlas : public dp::Texture
{
public:
  ref_ptr<ResourceInfo> FindResource(Key const &, bool & newResource) override
  {
    newResource = false;
    return nullptr;
  }
};

drape_ptr<dp::Texture> CreateContourAtlas(ref_ptr<dp::GraphicsContext> context, ContourLayer::Colors colors)
{
  struct Palette
  {
    uint32_t m_line, m_text, m_halo;
  };
  // Violet is the colour of nothing else on the map.
  Palette constexpr kPalettes[] = {
      {0x8E24AA, 0x6A1B9A, 0xFFFFFF},
      {0xCE93D8, 0xE1BEE7, 0x1A1A1A},
      {0xFFE046, 0xFFEC82, 0x000000},
  };
  auto const & palette = kPalettes[static_cast<size_t>(colors)];
  auto const channel = [](uint32_t rgb, int c) { return static_cast<int>(rgb >> (16 - 8 * c) & 0xFF); };

  std::vector<uint8_t> pixels(static_cast<size_t>(kAtlasWidth * kAtlasHeight * 4));
  auto const set = [&pixels](int x, int y, int c, int value)
  { pixels[static_cast<size_t>((y * kAtlasWidth + x) * 4 + c)] = static_cast<uint8_t>(value); };
  for (int y = 0; y < kAtlasHeight; ++y)
  {
    for (int x = 0; x < kAtlasWidth; ++x)
    {
      if (y < kLineTop - 4)
      {
        int const glyph = y < kGlyphHeight && x < kGlyphsWidth ? kGlyphs[y * kGlyphsWidth + x] : 0;
        int const fill = glyph >> 4;
        for (int c = 0; c < 3; ++c)
          set(x, y, c, (channel(palette.m_text, c) * fill + channel(palette.m_halo, c) * (15 - fill)) / 15);
        set(x, y, 3, std::max(fill, glyph & 15) * 17);
      }
      else
      {
        for (int c = 0; c < 3; ++c)
          set(x, y, c, channel(palette.m_line, c));
        // Full in the middle two thirds, soft at the edges.
        float const d = std::abs(static_cast<float>(y - kLineTop) + 0.5f - kLineHeight / 2.0f) / (kLineHeight / 2.0f);
        set(x, y, 3, static_cast<int>(255.0f * std::clamp((1.0f - d) * 2.2f, 0.0f, 1.0f)));
      }
    }
  }

  dp::Texture::Params p;
  p.m_allocator = dp::GetDefaultAllocator(context);
  p.m_format = dp::TextureFormat::RGBA8;
  p.m_width = kAtlasWidth;
  p.m_height = kAtlasHeight;
  drape_ptr<dp::Texture> texture = make_unique_dp<ContourAtlas>();
  texture->Create(context, p, make_ref(pixels.data()));
  return texture;
}

drape_ptr<dp::MeshObject> CreateContourMesh(ref_ptr<dp::GraphicsContext> context, std::vector<float> && vertices)
{
  if (vertices.empty())
    return nullptr;
  auto mesh = make_unique_dp<dp::MeshObject>(context, dp::MeshObject::DrawPrimitive::Triangles, "Contours");
  mesh->SetBuffer(0, std::move(vertices), sizeof(float) * 7);
  mesh->SetAttribute("a_position", 0, 0, 3);
  mesh->SetAttribute("a_normal", 0, sizeof(float) * 3, 2);
  mesh->SetAttribute("a_colorTexCoords", 0, sizeof(float) * 5, 2);
  return mesh;
}
}  // namespace

ContourLayer::ContourLayer(OnTileFn && onTile)
{
  ContourBuilder::Instance().SetListener(std::move(onTile));
}

ContourLayer::~ContourLayer()
{
  ContourBuilder::Instance().SetListener(nullptr);
}

void ContourLayer::SetEnabled(bool enabled)
{
  if (m_enabled == enabled)
    return;
  m_enabled = enabled;
  if (!enabled)
    ClearContextDependentResources();
}

bool ContourLayer::IsInCoverage(TileKey const & key) const
{
  return key.m_zoomLevel == m_zoomLevel && key.m_x >= m_coverage.m_minTileX && key.m_x < m_coverage.m_maxTileX &&
         key.m_y >= m_coverage.m_minTileY && key.m_y < m_coverage.m_maxTileY;
}

void ContourLayer::OnUpdateViewport(CoverageResult const & coverage, int zoomLevel)
{
  if (!m_enabled)
    return;
  if (zoomLevel < kMinZoom || zoomLevel > kMaxZoom)
  {
    for (auto const & p : m_pending)
      ContourBuilder::Instance().Cancel(p.first);
    m_pending.clear();
    m_tiles.clear();
    m_zoomLevel = m_shownZoom = 0;
    return;
  }
  if (m_zoomLevel != zoomLevel)
    m_zoomChanged = Clock::now();
  m_coverage = coverage;
  m_zoomLevel = zoomLevel;

  for (auto it = m_pending.begin(); it != m_pending.end();)
  {
    if (IsInCoverage(it->first))
    {
      ++it;
      continue;
    }
    ContourBuilder::Instance().Cancel(it->first);
    it = m_pending.erase(it);
  }
  std::erase_if(m_failed, [this](auto const & f) { return !IsInCoverage(f.first); });

  auto const now = Clock::now();
  for (int y = coverage.m_minTileY; y < coverage.m_maxTileY; ++y)
  {
    for (int x = coverage.m_minTileX; x < coverage.m_maxTileX; ++x)
    {
      TileKey const key(x, y, static_cast<uint8_t>(zoomLevel));
      if (m_tiles.count(key) != 0 || m_pending.count(key) != 0)
        continue;
      auto const failed = m_failed.find(key);
      if (failed != m_failed.end() && now - failed->second < kContourRetryAfter)
        continue;
      m_failed.erase(key);
      m_pending[key] = ++m_lastRequest;
      ContourBuilder::Instance().Request(key, m_lastRequest);
    }
  }
  std::erase_if(m_tiles, [this](auto const & t)
  { return t.first.m_zoomLevel == m_zoomLevel ? !IsInCoverage(t.first) : t.first.m_zoomLevel != m_shownZoom; });
  UpdateShownZoom();
}

void ContourLayer::UpdateShownZoom()
{
  if (m_shownZoom == m_zoomLevel)
    return;
  if (!m_pending.empty() && Clock::now() - m_zoomChanged < kMaxWaitForZoom)
    return;
  m_shownZoom = m_zoomLevel;
  std::erase_if(m_tiles, [this](auto const & t) { return t.first.m_zoomLevel != m_shownZoom; });
}

void ContourLayer::OnTile(ref_ptr<dp::GraphicsContext> context, ContourTile & tile)
{
  auto const it = m_pending.find(tile.m_key);
  if (!m_enabled || it == m_pending.end() || it->second != tile.m_request)
    return;
  m_pending.erase(it);
  if (tile.m_found)
    m_tiles.insert_or_assign(TileKey(tile.m_key.m_x, tile.m_key.m_y, tile.m_key.m_zoomLevel),
                             Tile{CreateContourMesh(context, std::move(tile.m_lines)), CreateContourMesh(context, std::move(tile.m_labels))});
  else
    m_failed[tile.m_key] = Clock::now();
  UpdateShownZoom();
}

void ContourLayer::Render(ref_ptr<dp::GraphicsContext> context, ref_ptr<gpu::ProgramManager> mng,
                          ScreenBase const & screen, FrameValues const & frameValues, Colors colors)
{
  if (!m_enabled)
    return;
  UpdateShownZoom();
  if (m_tiles.empty())
    return;

  auto & texture = m_textures[static_cast<size_t>(colors)];
  if (!texture)
    texture = CreateContourAtlas(context, colors);

  auto state = CreateRenderState(gpu::Program::Texturing, DepthLayer::GeometryLayer);
  state.SetBlending(dp::Blending(true /* isEnabled */));
  state.SetDepthTestEnabled(false);
  state.SetTextureFilter(dp::TextureFilter::Linear);
  state.SetColorTexture(make_ref(texture));

  gpu::MapProgramParams params;
  frameValues.SetTo(params);
  params.m_opacity = 1.0f;

  auto program = mng->GetProgram(gpu::Program::Texturing);
  context->SetCullingEnabled(false);
  // All the lines first: a number may lie on lines of the next tile.
  for (auto const part : {&Tile::m_lines, &Tile::m_labels})
  {
    for (auto & [key, tile] : m_tiles)
    {
      auto & mesh = tile.*part;
      if (!mesh || key.m_zoomLevel != m_shownZoom)
        continue;
      auto const r = key.GetGlobalRect(false /* clipByDataMaxZoom */);
      if (!screen.ClipRect().IsIntersect(r))
        continue;
      math::Matrix<float, 4, 4> const mv = screen.GetModelView(r.LeftBottom(), 1.0 /* scalar */);
      params.m_modelView = glsl::make_mat4(mv.m_data);
      mesh->Render(context, program, state, mng->GetParamsSetter(), params);
    }
  }
  context->SetCullingEnabled(true);
}

void ContourLayer::ClearContextDependentResources()
{
  for (auto const & p : m_pending)
    ContourBuilder::Instance().Cancel(p.first);
  m_pending.clear();
  m_failed.clear();
  m_tiles.clear();
  m_zoomLevel = m_shownZoom = 0;
  for (auto & t : m_textures)
    t.reset();
}
}  // namespace df
