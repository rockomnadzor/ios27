package org.telegram.semax;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.ui.LaunchActivity;

/** Значок приложения ведёт сюда: без своих ключей API вход в Telegram невозможен. */
public class SemaxKeysActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Semax.init(getApplicationContext());
        boolean edit = getIntent().getBooleanExtra("edit", false);
        if (Semax.hasKeys() && !edit) {
            startActivity(new Intent(getIntent()).setClass(this, LaunchActivity.class));
            finish();
            return;
        }
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView text = new TextView(this);
        text.setTextSize(16);
        text.setText("Нужны твои ключи API. Открой my.telegram.org, войди по номеру, выбери " +
                "API development tools, создай приложение и перепиши сюда api_id и api_hash.\n\n" +
                "Они сохраняются только на этом телефоне.");
        root.addView(text);

        EditText id = new EditText(this);
        id.setHint("api_id");
        id.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(id);
        EditText hash = new EditText(this);
        hash.setHint("api_hash");
        hash.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(hash);
        if (Semax.hasKeys()) {
            id.setText(String.valueOf(Semax.prefs().getInt("api_id", 0)));
            hash.setText(Semax.prefs().getString("api_hash", ""));
        }

        Button site = new Button(this);
        site.setText("Открыть my.telegram.org");
        site.setOnClickListener((View v) ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org"))));
        root.addView(site);

        Button save = new Button(this);
        save.setText("Сохранить и открыть");
        save.setOnClickListener((View v) -> {
            int number = 0;
            try {
                number = Integer.parseInt(id.getText().toString().trim());
            } catch (NumberFormatException ignore) {
            }
            String value = hash.getText().toString().trim();
            if (number <= 0 || !value.matches("[0-9a-fA-F]{32}")) {
                Toast.makeText(this, "api_id — число, api_hash — 32 символа", Toast.LENGTH_LONG).show();
                return;
            }
            Semax.prefs().edit().putInt("api_id", number).putString("api_hash", value).commit();
            // сеть уже поднята без ключей, поэтому перезапускаемся
            startActivity(Intent.makeRestartActivityTask(getComponentName()));
            Runtime.getRuntime().exit(0);
        });
        root.addView(save);

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
    }
}
