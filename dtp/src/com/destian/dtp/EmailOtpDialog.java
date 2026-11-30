package com.destian.dtp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Patterns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;

/**
 * v1.3.0: Daftar & Masuk dengan EMAIL + KODE OTP.
 *
 * Kolom Nama Pengguna di dialog bawaan game hanya menerima huruf/angka (toast_accountHint), jadi email tidak bisa
 * diketik di sana. Karena itu LocalAuthServer membuka dialog Android ini setiap kali dialog Masuk/Daftar bawaan game
 * dikirim. Alur: Email -> "Kirim Kode" -> (email baru: Nama Panggilan) -> kode 6 digit -> "Verifikasi".
 * Bila sukses, sesi tersimpan di PlayerBackend dan LocalAuthServer.onEmailVerified() mencatat akun yang siap diterima
 * game pada ketukan Masuk/Daftar berikutnya.
 */
final class EmailOtpDialog {
    private static volatile boolean showing = false;

    private EmailOtpDialog() { }

    /** @param legacyAction dijalankan bila pemain memilih "Akun lama" (boleh null). */
    static void show(final Activity activity, final String intro, final Runnable legacyAction) {
        if (activity == null || showing) return;
        showing = true;
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    if (activity.isFinishing()) { showing = false; return; }
                    build(activity, intro, legacyAction);
                } catch (RuntimeException e) {
                    showing = false;
                }
            }
        });
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable bg(int color, int stroke, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setStroke(dp(c, 2), stroke);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    private static EditText field(Context c, String hint, int inputType, int maxLen) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setTextColor(Color.parseColor("#2b1a0e"));
        e.setHintTextColor(Color.parseColor("#8a6a48"));
        e.setTextSize(16f);
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        e.setBackground(bg(Color.parseColor("#e6c99a"), Color.parseColor("#8b5a2b"), 8, c));
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 8);
        e.setLayoutParams(lp);
        return e;
    }

    private static Button button(Context c, String text, int fill) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(Color.WHITE);
        b.setBackground(bg(fill, Color.parseColor("#3b2412"), 10, c));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 10);
        b.setLayoutParams(lp);
        return b;
    }

    /** Buang awalan "[HTTP 401] " dari pesan galat server. */
    static String clean(IOException e) {
        String m = e == null ? null : e.getMessage();
        if (m == null || m.isEmpty()) return "Gagal terhubung ke server. Periksa internet lalu coba lagi.";
        return m.replaceFirst("^\\[HTTP \\d{3}\\]\\s*", "").trim();
    }

    private static void build(final Activity activity, String intro, final Runnable legacyAction) {
        final Context c = activity;
        final PlayerBackend backend = new PlayerBackend(c.getApplicationContext());
        final Handler ui = new Handler(Looper.getMainLooper());

        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 20), dp(c, 16), dp(c, 20), dp(c, 16));
        box.setBackground(bg(Color.parseColor("#c9a46c"), Color.parseColor("#5a3a1a"), 14, c));

        TextView title = new TextView(c);
        title.setText("Masuk / Daftar dengan Email");
        title.setTextColor(Color.parseColor("#4a0f1a"));
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        box.addView(title);

        TextView info = new TextView(c);
        info.setText(intro == null || intro.isEmpty()
                ? "Masukkan email. Kami kirim kode 6 digit untuk masuk. Email baru otomatis dibuatkan akun." : intro);
        info.setTextColor(Color.parseColor("#3b2412"));
        info.setTextSize(13f);
        info.setPadding(0, dp(c, 8), 0, 0);
        box.addView(info);

        final EditText email = field(c, "Email", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 254);
        final Button send = button(c, "Kirim Kode", Color.parseColor("#2f5d8a"));
        final EditText nick = field(c, "Nama panggilan (3–25 karakter)", InputType.TYPE_CLASS_TEXT, 25);
        final EditText code = field(c, "Kode OTP 6 digit", InputType.TYPE_CLASS_NUMBER, 6);
        final Button verify = button(c, "Verifikasi & Lanjut", Color.parseColor("#a3202f"));
        final TextView status = new TextView(c);
        status.setTextSize(13f);
        status.setTextColor(Color.parseColor("#4a0f1a"));
        status.setPadding(0, dp(c, 10), 0, 0);
        nick.setVisibility(View.GONE);
        code.setVisibility(View.GONE);
        verify.setVisibility(View.GONE);
        box.addView(email);
        box.addView(send);
        box.addView(nick);
        box.addView(code);
        box.addView(verify);
        box.addView(status);

        final Button legacy = button(c, "Punya akun lama (nama pengguna + kata sandi)?", Color.parseColor("#6b5a47"));
        legacy.setTextSize(12f);
        if (legacyAction != null) box.addView(legacy);
        final Button cancel = button(c, "Batal", Color.parseColor("#6b5a47"));
        box.addView(cancel);

        ScrollView scroll = new ScrollView(c);
        scroll.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(activity).setView(scroll).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) { showing = false; ui.removeCallbacksAndMessages(null); }
        });

        final String[] sentTo = {""};
        final boolean[] isNew = {false};
        final int[] cooldown = {0};

        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (cooldown[0] > 0) {
                    cooldown[0]--;
                    send.setEnabled(false);
                    send.setText("Kirim ulang kode (" + cooldown[0] + ")");
                    ui.postDelayed(this, 1000L);
                } else {
                    send.setEnabled(true);
                    send.setText(sentTo[0].isEmpty() ? "Kirim Kode" : "Kirim ulang kode");
                }
            }
        };

        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String addr = email.getText().toString().trim().toLowerCase(Locale.ROOT);
                if (!Patterns.EMAIL_ADDRESS.matcher(addr).matches()) {
                    status.setText("Masukkan alamat email yang valid.");
                    return;
                }
                send.setEnabled(false);
                send.setText("Mengirim...");
                status.setText("");
                new Thread(new Runnable() {
                    @Override public void run() {
                        String error = null;
                        JSONObject result = null;
                        try { result = backend.requestEmailOtp(addr); } catch (IOException e) { error = clean(e); }
                        final String err = error;
                        final JSONObject res = result;
                        activity.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (err != null) {
                                    status.setText(err);
                                    if (err.startsWith("Tunggu 60 detik")) { cooldown[0] = 60; ui.post(tick); }
                                    else { send.setEnabled(true); send.setText(sentTo[0].isEmpty() ? "Kirim Kode" : "Kirim ulang kode"); }
                                    return;
                                }
                                sentTo[0] = addr;
                                isNew[0] = res != null && res.optBoolean("is_new", false);
                                nick.setVisibility(isNew[0] ? View.VISIBLE : View.GONE);
                                code.setVisibility(View.VISIBLE);
                                verify.setVisibility(View.VISIBLE);
                                status.setText("Kode dikirim ke " + addr + ". Cek Kotak Masuk dan folder Spam. Berlaku 10 menit."
                                        + (isNew[0] ? "\nEmail ini baru: isi Nama Panggilan untuk membuat akun." : ""));
                                cooldown[0] = res == null ? 60 : Math.max(10, res.optInt("cooldown_seconds", 60));
                                ui.post(tick);
                                code.requestFocus();
                            }
                        });
                    }
                }, "kic-otp-request").start();
            }
        });

        verify.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String addr = email.getText().toString().trim().toLowerCase(Locale.ROOT);
                final String otp = code.getText().toString().trim();
                final String name = nick.getText().toString().trim();
                if (sentTo[0].isEmpty() || !addr.equals(sentTo[0])) { status.setText("Email diubah. Kirim kode ulang ke email ini."); return; }
                if (!otp.matches("\\d{6}")) { status.setText("Kode OTP harus 6 digit angka."); return; }
                if (isNew[0] && (name.length() < 3 || name.length() > 25)) { status.setText("Nama panggilan harus 3–25 karakter."); return; }
                verify.setEnabled(false);
                verify.setText("Memverifikasi...");
                new Thread(new Runnable() {
                    @Override public void run() {
                        String error = null;
                        JSONObject result = null;
                        try { result = backend.verifyEmailOtp(addr, otp, isNew[0] ? name : ""); } catch (IOException e) { error = clean(e); }
                        final String err = error;
                        final JSONObject res = result;
                        activity.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (err != null || res == null) {
                                    verify.setEnabled(true);
                                    verify.setText("Verifikasi & Lanjut");
                                    status.setText(err == null ? "Verifikasi gagal." : err);
                                    return;
                                }
                                try { dialog.dismiss(); } catch (RuntimeException ignored) { }
                                LocalAuthServer.onEmailVerified(res);
                                GameOnlineOverlay.refreshAccountChip();
                                Toast.makeText(activity.getApplicationContext(),
                                        "Email terverifikasi. Ketuk tombol Masuk/Daftar di dialog game sekali lagi.",
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }, "kic-otp-verify").start();
            }
        });

        legacy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { dialog.dismiss(); } catch (RuntimeException ignored) { }
                if (legacyAction != null) legacyAction.run();
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { try { dialog.dismiss(); } catch (RuntimeException ignored) { } }
        });

        dialog.show();
    }
}
