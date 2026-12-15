package sa.desertking;

import android.view.View;
import android.widget.Toast;
import androidx.annotation.NonNull;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.location.LocationState;
import app.organicmaps.sdk.routing.RoutingController;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

/** «اتجاه الخريطة» on the map: one tap between turning with the car and north at the top. */
public final class DirectionButton
{
  // The values of df::MyPositionController::MapDirection.
  public static final int AUTO = 0;
  public static final int HEADING = 1;
  public static final int NORTH = 2;

  private DirectionButton() {}

  public static void bind(@NonNull View v)
  {
    v.setOnClickListener(x -> {
      // Turning is chosen, but the map was moved away from the car: the tap brings it back.
      final int mode = LocationState.getMode();
      final boolean away = mode == LocationState.NOT_FOLLOW || mode == LocationState.NOT_FOLLOW_NO_POSITION;
      final boolean turn = !isTurning() || away && Framework.nativeGetMapDirection() == HEADING;
      Framework.nativeSetMapDirection(turn ? HEADING : NORTH);
      update(v);
      Toast.makeText(v.getContext(), turn ? "الخريطة تدور مع اتجاه السيارة" : "الشمال دائمًا للأعلى", Toast.LENGTH_SHORT)
          .show();
    });
    update(v);
  }

  private static boolean isTurning()
  {
    final int d = Framework.nativeGetMapDirection();
    return d == HEADING || (d == AUTO && RoutingController.get().isNavigating());
  }

  public static void update(@NonNull View v)
  {
    final boolean turning = isTurning();
    ((FloatingActionButton) v).setImageResource(turning ? R.drawable.ic_dk_heading : R.drawable.ic_dk_north);
    v.setContentDescription(v.getContext().getString(turning ? R.string.dk_direction_heading : R.string.dk_direction_north));
  }
}
