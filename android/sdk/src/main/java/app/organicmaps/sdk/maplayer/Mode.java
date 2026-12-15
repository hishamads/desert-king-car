package app.organicmaps.sdk.maplayer;

import android.content.Context;
import androidx.annotation.NonNull;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.maplayer.isolines.IsolinesManager;
import app.organicmaps.sdk.maplayer.subway.SubwayManager;
import app.organicmaps.sdk.maplayer.traffic.TrafficManager;

public enum Mode
{
  SATELLITE {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return Framework.nativeIsSatelliteLayerEnabled();
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      if (!isEnabled)
        Framework.nativeSetSatelliteOverlays(0); // They are painted on the satellite pictures.
      Framework.nativeSetSatelliteLayerEnabled(isEnabled);
    }
  },
  RELIEF {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return isOverlay(8);
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      setOverlay(8, isEnabled);
    }
  },
  PLANTS {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return isOverlay(1);
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      setOverlay(1, isEnabled);
    }
  },
  WATER {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return isOverlay(2);
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      setOverlay(2, isEnabled);
    }
  },
  RAIN {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return isOverlay(4);
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      setOverlay(4, isEnabled);
    }
  },
  TRAFFIC {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return !SubwayManager.isEnabled() && TrafficManager.INSTANCE.isEnabled();
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      TrafficManager.INSTANCE.setEnabled(isEnabled);
    }
  },
  SUBWAY {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return SubwayManager.isEnabled();
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      SubwayManager.setEnabled(isEnabled);
    }
  },

  ISOLINES {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return IsolinesManager.isEnabled();
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      IsolinesManager.setEnabled(isEnabled);
    }
  },
  OUTDOORS {
    @Override
    public boolean isEnabled(@NonNull Context context)
    {
      return Framework.nativeIsOutdoorsLayerEnabled();
    }

    @Override
    public void setEnabled(@NonNull Context context, boolean isEnabled)
    {
      Framework.nativeSetOutdoorsLayerEnabled(isEnabled);
      // TODO: ThemeSwitcher is outside sdk package. Properly fix dependencies
      // ThemeSwitcher.INSTANCE.restart(true);
    }
  };

  private static boolean isOverlay(int bit)
  {
    return Framework.nativeIsSatelliteLayerEnabled() && (Framework.nativeGetSatelliteOverlays() & bit) != 0;
  }

  /** The bits are the ones of df::SatelliteLayer::Overlay. */
  private static void setOverlay(int bit, boolean on)
  {
    final int others = Framework.nativeGetSatelliteOverlays() & ~bit;
    Framework.nativeSetSatelliteOverlays(on ? others | bit : others);
    if (on)
      Framework.nativeSetSatelliteLayerEnabled(true);
  }

  public abstract boolean isEnabled(@NonNull Context context);

  public abstract void setEnabled(@NonNull Context context, boolean isEnabled);
}
