package com.alexz.phoneserver;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Single screen for starting, stopping and updating the Phone server. */
public class MainActivity extends Activity {

    private enum State {
        STOPPED, STARTING, RUNNING, STOPPING, ERROR, UPDATE_AVAILABLE, UPDATING, RESTART_REQUIRED
    }

    private static final String TAILSCALE = "phone.bunny-kingsnake.ts.net:4096";
    private static final String LAN = "192.168.15.188:4096";
    private static final String CREDENTIALS = "opencode / opencode";

    private final Handler handler = new Handler();
    private State state = State.STOPPED;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawable(Ui.rounded(Ui.BG, 0, this));
        state = ServerController.isRunning() ? State.RUNNING : State.STOPPED;
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        state = ServerController.isRunning() ? State.RUNNING : State.STOPPED;
        render();
    }

    private void render() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 22), Ui.dp(this, 30), Ui.dp(this, 22), Ui.dp(this, 30));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, "OpenCode", 28, Ui.TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView version = Ui.text(this, "v2.4.3", 13, Ui.MUTED);
        version.setGravity(Gravity.END);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        header.addView(version);
        root.addView(header);

        root.addView(statusBlock(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        root.addView(Ui.button(this, primaryLabel(), true, isDanger(), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onPrimary();
            }
        }), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout addressSpace = new LinearLayout(this);
        addressSpace.setMinimumHeight(Ui.dp(this, 28));
        root.addView(addressSpace);
        root.addView(addressCard());
        root.addView(spacer(12));
        root.addView(Ui.button(this, updateLabel(), false, false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onUpdate();
            }
        }), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    private View statusBlock() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, Ui.dp(this, 40), 0, Ui.dp(this, 30));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_server);
        icon.setColorFilter(statusColor());
        icon.setBackground(Ui.rounded(0xFFFFFFFF, 22, this));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18));
        int size = Ui.dp(this, 72);
        icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        box.addView(icon);

        TextView label = Ui.text(this, statusLabel(), 26, Ui.TEXT);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 20);
        box.addView(label, lp);

        String detail = statusDetail();
        if (!detail.isEmpty()) {
            TextView sub = Ui.text(this, detail, 13, Ui.MUTED);
            sub.setGravity(Gravity.CENTER);
            sub.setTypeface(Typeface.MONOSPACE);
            box.addView(sub);
        }
        return box;
    }

    private View addressCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = Ui.text(this, "Адрес", 12, Ui.MUTED);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ImageView copy = new ImageView(this);
        copy.setImageResource(R.drawable.ic_copy);
        copy.setColorFilter(Ui.ACCENT);
        copy.setBackground(Ui.rounded(Ui.LINE, 12, this));
        copy.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        copy.setContentDescription("Скопировать адрес и доступ");
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyAddress();
            }
        });
        head.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(copy);
        card.addView(head);

        TextView a = Ui.text(this, TAILSCALE, 13, Ui.TEXT);
        a.setTypeface(Typeface.MONOSPACE);
        a.setPadding(0, Ui.dp(this, 8), 0, 0);
        card.addView(a);
        TextView b = Ui.text(this, LAN, 13, Ui.MUTED);
        b.setTypeface(Typeface.MONOSPACE);
        card.addView(b);
        return card;
    }

    private View spacer(int dp) {
        View v = new View(this);
        v.setMinimumHeight(Ui.dp(this, dp));
        return v;
    }

    private void copyAddress() {
        String payload = "http://" + TAILSCALE + "\n" + CREDENTIALS;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("OpenCode server", payload));
        Toast.makeText(this, "Адрес и доступ скопированы", Toast.LENGTH_SHORT).show();
    }

    private void onPrimary() {
        if (state == State.STARTING || state == State.STOPPING || state == State.UPDATING) {
            return;
        }
        if (state == State.RUNNING || state == State.UPDATE_AVAILABLE || state == State.RESTART_REQUIRED) {
            state = State.STOPPING;
            render();
            ServerController.stop();
            state = State.STOPPED;
            render();
            return;
        }
        state = State.STARTING;
        render();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ServerController.Result result = ServerController.start(getApplicationContext());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        state = result.ok ? State.RUNNING : State.ERROR;
                        render();
                        if (!result.ok) {
                            Toast.makeText(MainActivity.this, result.message, Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void onUpdate() {
        if (state == State.STARTING || state == State.STOPPING || state == State.UPDATING
                || state == State.RESTART_REQUIRED) {
            return;
        }
        state = State.UPDATING;
        render();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                state = State.RESTART_REQUIRED;
                render();
            }
        }, 1200);
    }

    private boolean isDanger() {
        return state == State.RUNNING || state == State.UPDATE_AVAILABLE || state == State.RESTART_REQUIRED;
    }

    private int statusColor() {
        switch (state) {
            case RUNNING:
            case UPDATE_AVAILABLE:
                return Ui.OK;
            case ERROR:
                return Ui.BAD;
            case STARTING:
            case STOPPING:
            case UPDATING:
                return Ui.BUSY;
            case RESTART_REQUIRED:
                return Ui.ACCENT;
            default:
                return Ui.MUTED;
        }
    }

    private String statusLabel() {
        switch (state) {
            case STARTING:
                return "Запуск…";
            case RUNNING:
            case UPDATE_AVAILABLE:
                return "Работает";
            case STOPPING:
                return "Остановка…";
            case ERROR:
                return "Ошибка";
            case UPDATING:
                return "Обновление…";
            case RESTART_REQUIRED:
                return "Нужен рестарт";
            default:
                return "Остановлен";
        }
    }

    private String statusDetail() {
        if (state == State.RUNNING || state == State.UPDATE_AVAILABLE) {
            return "0.0.0.0:4096";
        }
        if (state == State.RESTART_REQUIRED) {
            return "v2.4.4 установлена";
        }
        return "";
    }

    private String primaryLabel() {
        switch (state) {
            case STARTING:
                return "Запуск…";
            case RUNNING:
            case UPDATE_AVAILABLE:
                return "Остановить";
            case STOPPING:
                return "Остановка…";
            case ERROR:
                return "Повторить";
            case UPDATING:
                return "Обновление…";
            case RESTART_REQUIRED:
                return "Перезапустить";
            default:
                return "Запустить";
        }
    }

    private String updateLabel() {
        if (state == State.UPDATE_AVAILABLE) {
            return "Установить v2.4.4";
        }
        if (state == State.RESTART_REQUIRED) {
            return "Обновлено";
        }
        return "Обновить";
    }
}
