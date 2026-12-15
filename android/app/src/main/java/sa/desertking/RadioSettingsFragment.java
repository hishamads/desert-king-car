package sa.desertking;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.TwoStatePreference;
import app.organicmaps.R;
import app.organicmaps.util.WindowInsetUtils.ScrollableContentInsetsListener;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.Objects;

/** «اللاسلكي والمشاركة» in the settings. */
@Keep
public final class RadioSettingsFragment extends PreferenceFragmentCompat implements Radio.Listener
{
  interface Text
  {
    void on(@NonNull String s);
  }

  private static final float[] BOOSTS = {1.5f, 3, 5};
  private static final String[] BOOST_NAMES = {"عادية", "عالية", "قصوى"};

  private Radio mRadio;

  /** A question with one line of text. */
  static void ask(@NonNull Activity a, @NonNull String title, @NonNull String hint, @NonNull String now, boolean number,
                  @NonNull Text result)
  {
    final EditText in = new EditText(a);
    in.setHint(hint);
    in.setText(now);
    in.setSingleLine();
    in.setInputType(number ? InputType.TYPE_CLASS_PHONE : InputType.TYPE_CLASS_TEXT);
    in.selectAll();
    final float d = a.getResources().getDisplayMetrics().density;
    final FrameLayout box = new FrameLayout(a);
    box.setPadding(Math.round(20 * d), Math.round(8 * d), Math.round(20 * d), 0);
    box.addView(in);
    new MaterialAlertDialogBuilder(a)
        .setTitle(title)
        .setView(box)
        .setPositiveButton(R.string.save, (x, w) -> result.on(in.getText().toString().trim()))
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  @Override
  public void onCreatePreferences(@Nullable Bundle state, @Nullable String root)
  {
    setPreferencesFromResource(R.xml.prefs_radio, root);
  }

  @NonNull
  private <T extends Preference> T pref(String key)
  {
    return Objects.requireNonNull(findPreference(key));
  }

  private void onClick(String key, Runnable act)
  {
    pref(key).setOnPreferenceClickListener(p -> {
      act.run();
      return true;
    });
  }

  private void text(String key, String title, String hint, boolean number)
  {
    onClick(key, () -> ask(requireActivity(), title, hint, mRadio.text(key), number,
                           s -> mRadio.setText(key, number ? Radio.latin(s) : s)));
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle state)
  {
    super.onViewCreated(view, state);
    ViewCompat.setOnApplyWindowInsetsListener(getListView(), new ScrollableContentInsetsListener(getListView()));
    mRadio = Radio.get(requireContext());
    pref("dk_radio_on").setOnPreferenceChangeListener((p, on) -> {
      if (mRadio.setOn((Boolean) on))
        return true;
      ask(requireActivity(), "التردد", "مثال: 146.520", "", true, s -> {
        mRadio.setText("radio_freq", Radio.latin(s));
        mRadio.setOn(true);
      });
      return false;
    });
    text("radio_freq", "التردد", "مثال: 146.520", true);
    text("radio_name", "اسمك على التردد", "مثال: أبو مشعل", false);
    text("radio_pin", "رمز خاص (حروف إنجليزية وأرقام)", "يُكتب نفسه في كل الأجهزة", false);
    pref("dk_radio_toggle").setOnPreferenceChangeListener((p, on) -> {
      mRadio.setToggle((Boolean) on);
      return true;
    });
    pref("dk_radio_button").setOnPreferenceChangeListener((p, on) -> {
      mRadio.setButtonOnMap((Boolean) on);
      return true;
    });
    onClick("dk_boost", () -> {
      int now = 1;
      for (int i = 0; i < BOOSTS.length; i++)
        if (BOOSTS[i] == mRadio.boost())
          now = i;
      new MaterialAlertDialogBuilder(requireContext())
          .setTitle(R.string.dk_boost)
          .setSingleChoiceItems(BOOST_NAMES, now,
                                (d, i) -> {
                                  mRadio.setBoost(BOOSTS[i]);
                                  onRadioChanged();
                                  d.dismiss();
                                })
          .show();
    });
    onClick("dk_mic_test", () -> {
      if (!TalkButton.askForMic(requireView()) || mRadio.isTalking())
        return;
      final Preference p = pref("dk_mic_test");
      p.setSummary("تكلّم الآن…");
      mRadio.testMic(percent -> p.setSummary(percent < 0 ? "تعذّر فتح الميكروفون. قد يكون مشغولًا بمكالمة أو بالمساعد الصوتي"
                                                 : percent < 3 ? "فُتح الميكروفون ولم يُسمع صوت"
                                                               : "الميكروفون يعمل، وصلت قوة صوتك إلى " + percent + "%"));
    });
    onClick("dk_share_channel", () -> {
      final String now = DeviceShare.channel(requireContext());
      ask(requireActivity(), "اسم القناة (نفسه في أجهزتك كلها)", "", now.isEmpty() ? DeviceShare.newName() : now, false,
          s -> {
            DeviceShare.setChannel(requireContext(), s);
            onRadioChanged();
          });
    });
  }

  @Override
  public void onStart()
  {
    super.onStart();
    mRadio.addListener(this);
    onRadioChanged();
  }

  @Override
  public void onStop()
  {
    mRadio.removeListener(this);
    super.onStop();
  }

  @Override
  public void onRadioChanged()
  {
    ((TwoStatePreference) pref("dk_radio_on")).setChecked(mRadio.isOn());
    ((TwoStatePreference) pref("dk_radio_toggle")).setChecked(mRadio.isToggle());
    ((TwoStatePreference) pref("dk_radio_button")).setChecked(mRadio.isButtonOnMap());
    pref("radio_freq").setSummary(mRadio.frequency().isEmpty() ? "لم يُكتب بعد" : mRadio.frequency());
    pref("radio_name").setSummary(mRadio.myName());
    pref("radio_pin").setSummary(mRadio.text("radio_pin").isEmpty() ? "بدون" : mRadio.text("radio_pin"));
    pref("dk_boost").setSummary(mRadio.boost() < 2 ? BOOST_NAMES[0] : mRadio.boost() < 4 ? BOOST_NAMES[1] : BOOST_NAMES[2]);
    final String channel = DeviceShare.channel(requireContext());
    pref("dk_share_channel").setSummary(channel.isEmpty() ? "غير مفعّلة" : channel);
  }
}
