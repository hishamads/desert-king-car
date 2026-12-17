package app.organicmaps.maplayer;

import app.organicmaps.sdk.maplayer.Mode;
import java.util.ArrayList;
import java.util.List;

public class LayersUtils
{
  public static List<Mode> getAvailableLayers()
  {
    List<Mode> availableLayers = new ArrayList<>();
    availableLayers.add(Mode.TRACKS);
    availableLayers.add(Mode.TRACK_NAMES);
    availableLayers.add(Mode.SATELLITE);
    availableLayers.add(Mode.OUTDOORS);
    availableLayers.add(Mode.ISOLINES);
    availableLayers.add(Mode.SUBWAY);
    availableLayers.add(Mode.RELIEF);
    availableLayers.add(Mode.PLANTS);
    availableLayers.add(Mode.WATER);
    availableLayers.add(Mode.RAIN);
    return availableLayers;
  }
}
