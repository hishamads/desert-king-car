#pragma once

#include "kml/type_utils.hpp"
#include "kml/types.hpp"

#include "map/elevation_info.hpp"
#include "map/track_statistics.hpp"

#include "drape_frontend/user_marks_provider.hpp"

#include "geometry/point2d.hpp"
#include "geometry/rect2d.hpp"

#include <string>

class Track : public df::UserLineMark
{
  using Base = df::UserLineMark;
  using Lengths = std::vector<double>;

public:
  Track(kml::TrackData && data);

  kml::MarkGroupId GetGroupId() const override { return m_groupID; }

  bool IsDirty() const override { return m_isDirty; }
  void ResetChanges() const override { m_isDirty = false; }

  kml::TrackData const & GetData() const { return m_data; }
  void setData(kml::TrackData const & data);

  std::string GetName() const;
  void SetName(std::string const & name);
  std::string GetDescription() const;

  m2::RectD GetLimitRect() const;
  double GetLengthMeters() const;
  double GetDurationInSeconds() const;
  TrackStatistics GetStatistics() const;
  std::optional<ElevationInfo> GetElevationInfo() const;
  std::pair<m2::PointD, double> GetCenterPoint() const;

  struct TrackSelectionInfo
  {
    TrackSelectionInfo() = default;
    TrackSelectionInfo(kml::TrackId trackId, m2::PointD const & trackPoint, double distFromBegM)
      : m_trackId(trackId)
      , m_trackPoint(trackPoint)
      , m_distFromBegM(distFromBegM)
    {}

    kml::TrackId m_trackId = kml::kInvalidTrackId;
    m2::PointD m_trackPoint;
    // Distance in meters from the beginning to m_trackPoint.
    double m_distFromBegM;
    // Mercator square distance, used to select nearest track.
    double m_squareDist = std::numeric_limits<double>::max();
  };

  void UpdateSelectionInfo(m2::RectD const & touchRect, TrackSelectionInfo & info) const;

  int GetMinZoom() const override { return 1; }
  df::DepthLayer GetDepthLayer() const override;
  size_t GetLayerCount() const override;
  dp::Color GetColor(size_t layerIndex) const override;
  void SetColor(dp::Color color);
  float GetWidth(size_t layerIndex) const override;
  float GetDepth(size_t layerIndex) const override;
  void ForEachGeometry(GeometryFnT && fn) const override;
  Style GetStyle() const override;
  std::string GetTitle() const override;
  float GetTitleSize() const override { return ms_nameSize; }
  bool IsHidden() const override { return !ms_shown || !IsShown(); }

  void SetLine(Style style, float width);
  /// The switches of this track alone, kept in its file.
  bool IsShown() const;
  bool IsNamed() const;
  void SetShown(bool shown, bool named);
  void SetDirty() { m_isDirty = true; }
  /// When it was recorded: its first point with a time, else the time of its saving. Seconds, 0 when not known.
  int64_t GetRecordedAt() const;

  // For all the tracks: the switches «مساراتي» and «أسماء المسارات».
  static bool ms_shown;
  static bool ms_named;
  static float ms_nameSize;

  void Attach(kml::MarkGroupId groupId);
  void Detach();

  bool GetPoint(double distanceInMeters, m2::PointD & pt) const;

  kml::MultiGeometry::LineT GetGeometry() const;
  bool HasAltitudes() const;

private:
  std::vector<Lengths> GetLengthsImpl() const;
  m2::RectD GetLimitRectImpl() const;

  void CacheDataForInteraction() const;

  double GetLengthMetersImpl(size_t lineIndex, size_t ptIdx) const;

  kml::TrackData m_data;
  kml::MarkGroupId m_groupID = kml::kInvalidMarkGroupId;
  mutable std::optional<TrackStatistics> m_trackStatistics;
  mutable std::optional<ElevationInfo> m_elevationInfo;

  struct InteractionData
  {
    std::vector<Lengths> m_lengths;
    m2::RectD m_limitRect;
  };
  mutable std::optional<InteractionData> m_interactionData;

  mutable bool m_isDirty = true;
};
