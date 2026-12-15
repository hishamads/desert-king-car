package sa.desertking;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import app.organicmaps.R;

/** Keeps the radio on behind other apps, with the notification that Android asks for. */
public final class RadioService extends Service
{
  private static final String CHANNEL = "DK_RADIO";
  private static final int NOTIFICATION_ID = 54331;
  private static RadioService sSelf;

  static void update(@NonNull Context c, boolean on)
  {
    if (!on)
    {
      c.stopService(new Intent(c, RadioService.class));
      return;
    }
    if (sSelf != null)
    {
      sSelf.show();
      return;
    }
    try
    {
      ContextCompat.startForegroundService(c, new Intent(c, RadioService.class));
    }
    catch (RuntimeException ignored)
    {
      // Not from the background: tried again when the map opens.
    }
  }

  @Override
  public IBinder onBind(Intent intent)
  {
    return null;
  }

  @Override
  public void onCreate()
  {
    super.onCreate();
    sSelf = this;
    NotificationManagerCompat.from(this).createNotificationChannel(
        new NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName("اللاسلكي")
            .build());
    show();
  }

  private void show()
  {
    final int immutable = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ? 0 : PendingIntent.FLAG_IMMUTABLE;
    final Notification n =
        new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_dk_radio_notification)
            .setContentTitle("اللاسلكي يعمل")
            .setContentText("التردد " + Radio.get(this).frequency())
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(PendingIntent.getActivity(this, 8, new Intent(this, RadioActivity.class), immutable))
            .build();
    try
    {
      ServiceCompat.startForeground(
          this, NOTIFICATION_ID, n,
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                                                                       : 0);
    }
    catch (RuntimeException e)
    {
      stopSelf();
    }
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId)
  {
    // After Android has restarted the app: the connection too.
    Radio.get(this).start();
    return START_STICKY;
  }

  @Override
  public void onDestroy()
  {
    sSelf = null;
    super.onDestroy();
  }
}
