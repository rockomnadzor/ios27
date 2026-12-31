package org.telegram.semax;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;

/** Настройки мода и список плагинов. */
public class SemaxSettingsActivity extends Activity {
    private static final int PICK = 7;
    private LinearLayout root;

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(32));
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
        build();
    }

    private void text(String value, int size, float alpha) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setAlpha(alpha);
        view.setPadding(0, dp(10), 0, dp(4));
        root.addView(view);
    }

    private void toggle(String title, boolean value, Set1 set) {
        Switch view = new Switch(this);
        view.setText(title);
        view.setTextSize(17);
        view.setChecked(value);
        view.setPadding(0, dp(10), 0, dp(10));
        view.setOnCheckedChangeListener((button, checked) -> set.set(checked));
        root.addView(view);
    }

    private interface Set1 {
        void set(boolean value);
    }

    private void button(String title, Runnable run) {
        Button view = new Button(this);
        view.setText(title);
        view.setOnClickListener(v -> run.run());
        root.addView(view);
    }

    private void ghost(String title, String key) {
        toggle(title, Semax.flag(key), value -> Semax.prefs().edit().putBoolean(key, value).apply());
    }

    private void build() {
        root.removeAllViews();
        text("Semax", 30, 1f);
        text("Приватность", 20, 1f);
        ghost("Нечиталка", Semax.GHOST_READ);
        ghost("Скрытый просмотр историй", Semax.GHOST_STORIES);
        ghost("Не показывать «печатает…»", Semax.GHOST_TYPING);
        ghost("Не показывать «в сети»", Semax.GHOST_ONLINE);
        text("Задержано запросов: " + Semax.blocked() + ". Если ответить или отреагировать, " +
                "собеседник всё равно поймёт, что ты прочитал.", 13, 0.6f);

        text("Плагины", 20, 1f);
        text("Плагин получает полный доступ к аккаунту и перепискам. Ставь только те, чей код ты " +
                "понимаешь или доверяешь автору.", 13, 0.6f);
        Set<String> off = new HashSet<>(Semax.prefs().getStringSet("disabled", new HashSet<>()));
        for (String[] plugin : Semax.plugins()) {
            String file = plugin[0];
            toggle(plugin[1], !off.contains(file), on -> {
                if (on) {
                    off.remove(file);
                } else {
                    off.add(file);
                }
                Semax.prefs().edit().putStringSet("disabled", new HashSet<>(off)).apply();
                reload();
            });
            if (!plugin[2].isEmpty()) {
                text(plugin[2], 13, 0.6f);
            }
            if (!plugin[3].isEmpty()) {
                text("Ошибка: " + plugin[3], 13, 1f);
            }
            if (!file.isEmpty()) {
                button("Удалить " + file, () -> new AlertDialog.Builder(this)
                        .setMessage("Удалить " + file + "?")
                        .setPositiveButton("Удалить", (dialog, which) -> {
                            new File(Semax.folder(), file).delete();
                            reload();
                        })
                        .setNegativeButton("Отмена", null)
                        .show());
            }
        }
        button("Добавить плагин из файла (.py)", () -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, PICK);
        });
        button("Перезагрузить плагины", this::reload);
        button("Изменить ключи API", () ->
                startActivity(new Intent(this, SemaxKeysActivity.class).putExtra("edit", true)));
    }

    private void reload() {
        new Thread(() -> {
            Semax.reloadPlugins();
            runOnUiThread(this::build);
        }).start();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        String name = "plugin.py";
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    name = cursor.getString(column);
                }
            }
        }
        name = new File(name).getName();
        if (!name.endsWith(".py")) {
            Toast.makeText(this, "Нужен файл .py", Toast.LENGTH_LONG).show();
            return;
        }
        String target = name;
        new AlertDialog.Builder(this)
                .setTitle("Установить " + target + "?")
                .setMessage("Плагин сможет читать и отправлять сообщения от твоего имени.")
                .setPositiveButton("Установить", (dialog, which) -> {
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream out = new FileOutputStream(new File(Semax.folder(), target))) {
                        byte[] buffer = new byte[8192];
                        int size;
                        while ((size = in.read(buffer)) > 0) {
                            out.write(buffer, 0, size);
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, "Не получилось: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                    reload();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}
