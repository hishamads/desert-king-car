package sa.desertking;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;

import app.organicmaps.MwmActivity;

/**
 * مدخل قمر قنبر: نشاط بدون واجهة يمرّر أمر الفتح (البطاقة أو كامل الشاشة) للخريطة ثم يقفل.
 * MwmActivity نفسه غير مصدَّر، فهذا الباب الوحيد لقمر قنبر.
 */
public class QamarEntry extends Activity
{
  @Override
  protected void onCreate(@Nullable Bundle savedInstanceState)
  {
    super.onCreate(savedInstanceState);
    final Intent src = getIntent();
    final Intent i = new Intent(this, MwmActivity.class);
    if (src != null && src.getExtras() != null)
      i.putExtras(src.getExtras());
    if (i.getStringExtra(QamarCard.EXTRA_MODE) == null)
      i.putExtra(QamarCard.EXTRA_MODE, "full");
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    startActivity(i);
    overridePendingTransition(0, 0);
    finish();
  }
}
