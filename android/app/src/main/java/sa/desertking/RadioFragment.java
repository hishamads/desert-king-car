package sa.desertking;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import app.organicmaps.R;
import app.organicmaps.util.ThemeUtils;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The frequency, the button to talk, who is there, and the messages of the frequency. */
@Keep
public final class RadioFragment extends Fragment implements Radio.Listener
{
  private Radio mRadio;
  private MaterialSwitch mPower;
  private TextView mFrequency;
  private TextView mState;
  private TextView mHint;
  private FloatingActionButton mTalk;
  private LinearLayout mMembers;
  private LinearLayout mMessages;
  private ScrollView mScroll;
  private ImageButton mNote;
  private String mShown = "";

  @Nullable
  @Override
  public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state)
  {
    final LinearLayout v = (LinearLayout) inflater.inflate(R.layout.fragment_radio, container, false);
    if (getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE)
    {
      v.setOrientation(LinearLayout.VERTICAL);
      for (int i = 0; i < v.getChildCount(); i++)
      {
        final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getChildAt(i).getLayoutParams();
        final int w = lp.width;
        lp.width = lp.height;
        lp.height = w;
      }
    }
    // Clear of the system's bars and of the keyboard.
    ViewCompat.setOnApplyWindowInsetsListener(v, (view, insets) -> {
      final Insets i = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
      view.setPadding(i.left, 0, i.right, i.bottom);
      return insets;
    });
    return v;
  }

  @Override
  public void onViewCreated(@NonNull View v, @Nullable Bundle state)
  {
    super.onViewCreated(v, state);
    setHasOptionsMenu(true);
    mRadio = Radio.get(requireContext());
    mPower = v.findViewById(R.id.radio_power);
    mFrequency = v.findViewById(R.id.radio_frequency);
    mState = v.findViewById(R.id.radio_state);
    mHint = v.findViewById(R.id.radio_talk_hint);
    mTalk = v.findViewById(R.id.radio_talk);
    mMembers = v.findViewById(R.id.radio_members);
    mMessages = v.findViewById(R.id.radio_messages);
    mScroll = v.findViewById(R.id.radio_scroll);
    mNote = v.findViewById(R.id.radio_note);

    mPower.setOnClickListener(x -> {
      if (!mRadio.setOn(mPower.isChecked()))
      {
        mPower.setChecked(false);
        askFrequency(true);
      }
    });
    mFrequency.setOnClickListener(x -> askFrequency(false));
    TalkButton.bindTouch(mTalk, mRadio);

    final EditText text = v.findViewById(R.id.radio_text);
    final Runnable send = () -> {
      final String s = text.getText().toString().trim();
      if (s.isEmpty() || !ready())
        return;
      text.setText("");
      mRadio.sendText(s);
    };
    v.findViewById(R.id.radio_send).setOnClickListener(x -> send.run());
    text.setOnEditorActionListener((x, action, e) -> {
      if (action != EditorInfo.IME_ACTION_SEND)
        return false;
      send.run();
      return true;
    });
    v.findViewById(R.id.radio_place).setOnClickListener(x -> {
      if (!ready())
        return;
      final Location l = mRadio.position();
      if (l == null)
        Alerts.toast(requireContext(), "أنتظر إشارة GPS لتحديد موقعك");
      else
        mRadio.sendPlace(l.getLatitude(), l.getLongitude(), "موقع " + mRadio.myName());
    });
    mNote.setOnClickListener(x -> {
      if (mRadio.isNoting())
        mRadio.stopNote();
      else if (ready() && TalkButton.askForMic(x))
        mRadio.startNote();
    });
  }

  private boolean ready()
  {
    if (mRadio.isOn())
      return true;
    Alerts.toast(requireContext(), "شغّل اللاسلكي واكتب التردد أولًا");
    return false;
  }

  private void askFrequency(boolean turnOn)
  {
    RadioSettingsFragment.ask(requireActivity(), "التردد", "مثال: 146.520", mRadio.frequency(), true, s -> {
      mRadio.setText("radio_freq", Radio.latin(s));
      if (turnOn)
        mRadio.setOn(true);
    });
  }

  @SuppressWarnings("deprecation") // The form that the other screens of CoMaps use.
  @Override
  public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater)
  {
    inflater.inflate(R.menu.menu_radio, menu);
  }

  @SuppressWarnings("deprecation")
  @Override
  public boolean onOptionsItemSelected(@NonNull MenuItem item)
  {
    if (item.getItemId() != R.id.radio_settings)
      return super.onOptionsItemSelected(item);
    startActivity(new Intent(requireContext(), RadioSettingsActivity.class));
    return true;
  }

  @Override
  public void onStart()
  {
    super.onStart();
    mRadio.addListener(this);
    mRadio.start();
    onRadioChanged();
  }

  @Override
  public void onStop()
  {
    mRadio.removeListener(this);
    mRadio.stopNote();
    if (!mRadio.isToggle())
      mRadio.stopTalking();
    super.onStop();
  }

  @Override
  public void onRadioChanged()
  {
    if (getView() == null)
      return;
    final String f = mRadio.frequency();
    mPower.setChecked(mRadio.isOn());
    mFrequency.setText(f.isEmpty() ? "اكتب التردد" : f);
    mState.setText(mRadio.state());
    final int color = TalkButton.color(requireContext(), mRadio);
    mTalk.setBackgroundTintList(ColorStateList.valueOf(mRadio.isOn() ? color : 0xFF9E9E9E));
    mHint.setText(mRadio.isTalking() ? (mRadio.isToggle() ? "اضغط لإنهاء الكلام" : "ارفع إصبعك لإنهاء الكلام")
                                     : (mRadio.isToggle() ? "اضغط مرة وتكلّم" : "اضغط مطولًا وتكلّم"));
    mNote.setColorFilter(mRadio.isNoting() ? TalkButton.RED : ThemeUtils.getColor(requireContext(), R.attr.iconTint));

    mMembers.removeAllViews();
    int shown = 0;
    for (Radio.Member m : mRadio.members())
    {
      if (++shown > 4)
        break;
      final TextView t = line("📻 " + m.name
                              + (Double.isNaN(m.lat) ? "" : "  ·  " + Alerts.away(requireContext(), m.lat, m.lon)));
      if (!Double.isNaN(m.lat))
        t.setOnClickListener(x -> DesertKing.open(requireActivity(), m.lat, m.lon, m.name, false));
      mMembers.addView(t);
    }
    showMessages();
    mRadio.markRead();
  }

  private TextView line(String s)
  {
    final TextView t = new TextView(requireContext());
    t.setTextAppearance(requireContext(), R.style.MwmTextAppearance_Body2);
    t.setPadding(dp(8), dp(6), dp(8), dp(6));
    t.setText(s);
    return t;
  }

  private void showMessages()
  {
    final List<Radio.Message> all = mRadio.messages();
    final StringBuilder key = new StringBuilder(mRadio.frequency());
    for (Radio.Message m : all)
      key.append(m.id).append(m.failed);
    if (key.toString().equals(mShown) && mMessages.getChildCount() > 0)
      return;
    mShown = key.toString();
    mMessages.removeAllViews();
    if (all.isEmpty())
    {
      final TextView t = line("لا رسائل على هذا التردد بعد.\nيصل كلامك ورسائلك لكل من على نفس التردد، في السيارة والآيفون.");
      t.setGravity(Gravity.CENTER);
      mMessages.addView(t);
    }
    final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.US);
    for (Radio.Message m : all)
      mMessages.addView(bubble(m, time.format(new Date(m.at))));
    mScroll.post(() -> mScroll.fullScroll(View.FOCUS_DOWN));
  }

  private View bubble(Radio.Message m, String time)
  {
    final LinearLayout b = new LinearLayout(requireContext());
    b.setOrientation(LinearLayout.VERTICAL);
    b.setPadding(dp(12), dp(6), dp(12), dp(6));
    final GradientDrawable back = new GradientDrawable();
    back.setCornerRadius(dp(12));
    back.setColor(m.mine ? (ThemeUtils.isNightTheme() ? 0xFF2F4A33 : 0xFFDCEFDC)
                         : ThemeUtils.getColor(requireContext(), R.attr.cardBackground));
    b.setBackground(back);

    final TextView head = line((m.mine ? "أنا" : m.name) + "  ·  " + time + (m.failed ? "  ·  لم تُرسل" : ""));
    head.setTextAppearance(requireContext(), R.style.MwmTextAppearance_Body4);
    head.setPadding(0, 0, 0, dp(2));
    b.addView(head);
    if (!m.text.isEmpty())
    {
      final TextView t = line(m.text);
      t.setTextAppearance(requireContext(), R.style.MwmTextAppearance_Body1);
      t.setPadding(0, 0, 0, 0);
      t.setTextIsSelectable(true);
      b.addView(t);
    }
    if (!m.voice.isEmpty())
      b.addView(button(String.format(Locale.US, "▶ رسالة صوتية، %.0f ث", m.seconds), x -> mRadio.playVoice(m)));
    if (m.hasPlace())
    {
      final String name = m.place.isEmpty() ? "موقع" : m.place;
      b.addView(line("📍 " + name + "  " + Alerts.away(requireContext(), m.lat, m.lon)));
      final LinearLayout row = new LinearLayout(requireContext());
      row.addView(button("توجّه", x -> DesertKing.open(requireActivity(), m.lat, m.lon, name, true)));
      row.addView(button("على الخريطة", x -> DesertKing.open(requireActivity(), m.lat, m.lon, name, false)));
      b.addView(row);
    }
    else if (m.text.contains("goo.gl/") || m.text.contains("g.co/"))
      b.addView(button("افتح الموقع", x -> DesertKing.openText(requireActivity(), m.text)));

    final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.gravity = m.mine ? Gravity.START : Gravity.END;
    lp.setMargins(dp(4), dp(4), dp(4), dp(4));
    b.setLayoutParams(lp);
    return b;
  }

  private MaterialButton button(String text, View.OnClickListener l)
  {
    final MaterialButton b =
        new MaterialButton(requireContext(), null, com.google.android.material.R.attr.borderlessButtonStyle);
    b.setText(text);
    b.setOnClickListener(l);
    return b;
  }

  private int dp(float v)
  {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }
}
