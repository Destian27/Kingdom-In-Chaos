package com.destian.dtp;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * v1.2.4: Kotak Surat (Pesan) pemain. Daftar surat dari admin + tombol Klaim.
 * Hadiah TIDAK lagi diklaim otomatis oleh server: pemain menekan Klaim, server mengkredit sekali (RPC atomik),
 * lalu hadiah dimasukkan ke saldo/tas native lewat jurnal anti-ganda NativeGameRuntimeSync.
 */
final class MailBoxDialog {
    private MailBoxDialog() { }

    private static String gearName(int index) {
        if (index == 679) return "Jubah Universal";
        if (index == 680) return "Kalung Universal";
        if (index == 681) return "Cincin Universal";
        return "Item #" + index;
    }

    static String describe(JSONObject r) {
        if (r == null) return "Tanpa hadiah";
        StringBuilder sb = new StringBuilder();
        add(sb, "Koin", r.optLong("coins", 0));
        add(sb, "Kristal", r.optLong("crystals", 0));
        add(sb, "Koin Goblin", r.optLong("goblin_coins", 0));
        add(sb, "Daging", r.optLong("meat", 0));
        add(sb, "Mata Event", r.optLong("event_eyes", 0));
        JSONArray gear = r.optJSONArray("gear");
        if (gear != null) {
            for (int i = 0; i < gear.length(); i++) {
                JSONObject g = gear.optJSONObject(i);
                if (g == null) continue;
                int q = g.optInt("quality", 0);
                String ql = q == 4 ? " (Kuning)" : q == 5 ? " (Merah)" : "";
                if (sb.length() > 0) sb.append("\n");
                sb.append(gearName(g.optInt("index", 0))).append(ql).append(" x").append(g.optInt("count", 1));
            }
        }
        return sb.length() == 0 ? "Tanpa hadiah" : sb.toString();
    }

    private static void add(StringBuilder sb, String label, long v) {
        if (v <= 0) return;
        if (sb.length() > 0) sb.append("\n");
        sb.append(label).append(" ").append(String.format(Locale.US, "%,d", v));
    }

    private static boolean isClaimed(JSONObject m) {
        return !m.isNull("claimed_at") && !m.optString("claimed_at", "").isEmpty();
    }

    /** Jumlah surat berhadiah yang belum diklaim (dipanggil dari thread latar). */
    static int countUnclaimed(JSONObject inbox) {
        int n = 0;
        JSONArray list = inbox == null ? null : inbox.optJSONArray("messages");
        if (list == null) return 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject m = list.optJSONObject(i);
            if (m == null || isClaimed(m)) continue;
            if (NativeGameRuntimeSync.hasNativeReward(m.optJSONObject("reward_config"))) n++;
        }
        return n;
    }

    private static volatile boolean badgeBusy;
    private static volatile boolean dialogOpen;
    private static final Set<String> SEEN = new HashSet<String>();

    /** true bila ada surat berhadiah yang belum pernah ditampilkan sejak game dibuka. */
    private static boolean hasNewUnclaimed(JSONObject inbox) {
        boolean fresh = false;
        JSONArray list = inbox == null ? null : inbox.optJSONArray("messages");
        if (list == null) return false;
        synchronized (SEEN) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject m = list.optJSONObject(i);
                if (m == null || isClaimed(m)) continue;
                if (!NativeGameRuntimeSync.hasNativeReward(m.optJSONObject("reward_config"))) continue;
                if (SEEN.add(m.optString("mail_id", ""))) fresh = true;
            }
        }
        return fresh;
    }

    static void refreshBadge(final Activity activity, final Button chip) {
        if (activity == null || chip == null || badgeBusy) return;
        badgeBusy = true;
        final PlayerBackend backend = new PlayerBackend(activity.getApplicationContext());
        if (!backend.hasAccount()) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject inbox = backend.getInbox();
                    final int n = countUnclaimed(inbox);
                    final boolean fresh = hasNewUnclaimed(inbox);
                    activity.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            chip.setText(n > 0 ? "Surat (" + n + ")" : "Surat");
                            // Surat baru: kotak Pesan langsung terbuka (maks. ~1 detik setelah admin mengirim).
                            if (fresh && !dialogOpen && !activity.isFinishing()) open(activity);
                        }
                    });
                } catch (Exception ignored) { }
                finally { badgeBusy = false; }
            }
        }, "kic-mail-badge");
        t.setDaemon(true);
        t.start();
    }

    /** v1.2.5 (UJI): tekan lama tombol Surat. Isi "tipe,a,b[,v...]" lalu buka panel Pesan bawaan game untuk melihat hasilnya. */
    static void openNoticeTest(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final android.widget.EditText input = new android.widget.EditText(activity);
        input.setSingleLine(true);
        input.setText("4,1,0,100");
        new AlertDialog.Builder(activity).setTitle("Uji panel Pesan bawaan")
                .setMessage("Format: tipe,a,b[,v0,v1,...]\nHasil muncul di panel Pesan game (ikon Surat kanan atas).")
                .setView(input)
                .setPositiveButton("Tambah", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        NativeGameRuntimeSync.debugAddNotice(activity, input.getText().toString().trim(),
                                new android.os.Handler.Callback() {
                                    @Override public boolean handleMessage(android.os.Message msg) {
                                        Toast.makeText(activity, String.valueOf(msg.obj), Toast.LENGTH_LONG).show();
                                        return true;
                                    }
                                });
                    }
                }).setNegativeButton("Tutup", null).show();
    }

    static void open(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final PlayerBackend backend = new PlayerBackend(activity.getApplicationContext());
        if (!backend.hasAccount()) {
            Toast.makeText(activity, "Masuk dengan akun dulu untuk membuka Surat.", Toast.LENGTH_LONG).show();
            return;
        }
        final LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        final TextView loading = new TextView(activity);
        loading.setText("Memuat surat...");
        box.addView(loading);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(box);
        final AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Pesan")
                .setView(scroll).setPositiveButton("Tutup", null).create();
        dialogOpen = true;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) { dialogOpen = false; }
        });
        dialog.show();
        load(activity, backend, box, dialog);
    }

    private static void load(final Activity activity, final PlayerBackend backend, final LinearLayout box, final AlertDialog dialog) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                JSONObject data = null; String err = null;
                try { data = backend.getInbox(); } catch (Exception e) { err = String.valueOf(e.getMessage()); }
                final JSONObject inbox = data; final String error = err;
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() { render(activity, backend, box, dialog, inbox, error); }
                });
            }
        }, "kic-mail-load");
        t.setDaemon(true);
        t.start();
    }

    private static void render(final Activity activity, final PlayerBackend backend, final LinearLayout box,
                               final AlertDialog dialog, JSONObject inbox, String error) {
        if (activity.isFinishing() || !dialog.isShowing()) return;
        box.removeAllViews();
        if (error != null) { addText(activity, box, "Surat gagal dimuat: " + error, 14, false); return; }
        JSONArray list = inbox == null ? null : inbox.optJSONArray("messages");
        if (list == null || list.length() == 0) { addText(activity, box, "Belum ada surat.", 14, false); return; }
        for (int i = 0; i < list.length() && i < 30; i++) {
            final JSONObject m = list.optJSONObject(i);
            if (m == null) continue;
            final boolean claimed = isClaimed(m);
            final JSONObject rewards = m.optJSONObject("reward_config");
            final boolean hasReward = NativeGameRuntimeSync.hasNativeReward(rewards);
            addText(activity, box, m.optString("subject", "Surat"), 16, true);
            String body = m.optString("message", "");
            if (!body.isEmpty()) addText(activity, box, body, 13, false);
            addText(activity, box, "Hadiah:\n" + describe(rewards), 13, false);
            if (hasReward && !claimed) {
                final Button claim = new Button(activity);
                claim.setText("Klaim");
                claim.setAllCaps(false);
                claim.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        claim.setEnabled(false);
                        claim.setText("Mengklaim...");
                        doClaim(activity, backend, box, dialog, m.optString("mail_id", ""), rewards);
                    }
                });
                box.addView(claim);
            } else {
                addText(activity, box, claimed ? "Sudah diklaim" : "Tanpa hadiah", 12, false);
            }
            View line = new View(activity);
            line.setBackgroundColor(Color.argb(60, 128, 128, 128));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2);
            lp.topMargin = 16; lp.bottomMargin = 16;
            box.addView(line, lp);
        }
    }

    private static void addText(Activity a, LinearLayout box, String s, int sp, boolean bold) {
        TextView tv = new TextView(a);
        tv.setText(s);
        tv.setTextSize(sp);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        box.addView(tv);
    }

    private static void doClaim(final Activity activity, final PlayerBackend backend, final LinearLayout box,
                                final AlertDialog dialog, final String mailId, final JSONObject cfg) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                JSONObject res = null; String err = null;
                try { res = backend.claimMail(mailId); } catch (Exception e) { err = String.valueOf(e.getMessage()); }
                final JSONObject result = res; final String error = err;
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (error != null) {
                            Toast.makeText(activity, "Klaim gagal: " + error, Toast.LENGTH_LONG).show();
                            load(activity, backend, box, dialog);
                            return;
                        }
                        JSONObject rewards = result == null ? null : result.optJSONObject("rewards");
                        if (rewards == null || !NativeGameRuntimeSync.hasNativeReward(rewards)) rewards = cfg;
                        NativeGameRuntimeSync.queueCodeClaim(activity.getApplicationContext(), mailId, rewards);
                        NativeGameRuntimeSync.applyPendingMailRewards(activity);
                        Toast.makeText(activity, "Hadiah diklaim, memasukkan ke game...", Toast.LENGTH_LONG).show();
                        load(activity, backend, box, dialog);
                    }
                });
            }
        }, "kic-mail-claim");
        t.setDaemon(true);
        t.start();
    }
}
