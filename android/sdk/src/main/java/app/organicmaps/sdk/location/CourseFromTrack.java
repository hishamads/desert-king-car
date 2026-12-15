package app.organicmaps.sdk.location;

import android.location.Location;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** The course and the speed from the way already driven, for GPS receivers (screens of cars) that do not give them. */
final class CourseFromTrack
{
  private static final float MIN_WAY_M = 8;
  private static final float MAX_WAY_M = 50;
  private static final double COURSE_LIFETIME_S = 10;
  private static final double SPEED_LIFETIME_S = 3;

  @Nullable
  private Location mFrom;
  private float mCourse;
  private float mSpeed;
  private double mTime = -1000;
  private boolean mGivesSpeed;

  void complete(@NonNull Location location)
  {
    final double now = location.getElapsedRealtimeNanos() * 1.0E-9;
    mGivesSpeed |= location.getSpeed() > 0;

    if (mFrom == null)
      mFrom = new Location(location);
    else
    {
      final float way = mFrom.distanceTo(location);
      final double time = now - mFrom.getElapsedRealtimeNanos() * 1.0E-9;
      // A place known only roughly jumps by itself.
      if (way >= Math.min(MAX_WAY_M, Math.max(MIN_WAY_M, location.getAccuracy())))
      {
        mCourse = (mFrom.bearingTo(location) + 360) % 360;
        mSpeed = time > 0 ? (float) (way / time) : 0;
        mTime = now;
        mFrom = new Location(location);
      }
    }

    // Zero is what a receiver without a course gives; the core reads it as «unknown» too.
    if (location.getBearing() <= 0 && now - mTime < COURSE_LIFETIME_S)
      location.setBearing(Math.max(mCourse, 0.01f));
    if (!mGivesSpeed && now - mTime < SPEED_LIFETIME_S)
      location.setSpeed(mSpeed);
  }
}
