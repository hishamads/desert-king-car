#include "drape_frontend/satellite_layer.hpp"

#include "drape_frontend/render_state_extension.hpp"

#include "shaders/program_params.hpp"
#include "shaders/programs.hpp"

#include "drape/glsl_types.hpp"
#include "drape/hw_texture.hpp"
#include "drape/mesh_object.hpp"
#include "drape/texture.hpp"

#include "platform/http_client.hpp"
#include "platform/platform.hpp"

#include "base/logging.hpp"
#include "base/math.hpp"
#include "base/thread_pool_delayed.hpp"

#include "3party/stb_image/stb_image.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <iterator>
#include <mutex>
#include <string>
#include <string_view>

#include <sys/stat.h>

namespace df
{
namespace
{
// Background tiles use the true zoom level, also above the one of the vector data.
bool constexpr kClipByDataMaxZoom = false;
int constexpr kMaxWebZoom = 18;
int constexpr kMaxParents = 8;
size_t constexpr kThreads = 6;
size_t constexpr kMaxTiles = 220;
auto constexpr kRetryAfter = std::chrono::seconds(20);
double constexpr kTimeoutSec = 12.0;
double constexpr kSlowTimeoutSec = 30.0;

struct Source
{
  int m_z = -1;
  int m_x = 0;
  int m_y = 0;
  m2::RectF m_rect{0.0f, 0.0f, 1.0f, 1.0f};

  // "blankTile=false" makes the server answer 404 for a place without a picture at this zoom,
  // instead of a grey «not yet available» one.
  std::string Url() const
  {
    return "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/" + std::to_string(m_z) +
           "/" + std::to_string(m_y) + "/" + std::to_string(m_x) + "?blankTile=false";
  }
  std::string FileName() const
  {
    return std::to_string(m_z) + "_" + std::to_string(m_x) + "_" + std::to_string(m_y) + ".jpg";
  }
};

// The tile (0, 0) has its corner at lon 0, lat 0 and y grows to the north; the web tiles start in the
// north-west and y grows to the south. At the zoom level Z the world has 2^(Z-1) tiles a side.
// |up| takes the ancestor that many levels above, and the part of it that covers the tile.
Source ToSource(TileKey const & key, int up)
{
  Source s;
  int const z = static_cast<int>(key.m_zoomLevel) - 1;
  if (z < 1)
    return s;
  int const n = 1 << z;
  int const x = ((key.m_x + n / 2) % n + n) % n;
  int const y = n / 2 - 1 - key.m_y;
  if (y < 0 || y >= n)
    return s;

  int const k = std::max(0, z - kMaxWebZoom) + up;
  if (z - k < 1)
    return s;
  int const f = 1 << k;
  float const inv = 1.0f / static_cast<float>(f);
  auto const subX = static_cast<float>(x & (f - 1));
  auto const subY = static_cast<float>(y & (f - 1));  // 0 is the northern one
  s.m_z = z - k;
  s.m_x = x >> k;
  s.m_y = y >> k;
  s.m_rect = m2::RectF(subX * inv, 1.0f - (subY + 1.0f) * inv, (subX + 1.0f) * inv, 1.0f - subY * inv);
  return s;
}

// Rows are reversed, so that the first one is the southern edge: v = 0 in the quad below.
bool Decode(std::string const & bytes, SatelliteImage & image)
{
  int w = 0, h = 0, comp = 0;
  stbi_uc * data = stbi_load_from_memory(reinterpret_cast<stbi_uc const *>(bytes.data()),
                                         static_cast<int>(bytes.size()), &w, &h, &comp, 4 /* RGBA */);
  if (data == nullptr)
    return false;
  size_t const row = static_cast<size_t>(w) * 4;
  image.m_width = static_cast<uint32_t>(w);
  image.m_height = static_cast<uint32_t>(h);
  image.m_rgba.resize(row * static_cast<size_t>(h));
  for (int i = 0; i < h; ++i)
    std::copy_n(data + static_cast<size_t>(h - 1 - i) * row, row, image.m_rgba.data() + static_cast<size_t>(i) * row);
  stbi_image_free(data);
  return true;
}

// Pictures blended over the satellite ones, in this order.
int constexpr kOverlays[] = {SatelliteLayer::Relief, SatelliteLayer::Vegetation, SatelliteLayer::Moisture,
                             SatelliteLayer::Rain};

double Opacity(int overlay)
{
  return overlay == SatelliteLayer::Relief ? 0.45 : overlay == SatelliteLayer::Rain ? 0.75 : 0.6;
}

// Plants and moisture change with the weeks; the mountains do not.
double MaxAgeSec(int overlay)
{
  return (overlay == SatelliteLayer::Relief ? 3650.0 : 7.0) * 24 * 3600;
}

int MinWebZoom(int overlay)
{
  // Sentinel-2 answers only from about the size of a region.
  return overlay == SatelliteLayer::Relief ? 1 : 7;
}

int MaxWebZoom(int overlay)
{
  return overlay == SatelliteLayer::Relief ? 16 : 15;
}

std::string OverlayUrl(int overlay, int z, int x, int y)
{
  if (overlay == SatelliteLayer::Relief)
    return "https://server.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/" +
           std::to_string(z) + "/" + std::to_string(y) + "/" + std::to_string(x);

  double constexpr kR = 20037508.342789244;
  double const size = 2 * kR / static_cast<double>(1 << z);
  double const x0 = -kR + x * size;
  double const y1 = kR - y * size;
  char box[128];
  std::snprintf(box, sizeof(box), "%.1f,%.1f,%.1f,%.1f", x0, y1 - size, x0 + size, y1);
  return std::string("https://sentinel.arcgis.com/arcgis/rest/services/Sentinel2/ImageServer/exportImage?bbox=") + box +
         "&bboxSR=3857&imageSR=3857&size=256,256&format=png32&transparent=true&f=image&renderingRule="
         "%7B%22rasterFunction%22%3A%22" +
         (overlay == SatelliteLayer::Vegetation ? "NDVI%20Colormap" : "NDMI%20Colorized") + "%22%7D";
}

void BlendPixel(uint8_t * to, uint8_t const * from, double opacity)
{
  int const a = static_cast<int>(opacity * from[3]);
  for (int c = 0; c < 3; ++c)
    to[c] = static_cast<uint8_t>((to[c] * (255 - a) + from[c] * a) / 255);
}

// |part| is the part of |over| that covers |image|.
void Blend(SatelliteImage & image, SatelliteImage const & over, m2::RectF const & part, double opacity)
{
  for (uint32_t j = 0; j < image.m_height; ++j)
  {
    float const v = part.minY() + part.SizeY() * (static_cast<float>(j) + 0.5f) / static_cast<float>(image.m_height);
    auto const oy = std::min(over.m_height - 1, static_cast<uint32_t>(v * static_cast<float>(over.m_height)));
    for (uint32_t i = 0; i < image.m_width; ++i)
    {
      float const u = part.minX() + part.SizeX() * (static_cast<float>(i) + 0.5f) / static_cast<float>(image.m_width);
      auto const ox = std::min(over.m_width - 1, static_cast<uint32_t>(u * static_cast<float>(over.m_width)));
      BlendPixel(&image.m_rgba[(static_cast<size_t>(j) * image.m_width + i) * 4],
                 &over.m_rgba[(static_cast<size_t>(oy) * over.m_width + ox) * 4], opacity);
    }
  }
}

// The |up|-th parent of a web tile and the part of it that covers the tile.
m2::RectF PartOfParent(int x, int y, int up)
{
  int const f = 1 << up;
  float const inv = 1.0f / static_cast<float>(f);
  auto const sx = static_cast<float>(x & (f - 1));
  auto const sy = static_cast<float>(y & (f - 1));
  return m2::RectF(sx * inv, 1.0f - (sy + 1.0f) * inv, (sx + 1.0f) * inv, 1.0f - sy * inv);
}

double WebTileLat(double y, int n)
{
  return std::atan(std::sinh(math::pi * (1.0 - 2.0 * y / n))) * 180.0 / math::pi;
}

// The largest of the numbers of a JSON array that starts at |from|.
double MaxOfArray(std::string const & json, size_t from)
{
  double best = 0.0;
  size_t const end = json.find(']', from);
  while (from < end && end != std::string::npos)
  {
    best = std::max(best, std::strtod(json.c_str() + from, nullptr));
    from = json.find(',', from);
    if (from == std::string::npos)
      break;
    ++from;
  }
  return best;
}

// Reads pictures from the device, else from the internet, and keeps them for later without it.
// One for the life of the process: its threads may be waiting for the network when the map closes.
class Loader
{
public:
  static Loader & Instance()
  {
    static Loader * loader = new Loader();
    return *loader;
  }

  void SetOverlays(int overlays)
  {
    std::lock_guard lock(m_mutex);
    m_overlays = overlays;
  }

  void SetListener(SatelliteLayer::OnImageFn fn)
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
    m_pool.Push([this, key, request] { Load(key, request); });
  }

  void Cancel(TileKey const & key)
  {
    std::lock_guard lock(m_mutex);
    m_wanted.erase(key);
  }

private:
  enum class Net
  {
    Ok,
    NoPicture,
    NoInternet
  };

  Loader() : m_dir(GetPlatform().WritableDir() + "satellite/"), m_pool(kThreads)
  {
    if (!Platform::MkDirRecursively(m_dir))
      LOG(LWARNING, ("Can't create", m_dir));
  }

  bool IsWanted(TileKey const & key, uint64_t request)
  {
    std::lock_guard lock(m_mutex);
    auto const it = m_wanted.find(key);
    return it != m_wanted.end() && it->second == request;
  }

  bool ReadFile(std::string const & name, std::string & bytes) const
  {
    std::ifstream in(m_dir + name, std::ios::binary);
    if (!in)
      return false;
    bytes.assign(std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>());
    return !bytes.empty();
  }

  void WriteFile(std::string const & name, std::string const & bytes, uint64_t request) const
  {
    std::string const path = m_dir + name;
    std::string const part = path + "." + std::to_string(request) + ".part";
    {
      std::ofstream out(part, std::ios::binary);
      out.write(bytes.data(), static_cast<std::streamsize>(bytes.size()));
      if (!out.good())
      {
        out.close();
        std::remove(part.c_str());
        return;
      }
    }
    if (std::rename(part.c_str(), path.c_str()) != 0)
      std::remove(part.c_str());
  }

  static Net Download(std::string const & url, std::string & bytes, double timeout = kTimeoutSec)
  {
    platform::HttpClient http(url);
    http.SetTimeout(timeout);
    if (!http.RunHttpRequest())
      return Net::NoInternet;
    if (http.ErrorCode() == 404)
      return Net::NoPicture;
    if (http.ErrorCode() != 200)
      return Net::NoInternet;
    bytes = http.ServerResponse();
    return bytes.empty() ? Net::NoInternet : Net::Ok;
  }

  void Load(TileKey const & key, uint64_t request)
  {
    auto image = std::make_shared<SatelliteImage>();
    image->m_key = key;
    image->m_request = request;

    bool online = true;
    Source source;
    for (int up = 0; up <= kMaxParents; ++up)
    {
      if (!IsWanted(key, request))
        return;
      Source const s = ToSource(key, up);
      if (s.m_z < 0)
        break;

      std::string bytes;
      bool found = ReadFile(s.FileName(), bytes);
      if (!found && online)
      {
        Net const net = Download(s.Url(), bytes);
        found = net == Net::Ok;
        // Without internet only what is on the device is left to look at.
        online = net != Net::NoInternet;
        if (found)
          WriteFile(s.FileName(), bytes, request);
      }
      if (found && Decode(bytes, *image))
      {
        image->m_rect = s.m_rect;
        // A coarser picture is final where the server has nothing finer.
        image->m_exact = online;
        source = s;
        break;
      }
    }

    int overlays = 0;
    {
      std::lock_guard lock(m_mutex);
      overlays = m_overlays;
    }
    if (overlays != 0 && source.m_z >= 0)
    {
      auto bare = std::make_shared<SatelliteImage>(*image);
      bare->m_partial = true;
      {
        std::lock_guard lock(m_mutex);
        auto const it = m_wanted.find(key);
        if (it == m_wanted.end() || it->second != request)
          return;
        if (m_listener)
          m_listener(std::move(bare));
      }
      for (int const overlay : kOverlays)
      {
        if ((overlays & overlay) == 0)
          continue;
        if (!IsWanted(key, request))
          return;
        bool const done = overlay == SatelliteLayer::Rain ? AddRain(source, *image)
                                                          : AddOverlay(overlay, source, request, *image);
        image->m_exact = image->m_exact && done;
      }
    }

    // Under the lock, so that after SetListener(nullptr) nobody is still called.
    std::lock_guard lock(m_mutex);
    auto const it = m_wanted.find(key);
    if (it == m_wanted.end() || it->second != request)
      return;
    m_wanted.erase(it);
    if (m_listener)
      m_listener(std::move(image));
  }

  // False when the picture could not be had now.
  bool AddOverlay(int overlay, Source const & s, uint64_t request, SatelliteImage & image) const
  {
    if (s.m_z < MinWebZoom(overlay))
      return true;
    int const up = std::max(0, s.m_z - MaxWebZoom(overlay));
    int const z = s.m_z - up;
    int const x = s.m_x >> up;
    int const y = s.m_y >> up;
    std::string const name = "o" + std::to_string(overlay) + "_" + std::to_string(z) + "_" + std::to_string(x) + "_" +
                             std::to_string(y) + ".img";

    struct stat info = {};
    bool const old = stat((m_dir + name).c_str(), &info) == 0 &&
                     std::difftime(std::time(nullptr), info.st_mtime) > MaxAgeSec(overlay);
    std::string bytes;
    bool found = !old && ReadFile(name, bytes);
    if (!found)
    {
      Net const net = Download(OverlayUrl(overlay, z, x, y), bytes, kSlowTimeoutSec);
      if (net == Net::NoPicture)
        return true;
      found = net == Net::Ok;
      if (found)
        WriteFile(name, bytes, request);
      else
        found = old && ReadFile(name, bytes);
    }
    SatelliteImage over;
    if (!found || !Decode(bytes, over))
    {
      std::remove((m_dir + name).c_str());
      return false;
    }
    Blend(image, over, PartOfParent(s.m_x, s.m_y, up), Opacity(overlay));
    return true;
  }

  // The radar hardly covers Saudi Arabia, so the rain of the weather model for the next six hours is
  // painted too, one colour for a square: light blue for a little, blue, then violet for much.
  bool AddRain(Source const & s, SatelliteImage & image)
  {
    std::string const radar = RadarPath();
    if (!radar.empty())
    {
      int const up = std::max(0, s.m_z - 7);
      std::string const url = radar + "/256/" + std::to_string(s.m_z - up) + "/" + std::to_string(s.m_x >> up) + "/" +
                              std::to_string(s.m_y >> up) + "/2/1_1.png";
      std::string bytes;
      SatelliteImage over;
      if (Cached(url, bytes) && Decode(bytes, over))
        Blend(image, over, PartOfParent(s.m_x, s.m_y, up), Opacity(SatelliteLayer::Rain));
    }

    // Sixteen squares are asked for at once, for a tile of an upper level.
    int const group = std::clamp(s.m_z - 2, 1, 6);
    int const up = s.m_z - group;
    if (up < 0)
      return true;
    int const n = 1 << group;
    int const gx = s.m_x >> up;
    int const gy = s.m_y >> up;
    std::string lats, lons;
    for (int i = 0; i < 16; ++i)
    {
      char b[32];
      std::snprintf(b, sizeof(b), "%s%.3f", i == 0 ? "" : ",", WebTileLat(gy + (i / 4 + 0.5) / 4.0, n));
      lats += b;
      std::snprintf(b, sizeof(b), "%s%.3f", i == 0 ? "" : ",", (gx + (i % 4 + 0.5) / 4.0) / n * 360.0 - 180.0);
      lons += b;
    }
    std::string json;
    if (!Cached("https://api.open-meteo.com/v1/forecast?latitude=" + lats + "&longitude=" + lons +
                    "&hourly=precipitation,precipitation_probability&forecast_hours=6&timezone=GMT",
                json))
      return false;

    uint8_t colors[16][4] = {};
    size_t at = 0;
    for (auto & color : colors)
    {
      std::string_view constexpr kAmount = "\"precipitation\":[";
      std::string_view constexpr kChance = "\"precipitation_probability\":[";
      at = json.find(kAmount, at);
      if (at == std::string::npos)
        break;
      at += kAmount.size();
      double const mm = MaxOfArray(json, at);
      size_t const chance = json.find(kChance, at);
      double const percent = chance == std::string::npos ? 0.0 : MaxOfArray(json, chance + kChance.size());
      if (mm < 0.1 && percent < 30.0)
        continue;
      uint32_t const rgb = mm >= 5.0 ? 0x5B21B6 : mm >= 1.0 ? 0x1D4ED8 : 0x38BDF8;
      color[0] = static_cast<uint8_t>(rgb >> 16);
      color[1] = static_cast<uint8_t>(rgb >> 8);
      color[2] = static_cast<uint8_t>(rgb);
      color[3] = static_cast<uint8_t>(255.0 * std::min(0.6, 0.2 + mm * 0.08 + percent / 400.0));
    }

    // The first row of the picture is the southern one.
    m2::RectF const part = PartOfParent(s.m_x, s.m_y, up);
    for (uint32_t j = 0; j < image.m_height; ++j)
    {
      float const v = part.minY() + part.SizeY() * (static_cast<float>(j) + 0.5f) / static_cast<float>(image.m_height);
      int const row = 3 - std::clamp(static_cast<int>(v * 4.0f), 0, 3);
      for (uint32_t i = 0; i < image.m_width; ++i)
      {
        float const u = part.minX() + part.SizeX() * (static_cast<float>(i) + 0.5f) / static_cast<float>(image.m_width);
        int const column = std::clamp(static_cast<int>(u * 4.0f), 0, 3);
        uint8_t const * color = colors[row * 4 + column];
        if (color[3] != 0)
          BlendPixel(&image.m_rgba[(static_cast<size_t>(j) * image.m_width + i) * 4], color, 1.0);
      }
    }
    return true;
  }

  // The address of the newest radar pictures, or nothing.
  std::string RadarPath()
  {
    std::string json;
    if (!Cached("https://api.rainviewer.com/public/weather-maps.json", json))
      return {};
    auto const value = [&json](size_t from, std::string_view key) -> std::string
    {
      from += key.size();
      size_t const end = json.find('"', from);
      return end == std::string::npos ? std::string() : json.substr(from, end - from);
    };
    std::string_view constexpr kHost = "\"host\":\"";
    std::string_view constexpr kPath = "\"path\":\"";
    size_t const host = json.find(kHost);
    size_t const path = json.rfind(kPath, json.find("\"nowcast\""));
    if (host == std::string::npos || path == std::string::npos)
      return {};
    return value(host, kHost) + value(path, kPath);
  }

  // Answers about the weather, kept in the memory for a while. The same one is asked for only once at a time.
  bool Cached(std::string const & url, std::string & bytes)
  {
    std::shared_ptr<Answer> answer;
    {
      std::lock_guard lock(m_weatherMutex);
      auto const now = std::chrono::steady_clock::now();
      std::erase_if(m_weather, [now](auto const & w) { return now - w.second->m_created > std::chrono::minutes(15); });
      auto & a = m_weather[url];
      if (!a)
      {
        a = std::make_shared<Answer>();
        a->m_created = now;
      }
      answer = a;
    }
    std::lock_guard lock(answer->m_mutex);
    if (answer->m_bytes.empty() && Download(url, answer->m_bytes) != Net::Ok)
      answer->m_bytes.clear();
    bytes = answer->m_bytes;
    return !bytes.empty();
  }

  struct Answer
  {
    std::mutex m_mutex;
    std::chrono::steady_clock::time_point m_created;
    std::string m_bytes;
  };

  std::mutex m_weatherMutex;
  std::map<std::string, std::shared_ptr<Answer>> m_weather;

  std::string const m_dir;
  std::mutex m_mutex;
  int m_overlays = 0;
  SatelliteLayer::OnImageFn m_listener;
  std::map<TileKey, uint64_t> m_wanted;
  base::DelayedThreadPool m_pool;
};

class PictureTexture : public dp::Texture
{
public:
  ref_ptr<ResourceInfo> FindResource(Key const &, bool & newResource) override
  {
    newResource = false;
    return nullptr;
  }
};
}  // namespace

SatelliteLayer::SatelliteLayer(OnImageFn && onImage)
{
  Loader::Instance().SetListener(std::move(onImage));
}

SatelliteLayer::~SatelliteLayer()
{
  Loader::Instance().SetListener(nullptr);
}

void SatelliteLayer::SetEnabled(bool enabled)
{
  if (m_enabled == enabled)
    return;
  m_enabled = enabled;
  if (!enabled)
    ClearContextDependentResources();
}

void SatelliteLayer::SetOverlays(int overlays)
{
  if (m_overlays == overlays)
    return;
  m_overlays = overlays;
  Loader::Instance().SetOverlays(overlays);
  ClearContextDependentResources();
}

bool SatelliteLayer::IsInCoverage(TileKey const & key) const
{
  return key.m_zoomLevel == m_zoomLevel && key.m_x >= m_coverage.m_minTileX && key.m_x < m_coverage.m_maxTileX &&
         key.m_y >= m_coverage.m_minTileY && key.m_y < m_coverage.m_maxTileY;
}

void SatelliteLayer::OnUpdateViewport(CoverageResult const & coverage, uint8_t zoomLevel)
{
  if (!m_enabled)
    return;
  m_coverage = coverage;
  m_zoomLevel = zoomLevel;

  for (auto it = m_pending.begin(); it != m_pending.end();)
  {
    if (IsInCoverage(it->first))
    {
      ++it;
      continue;
    }
    Loader::Instance().Cancel(it->first);
    it = m_pending.erase(it);
  }
  std::erase_if(m_failed, [this](auto const & f) { return !IsInCoverage(f.first); });

  // The middle of the screen first.
  std::vector<TileKey> needed;
  auto const now = Clock::now();
  for (int y = coverage.m_minTileY; y < coverage.m_maxTileY; ++y)
  {
    for (int x = coverage.m_minTileX; x < coverage.m_maxTileX; ++x)
    {
      TileKey const key(x, y, zoomLevel);
      auto const tile = m_tiles.find(key);
      if ((tile != m_tiles.end() && tile->second.m_exact) || m_pending.count(key) != 0)
        continue;
      auto const failed = m_failed.find(key);
      if (failed != m_failed.end() && now - failed->second < kRetryAfter)
        continue;
      needed.push_back(key);
    }
  }
  int const cx = coverage.m_minTileX + coverage.m_maxTileX;
  int const cy = coverage.m_minTileY + coverage.m_maxTileY;
  auto const distance = [cx, cy](TileKey const & k)
  {
    int64_t const dx = 2 * k.m_x + 1 - cx;
    int64_t const dy = 2 * k.m_y + 1 - cy;
    return dx * dx + dy * dy;
  };
  std::sort(needed.begin(), needed.end(),
            [&distance](TileKey const & a, TileKey const & b) { return distance(a) < distance(b); });
  for (auto const & key : needed)
  {
    m_failed.erase(key);
    m_pending[key] = ++m_lastRequest;
    Loader::Instance().Request(key, m_lastRequest);
  }

  DropOldTiles();
}

void SatelliteLayer::DropOldTiles()
{
  if (m_coverage.m_minTileX >= m_coverage.m_maxTileX || m_coverage.m_minTileY >= m_coverage.m_maxTileY)
    return;
  auto const first = TileKey(m_coverage.m_minTileX, m_coverage.m_minTileY, m_zoomLevel).GetGlobalRect(kClipByDataMaxZoom);
  auto const last =
      TileKey(m_coverage.m_maxTileX - 1, m_coverage.m_maxTileY - 1, m_zoomLevel).GetGlobalRect(kClipByDataMaxZoom);
  m2::RectD const view(first.minX(), first.minY(), last.maxX(), last.maxY());

  bool const gaps = !m_pending.empty() || !m_failed.empty();
  std::erase_if(m_tiles, [&](auto const & t)
  {
    if (t.first.m_zoomLevel == m_zoomLevel)
      return !IsInCoverage(t.first);
    return !gaps || !t.first.GetGlobalRect(kClipByDataMaxZoom).IsIntersect(view);
  });

  // Fast zooming through many levels: keep the memory bounded.
  for (auto it = m_tiles.begin(); it != m_tiles.end() && m_tiles.size() > kMaxTiles;)
    it = it->first.m_zoomLevel == m_zoomLevel ? std::next(it) : m_tiles.erase(it);
}

void SatelliteLayer::OnImage(ref_ptr<dp::GraphicsContext> context, SatelliteImage & image)
{
  auto const it = m_pending.find(image.m_key);
  if (!m_enabled || it == m_pending.end() || it->second != image.m_request)
    return;
  if (!image.m_partial)
    m_pending.erase(it);

  if (!image.m_partial && (image.m_rgba.empty() || !image.m_exact))
    m_failed[image.m_key] = Clock::now();
  if (image.m_rgba.empty())
    return;

  Tile tile;
  tile.m_exact = image.m_exact && !image.m_partial;

  dp::Texture::Params p;
  p.m_allocator = dp::GetDefaultAllocator(context);
  p.m_format = dp::TextureFormat::RGBA8;
  p.m_width = image.m_width;
  p.m_height = image.m_height;
  tile.m_texture = make_unique_dp<PictureTexture>();
  tile.m_texture->Create(context, p, make_ref(image.m_rgba.data()));

  // Coordinates from the corner of the tile keep the precision of floats at high zoom levels.
  auto const r = image.m_key.GetGlobalRect(kClipByDataMaxZoom);
  auto const w = static_cast<float>(r.SizeX());
  auto const h = static_cast<float>(r.SizeY());
  auto const & uv = image.m_rect;
  // Position (3), normal (2), texture (2): the layout of the «Texturing» program.
  std::vector<float> vertices = {
      0.0f, 0.0f, 0.0f, 0.0f, 0.0f, uv.minX(), uv.minY(),  //
      w,    0.0f, 0.0f, 0.0f, 0.0f, uv.maxX(), uv.minY(),  //
      0.0f, h,    0.0f, 0.0f, 0.0f, uv.minX(), uv.maxY(),  //
      w,    h,    0.0f, 0.0f, 0.0f, uv.maxX(), uv.maxY(),  //
  };
  tile.m_mesh = make_unique_dp<dp::MeshObject>(context, dp::MeshObject::DrawPrimitive::TriangleStrip, "Satellite");
  tile.m_mesh->SetBuffer(0, std::move(vertices), sizeof(float) * 7);
  tile.m_mesh->SetAttribute("a_position", 0, 0, 3);
  tile.m_mesh->SetAttribute("a_normal", 0, sizeof(float) * 3, 2);
  tile.m_mesh->SetAttribute("a_colorTexCoords", 0, sizeof(float) * 5, 2);

  m_tiles.insert_or_assign(TileKey(image.m_key.m_x, image.m_key.m_y, image.m_key.m_zoomLevel), std::move(tile));
  DropOldTiles();
}

void SatelliteLayer::Render(ref_ptr<dp::GraphicsContext> context, ref_ptr<gpu::ProgramManager> mng,
                            ScreenBase const & screen, FrameValues const & frameValues)
{
  if (!m_enabled || m_tiles.empty())
    return;

  auto state = CreateRenderState(gpu::Program::Texturing, DepthLayer::GeometryLayer);
  state.SetBlending(dp::Blending(false /* isEnabled */));
  state.SetDepthTestEnabled(false);
  state.SetTextureFilter(dp::TextureFilter::Linear);

  gpu::MapProgramParams params;
  frameValues.SetTo(params);
  params.m_opacity = 1.0f;

  auto program = mng->GetProgram(gpu::Program::Texturing);
  context->SetCullingEnabled(false);
  auto const draw = [&](bool currentZoom)
  {
    for (auto & [key, tile] : m_tiles)
    {
      if ((key.m_zoomLevel == m_zoomLevel) != currentZoom)
        continue;
      auto const r = key.GetGlobalRect(kClipByDataMaxZoom);
      if (!screen.ClipRect().IsIntersect(r))
        continue;
      math::Matrix<float, 4, 4> const mv = screen.GetModelView(r.LeftBottom(), 1.0 /* scalar */);
      params.m_modelView = glsl::make_mat4(mv.m_data);
      state.SetColorTexture(make_ref(tile.m_texture));
      tile.m_mesh->Render(context, program, state, mng->GetParamsSetter(), params);
    }
  };
  draw(false);
  draw(true);
  context->SetCullingEnabled(true);
}

void SatelliteLayer::ClearContextDependentResources()
{
  for (auto const & p : m_pending)
    Loader::Instance().Cancel(p.first);
  m_pending.clear();
  m_failed.clear();
  m_tiles.clear();
}
}  // namespace df
